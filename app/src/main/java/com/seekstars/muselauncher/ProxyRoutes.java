package com.seekstars.muselauncher;

import java.net.URI;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 账号 → mihomo 出站的路由表。
 * 所有 WebView 共用一个本地网关（ProxyController 是 App 级全局设置），每个账号以自己的用户名
 * {@link #userFor(long)} 应答网关的代理认证，mihomo 再按 IN-USER 规则把它送到各自的出站，
 * 因此多个账号可以同时走不同出口。找不到出站时路由到 REJECT，绝不悄悄改走直连。
 */
final class ProxyRoutes {

    static final String DIRECT = "DIRECT";
    static final String REJECT = "REJECT";

    enum Problem {
        NONE,
        /** 节点模式下没有可用节点（节点池为空、指定的节点被删、或被核心判定无效） */
        NODE_MISSING,
        /** 手动代理地址无法解析或核心不支持 */
        MANUAL_INVALID
    }

    interface NodeResolver {
        ProxyNode resolve(Account account);
    }

    static final class Route {
        final long accountId;
        /** 出站名：节点名 / 手动代理出站名 / DIRECT / REJECT */
        final String target;
        /** 手动代理的 mihomo 出站定义；其余情况为 null */
        final String manualYaml;
        final Problem problem;

        Route(long accountId, String target, String manualYaml, Problem problem) {
            this.accountId = accountId;
            this.target = target;
            this.manualYaml = manualYaml;
            this.problem = problem;
        }

        boolean isDirect() {
            return DIRECT.equals(target);
        }

        Route rejected(Problem why) {
            return new Route(accountId, REJECT, null, why);
        }
    }

    private ProxyRoutes() {
    }

    static String userFor(long accountId) {
        return "a" + accountId;
    }

    static String manualOutboundName(long accountId) {
        return "__aml_manual_" + accountId;
    }

    static Map<Long, Route> plan(List<Account> accounts, NodeResolver resolver) {
        Map<Long, Route> out = new LinkedHashMap<>();
        if (accounts == null) return out;
        for (Account a : accounts) {
            if (a == null) continue;
            String mode = a.nodeMode != null ? a.nodeMode : Account.NODE_MODE_PROXY;
            if (Account.NODE_MODE_PROXY.equals(mode)) {
                String raw = a.proxy != null ? a.proxy.trim() : "";
                if (raw.isEmpty()) {
                    out.put(a.id, new Route(a.id, DIRECT, null, Problem.NONE));
                    continue;
                }
                String name = manualOutboundName(a.id);
                String yaml = manualProxyYaml(name, raw);
                out.put(a.id, yaml != null
                        ? new Route(a.id, name, yaml, Problem.NONE)
                        : new Route(a.id, REJECT, null, Problem.MANUAL_INVALID));
                continue;
            }
            ProxyNode node = resolver != null ? resolver.resolve(a) : null;
            out.put(a.id, node != null && node.name != null
                    ? new Route(a.id, node.name, null, Problem.NONE)
                    : new Route(a.id, REJECT, null, Problem.NODE_MISSING));
        }
        return out;
    }

    /** 只要有一个账号不是直连，就需要核心与网关（REJECT 也算：宁可打不开，也不能漏到直连）。 */
    static boolean needsGateway(Map<Long, Route> routes) {
        if (routes == null) return false;
        for (Route r : routes.values()) {
            if (!r.isDirect()) return true;
        }
        return false;
    }

    /**
     * 把手动代理地址（http / https / socks5 / socks5h，可带 user:pass@，无 scheme 时按 http）
     * 转成 mihomo 出站定义；无法解析时返回 null。
     */
    static String manualProxyYaml(String name, String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            URI uri = URI.create(ProxyHelper.normalize(raw.trim()));
            String scheme = uri.getScheme() == null ? "http" : uri.getScheme().toLowerCase(Locale.ROOT);
            String type;
            boolean tls = false;
            switch (scheme) {
                case "http":
                    type = "http";
                    break;
                case "https":
                    type = "http";
                    tls = true;
                    break;
                case "socks":
                case "socks5":
                case "socks5h":
                    type = "socks5";
                    break;
                default:
                    return null;
            }
            String host = uri.getHost();
            int port = uri.getPort();
            if (host == null || host.isEmpty() || port <= 0 || port > 65535) return null;
            if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
            StringBuilder sb = new StringBuilder();
            sb.append("  - name: ").append(ProxyNodeParser.yamlQuote(name)).append('\n');
            sb.append("    type: ").append(type).append('\n');
            sb.append("    server: ").append(ProxyNodeParser.yamlQuote(host)).append('\n');
            sb.append("    port: ").append(port).append('\n');
            String userInfo = uri.getRawUserInfo();
            if (userInfo != null && !userInfo.isEmpty()) {
                int colon = userInfo.indexOf(':');
                String user = decode(colon >= 0 ? userInfo.substring(0, colon) : userInfo);
                String pass = colon >= 0 ? decode(userInfo.substring(colon + 1)) : "";
                sb.append("    username: ").append(ProxyNodeParser.yamlQuote(user)).append('\n');
                sb.append("    password: ").append(ProxyNodeParser.yamlQuote(pass)).append('\n');
            }
            if (tls) sb.append("    tls: true\n");
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    static String groupName(long accountId) {
        return "__aml_route_" + accountId;
    }

    /** 每个账号一个只含其出站的 select 组：规则里只出现安全的组名（节点名可能含逗号），切换时也可单独改组。 */
    static String proxyGroupsYaml(Collection<Route> routes) {
        if (routes == null || routes.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("proxy-groups:\n");
        for (Route r : routes) {
            sb.append("  - name: ").append(groupName(r.accountId)).append('\n');
            sb.append("    type: select\n");
            sb.append("    proxies:\n");
            sb.append("      - ").append(ProxyNodeParser.yamlQuote(r.target)).append('\n');
        }
        return sb.toString();
    }

    /** IN-USER 规则：每个账号一条，其余一律拒绝。 */
    static String rulesYaml(Collection<Route> routes) {
        StringBuilder sb = new StringBuilder("rules:\n");
        if (routes != null) {
            for (Route r : routes) {
                sb.append("  - IN-USER,").append(userFor(r.accountId)).append(',')
                        .append(groupName(r.accountId)).append('\n');
            }
        }
        sb.append("  - MATCH,REJECT\n");
        return sb.toString();
    }

    private static String decode(String s) {
        try {
            return java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
