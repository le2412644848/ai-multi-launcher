package com.seekstars.muselauncher;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import javax.net.ssl.SSLException;

/**
 * 内置 mihomo 代理核心进程管理器：
 * - 从 nativeLibraryDir 启动 libmihomo.so（Android 10+ SELinux 允许 execve）
 * - 所有 WebView 共用一个需要认证的本地网关（mixed 入站），每个账号用自己的用户名接入，
 *   mihomo 按 IN-USER 规则送到各自的出站，多账号可同时走不同出口；找不到出站一律 REJECT
 * - 网关与控制端口每个进程随机挑选空闲端口，控制接口带随机 secret，本机其他 App 无法借用或篡改
 * - 通过 REST API 支持热重载与节点真实延迟测速
 * - 保留核心最近的输出（getLastCoreLog），核心意外退出时自动拉起
 */
public final class MihomoCoreManager {

    private static final String LOOPBACK = "127.0.0.1";
    /** 与 FlClash / Clash Meta 一致使用 HTTP 204，避免额外远端 TLS 握手拉高测速延迟 */
    static final String DELAY_TEST_URL = "http://www.gstatic.com/generate_204";

    private static final int LOG_CAPACITY = 30;
    private static final int LOG_LINE_MAX = 400;
    /** 一份订阅里最多自动剔除多少个 mihomo 不认识的节点 */
    private static final int MAX_DROPPED_NODES = 20;
    private static final long READY_TIMEOUT_MS = 5000L;
    /** 启动后轮询 controller 的间隔：前几次很短（冷启动通常几百毫秒内就绪），之后退避到 250ms */
    private static final long[] READY_BACKOFF_MS = {30L, 50L, 80L, 80L, 100L, 100L, 150L, 150L};
    private static final long READY_BACKOFF_MAX_MS = 250L;
    private static final String[] PROXY_ENV_VARS = {
            "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy"};
    private static final int HEALTH_TIMEOUT_MS = 2500;
    private static final int MAX_FAILOVER_ATTEMPTS = 4;
    /** 运行不足这么久就退出，视为启动失败而不是意外崩溃，不自动重启 */
    private static final long MIN_UPTIME_FOR_RESTART_MS = 3000L;
    private static final int MAX_RESTARTS_PER_WINDOW = 3;
    private static final long RESTART_WINDOW_MS = 60_000L;

    private static final int DELAY_POOL_SIZE = 8;
    private static final int DELAY_TIMEOUT_MS = 3000;
    private static final long DELAY_TOTAL_BUDGET_MS = 30_000L;

    private static final int MAX_REDIRECTS = 8;
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    private static final Pattern BAD_PROXY = Pattern.compile("proxy (\\d+):");

    private static MihomoCoreManager instance;

    private volatile Process process;
    private long processStartedAt;
    /** 上一次根据节点池拼出的配置（校验前），用于判断是否需要重新校验/重载 */
    private String lastConfigYaml = "";
    /** lastConfigYaml 校验后（剔除核心不认的节点/手动代理）实际生效的路由 */
    private Map<Long, ProxyRoutes.Route> lastValidatedRoutes = Collections.emptyMap();

    // 主线程会读取网关信息与凭证（WebView 代理认证回调），这些字段不走 this 锁，避免被耗时的同步过程卡住
    private final Object portLock = new Object();
    private volatile int gatewayPort;
    private volatile int controllerPort;
    private final String secret = randomToken();
    private final Map<Long, String> passwords = new ConcurrentHashMap<>();
    private volatile Map<Long, ProxyRoutes.Route> activeRoutes = Collections.emptyMap();
    private volatile boolean gatewayRequired;

    private File lastBin;
    private File lastWorkDir;
    private File lastConfigFile;
    private final ArrayDeque<Long> restartTimes = new ArrayDeque<>();

    private final ArrayDeque<String> coreLog = new ArrayDeque<>();
    private volatile String lastError = "";
    private static volatile String lastSubscriptionUserInfo = "";

    private MihomoCoreManager() {
    }

    public static synchronized MihomoCoreManager get() {
        if (instance == null) instance = new MihomoCoreManager();
        return instance;
    }

    public boolean isBinaryAvailable(Context ctx) {
        return getBinaryFile(ctx).exists();
    }

    private File getBinaryFile(Context ctx) {
        return new File(ctx.getApplicationInfo().nativeLibraryDir, "libmihomo.so");
    }

    public synchronized boolean isRunning() {
        return process != null && process.isAlive();
    }

    /** 核心进程存活且控制端口能正常应答。会发起一次本机 HTTP 请求，请勿在主线程调用。 */
    public boolean isHealthy() {
        return isRunning() && isControllerReady();
    }

    /**
     * 健康检查：核心意外退出（或控制端口失去响应）时用最后一份已校验的配置重新拉起。
     * 在后台线程调用；从未启动过或已被 stop() 时返回 false。
     */
    public synchronized boolean ensureHealthy() {
        if (isRunning() && isControllerReady()) return true;
        if (lastBin == null || lastConfigFile == null || !lastConfigFile.exists()) return false;
        appendLog("[launcher] core not healthy, restarting");
        stopAndWait();
        return startProcess(lastBin, lastWorkDir, lastConfigFile);
    }

    /** mihomo 最近约 30 行 stdout/stderr（含启动器自己记录的诊断行），用于在界面上展示失败原因。 */
    public String getLastCoreLog() {
        synchronized (coreLog) {
            StringBuilder sb = new StringBuilder();
            for (String line : coreLog) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            return sb.toString();
        }
    }

    /** 最近一次启动/校验/重载失败的一句话原因；成功后清空。 */
    public String getLastError() {
        return lastError;
    }

    private void appendLog(String line) {
        if (line == null) return;
        String t = line.trim();
        if (t.isEmpty()) return;
        if (t.length() > LOG_LINE_MAX) t = t.substring(0, LOG_LINE_MAX) + "…";
        synchronized (coreLog) {
            while (coreLog.size() >= LOG_CAPACITY) coreLog.pollFirst();
            coreLog.addLast(t);
        }
    }

    private void fail(String message) {
        lastError = message;
        appendLog("[launcher] " + message);
    }

    /**
     * 确保核心带着这些节点运行（导入订阅、测速、故障转移用）：即使没有账号走代理也会启动。
     * 在后台线程调用，返回核心是否就绪。
     */
    public synchronized boolean syncAndEnsureRunning(
            Context ctx, List<ProxyNode> allNodes, List<Account> accounts, NodePoolStore poolStore) {
        return sync(ctx, allNodes, accounts, poolStore, true, 0);
    }

    /**
     * 按账号路由同步：有账号需要网关才运行核心，否则停掉核心。在后台线程调用，返回核心是否就绪。
     * 之后由调用方按 {@link #isGatewayRequired()} 设置或清除 WebView 全局代理。
     */
    public synchronized boolean syncRouting(
            Context ctx, List<ProxyNode> allNodes, List<Account> accounts, NodePoolStore poolStore) {
        return sync(ctx, allNodes, accounts, poolStore, false, 0);
    }

    private boolean sync(Context ctx, List<ProxyNode> allNodes, List<Account> accounts, NodePoolStore poolStore,
                         boolean runForNodes, int attempt) {
        final List<Account> accs = accounts != null ? accounts : new ArrayList<>();
        List<ProxyNode> usable = allNodes != null ? new ArrayList<>(allNodes) : new ArrayList<>();
        Set<Long> rejectedManual = new HashSet<>();
        Map<Long, ProxyRoutes.Route> routes = planRoutes(accs, usable, poolStore, rejectedManual);
        boolean needGateway = ProxyRoutes.needsGateway(routes);
        gatewayRequired = needGateway;
        if (!needGateway && (!runForNodes || usable.isEmpty())) {
            stop();
            lastConfigYaml = "";
            activeRoutes = routes;
            lastError = "";
            return false;
        }
        File bin = getBinaryFile(ctx);
        if (!bin.exists()) {
            activeRoutes = routes;
            fail("未找到内置代理核心 libmihomo.so / bundled core binary missing");
            return false;
        }
        ensurePorts();
        final int gw = gatewayPort;
        final int ctl = controllerPort;
        String yaml = buildConfigYaml(usable, routes.values(), gw, ctl, secret, this::passwordFor);
        File workDir = new File(ctx.getFilesDir(), "mihomo");
        if (!workDir.exists()) workDir.mkdirs();
        File configFile = new File(workDir, "config.yaml");

        boolean configChanged = !yaml.equals(lastConfigYaml) || !configFile.exists();
        if (configChanged) {
            // 先写到临时文件并用 `mihomo -t` 校验；校验通过才替换正在使用的配置，
            // 这样一份坏订阅不会把还在正常工作的核心搞挂。
            File candidate = new File(workDir, "config.candidate.yaml");
            String candidateYaml = yaml;
            int dropped = 0;
            while (true) {
                if (!writeUtf8(candidate, candidateYaml)) {
                    activeRoutes = routes;
                    fail("写入配置失败 / cannot write config: " + candidate.getAbsolutePath());
                    return false;
                }
                String problem = testConfig(bin, workDir, candidate);
                if (problem == null) break;
                int badIndex = badProxyIndex(problem);
                List<ProxyNode> emitted = emittedNodes(usable);
                List<ProxyRoutes.Route> manuals = manualRoutes(routes.values());
                if (badIndex < 0 || badIndex >= emitted.size() + manuals.size() || dropped >= MAX_DROPPED_NODES) {
                    candidate.delete();
                    activeRoutes = routes;
                    fail("配置校验失败 / config rejected: " + problem);
                    return false;
                }
                if (badIndex < emitted.size()) {
                    // mihomo 不认识的节点（协议/参数不支持）只剔除它自己，其余节点照常可用
                    ProxyNode bad = emitted.get(badIndex);
                    appendLog("[launcher] skip node \"" + bad.name + "\": " + problem);
                    usable.remove(bad);
                } else {
                    ProxyRoutes.Route bad = manuals.get(badIndex - emitted.size());
                    appendLog("[launcher] manual proxy of account " + bad.accountId + " rejected: " + problem);
                    rejectedManual.add(bad.accountId);
                }
                dropped++;
                routes = planRoutes(accs, usable, poolStore, rejectedManual);
                candidateYaml = buildConfigYaml(usable, routes.values(), gw, ctl, secret, this::passwordFor);
            }
            if (!candidate.renameTo(configFile)) {
                if (!writeUtf8(configFile, candidateYaml)) {
                    activeRoutes = routes;
                    fail("写入配置失败 / cannot write config: " + configFile.getAbsolutePath());
                    return false;
                }
                candidate.delete();
            }
            lastConfigYaml = yaml;
            lastValidatedRoutes = routes;
        } else {
            routes = lastValidatedRoutes;
        }
        Map<Long, ProxyRoutes.Route> previous = activeRoutes;
        activeRoutes = routes;
        lastBin = bin;
        lastWorkDir = workDir;
        lastConfigFile = configFile;

        if (isRunning()) {
            if (!configChanged && isControllerReady()) return true;
            if (reloadViaApi(configFile.getAbsolutePath())) {
                lastError = "";
                closeConnectionsOfChangedRoutes(previous, routes);
                return true;
            }
            stopAndWait();
        }

        if (startProcess(bin, workDir, configFile)) return true;
        if (attempt == 0 && looksLikePortConflict()) {
            // 端口被别的程序占了：换一组端口重来（调用方会重新下发网关地址）
            appendLog("[launcher] port in use, picking new ports");
            synchronized (portLock) {
                gatewayPort = 0;
                controllerPort = 0;
            }
            lastConfigYaml = "";
            return sync(ctx, allNodes, accounts, poolStore, runForNodes, attempt + 1);
        }
        return false;
    }

    private static Map<Long, ProxyRoutes.Route> planRoutes(
            List<Account> accounts, List<ProxyNode> usable, NodePoolStore poolStore, Set<Long> rejectedManual) {
        Set<String> usableNames = new HashSet<>();
        for (ProxyNode n : emittedNodes(usable)) usableNames.add(n.name);
        Map<Long, ProxyRoutes.Route> routes = ProxyRoutes.plan(accounts, a -> {
            ProxyNode n = poolStore != null ? poolStore.resolveNodeForAccount(a, accounts) : null;
            return n != null && usableNames.contains(n.name) ? n : null;
        });
        for (Long id : rejectedManual) {
            ProxyRoutes.Route r = routes.get(id);
            if (r != null) routes.put(id, r.rejected(ProxyRoutes.Problem.MANUAL_INVALID));
        }
        return routes;
    }

    private static List<ProxyRoutes.Route> manualRoutes(Collection<ProxyRoutes.Route> routes) {
        List<ProxyRoutes.Route> out = new ArrayList<>();
        for (ProxyRoutes.Route r : routes) {
            if (r.manualYaml != null) out.add(r);
        }
        return out;
    }

    private boolean looksLikePortConflict() {
        String log = getLastCoreLog().toLowerCase(Locale.ROOT);
        return log.contains("address already in use") || log.contains("bind:");
    }

    // ---------------------------------------------------------------------------------------------
    // 网关信息（主线程可调用，不持有 this 锁）
    // ---------------------------------------------------------------------------------------------

    /** 最近一次同步后 WebView 是否应当走网关。核心没起来也要走：失败即打不开，不回落直连。 */
    public boolean isGatewayRequired() {
        return gatewayRequired;
    }

    /** WebView 全局代理地址（不含凭证）。 */
    public String gatewayProxyUrl() {
        ensurePorts();
        return "http://" + LOOPBACK + ":" + gatewayPort;
    }

    /** 账号应答网关代理认证用的 [用户名, 密码]；不需要网关或 host 不是本机时返回 null。 */
    public String[] gatewayCredentials(long accountId, String host) {
        if (!gatewayRequired || host == null) return null;
        if (!LOOPBACK.equals(host) && !"localhost".equalsIgnoreCase(host)) return null;
        return new String[]{ProxyRoutes.userFor(accountId), passwordFor(accountId)};
    }

    /** Java 侧请求（原生下载、更新检查）用的带凭证网关地址；不需要网关时返回 ""（直连）。 */
    public String proxyUrlForAccount(long accountId) {
        if (!gatewayRequired) return "";
        ensurePorts();
        return "http://" + ProxyRoutes.userFor(accountId) + ":" + passwordFor(accountId)
                + "@" + LOOPBACK + ":" + gatewayPort;
    }

    /** 该账号的流量是否经过代理（系统 DownloadManager 不走 App 代理，这类账号不能拿它兜底）。 */
    public boolean isProxiedAccount(long accountId) {
        if (!gatewayRequired) return false;
        ProxyRoutes.Route r = activeRoutes.get(accountId);
        return r == null || !r.isDirect();
    }

    /** 核心进程是否存活（不持锁，可在主线程调用）。 */
    public boolean isAlive() {
        Process p = process;
        return p != null && p.isAlive();
    }

    /** 最近一次路由里被拒绝（节点缺失 / 手动代理无效）的账号数。 */
    public int blockedAccountCount() {
        if (!gatewayRequired) return 0;
        int n = 0;
        for (ProxyRoutes.Route r : activeRoutes.values()) {
            if (ProxyRoutes.REJECT.equals(r.target)) n++;
        }
        return n;
    }

    /** 最近一次路由里不直连的账号数。 */
    public int proxiedAccountCount() {
        if (!gatewayRequired) return 0;
        int n = 0;
        for (ProxyRoutes.Route r : activeRoutes.values()) {
            if (!r.isDirect()) n++;
        }
        return n;
    }

    /** 最近一次生效的账号路由；账号还没进入路由表时返回 null。 */
    public ProxyRoutes.Route routeFor(long accountId) {
        return activeRoutes.get(accountId);
    }

    private void ensurePorts() {
        synchronized (portLock) {
            if (gatewayPort == 0) gatewayPort = freePort(0);
            if (controllerPort == 0 || controllerPort == gatewayPort) controllerPort = freePort(gatewayPort);
        }
    }

    private static int freePort(int avoid) {
        for (int i = 0; i < 5; i++) {
            try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName(LOOPBACK))) {
                int p = s.getLocalPort();
                if (p != avoid) return p;
            } catch (IOException ignored) {
            }
        }
        return avoid == 27890 ? 27891 : 27890;
    }

    private String passwordFor(long accountId) {
        return passwords.computeIfAbsent(accountId, k -> randomToken());
    }

    static String randomToken() {
        byte[] b = new byte[18];
        new SecureRandom().nextBytes(b);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** 会被写进配置的节点（有内容且名称不重复），顺序与 mihomo 报错里的 "proxy N" 下标一致。 */
    private static List<ProxyNode> emittedNodes(List<ProxyNode> allNodes) {
        List<ProxyNode> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (allNodes == null) return out;
        for (ProxyNode n : allNodes) {
            if (n == null || n.name == null || n.yamlBlock == null || n.yamlBlock.trim().isEmpty()) continue;
            if (seen.add(n.name)) out.add(n);
        }
        return out;
    }

    interface PasswordSource {
        String passwordFor(long accountId);
    }

    /**
     * 拼装 mihomo 配置：节点 + 手动代理出站、每账号一个 select 组、一个需要认证的网关入站、IN-USER 规则。
     * 重名节点只保留第一个（会让 mihomo 拒绝整份配置）；无需外部 GeoIP 数据库。
     */
    static String buildConfigYaml(List<ProxyNode> allNodes, Collection<ProxyRoutes.Route> routes,
                                  int gatewayPort, int controllerPort, String secret, PasswordSource passwords) {
        StringBuilder sb = new StringBuilder();
        sb.append("allow-lan: false\n");
        sb.append("mode: rule\n");
        sb.append("log-level: warning\n");
        sb.append("ipv6: false\n");
        sb.append("unified-delay: true\n");
        sb.append("tcp-concurrent: true\n");
        sb.append("find-process-mode: off\n");
        sb.append("external-controller: ").append(LOOPBACK).append(':').append(controllerPort).append('\n');
        sb.append("secret: ").append(ProxyNodeParser.yamlQuote(secret != null ? secret : "")).append('\n');
        sb.append("geodata-mode: false\n");
        sb.append("dns:\n");
        sb.append("  enable: true\n");
        sb.append("  ipv6: false\n");
        sb.append("  enhanced-mode: redir-host\n");
        sb.append("  default-nameserver:\n");
        sb.append("    - 223.5.5.5\n");
        sb.append("    - 119.29.29.29\n");
        sb.append("    - 8.8.8.8\n");
        sb.append("  proxy-server-nameserver:\n");
        sb.append("    - 223.5.5.5\n");
        sb.append("    - 119.29.29.29\n");
        sb.append("    - 8.8.8.8\n");
        sb.append("  nameserver:\n");
        sb.append("    - 223.5.5.5\n");
        sb.append("    - 119.29.29.29\n");
        sb.append("    - https://dns.alidns.com/dns-query\n");
        sb.append("    - https://doh.pub/dns-query\n");
        List<ProxyNode> nodes = emittedNodes(allNodes);
        List<ProxyRoutes.Route> manuals = routes != null ? manualRoutes(routes) : new ArrayList<>();
        if (!nodes.isEmpty() || !manuals.isEmpty()) {
            sb.append("proxies:\n");
            for (ProxyNode n : nodes) sb.append(n.yamlBlock).append('\n');
            for (ProxyRoutes.Route r : manuals) sb.append(r.manualYaml);
        }
        if (routes != null && !routes.isEmpty()) {
            sb.append(ProxyRoutes.proxyGroupsYaml(routes));
            sb.append("listeners:\n");
            sb.append("  - name: gateway\n");
            sb.append("    type: mixed\n");
            sb.append("    port: ").append(gatewayPort).append('\n');
            sb.append("    listen: ").append(LOOPBACK).append('\n');
            sb.append("    udp: false\n");
            sb.append("    users:\n");
            for (ProxyRoutes.Route r : routes) {
                sb.append("      - username: ").append(ProxyRoutes.userFor(r.accountId)).append('\n');
                sb.append("        password: ").append(ProxyNodeParser.yamlQuote(
                        passwords != null ? passwords.passwordFor(r.accountId) : "")).append('\n');
            }
        }
        sb.append(ProxyRoutes.rulesYaml(routes));
        return sb.toString();
    }

    static int badProxyIndex(String testOutput) {
        if (testOutput == null) return -1;
        Matcher m = BAD_PROXY.matcher(testOutput);
        if (!m.find()) return -1;
        try {
            return Integer.parseInt(m.group(1));
        } catch (Exception e) {
            return -1;
        }
    }

    /** 从 mihomo 的 logrus 行里取出 msg="..." 的内容，取不到返回原文。 */
    static String logMessage(String line) {
        if (line == null) return "";
        int i = line.indexOf("msg=\"");
        if (i < 0) return line.trim();
        int end = line.lastIndexOf('"');
        if (end <= i + 5) return line.trim();
        return line.substring(i + 5, end).replace("\\\"", "\"");
    }

    /**
     * 用 `mihomo -t` 校验配置。返回 null 表示通过（或无法执行校验，此时不阻塞启动），
     * 否则返回 mihomo 给出的错误原因。
     */
    private String testConfig(File bin, File workDir, File configFile) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    bin.getAbsolutePath(), "-t",
                    "-d", workDir.getAbsolutePath(),
                    "-f", configFile.getAbsolutePath());
            pb.directory(workDir);
            pb.redirectErrorStream(true);
            p = pb.start();
            final Process proc = p;
            final List<String> lines = new ArrayList<>();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        synchronized (lines) {
                            if (lines.size() < 200) lines.add(line);
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "mihomo-test");
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                appendLog("[launcher] config test timed out, skipping validation");
                return null;
            }
            reader.join(500L);
            if (p.exitValue() == 0) return null;
            String reason = "";
            synchronized (lines) {
                for (String line : lines) {
                    if (line.contains("level=error") || line.contains("level=fatal")) {
                        reason = logMessage(line);
                        break;
                    }
                }
                if (reason.isEmpty() && !lines.isEmpty()) reason = logMessage(lines.get(lines.size() - 1));
            }
            return reason.isEmpty() ? "exit " + p.exitValue() : reason;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            appendLog("[launcher] config test unavailable: " + e);
            return null;
        } finally {
            if (p != null && p.isAlive()) p.destroyForcibly();
        }
    }

    private boolean startProcess(File bin, File workDir, File configFile) {
        try {
            if (isPortOpen(controllerPort)) {
                appendLog("[launcher] port " + controllerPort + " is already in use before start");
            }
            ProcessBuilder pb = new ProcessBuilder(
                    bin.getAbsolutePath(),
                    "-d", workDir.getAbsolutePath(),
                    "-f", configFile.getAbsolutePath());
            pb.directory(workDir);
            pb.redirectErrorStream(true);
            clearProxyEnv(pb.environment());
            process = pb.start();
            processStartedAt = System.currentTimeMillis();
            // 异步读取 stdout/stderr：既避免缓冲区阻塞，也把最近的输出留给 getLastCoreLog()
            final Process p = process;
            Thread drainer = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        appendLog(line);
                    }
                } catch (Exception ignored) {
                }
                int code = -1;
                try {
                    code = p.waitFor();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                onProcessExit(p, code);
            }, "mihomo-log");
            drainer.setDaemon(true);
            drainer.start();

            // 等待 controller 真正能应答（而不只是端口被占用）
            long deadline = System.currentTimeMillis() + READY_TIMEOUT_MS;
            int attempt = 0;
            while (System.currentTimeMillis() < deadline) {
                if (!p.isAlive()) {
                    process = null;
                    fail("代理核心启动后立即退出 / core exited on start (exit " + exitCodeOf(p) + ")"
                            + lastCoreLineSuffix());
                    return false;
                }
                if (isControllerReady()) {
                    lastError = "";
                    return true;
                }
                Thread.sleep(readyPollDelayMs(attempt++));
            }
            if (p.isAlive()) {
                appendLog("[launcher] controller not ready after " + READY_TIMEOUT_MS + "ms, continuing");
                return true;
            }
            process = null;
            fail("代理核心启动失败 / core failed to start" + lastCoreLineSuffix());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop();
            return false;
        } catch (Exception e) {
            stop();
            fail("无法启动代理核心 / cannot launch core: " + e.getMessage());
            return false;
        }
    }

    /** 第 attempt 次（从 0 起）就绪检查失败后的等待时间。 */
    static long readyPollDelayMs(int attempt) {
        if (attempt < 0) attempt = 0;
        return attempt < READY_BACKOFF_MS.length ? READY_BACKOFF_MS[attempt] : READY_BACKOFF_MAX_MS;
    }

    /** 子进程不继承系统代理变量，避免核心自己的出站/本机控制请求被绕进代理。 */
    static void clearProxyEnv(Map<String, String> env) {
        if (env == null) return;
        for (String key : PROXY_ENV_VARS) env.remove(key);
    }

    private static int exitCodeOf(Process p) {
        try {
            return p.exitValue();
        } catch (Exception e) {
            return -1;
        }
    }

    private String lastCoreLineSuffix() {
        synchronized (coreLog) {
            java.util.Iterator<String> it = coreLog.descendingIterator();
            while (it.hasNext()) {
                String line = it.next();
                if (!line.startsWith("[launcher]")) return ": " + logMessage(line);
            }
        }
        return "";
    }

    /** 核心进程结束时由日志线程回调：不是我们主动 stop 的才算意外退出，并限频自动重启。 */
    private void onProcessExit(Process exited, int code) {
        synchronized (this) {
            if (process != exited) return;
            process = null;
            long uptime = System.currentTimeMillis() - processStartedAt;
            appendLog("[launcher] core exited unexpectedly (exit " + code + ", uptime " + uptime + "ms)");
            if (uptime < MIN_UPTIME_FOR_RESTART_MS || lastBin == null || lastConfigFile == null) {
                lastError = "代理核心已退出 / core exited (exit " + code + ")";
                return;
            }
            long now = System.currentTimeMillis();
            while (!restartTimes.isEmpty() && now - restartTimes.peekFirst() > RESTART_WINDOW_MS) {
                restartTimes.pollFirst();
            }
            if (restartTimes.size() >= MAX_RESTARTS_PER_WINDOW) {
                fail("代理核心反复崩溃，已停止自动重启 / core keeps crashing, auto-restart paused");
                return;
            }
            restartTimes.addLast(now);
            appendLog("[launcher] restarting core (" + restartTimes.size() + "/" + MAX_RESTARTS_PER_WINDOW + ")");
            startProcess(lastBin, lastWorkDir, lastConfigFile);
        }
    }

    private boolean reloadViaApi(String configPath) {
        try {
            JSONObject body = new JSONObject();
            body.put("path", configPath);
            controllerRequest("PUT", "/configs?force=true", body.toString(), 5000);
            return true;
        } catch (Exception e) {
            appendLog("[launcher] reload failed: " + e.getMessage());
            return false;
        }
    }

    /** 控制端口是否真的是 mihomo 在应答（GET /version 返回 200）。 */
    private boolean isControllerReady() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(controllerBase() + "/version")
                    .openConnection(java.net.Proxy.NO_PROXY);
            conn.setConnectTimeout(300);
            conn.setReadTimeout(1000);
            conn.setRequestProperty("Authorization", "Bearer " + secret);
            return conn.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 调用 mihomo REST API（始终直连本机、带 secret）；非 2xx 抛出带服务端说明的异常。 */
    private String controllerRequest(String method, String path, String jsonBody, int readTimeoutMs)
            throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(controllerBase() + path).openConnection(java.net.Proxy.NO_PROXY);
            conn.setRequestMethod(method);
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Authorization", "Bearer " + secret);
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                try (InputStream is = conn.getInputStream()) {
                    return is != null ? new String(readAllBytes(is), StandardCharsets.UTF_8) : "";
                }
            }
            String detail = "";
            try (InputStream es = conn.getErrorStream()) {
                if (es != null) detail = new String(readAllBytes(es), StandardCharsets.UTF_8).trim();
            } catch (Exception ignored) {
            }
            throw new IOException("HTTP " + code + " " + detail);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 热重载不会断开已建立的连接：路由变了的账号要主动关掉它在网关上的旧连接，
     * 否则页面复用的长连接还会继续走旧节点。
     */
    private void closeConnectionsOfChangedRoutes(
            Map<Long, ProxyRoutes.Route> before, Map<Long, ProxyRoutes.Route> after) {
        Set<String> users = new HashSet<>();
        for (Map.Entry<Long, ProxyRoutes.Route> e : after.entrySet()) {
            ProxyRoutes.Route old = before != null ? before.get(e.getKey()) : null;
            if (old != null && !old.target.equals(e.getValue().target)) {
                users.add(ProxyRoutes.userFor(e.getKey()));
            }
        }
        if (users.isEmpty()) return;
        try {
            JSONArray conns = new JSONObject(controllerRequest("GET", "/connections", null, 3000))
                    .optJSONArray("connections");
            int closed = 0;
            for (int i = 0; conns != null && i < conns.length(); i++) {
                JSONObject c = conns.optJSONObject(i);
                JSONObject meta = c != null ? c.optJSONObject("metadata") : null;
                if (meta == null || !users.contains(meta.optString("inboundUser"))) continue;
                controllerRequest("DELETE", "/connections/" + URLEncoder.encode(c.optString("id"), "UTF-8"),
                        null, 2000);
                closed++;
            }
            if (closed > 0) appendLog("[launcher] closed " + closed + " connection(s) after route change");
        } catch (Exception e) {
            appendLog("[launcher] close connections failed: " + e.getMessage());
        }
    }

    /**
     * 对节点池并发测速（通过 mihomo REST API），返回每个节点测得延迟（0 = 超时/失败，>0 = ms）。
     * 结果按传入节点顺序排列；有总时限，超出时限仍未返回的节点记为 0。
     */
    public Map<String, Integer> testAllDelays(
            Context ctx, List<ProxyNode> nodes, List<Account> accounts, NodePoolStore poolStore) {
        final Map<String, Integer> results = new LinkedHashMap<>();
        if (nodes == null || nodes.isEmpty()) return results;
        List<String> toTest = new ArrayList<>();
        for (ProxyNode n : nodes) {
            results.put(n.name, 0);
            if (!n.isInfoNode()) toTest.add(n.name);
        }
        if (toTest.isEmpty()) {
            toTest.addAll(results.keySet());
        }
        if (!syncAndEnsureRunning(ctx, nodes, accounts, poolStore)) return results;

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(DELAY_POOL_SIZE, toTest.size()));
        for (final String name : toTest) {
            pool.execute(() -> {
                int delay = queryNodeDelay(name);
                synchronized (results) {
                    results.put(name, delay);
                }
            });
        }
        pool.shutdown();
        try {
            if (!pool.awaitTermination(DELAY_TOTAL_BUDGET_MS, TimeUnit.MILLISECONDS)) pool.shutdownNow();
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
        synchronized (results) {
            return new LinkedHashMap<>(results);
        }
    }

    private int queryNodeDelay(String nodeName) {
        return queryNodeDelay(controllerBase(), secret, nodeName, DELAY_TIMEOUT_MS);
    }

    private String controllerBase() {
        return "http://" + LOOPBACK + ":" + controllerPort;
    }

    static int queryNodeDelay(String controllerBase, String nodeName, int timeoutMs) {
        return queryNodeDelay(controllerBase, null, nodeName, timeoutMs);
    }

    /** 通过 mihomo controller 测一个节点的真实延迟；0 = 超时/失败。始终直连本机，不走任何代理。 */
    static int queryNodeDelay(String controllerBase, String secret, String nodeName, int timeoutMs) {
        if (nodeName == null || nodeName.isEmpty()) return 0;
        HttpURLConnection conn = null;
        try {
            String encoded = URLEncoder.encode(nodeName, "UTF-8").replace("+", "%20");
            String urlStr = controllerBase + "/proxies/" + encoded
                    + "/delay?url=" + URLEncoder.encode(DELAY_TEST_URL, "UTF-8") + "&timeout=" + timeoutMs;
            conn = (HttpURLConnection) new URL(urlStr).openConnection(java.net.Proxy.NO_PROXY);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(timeoutMs + 1500);
            if (secret != null) conn.setRequestProperty("Authorization", "Bearer " + secret);
            int code = conn.getResponseCode();
            if (code != 200) return 0;
            String resp = new String(readAllBytes(conn.getInputStream()), StandardCharsets.UTF_8);
            JSONObject o = new JSONObject(resp);
            int delay = o.optInt("delay", 0);
            return delay > 0 ? delay : 0;
        } catch (Exception e) {
            return 0;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 节点健康检查与自动切换
    // ---------------------------------------------------------------------------------------------

    /** 节点探测器：返回延迟毫秒，0 表示不可用。 */
    interface NodeProber {
        int probe(String nodeName);
    }

    /**
     * 通过本机 mihomo controller 检查单个节点是否可用，返回延迟毫秒（0 = 不可用或核心未就绪）。
     * 要求核心已在运行且配置里有该节点；会发起网络请求，请勿在主线程调用。
     */
    public int checkNodeHealth(String nodeName) {
        return queryNodeDelay(controllerBase(), secret, nodeName, HEALTH_TIMEOUT_MS);
    }

    /**
     * 检查节点，失效时自动换到可用的替补：
     * 失效节点会在 pool 里标记为不可用并记为超时，再按 {@link NodePoolStore#pickFallbackNode} 依次探测替补，
     * 最多探测 MAX_FAILOVER_ATTEMPTS 个替补。返回可用节点（原节点仍可用时就是它本身）；都不可用返回 null。
     * 核心未就绪时不做判定，直接返回原节点，避免把所有节点误标为失效。
     * 返回替补后，调用方需重新 syncAndEnsureRunning 才能拿到替补的本地端口。请勿在主线程调用。
     */
    public ProxyNode probeAndSelectHealthyNode(String nodeName, NodePoolStore pool, Set<String> avoidNames) {
        if (pool == null) return null;
        if (!isHealthy()) return pool.findByName(nodeName);
        return probeAndSelectHealthyNode(this::checkNodeHealth, nodeName, pool, avoidNames, MAX_FAILOVER_ATTEMPTS);
    }

    static ProxyNode probeAndSelectHealthyNode(
            NodeProber prober, String nodeName, NodePoolStore pool, Set<String> avoidNames, int maxFallbacks) {
        if (prober == null || pool == null) return null;
        Set<String> avoid = new HashSet<>();
        if (avoidNames != null) avoid.addAll(avoidNames);
        ProxyNode current = pool.findByName(nodeName);
        String failedName = nodeName;
        boolean changed = false;
        ProxyNode result = null;
        for (int tried = 0; ; tried++) {
            if (current != null) {
                int delay = prober.probe(current.name);
                changed = true;
                if (delay > 0) {
                    pool.updateDelay(current.name, delay);
                    pool.clearNodeUnhealthy(current.name);
                    result = current;
                    break;
                }
                pool.updateDelay(current.name, ProxyNode.DELAY_TIMEOUT);
                pool.markNodeUnhealthy(current.name);
                avoid.add(current.name);
                failedName = current.name;
            }
            if (tried >= maxFallbacks) break;
            current = pool.pickFallbackNode(failedName, avoid);
            if (current == null) break;
        }
        if (changed) pool.persist();
        return result;
    }

    // ---------------------------------------------------------------------------------------------
    // 订阅拉取
    // ---------------------------------------------------------------------------------------------

    /**
     * 拉取远程订阅链接内容（使用 Clash Meta UA，兼容机场 Clash YAML 与 Base64 订阅）。
     * 手动跟随 301/302/303/307/308（含 HTTP↔HTTPS 跨协议跳转），处理 gzip/deflate 与 UTF-8 BOM；
     * 失败时抛出带中英文原因的 IOException。
     */
    public static String fetchSubscription(String subUrl) throws Exception {
        if (subUrl == null || subUrl.trim().isEmpty()) {
            throw new IOException("订阅链接为空 / Subscription URL is empty");
        }
        String current = subUrl.trim();
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            URL u;
            try {
                u = new URL(current);
            } catch (MalformedURLException e) {
                throw new IOException("订阅链接格式不正确 / Invalid subscription URL: " + current);
            }
            String scheme = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IOException("仅支持 http/https 订阅链接 / Only http(s) subscription URLs are supported");
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) u.openConnection();
                conn.setRequestMethod("GET");
                // HttpURLConnection 自带的跟随不会跨协议（http→https），这里统一自己处理
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("User-Agent", "clash.meta/1.19.35");
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                int code = conn.getResponseCode();
                if (isRedirect(code)) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("HTTP " + code + "：跳转缺少目标地址 / redirect without Location");
                    }
                    current = resolveRedirect(current, location);
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new IOException(describeHttpError(code));
                }
                String info = conn.getHeaderField("subscription-userinfo");
                lastSubscriptionUserInfo = info != null ? info.trim() : "";
                byte[] raw;
                try (InputStream is = conn.getInputStream()) {
                    raw = readAllBytes(is);
                }
                String body = decodeSubscriptionBody(raw, conn.getContentEncoding());
                if (body.trim().isEmpty()) {
                    throw new IOException("订阅内容为空，请确认链接是否有效 / Subscription returned an empty body");
                }
                if (looksLikeHtml(body)) {
                    throw new IOException("订阅返回的是网页而不是节点列表（链接失效或需要登录/验证）"
                            + " / Got an HTML page instead of a subscription");
                }
                return body;
            } catch (IOException e) {
                throw describeNetworkError(e, u.getHost());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new IOException("订阅链接跳转次数过多 / Too many redirects (>" + MAX_REDIRECTS + ")");
    }

    /** 最近一次成功拉取订阅时服务端返回的 subscription-userinfo（upload=..; download=..; total=..; expire=..），没有则为空串。 */
    public static String getLastSubscriptionUserInfo() {
        return lastSubscriptionUserInfo;
    }

    static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    /** 把 Location（绝对、协议相对 //host/x、站内相对 /x 或 x）解析成绝对地址。 */
    static String resolveRedirect(String base, String location) throws IOException {
        try {
            URL next = new URL(new URL(base), location.trim());
            String scheme = next.getProtocol().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IOException("订阅跳转到了不支持的地址 / Redirected to unsupported URL: " + location);
            }
            return next.toString();
        } catch (MalformedURLException e) {
            throw new IOException("订阅跳转地址无效 / Invalid redirect target: " + location);
        }
    }

    /** 按 Content-Encoding（或 gzip 魔数）解压，按 UTF-8 解码并去掉 BOM。 */
    static String decodeSubscriptionBody(byte[] raw, String contentEncoding) throws IOException {
        if (raw == null || raw.length == 0) return "";
        byte[] data = raw;
        String enc = contentEncoding == null ? "" : contentEncoding.toLowerCase(Locale.ROOT);
        boolean gzipMagic = raw.length >= 2 && (raw[0] & 0xFF) == 0x1F && (raw[1] & 0xFF) == 0x8B;
        // Android 的 HttpURLConnection 有时已经透明解压却仍保留响应头，所以以魔数为准
        if (gzipMagic) {
            try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                data = readAllBytes(in);
            }
        } else if (enc.contains("deflate")) {
            try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(raw))) {
                byte[] inflated = readAllBytes(in);
                if (inflated.length > 0) data = inflated;
            } catch (IOException ignored) {
                // 不是 zlib 流就按原文处理
            }
        }
        String text = new String(data, StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    static boolean looksLikeHtml(String body) {
        String head = body.length() > 256 ? body.substring(0, 256) : body;
        head = head.trim().toLowerCase(Locale.ROOT);
        return head.startsWith("<!doctype html") || head.startsWith("<html");
    }

    static String describeHttpError(int code) {
        String reason;
        switch (code) {
            case 400:
                reason = "请求无效，请检查订阅链接是否完整 / Bad request";
                break;
            case 401:
            case 403:
                reason = "订阅服务器拒绝访问，令牌可能已失效或被重置 / Access denied (token expired or reset?)";
                break;
            case 404:
            case 410:
                reason = "订阅不存在，请检查链接或重新复制 / Subscription not found";
                break;
            case 429:
                reason = "请求过于频繁，请稍后再试 / Too many requests, retry later";
                break;
            case 502:
            case 503:
            case 504:
            case 520:
            case 521:
            case 522:
            case 523:
            case 524:
                reason = "订阅服务器暂时不可用，请稍后再试 / Subscription server unavailable";
                break;
            default:
                reason = code >= 500 ? "订阅服务器内部错误 / Server error"
                        : "订阅服务器返回异常状态 / Unexpected response";
                break;
        }
        return "HTTP " + code + "：" + reason;
    }

    /** 把底层网络异常翻译成用户能看懂的原因；已经是我们自己抛出的带说明异常则原样返回。 */
    static IOException describeNetworkError(IOException e, String host) {
        String h = host == null ? "" : host;
        if (e instanceof UnknownHostException) {
            return new IOException("无法解析域名 " + h + "，请检查网络或链接 / DNS lookup failed", e);
        }
        if (e instanceof SocketTimeoutException) {
            return new IOException("连接 " + h + " 超时，请检查网络后重试 / Connection timed out", e);
        }
        if (e instanceof SSLException) {
            return new IOException("与 " + h + " 的 TLS 握手失败（证书无效或被拦截） / TLS handshake failed: "
                    + e.getMessage(), e);
        }
        if (e instanceof ConnectException) {
            return new IOException("无法连接 " + h + "（连接被拒绝或网络不可达） / Connection failed: "
                    + e.getMessage(), e);
        }
        if (e.getMessage() == null || e.getMessage().isEmpty()) {
            return new IOException("网络错误 / Network error: " + e.getClass().getSimpleName(), e);
        }
        return e;
    }

    // ---------------------------------------------------------------------------------------------

    public synchronized void stop() {
        Process p = process;
        process = null;
        lastBin = null;
        lastConfigFile = null;
        restartTimes.clear();
        if (p != null) {
            try {
                p.destroy();
            } catch (Exception ignored) {
            }
        }
    }

    /** 内部重启用：结束旧进程并等它真正退出，避免新进程起来时端口还被占着。 */
    private void stopAndWait() {
        Process p = process;
        process = null;
        if (p == null) return;
        try {
            p.destroy();
            if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                p.waitFor(1000, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        }
    }

    private static boolean isPortOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 150);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean writeUtf8(File file, String content) {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while (total < MAX_BODY_BYTES && (n = is.read(buf)) > 0) {
            baos.write(buf, 0, n);
            total += n;
        }
        return baos.toByteArray();
    }
}
