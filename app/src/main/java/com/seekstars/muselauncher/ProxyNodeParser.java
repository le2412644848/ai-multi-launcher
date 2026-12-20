package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 纯 Java 代理节点解析器（支持 JVM 单元测试）。
 * 支持格式：
 * 1. Clash / Mihomo YAML 订阅（行内 flow-style 与多行 block-style proxies，原样保留嵌套字段）
 * 2. Base64 编码订阅（标准 / URL-safe / 缺 padding，解码后逐行解析）
 * 3. 单条/多条节点链接：vless://、vmess://、trojan://、ss://、hysteria2://、hy2://、tuic://、anytls://、
 *    socks5://、http://、https://
 */
public final class ProxyNodeParser {

    /** proxies 段落头（兼容旧版 Clash 的 "Proxy:"、行尾注释与 `proxies: []`） */
    private static final Pattern PROXIES_HEADER = Pattern.compile("^(proxies|Proxy)\\s*:\\s*(\\[\\s*\\])?\\s*(#.*)?$");
    private static final Pattern YAML_HEADER_HINT = Pattern.compile("(?m)^[ \\t]*(proxies|Proxy)[ \\t]*:");
    private static final Pattern YAML_ITEM_HINT = Pattern.compile("(?m)^[ \\t]*-[ \\t]*(\\{|[\"']?name[\"']?[ \\t]*:)");
    /** mihomo 内置出站名，节点重名会导致整份配置加载失败 */
    private static final Set<String> RESERVED_NAMES = new HashSet<>(Arrays.asList(
            "DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL"));

    private ProxyNodeParser() {
    }

    /**
     * 判断输入是否是需要网络拉取的订阅链接（单行 http/https URL，且不是带账密无路径的普通 HTTP 代理）。
     */
    public static boolean isSubscriptionUrl(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        if (s.isEmpty() || s.contains("\n") || s.contains("\r") || s.contains(" ")) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        try {
            URI u = URI.create(s);
            if (u.getHost() == null || u.getHost().isEmpty()) return false;
            // http://user:pass@1.2.3.4:8080 且无路径/参数 -> 更像单条 HTTP 代理节点而非订阅
            boolean hasUserInfo = u.getUserInfo() != null && !u.getUserInfo().isEmpty();
            boolean hasPathOrQuery = (u.getPath() != null && u.getPath().length() > 1)
                    || (u.getQuery() != null && !u.getQuery().isEmpty());
            if (hasUserInfo && !hasPathOrQuery) return false;
            // 带端口且无路径无参数（如 http://127.0.0.1:7890）-> 普通代理节点
            if (u.getPort() > 0 && !hasPathOrQuery && u.getFragment() == null) return false;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 解析订阅文本或节点链接（自动识别 Clash YAML / Base64 / 明文节点 URI）。
     */
    public static List<ProxyNode> parse(String rawContent) {
        List<ProxyNode> out = new ArrayList<>();
        if (rawContent == null) return out;
        String text = cleanText(rawContent);
        if (text.isEmpty()) return out;

        // 1. 尝试 Clash YAML
        if (looksLikeClashYaml(text)) {
            List<ProxyNode> yamlNodes = parseClashYaml(text);
            if (!yamlNodes.isEmpty()) return deduplicateNames(yamlNodes);
        }

        // 2. 明文 URI 列表
        List<ProxyNode> uriNodes;
        boolean hasUri = text.contains("://");
        if (hasUri) {
            uriNodes = parseUriLines(text, true);
            if (!uriNodes.isEmpty()) return deduplicateNames(uriNodes);
        }

        // 3. 整体 Base64（可能按 64/76 列折行）解码后再解析
        String decoded = tryDecodeBase64(text);
        if (decoded != null) decoded = cleanText(decoded);
        if (decoded != null && !decoded.isEmpty() && !decoded.equals(text)) {
            if (looksLikeClashYaml(decoded)) {
                List<ProxyNode> yamlNodes = parseClashYaml(decoded);
                if (!yamlNodes.isEmpty()) return deduplicateNames(yamlNodes);
            }
            uriNodes = parseUriLines(decoded, true);
            if (!uriNodes.isEmpty()) return deduplicateNames(uriNodes);
        }

        // 4. 每行各自一段 Base64
        if (!hasUri) {
            uriNodes = parseUriLines(text, true);
            if (!uriNodes.isEmpty()) return deduplicateNames(uriNodes);
        }
        return out;
    }

    /** 去掉 UTF-8 BOM / 零宽字符，统一换行符并 trim。 */
    static String cleanText(String raw) {
        if (raw == null) return "";
        String s = raw;
        if (s.indexOf('\uFEFF') >= 0) s = s.replace("\uFEFF", "");
        if (s.indexOf('\u200B') >= 0) s = s.replace("\u200B", "");
        if (s.indexOf('\r') >= 0) s = s.replace("\r\n", "\n").replace('\r', '\n');
        return s.trim();
    }

    private static boolean looksLikeClashYaml(String text) {
        return YAML_HEADER_HINT.matcher(text).find() || YAML_ITEM_HINT.matcher(text).find();
    }

    /**
     * 解析 Clash YAML 的 proxies 段落，保留每个节点的原始字段以便 mihomo 原生支持所有协议细节。
     */
    static List<ProxyNode> parseClashYaml(String yaml) {
        List<ProxyNode> out = new ArrayList<>();
        String[] lines = cleanText(yaml).split("\n");
        int start = -1;
        int headerIndent = 0;
        for (int i = 0; i < lines.length; i++) {
            if (PROXIES_HEADER.matcher(lines[i].trim()).matches()) {
                start = i + 1;
                headerIndent = leadingSpaces(lines[i]);
                break;
            }
        }
        // 允许用户直接粘贴 proxies 下的条目（无 proxies: 头）
        boolean hasHeader = start >= 0;
        if (!hasHeader) start = 0;

        int i = start;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("---")) {
                i++;
                continue;
            }
            int indent = leadingSpaces(line);
            if (!trimmed.startsWith("-")) {
                // 遇到与 proxies: 同级或更外层的新 key，结束 proxies 段
                if (hasHeader && indent <= headerIndent) break;
                i++;
                continue;
            }
            if (hasHeader && indent < headerIndent) break;

            String afterDash = trimmed.substring(1).trim();
            if (afterDash.startsWith("{")) {
                // 单行或多行 flow-style: - {name: ..., type: ...}  # 可带行尾注释
                StringBuilder sb = new StringBuilder(afterDash);
                int end = flowEnd(sb);
                while (end < 0 && i + 1 < lines.length) {
                    i++;
                    String next = lines[i].trim();
                    if (next.isEmpty() || next.startsWith("#")) continue;
                    sb.append(' ').append(next);
                    end = flowEnd(sb);
                }
                if (end > 0) {
                    ProxyNode node = parseFlowYamlNode(sb.substring(0, end + 1));
                    if (node != null) out.add(node);
                }
                i++;
            } else {
                // Block-style:
                // - name: xxx
                //   type: vless
                //   ws-opts:
                //     headers: {Host: a.com}
                List<String> blockLines = new ArrayList<>();
                blockLines.add(line);
                int j = i + 1;
                while (j < lines.length) {
                    String nl = lines[j];
                    String nt = nl.trim();
                    if (nt.isEmpty() || nt.startsWith("#")) {
                        j++;
                        continue;
                    }
                    int ind = leadingSpaces(nl);
                    if (ind <= indent) break;
                    blockLines.add(nl);
                    j++;
                }
                ProxyNode node = parseBlockYamlNode(blockLines, indent);
                if (node != null) out.add(node);
                i = j;
            }
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------
    // YAML 小工具：只做「定位一级字段」，节点内容原样透传给 mihomo
    // ---------------------------------------------------------------------------------------------

    /** 一个 flow map 的一级键值（key 已去引号，value 为原始文本及其在 flow 字符串中的位置）。 */
    private static final class FlowEntry {
        final String key;
        final int valueStart;
        final int valueEnd;

        FlowEntry(String key, int valueStart, int valueEnd) {
            this.key = key;
            this.valueStart = valueStart;
            this.valueEnd = valueEnd;
        }
    }

    private static boolean opensQuote(CharSequence s, int pos) {
        for (int k = pos - 1; k >= 0; k--) {
            char c = s.charAt(k);
            if (c == ' ' || c == '\t') continue;
            return c == '{' || c == '[' || c == ',' || c == ':';
        }
        return true;
    }

    /** 跳过从 pos 开始的引号标量，返回闭合引号的位置（找不到返回 -1）。 */
    private static int skipQuoted(CharSequence s, int pos) {
        char q = s.charAt(pos);
        int k = pos + 1;
        while (k < s.length()) {
            char c = s.charAt(k);
            if (q == '"' && c == '\\') {
                k += 2;
                continue;
            }
            if (c == q) {
                if (q == '\'' && k + 1 < s.length() && s.charAt(k + 1) == '\'') {
                    k += 2;
                    continue;
                }
                return k;
            }
            k++;
        }
        return -1;
    }

    /** s 以 '{' 开头时返回与之配对的 '}' 位置；未闭合返回 -1。 */
    static int flowEnd(CharSequence s) {
        int depth = 0;
        int k = 0;
        while (k < s.length()) {
            char c = s.charAt(k);
            if ((c == '"' || c == '\'') && opensQuote(s, k)) {
                int close = skipQuoted(s, k);
                if (close < 0) return -1;
                k = close + 1;
                continue;
            }
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) return k;
            }
            k++;
        }
        return -1;
    }

    private static List<FlowEntry> flowEntries(String flow) {
        List<FlowEntry> out = new ArrayList<>();
        int end = flowEnd(flow);
        if (end < 0 || flow.isEmpty() || flow.charAt(0) != '{') return out;
        int segStart = 1;
        int depth = 0;
        int k = 1;
        while (k <= end) {
            char c = flow.charAt(k);
            if ((c == '"' || c == '\'') && opensQuote(flow, k)) {
                int close = skipQuoted(flow, k);
                if (close < 0) break;
                k = close + 1;
                continue;
            }
            if (c == '{' || c == '[') depth++;
            else if ((c == '}' || c == ']') && k < end) depth--;
            if ((c == ',' && depth == 0) || k == end) {
                FlowEntry e = flowEntry(flow, segStart, k);
                if (e != null) out.add(e);
                segStart = k + 1;
            }
            k++;
        }
        return out;
    }

    private static FlowEntry flowEntry(String flow, int from, int to) {
        int a = from;
        while (a < to && Character.isWhitespace(flow.charAt(a))) a++;
        if (a >= to) return null;
        String key;
        int colon;
        char first = flow.charAt(a);
        if (first == '"' || first == '\'') {
            int close = skipQuoted(flow, a);
            if (close < 0 || close >= to) return null;
            key = flow.substring(a + 1, close);
            colon = close + 1;
            while (colon < to && flow.charAt(colon) == ' ') colon++;
            if (colon >= to || flow.charAt(colon) != ':') return null;
        } else {
            colon = -1;
            for (int k = a; k < to; k++) {
                if (flow.charAt(k) == ':' && (k + 1 >= to || flow.charAt(k + 1) == ' '
                        || flow.charAt(k + 1) == '"' || flow.charAt(k + 1) == '\''
                        || flow.charAt(k + 1) == '{' || flow.charAt(k + 1) == '[')) {
                    colon = k;
                    break;
                }
            }
            if (colon < 0) return null;
            key = flow.substring(a, colon).trim();
        }
        int vs = colon + 1;
        while (vs < to && Character.isWhitespace(flow.charAt(vs))) vs++;
        int ve = to;
        while (ve > vs && Character.isWhitespace(flow.charAt(ve - 1))) ve--;
        return new FlowEntry(key, vs, ve);
    }

    private static ProxyNode parseFlowYamlNode(String flow) {
        String name = "";
        String type = "";
        String server = "";
        int port = 0;
        for (FlowEntry e : flowEntries(flow)) {
            String v = scalarValue(flow.substring(e.valueStart, e.valueEnd), false);
            switch (e.key.toLowerCase(Locale.ROOT)) {
                case "name":
                    if (name.isEmpty()) name = v;
                    break;
                case "type":
                    if (type.isEmpty()) type = v.toLowerCase(Locale.ROOT);
                    break;
                case "server":
                    if (server.isEmpty()) server = v;
                    break;
                case "port":
                    if (port == 0) port = parseIntSafe(v, 0);
                    break;
                default:
                    break;
            }
        }
        if (name.isEmpty() || type.isEmpty() || server.isEmpty()) return null;
        return new ProxyNode(name, type, server, port, "  - " + flow);
    }

    /**
     * block 条目里一级 key 的缩进列：首行取 "- " 之后内容的起始列；
     * 若首行只有一个 "-"，取下一行的缩进。
     */
    private static int blockKeyIndent(List<String> blockLines, int dashIndent) {
        String first = blockLines.get(0);
        int k = dashIndent + 1;
        while (k < first.length() && first.charAt(k) == ' ') k++;
        if (k < first.length() && first.charAt(k) != '#') return k;
        return blockLines.size() > 1 ? leadingSpaces(blockLines.get(1)) : -1;
    }

    /** 拆出 "key: value" 行；返回 {key, rawValue, value 起始列}，不是键值行返回 null。 */
    private static Object[] splitBlockKeyValue(String line, int from) {
        if (from < 0 || from >= line.length()) return null;
        String key;
        int colon;
        char first = line.charAt(from);
        if (first == '"' || first == '\'') {
            int close = skipQuoted(line, from);
            if (close < 0) return null;
            key = line.substring(from + 1, close);
            colon = close + 1;
            while (colon < line.length() && line.charAt(colon) == ' ') colon++;
            if (colon >= line.length() || line.charAt(colon) != ':') return null;
        } else {
            colon = -1;
            for (int k = from; k < line.length(); k++) {
                if (line.charAt(k) == ':' && (k + 1 >= line.length() || line.charAt(k + 1) == ' ')) {
                    colon = k;
                    break;
                }
            }
            if (colon <= from) return null;
            key = line.substring(from, colon).trim();
        }
        return new Object[]{key, line.substring(colon + 1), colon + 1};
    }

    private static ProxyNode parseBlockYamlNode(List<String> blockLines, int dashIndent) {
        String name = "";
        String type = "";
        String server = "";
        int port = 0;
        int keyIndent = blockKeyIndent(blockLines, dashIndent);
        StringBuilder normalized = new StringBuilder();
        for (int idx = 0; idx < blockLines.size(); idx++) {
            String raw = blockLines.get(idx);
            if (idx > 0) normalized.append('\n');
            normalized.append("  ").append(raw.substring(Math.min(dashIndent, leadingSpaces(raw))));

            // 只提取一级属性；ws-opts / reality-opts 等嵌套字段原样保留在 yamlBlock 中
            boolean firstLevel = idx == 0 ? keyIndent > dashIndent && keyIndent < raw.length()
                    : leadingSpaces(raw) == keyIndent;
            if (!firstLevel) continue;
            Object[] kv = splitBlockKeyValue(raw, keyIndent);
            if (kv == null) continue;
            String v = scalarValue((String) kv[1], true);
            switch (((String) kv[0]).toLowerCase(Locale.ROOT)) {
                case "name":
                    if (name.isEmpty()) name = v;
                    break;
                case "type":
                    if (type.isEmpty()) type = v.toLowerCase(Locale.ROOT);
                    break;
                case "server":
                    if (server.isEmpty()) server = v;
                    break;
                case "port":
                    if (port == 0) port = parseIntSafe(v, 0);
                    break;
                default:
                    break;
            }
        }
        if (name.isEmpty() || type.isEmpty() || server.isEmpty()) return null;
        return new ProxyNode(name, type, server, port, normalized.toString());
    }

    /**
     * 取 YAML 标量的真实值：处理双引号转义（\" \\ \n 十六进制与 Unicode 转义，机场常用来写 emoji）、
     * 单引号 '' 转义，以及普通标量的行尾注释（仅 block 语境）。
     */
    static String scalarValue(String raw, boolean stripComment) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty()) return "";
        char q = t.charAt(0);
        if (q == '"' || q == '\'') {
            int close = skipQuoted(t, 0);
            if (close > 0) {
                String inner = t.substring(1, close);
                return q == '"' ? unescapeDoubleQuoted(inner) : inner.replace("''", "'");
            }
            return t;
        }
        if (stripComment) {
            for (int k = 0; k < t.length(); k++) {
                if (t.charAt(k) == '#' && (k == 0 || Character.isWhitespace(t.charAt(k - 1)))) {
                    return t.substring(0, k).trim();
                }
            }
        }
        return t;
    }

    private static String unescapeDoubleQuoted(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        int k = 0;
        while (k < s.length()) {
            char c = s.charAt(k);
            if (c != '\\' || k + 1 >= s.length()) {
                sb.append(c);
                k++;
                continue;
            }
            char e = s.charAt(k + 1);
            int hexLen = e == 'x' ? 2 : e == 'u' ? 4 : e == 'U' ? 8 : 0;
            if (hexLen > 0) {
                if (k + 2 + hexLen <= s.length()) {
                    try {
                        sb.appendCodePoint(Integer.parseInt(s.substring(k + 2, k + 2 + hexLen), 16));
                        k += 2 + hexLen;
                        continue;
                    } catch (Exception ignored) {
                    }
                }
                sb.append(c);
                k++;
                continue;
            }
            switch (e) {
                case 'n':
                    sb.append('\n');
                    break;
                case 't':
                    sb.append('\t');
                    break;
                case 'r':
                    sb.append('\r');
                    break;
                case '0':
                    sb.append('\0');
                    break;
                case ' ':
                case '"':
                case '/':
                case '\\':
                    sb.append(e);
                    break;
                default:
                    sb.append(c).append(e);
                    break;
            }
            k += 2;
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------------------------------
    // 节点 URI
    // ---------------------------------------------------------------------------------------------

    private static List<ProxyNode> parseUriLines(String text, boolean allowBase64Line) {
        List<ProxyNode> out = new ArrayList<>();
        for (String rawLine : text.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue;
            ProxyNode n = parseSingleUri(line);
            if (n != null) {
                out.add(n);
            } else if (allowBase64Line && !line.contains("://") && line.length() >= 16) {
                // 个别订阅是「每行一段 Base64」
                String inner = tryDecodeBase64(line);
                if (inner != null && inner.contains("://")) {
                    out.addAll(parseUriLines(cleanText(inner), false));
                }
            }
        }
        return out;
    }

    public static ProxyNode parseSingleUri(String uri) {
        if (uri == null) return null;
        String s = cleanText(uri);
        String lower = s.toLowerCase(Locale.ROOT);
        try {
            if (lower.startsWith("vmess://")) return parseVmess(s);
            if (lower.startsWith("vless://")) return parseVless(s);
            if (lower.startsWith("trojan://")) return parseTrojan(s);
            if (lower.startsWith("ss://")) return parseShadowsocks(s);
            if (lower.startsWith("hysteria2://") || lower.startsWith("hy2://")) return parseHysteria2(s);
            if (lower.startsWith("hysteria://")) return parseHysteria(s);
            if (lower.startsWith("ssr://")) return parseShadowsocksR(s);
            if (lower.startsWith("wireguard://") || lower.startsWith("wg://")) return parseWireGuard(s);
            if (lower.startsWith("tuic://")) return parseTuic(s);
            if (lower.startsWith("anytls://")) return parseAnyTls(s);
            if (lower.startsWith("socks5://") || lower.startsWith("socks5h://")
                    || lower.startsWith("socks://")) return parseSocks5(s);
            if (lower.startsWith("http://") || lower.startsWith("https://")) return parseHttpProxy(s);
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 宽松的节点 URI 拆分。java.net.URI 会拒绝机场常见的「名称里带空格 / | / [] / emoji」
     * 以及 Base64 userinfo，这里只按分隔符切，不做字符合法性校验。
     */
    static final class NodeUri {
        String scheme = "";
        /** 未解码的 userinfo（'@' 之前），没有则为 null */
        String userInfo;
        String host = "";
        int port;
        /** 原始端口串（hysteria2 端口跳跃时形如 "443,5000-6000"） */
        String portSpec = "";
        String rawQuery;
        String rawFragment;

        static NodeUri parse(String uri) {
            NodeUri u = new NodeUri();
            String s = uri.trim();
            int sep = s.indexOf("://");
            if (sep <= 0) return null;
            u.scheme = s.substring(0, sep).toLowerCase(Locale.ROOT);
            String rest = s.substring(sep + 3);
            int hash = rest.indexOf('#');
            if (hash >= 0) {
                u.rawFragment = rest.substring(hash + 1);
                rest = rest.substring(0, hash);
            }
            int q = rest.indexOf('?');
            if (q >= 0) {
                u.rawQuery = rest.substring(q + 1);
                rest = rest.substring(0, q);
            }
            int at = rest.lastIndexOf('@');
            String hostPort = rest;
            if (at >= 0) {
                u.userInfo = rest.substring(0, at);
                hostPort = rest.substring(at + 1);
            }
            int slash = hostPort.indexOf('/');
            if (slash >= 0) hostPort = hostPort.substring(0, slash);
            String portStr = "";
            if (hostPort.startsWith("[")) {
                int close = hostPort.indexOf(']');
                if (close < 0) return null;
                u.host = hostPort.substring(1, close);
                if (close + 1 < hostPort.length() && hostPort.charAt(close + 1) == ':') {
                    portStr = hostPort.substring(close + 2);
                }
            } else {
                int colon = hostPort.lastIndexOf(':');
                if (colon >= 0) {
                    u.host = hostPort.substring(0, colon);
                    portStr = hostPort.substring(colon + 1);
                } else {
                    u.host = hostPort;
                }
            }
            u.host = u.host.trim();
            u.portSpec = portStr.trim();
            int k = 0;
            while (k < u.portSpec.length() && Character.isDigit(u.portSpec.charAt(k))) k++;
            u.port = parseIntSafe(u.portSpec.substring(0, k), 0);
            if (u.port > 65535) u.port = 0;
            return u;
        }

        boolean hasEndpoint() {
            return !host.isEmpty() && port > 0;
        }
    }

    private static boolean isTrue(String v) {
        return v != null && ("1".equals(v) || "true".equalsIgnoreCase(v));
    }

    private static boolean allowInsecure(Map<String, String> q) {
        return isTrue(q.get("allowinsecure")) || isTrue(q.get("allow_insecure"))
                || isTrue(q.get("insecure")) || isTrue(q.get("skip-cert-verify"));
    }

    private static List<String> splitCsv(String v) {
        List<String> out = new ArrayList<>();
        if (v == null) return out;
        for (String part : v.split(",")) {
            String t = part.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.isEmpty()) return v;
        }
        return "";
    }

    private static void putIfNotEmpty(Map<String, Object> m, String key, String value) {
        if (value != null && !value.isEmpty()) m.put(key, value);
    }

    /** TLS 公共字段：alpn / client-fingerprint / skip-cert-verify / reality-opts。 */
    private static void applyTlsExtras(Map<String, Object> m, Map<String, String> q, boolean reality) {
        List<String> alpn = splitCsv(q.get("alpn"));
        if (!alpn.isEmpty()) m.put("alpn", alpn);
        putIfNotEmpty(m, "client-fingerprint", firstNonEmpty(q.get("fp"), q.get("client-fingerprint"), q.get("fingerprint")));
        if (allowInsecure(q)) m.put("skip-cert-verify", true);
        if (reality) {
            Map<String, Object> ro = new LinkedHashMap<>();
            putIfNotEmpty(ro, "public-key", firstNonEmpty(q.get("pbk"), q.get("public-key"), q.get("publickey")));
            putIfNotEmpty(ro, "short-id", firstNonEmpty(q.get("sid"), q.get("short-id"), q.get("shortid")));
            // spx（spiderX）只在 Xray 握手时使用，mihomo 的 reality-opts 没有对应字段，这里接受并忽略
            if (!ro.isEmpty()) m.put("reality-opts", ro);
        }
    }

    /**
     * 传输层：ws / httpupgrade / grpc / h2 / tcp+http 伪装。
     * 返回 false 表示遇到 mihomo 无法表达的传输（如 kcp/quic），调用方应丢弃该节点（VLESS 的 xhttp 在 parseVless 里单独处理）。
     */
    private static boolean applyTransport(Map<String, Object> m, String net, String headerType,
                                          String host, String path, String serviceName,
                                          boolean allowHttpTransports) {
        String n = net == null ? "" : net.trim().toLowerCase(Locale.ROOT);
        String h = host == null ? "" : host.trim();
        String p = path == null ? "" : path.trim();
        switch (n) {
            case "":
            case "tcp":
            case "raw":
                if ("http".equalsIgnoreCase(headerType) && allowHttpTransports) {
                    m.put("network", "http");
                    Map<String, Object> http = new LinkedHashMap<>();
                    List<String> paths = splitCsv(p);
                    http.put("path", paths.isEmpty() ? Collections.singletonList("/") : paths);
                    List<String> hosts = splitCsv(h);
                    if (!hosts.isEmpty()) {
                        Map<String, Object> headers = new LinkedHashMap<>();
                        headers.put("Host", hosts);
                        http.put("headers", headers);
                    }
                    m.put("http-opts", http);
                }
                return true;
            case "ws":
            case "websocket":
            case "httpupgrade": {
                m.put("network", "ws");
                Map<String, Object> ws = new LinkedHashMap<>();
                // path 里的 ?ed=2048 是 v2ray 的 0-RTT 约定，mihomo 用独立字段表达
                int earlyData = 0;
                int ed = p.indexOf("?ed=");
                if (ed < 0) ed = p.indexOf("&ed=");
                if (ed >= 0) {
                    int k = ed + 4;
                    int e = k;
                    while (e < p.length() && Character.isDigit(p.charAt(e))) e++;
                    earlyData = parseIntSafe(p.substring(k, e), 0);
                    if (earlyData > 0) {
                        String tail = p.substring(e);
                        p = p.substring(0, ed) + (tail.startsWith("&") && p.charAt(ed) == '?'
                                ? "?" + tail.substring(1) : tail);
                    }
                }
                if (!p.isEmpty()) ws.put("path", p);
                if (!h.isEmpty()) {
                    Map<String, Object> headers = new LinkedHashMap<>();
                    headers.put("Host", h);
                    ws.put("headers", headers);
                }
                if ("httpupgrade".equals(n)) {
                    ws.put("v2ray-http-upgrade", true);
                    if (earlyData > 0) ws.put("v2ray-http-upgrade-fast-open", true);
                } else if (earlyData > 0) {
                    ws.put("max-early-data", earlyData);
                    ws.put("early-data-header-name", "Sec-WebSocket-Protocol");
                }
                if (!ws.isEmpty()) m.put("ws-opts", ws);
                return true;
            }
            case "grpc": {
                m.put("network", "grpc");
                String sn = serviceName != null && !serviceName.isEmpty() ? serviceName : "";
                if (!sn.isEmpty()) {
                    Map<String, Object> grpc = new LinkedHashMap<>();
                    grpc.put("grpc-service-name", sn);
                    m.put("grpc-opts", grpc);
                }
                return true;
            }
            case "h2":
            case "http": {
                if (!allowHttpTransports) return false;
                m.put("network", "h2");
                Map<String, Object> h2 = new LinkedHashMap<>();
                List<String> hosts = splitCsv(h);
                if (!hosts.isEmpty()) h2.put("host", hosts);
                if (!p.isEmpty()) h2.put("path", p);
                if (!h2.isEmpty()) m.put("h2-opts", h2);
                return true;
            }
            default:
                return false;
        }
    }

    private static ProxyNode parseVmess(String uri) throws Exception {
        String payload = uri.substring("vmess://".length()).trim();
        int hash = payload.indexOf('#');
        String b64 = hash >= 0 ? payload.substring(0, hash) : payload;
        String jsonStr = tryDecodeBase64(b64);
        if (jsonStr == null || !jsonStr.trim().startsWith("{")) {
            // 标准 URI 写法：vmess://uuid@host:port?type=ws&security=tls#name
            return payload.contains("@") ? parseVmessStandardUri(uri) : null;
        }
        JSONObject o = new JSONObject(jsonStr.trim());
        String server = o.optString("add", "").trim();
        int port = parseIntSafe(o.optString("port", "0"), 0);
        String uuid = o.optString("id", "").trim();
        if (server.isEmpty() || port <= 0 || uuid.isEmpty()) return null;
        String name = o.optString("ps", "").trim();
        if (name.isEmpty()) name = "vmess-" + server + ":" + port;
        int aid = parseIntSafe(o.optString("aid", "0"), 0);
        String cipher = o.optString("scy", "auto").trim();
        if (cipher.isEmpty()) cipher = "auto";
        String net = o.optString("net", "tcp").trim().toLowerCase(Locale.ROOT);
        String tls = o.optString("tls", "").trim().toLowerCase(Locale.ROOT);
        String sni = o.optString("sni", "").trim();
        String host = o.optString("host", "").trim();
        String path = o.optString("path", "").trim();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "vmess");
        m.put("server", server);
        m.put("port", port);
        m.put("uuid", uuid);
        m.put("alterId", aid);
        m.put("cipher", cipher);
        m.put("udp", true);
        if ("tls".equals(tls) || "true".equals(tls) || "1".equals(tls)) {
            m.put("tls", true);
            if (!sni.isEmpty()) m.put("servername", sni);
            else if (!host.isEmpty()) m.put("servername", splitCsv(host).get(0));
            List<String> alpn = splitCsv(o.optString("alpn", ""));
            if (!alpn.isEmpty()) m.put("alpn", alpn);
            putIfNotEmpty(m, "client-fingerprint", o.optString("fp", "").trim());
            if (isTrue(o.optString("allowInsecure", "")) || isTrue(o.optString("skip-cert-verify", ""))) {
                m.put("skip-cert-verify", true);
            }
        }
        // grpc 的 serviceName 在 v2rayN JSON 里放在 path
        if (!applyTransport(m, net, o.optString("type", ""), host, path, path, true)) return null;
        return new ProxyNode(name, "vmess", server, port, toYamlItem(m));
    }

    private static ProxyNode parseVmessStandardUri(String uri) {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint() || u.userInfo == null || u.userInfo.isEmpty()) return null;
        Map<String, String> q = parseQuery(u.rawQuery);
        String name = decodeFragment(u.rawFragment, "vmess-" + u.host + ":" + u.port);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "vmess");
        m.put("server", u.host);
        m.put("port", u.port);
        m.put("uuid", urlDecode(u.userInfo));
        m.put("alterId", parseIntSafe(q.getOrDefault("alterid", q.getOrDefault("aid", "0")), 0));
        String cipher = q.getOrDefault("encryption", q.getOrDefault("scy", "auto"));
        m.put("cipher", cipher.isEmpty() || "none".equals(cipher) ? "auto" : cipher);
        m.put("udp", true);
        String security = q.getOrDefault("security", "").toLowerCase(Locale.ROOT);
        String host = q.getOrDefault("host", "");
        if ("tls".equals(security)) {
            m.put("tls", true);
            String sni = q.getOrDefault("sni", q.getOrDefault("peer", ""));
            if (!sni.isEmpty()) m.put("servername", sni);
            else if (!host.isEmpty()) m.put("servername", splitCsv(host).get(0));
            applyTlsExtras(m, q, false);
        }
        if (!applyTransport(m, q.getOrDefault("type", "tcp"), q.get("headertype"), host,
                q.getOrDefault("path", ""), q.getOrDefault("servicename", ""), true)) return null;
        return new ProxyNode(name, "vmess", u.host, u.port, toYamlItem(m));
    }

    private static ProxyNode parseVless(String uri) throws Exception {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint() || u.userInfo == null || u.userInfo.isEmpty()) return null;
        String server = u.host;
        int port = u.port;
        Map<String, String> q = parseQuery(u.rawQuery);
        String name = decodeFragment(u.rawFragment, "vless-" + server + ":" + port);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "vless");
        m.put("server", server);
        m.put("port", port);
        m.put("uuid", urlDecode(u.userInfo));
        m.put("udp", true);

        putIfNotEmpty(m, "flow", q.getOrDefault("flow", ""));
        putIfNotEmpty(m, "packet-encoding", q.getOrDefault("packetencoding", ""));

        String security = q.getOrDefault("security", "").toLowerCase(Locale.ROOT);
        String sni = q.getOrDefault("sni", q.getOrDefault("peer", ""));
        String host = q.getOrDefault("host", "");
        boolean reality = "reality".equals(security);
        if ("tls".equals(security) || "xtls".equals(security) || reality) {
            m.put("tls", true);
            if (!sni.isEmpty()) m.put("servername", sni);
            else if (!host.isEmpty() && !reality) m.put("servername", splitCsv(host).get(0));
            applyTlsExtras(m, q, reality);
        }

        String net = q.getOrDefault("type", "tcp").toLowerCase(Locale.ROOT);
        if ("xhttp".equals(net) || "splithttp".equals(net)) {
            m.put("network", "xhttp");
            Map<String, Object> xo = new LinkedHashMap<>();
            putIfNotEmpty(xo, "path", q.getOrDefault("path", ""));
            putIfNotEmpty(xo, "host", host);
            putIfNotEmpty(xo, "mode", q.getOrDefault("mode", ""));
            if (!xo.isEmpty()) m.put("xhttp-opts", xo);
        } else if (!applyTransport(m, net, q.get("headertype"), host,
                q.getOrDefault("path", ""), q.getOrDefault("servicename", ""), true)) {
            return null;
        }
        return new ProxyNode(name, "vless", server, port, toYamlItem(m));
    }

    private static ProxyNode parseTrojan(String uri) throws Exception {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint() || u.userInfo == null || u.userInfo.isEmpty()) return null;
        String server = u.host;
        int port = u.port;
        Map<String, String> q = parseQuery(u.rawQuery);
        String name = decodeFragment(u.rawFragment, "trojan-" + server + ":" + port);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "trojan");
        m.put("server", server);
        m.put("port", port);
        m.put("password", urlDecode(u.userInfo));
        m.put("udp", true);
        String host = q.getOrDefault("host", "");
        String sni = q.getOrDefault("sni", q.getOrDefault("peer", ""));
        if (!sni.isEmpty()) m.put("sni", sni);
        else if (!host.isEmpty()) m.put("sni", splitCsv(host).get(0));
        applyTlsExtras(m, q, "reality".equalsIgnoreCase(q.get("security")));
        // mihomo 的 trojan 只支持 ws / grpc 两种额外传输
        if (!applyTransport(m, q.getOrDefault("type", ""), null, host,
                q.getOrDefault("path", ""), q.getOrDefault("servicename", ""), false)) return null;
        return new ProxyNode(name, "trojan", server, port, toYamlItem(m));
    }

    private static ProxyNode parseShadowsocks(String uri) throws Exception {
        String body = uri.substring("ss://".length());
        String fragment = null;
        int hash = body.indexOf('#');
        if (hash >= 0) {
            fragment = body.substring(hash + 1);
            body = body.substring(0, hash);
        }
        String rawQuery = null;
        int qIdx = body.indexOf('?');
        if (qIdx >= 0) {
            rawQuery = body.substring(qIdx + 1);
            body = body.substring(0, qIdx);
        }
        if (body.endsWith("/")) body = body.substring(0, body.length() - 1);

        String userPart;
        String hostPart;
        int at = body.lastIndexOf('@');
        if (at >= 0) {
            // SIP002：ss://base64url(method:password)@host:port 或 ss://method:percent(password)@host:port
            String rawUser = body.substring(0, at);
            hostPart = body.substring(at + 1);
            String plain = urlDecode(rawUser);
            if (rawUser.contains(":") || plain.contains(":")) {
                // 明文写法的 method 不含 ':'，按第一个冒号切；密码部分再做 percent 解码
                int c = rawUser.indexOf(':');
                userPart = c > 0 ? urlDecode(rawUser.substring(0, c)) + ":" + urlDecode(rawUser.substring(c + 1))
                        : plain;
            } else {
                userPart = decodeBase64Text(plain, 1);
            }
        } else {
            // 旧格式：ss://base64(method:password@host:port)
            String decoded = decodeBase64Text(urlDecode(body), 1);
            if (decoded == null) return null;
            decoded = decoded.trim();
            int dat = decoded.lastIndexOf('@');
            if (dat < 0) return null;
            userPart = decoded.substring(0, dat);
            hostPart = decoded.substring(dat + 1);
        }
        if (userPart == null) return null;
        int c = userPart.indexOf(':');
        if (c <= 0) return null;
        String method = userPart.substring(0, c).trim().toLowerCase(Locale.ROOT);
        String password = userPart.substring(c + 1);

        NodeUri hp = NodeUri.parse("ss://" + hostPart);
        if (hp == null || !hp.hasEndpoint() || method.isEmpty()) return null;
        String server = hp.host;
        int port = hp.port;
        String name = decodeFragment(fragment, "ss-" + server + ":" + port);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "ss");
        m.put("server", server);
        m.put("port", port);
        m.put("cipher", method);
        m.put("password", password);
        m.put("udp", true);
        Map<String, String> q = parseQuery(rawQuery);
        if (isTrue(q.get("uot")) || isTrue(q.get("udp-over-tcp"))) m.put("udp-over-tcp", true);
        String plugin = q.getOrDefault("plugin", "");
        if (!plugin.isEmpty() && !applySsPlugin(m, plugin)) return null;
        return new ProxyNode(name, "ss", server, port, toYamlItem(m));
    }

    /** SIP003 插件串（"obfs-local;obfs=http;obfs-host=a.com"）转成 mihomo 的 plugin / plugin-opts。 */
    private static boolean applySsPlugin(Map<String, Object> m, String plugin) {
        String[] parts = plugin.split(";");
        String id = parts[0].trim().toLowerCase(Locale.ROOT);
        Map<String, String> opts = new LinkedHashMap<>();
        for (int k = 1; k < parts.length; k++) {
            String part = parts[k].trim();
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            if (eq > 0) opts.put(part.substring(0, eq).trim().toLowerCase(Locale.ROOT), part.substring(eq + 1).trim());
            else opts.put(part.toLowerCase(Locale.ROOT), "true");
        }
        Map<String, Object> po = new LinkedHashMap<>();
        switch (id) {
            case "obfs-local":
            case "simple-obfs":
            case "obfs":
                m.put("plugin", "obfs");
                po.put("mode", opts.getOrDefault("obfs", "http"));
                putIfNotEmpty(po, "host", opts.getOrDefault("obfs-host", ""));
                break;
            case "v2ray-plugin":
                m.put("plugin", "v2ray-plugin");
                po.put("mode", opts.getOrDefault("mode", "websocket"));
                if (opts.containsKey("tls")) po.put("tls", true);
                putIfNotEmpty(po, "host", opts.getOrDefault("host", ""));
                putIfNotEmpty(po, "path", opts.getOrDefault("path", ""));
                if (opts.containsKey("mux")) po.put("mux", !"0".equals(opts.get("mux")));
                break;
            case "shadow-tls":
                m.put("plugin", "shadow-tls");
                putIfNotEmpty(po, "host", opts.getOrDefault("host", ""));
                putIfNotEmpty(po, "password", opts.getOrDefault("password", opts.getOrDefault("passwd", "")));
                int version = parseIntSafe(opts.getOrDefault("version", "0"), 0);
                if (version > 0) po.put("version", version);
                break;
            default:
                return false;
        }
        m.put("plugin-opts", po);
        return true;
    }

    private static ProxyNode parseHysteria2(String uri) throws Exception {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint() || u.userInfo == null || u.userInfo.isEmpty()) return null;
        String server = u.host;
        int port = u.port;
        Map<String, String> q = parseQuery(u.rawQuery);
        String name = decodeFragment(u.rawFragment, "hy2-" + server + ":" + port);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "hysteria2");
        m.put("server", server);
        m.put("port", port);
        // 端口跳跃："host:443,5000-6000" 或 ?mport=5000-6000
        String ports = q.getOrDefault("mport", "");
        if (ports.isEmpty() && (u.portSpec.contains(",") || u.portSpec.contains("-"))) ports = u.portSpec;
        putIfNotEmpty(m, "ports", ports);
        m.put("password", urlDecode(u.userInfo));
        String sni = q.getOrDefault("sni", q.getOrDefault("peer", ""));
        if (!sni.isEmpty()) m.put("sni", sni);
        if (allowInsecure(q)) m.put("skip-cert-verify", true);
        String obfs = q.getOrDefault("obfs", "");
        if (!obfs.isEmpty() && !"none".equalsIgnoreCase(obfs)) {
            m.put("obfs", obfs);
            putIfNotEmpty(m, "obfs-password", q.getOrDefault("obfs-password", ""));
        }
        List<String> alpn = splitCsv(q.get("alpn"));
        if (!alpn.isEmpty()) m.put("alpn", alpn);
        return new ProxyNode(name, "hysteria2", server, port, toYamlItem(m));
    }

    /** Hysteria v1：hysteria://host:port?protocol=udp&auth=..&peer=..&upmbps=..&downmbps=..&obfs=xplus&obfsParam=..#name */
    private static ProxyNode parseHysteria(String uri) {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint()) return null;
        Map<String, String> q = parseQuery(u.rawQuery);
        String name = decodeFragment(u.rawFragment, "hysteria-" + u.host + ":" + u.port);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "hysteria");
        m.put("server", u.host);
        m.put("port", u.port);
        String ports = q.getOrDefault("mport", "");
        if (ports.isEmpty() && (u.portSpec.contains(",") || u.portSpec.contains("-"))) ports = u.portSpec;
        putIfNotEmpty(m, "ports", ports);
        putIfNotEmpty(m, "auth-str", firstNonEmpty(q.get("auth"), q.get("auth_str"),
                u.userInfo != null ? urlDecode(u.userInfo) : null));
        // v1 必须声明带宽（Brutal 拥塞控制）；链接里没写时给一个保守值
        m.put("up", mbps(firstNonEmpty(q.get("upmbps"), q.get("up")), "10"));
        m.put("down", mbps(firstNonEmpty(q.get("downmbps"), q.get("down")), "50"));
        putIfNotEmpty(m, "protocol", q.getOrDefault("protocol", ""));
        putIfNotEmpty(m, "sni", firstNonEmpty(q.get("peer"), q.get("sni")));
        if (allowInsecure(q)) m.put("skip-cert-verify", true);
        List<String> alpn = splitCsv(q.get("alpn"));
        if (!alpn.isEmpty()) m.put("alpn", alpn);
        // 链接里 obfs=xplus 是混淆类型，obfsParam 才是 mihomo 的 obfs（混淆密码）
        String obfsPassword = firstNonEmpty(q.get("obfsparam"), q.get("obfs-password"));
        String obfs = q.getOrDefault("obfs", "");
        if (!obfsPassword.isEmpty()) {
            m.put("obfs", obfsPassword);
        } else if (!obfs.isEmpty() && !"xplus".equalsIgnoreCase(obfs) && !"none".equalsIgnoreCase(obfs)) {
            m.put("obfs", obfs);
        }
        if (isTrue(q.get("fastopen"))) m.put("fast-open", true);
        return new ProxyNode(name, "hysteria", u.host, u.port, toYamlItem(m));
    }

    private static String mbps(String v, String fallback) {
        String s = v == null || v.trim().isEmpty() ? fallback : v.trim();
        return s.matches("\\d+(\\.\\d+)?") ? s + " Mbps" : s;
    }

    /** SSR：ssr://base64(server:port:protocol:method:obfs:base64(password)/?obfsparam=..&protoparam=..&remarks=..) */
    private static ProxyNode parseShadowsocksR(String uri) {
        String decoded = decodeBase64Text(uri.substring(uri.indexOf("://") + 3).trim(), 1);
        if (decoded == null) return null;
        String main = decoded;
        String query = "";
        int qi = decoded.indexOf("/?");
        if (qi < 0) qi = decoded.indexOf('?');
        if (qi >= 0) {
            main = decoded.substring(0, qi);
            query = decoded.substring(decoded.charAt(qi) == '/' ? qi + 2 : qi + 1);
        }
        // 服务器可能是 IPv6（含冒号），所以从右往左取后 5 段
        String[] tail = new String[5];
        String rest = main;
        for (int k = 4; k >= 0; k--) {
            int c = rest.lastIndexOf(':');
            if (c < 0) return null;
            tail[k] = rest.substring(c + 1);
            rest = rest.substring(0, c);
        }
        String server = rest.startsWith("[") && rest.endsWith("]") ? rest.substring(1, rest.length() - 1) : rest;
        int port = parseIntSafe(tail[0], 0);
        String password = decodeBase64Text(tail[4], 1);
        if (server.isEmpty() || port <= 0 || port > 65535 || password == null) return null;
        Map<String, String> q = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) q.put(pair.substring(0, eq).toLowerCase(Locale.ROOT), pair.substring(eq + 1));
        }
        String name = base64Param(q.get("remarks"));
        if (name.isEmpty()) name = "ssr-" + server + ":" + port;

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "ssr");
        m.put("server", server);
        m.put("port", port);
        m.put("cipher", tail[2]);
        m.put("password", password);
        m.put("obfs", tail[3]);
        m.put("protocol", tail[1]);
        putIfNotEmpty(m, "obfs-param", base64Param(q.get("obfsparam")));
        putIfNotEmpty(m, "protocol-param", base64Param(q.get("protoparam")));
        m.put("udp", true);
        return new ProxyNode(name, "ssr", server, port, toYamlItem(m));
    }

    private static String base64Param(String v) {
        if (v == null || v.isEmpty()) return "";
        String d = decodeBase64Text(v, 1);
        return d != null ? d.trim() : "";
    }

    /** WireGuard：wireguard://私钥@host:port?publickey=..&address=10.0.0.2/32,fd00::2/128&reserved=1,2,3&mtu=1420#name（wg:// 同） */
    private static ProxyNode parseWireGuard(String uri) {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint() || u.userInfo == null || u.userInfo.isEmpty()) return null;
        Map<String, String> q = parseQuery(u.rawQuery);
        String publicKey = firstNonEmpty(q.get("publickey"), q.get("public-key"), q.get("peer_public_key"), q.get("pbk"));
        if (publicKey.isEmpty()) return null;
        String name = decodeFragment(u.rawFragment, "wg-" + u.host + ":" + u.port);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "wireguard");
        m.put("server", u.host);
        m.put("port", u.port);
        String ip = "";
        String ipv6 = "";
        for (String addr : splitCsv(firstNonEmpty(q.get("address"), q.get("ip"), q.get("local_address")))) {
            int slash = addr.indexOf('/');
            String a = (slash >= 0 ? addr.substring(0, slash) : addr).replace("[", "").replace("]", "");
            if (a.contains(":")) {
                if (ipv6.isEmpty()) ipv6 = a;
            } else if (ip.isEmpty()) {
                ip = a;
            }
        }
        if (ip.isEmpty() && ipv6.isEmpty()) return null;
        putIfNotEmpty(m, "ip", ip);
        putIfNotEmpty(m, "ipv6", ipv6);
        m.put("private-key", urlDecode(u.userInfo));
        m.put("public-key", publicKey);
        putIfNotEmpty(m, "pre-shared-key", firstNonEmpty(q.get("presharedkey"), q.get("pre-shared-key"), q.get("psk")));
        List<String> reserved = splitCsv(q.get("reserved"));
        if (reserved.size() == 3 && reserved.stream().allMatch(r -> r.matches("\\d{1,3}"))) {
            List<Integer> bytes = new ArrayList<>();
            for (String r : reserved) bytes.add(Integer.parseInt(r));
            m.put("reserved", bytes);
        } else if (reserved.size() == 1) {
            m.put("reserved", reserved.get(0));
        }
        int mtu = parseIntSafe(q.getOrDefault("mtu", ""), 0);
        if (mtu > 0) m.put("mtu", mtu);
        m.put("udp", true);
        return new ProxyNode(name, "wireguard", u.host, u.port, toYamlItem(m));
    }

    private static ProxyNode parseTuic(String uri) {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint() || u.userInfo == null) return null;
        String user = u.userInfo.contains(":") ? u.userInfo : urlDecode(u.userInfo);
        int c = user.indexOf(':');
        if (c <= 0) return null;
        Map<String, String> q = parseQuery(u.rawQuery);
        String name = decodeFragment(u.rawFragment, "tuic-" + u.host + ":" + u.port);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "tuic");
        m.put("server", u.host);
        m.put("port", u.port);
        m.put("uuid", urlDecode(user.substring(0, c)));
        m.put("password", urlDecode(user.substring(c + 1)));
        putIfNotEmpty(m, "sni", q.getOrDefault("sni", ""));
        List<String> alpn = splitCsv(q.get("alpn"));
        m.put("alpn", alpn.isEmpty() ? Collections.singletonList("h3") : alpn);
        putIfNotEmpty(m, "congestion-controller",
                q.getOrDefault("congestion_control", q.getOrDefault("congestion-controller", "")));
        putIfNotEmpty(m, "udp-relay-mode", q.getOrDefault("udp_relay_mode", q.getOrDefault("udp-relay-mode", "")));
        if (allowInsecure(q)) m.put("skip-cert-verify", true);
        if (isTrue(q.get("disable_sni"))) m.put("disable-sni", true);
        return new ProxyNode(name, "tuic", u.host, u.port, toYamlItem(m));
    }

    private static ProxyNode parseAnyTls(String uri) {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint() || u.userInfo == null || u.userInfo.isEmpty()) return null;
        Map<String, String> q = parseQuery(u.rawQuery);
        String name = decodeFragment(u.rawFragment, "anytls-" + u.host + ":" + u.port);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "anytls");
        m.put("server", u.host);
        m.put("port", u.port);
        m.put("password", urlDecode(u.userInfo));
        m.put("udp", true);
        putIfNotEmpty(m, "sni", q.getOrDefault("sni", q.getOrDefault("peer", "")));
        applyTlsExtras(m, q, false);
        return new ProxyNode(name, "anytls", u.host, u.port, toYamlItem(m));
    }

    private static ProxyNode parseSocks5(String uri) throws Exception {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint()) return null;
        String name = decodeFragment(u.rawFragment, "socks5-" + u.host + ":" + u.port);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "socks5");
        m.put("server", u.host);
        m.put("port", u.port);
        m.put("udp", true);
        String userInfo = u.userInfo;
        if (userInfo != null && !userInfo.isEmpty() && !userInfo.contains(":")) {
            // v2rayN 风格：socks://base64(user:pass)@host:port
            String decoded = decodeBase64Text(urlDecode(userInfo), 1);
            if (decoded != null && decoded.contains(":")) userInfo = decoded;
        }
        addUserPass(m, userInfo);
        return new ProxyNode(name, "socks5", u.host, u.port, toYamlItem(m));
    }

    private static ProxyNode parseHttpProxy(String uri) throws Exception {
        NodeUri u = NodeUri.parse(uri);
        if (u == null || !u.hasEndpoint()) return null;
        String name = decodeFragment(u.rawFragment, "http-" + u.host + ":" + u.port);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", "http");
        m.put("server", u.host);
        m.put("port", u.port);
        if ("https".equals(u.scheme)) m.put("tls", true);
        addUserPass(m, u.userInfo);
        return new ProxyNode(name, "http", u.host, u.port, toYamlItem(m));
    }

    private static void addUserPass(Map<String, Object> m, String userInfo) {
        if (userInfo == null || userInfo.isEmpty()) return;
        int colon = userInfo.indexOf(':');
        if (colon >= 0) {
            m.put("username", urlDecode(userInfo.substring(0, colon)));
            m.put("password", urlDecode(userInfo.substring(colon + 1)));
        } else {
            m.put("username", urlDecode(userInfo));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 名称去重
    // ---------------------------------------------------------------------------------------------

    private static List<ProxyNode> deduplicateNames(List<ProxyNode> nodes) {
        Set<String> used = new HashSet<>(RESERVED_NAMES);
        for (ProxyNode n : nodes) {
            String base = n.name.trim();
            if (base.isEmpty()) base = n.type + "-" + n.server;
            String candidate = base;
            int suffix = 2;
            while (used.contains(candidate)) {
                candidate = base + " #" + suffix++;
            }
            if (!candidate.equals(n.name)) {
                n.yamlBlock = replaceNodeNameInYaml(n.yamlBlock, n.name, candidate);
                n.name = candidate;
            }
            used.add(candidate);
        }
        return nodes;
    }

    /** 只改写节点自身的一级 name 字段（不会误伤 servername / 嵌套 map 里的 name）。 */
    static String replaceNodeNameInYaml(String yamlBlock, String oldName, String newName) {
        if (yamlBlock == null) return "";
        String quotedNew = yamlQuote(newName);
        String[] lines = yamlBlock.split("\n", -1);
        String first = lines[0];
        int dashIndent = leadingSpaces(first);
        if (dashIndent >= first.length() || first.charAt(dashIndent) != '-') return yamlBlock;
        int brace = dashIndent + 1;
        while (brace < first.length() && first.charAt(brace) == ' ') brace++;
        if (brace < first.length() && first.charAt(brace) == '{') {
            String flow = yamlBlock.substring(brace);
            for (FlowEntry e : flowEntries(flow)) {
                if ("name".equalsIgnoreCase(e.key)) {
                    return yamlBlock.substring(0, brace) + flow.substring(0, e.valueStart)
                            + quotedNew + flow.substring(e.valueEnd);
                }
            }
            return yamlBlock;
        }
        List<String> blockLines = Arrays.asList(lines);
        int keyIndent = blockKeyIndent(blockLines, dashIndent);
        for (int idx = 0; idx < lines.length; idx++) {
            String raw = lines[idx];
            boolean firstLevel = idx == 0 ? keyIndent > dashIndent && keyIndent < raw.length()
                    : leadingSpaces(raw) == keyIndent;
            if (!firstLevel) continue;
            Object[] kv = splitBlockKeyValue(raw, keyIndent);
            if (kv == null || !"name".equalsIgnoreCase((String) kv[0])) continue;
            lines[idx] = raw.substring(0, (Integer) kv[2]) + " " + quotedNew;
            return String.join("\n", lines);
        }
        return yamlBlock;
    }

    // ---------------------------------------------------------------------------------------------
    // 输出 / 编解码
    // ---------------------------------------------------------------------------------------------

    private static String toYamlItem(Map<String, Object> map) {
        return "  - " + toYamlValue(map);
    }

    @SuppressWarnings("unchecked")
    private static String toYamlValue(Object v) {
        if (v instanceof Boolean || v instanceof Number) return String.valueOf(v);
        if (v instanceof Map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(e.getKey()).append(": ").append(toYamlValue(e.getValue()));
            }
            sb.append('}');
            return sb.toString();
        }
        if (v instanceof List) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object item : (List<Object>) v) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(toYamlValue(item));
            }
            sb.append(']');
            return sb.toString();
        }
        return yamlQuote(String.valueOf(v));
    }

    public static String yamlQuote(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", "")
                .replace("\t", " ") + "\"";
    }

    /**
     * 宽松 Base64 解码：兼容标准 / URL-safe 字母表、缺失或多余的 '=' padding、内部换行。
     * 解码结果不像文本时返回 null。
     */
    static String tryDecodeBase64(String input) {
        return decodeBase64Text(input, 8);
    }

    private static String decodeBase64Text(String input, int minLength) {
        if (input == null) return null;
        StringBuilder clean = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isWhitespace(c) || c == '\uFEFF' || c == '=') continue;
            if (c == '-') c = '+';
            else if (c == '_') c = '/';
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/';
            if (!ok) return null;
            clean.append(c);
        }
        if (clean.length() < minLength) return null;
        int mod = clean.length() % 4;
        if (mod == 1) return null;
        if (mod == 2) clean.append("==");
        else if (mod == 3) clean.append('=');
        try {
            byte[] bytes = Base64.getDecoder().decode(clean.toString());
            String s = new String(bytes, StandardCharsets.UTF_8);
            if (s.startsWith("\uFEFF")) s = s.substring(1);
            // 简单校验：解码结果中不应充满控制字符 / 非法 UTF-8
            int sample = Math.min(s.length(), 200);
            int printable = 0;
            for (int i = 0; i < sample; i++) {
                char c = s.charAt(i);
                if ((c >= 0x20 && c != '\uFFFD') || c == '\n' || c == '\r' || c == '\t') printable++;
            }
            if (s.isEmpty() || printable < sample * 0.85) return null;
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析 query；key 统一转小写（allowInsecure / serviceName / headerType 各家大小写不一）。 */
    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return map;
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = urlDecode(pair.substring(0, eq)).trim().toLowerCase(Locale.ROOT);
                if (!map.containsKey(key)) map.put(key, urlDecode(pair.substring(eq + 1)).trim());
            }
        }
        return map;
    }

    private static String decodeFragment(String rawFragment, String fallback) {
        if (rawFragment == null || rawFragment.trim().isEmpty()) return fallback;
        String d = urlDecode(rawFragment).trim();
        return d.isEmpty() ? fallback : d;
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static int leadingSpaces(String s) {
        int c = 0;
        while (c < s.length() && s.charAt(c) == ' ') c++;
        return c;
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
