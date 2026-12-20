package com.seekstars.muselauncher;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.util.concurrent.Executor;

/**
 * WebView 全局代理（ProxyController 是 App 级设置，对所有 WebView 生效）。
 * 需要代理时始终指向本地网关，且不追加直连兜底：网关不可用时页面直接打不开，
 * 而不是悄悄改走本机网络暴露真实 IP。各账号走哪个出口由网关按代理认证用户名分流。
 */
public class ProxyHelper {

    private static final Executor EXEC = Runnable::run;
    /** 最近一次已下发的值（"" = 已清除），避免重复设置导致 WebView 重置网络栈 */
    private static String lastApplied;

    private ProxyHelper() {
    }

    public static boolean supported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE);
    }

    /** 所有 WebView 走本地网关；onApplied 在设置生效后（或无需变更时立即）回调，可为 null。 */
    public static void applyGateway(String gatewayUrl, Runnable onApplied) {
        String target = gatewayUrl == null ? "" : gatewayUrl.trim();
        if (target.isEmpty() || !supported() || target.equals(lastApplied)) {
            run(onApplied);
            return;
        }
        try {
            ProxyConfig config = new ProxyConfig.Builder().addProxyRule(target).build();
            ProxyController.getInstance().setProxyOverride(config, EXEC, () -> run(onApplied));
            lastApplied = target;
        } catch (Exception e) {
            run(onApplied);
        }
    }

    /** 清除覆盖，走系统网络（仅在没有任何账号需要代理时使用）。 */
    public static void clear(Runnable onApplied) {
        if (!supported() || "".equals(lastApplied)) {
            run(onApplied);
            return;
        }
        try {
            ProxyController.getInstance().clearProxyOverride(EXEC, () -> run(onApplied));
            lastApplied = "";
        } catch (Exception e) {
            run(onApplied);
        }
    }

    private static void run(Runnable r) {
        if (r != null) r.run();
    }

    /** 统一代理地址格式：补全 scheme（默认 http） */
    public static String normalize(String p) {
        String lower = p.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("socks5://") || lower.startsWith("socks5h://")
                || lower.startsWith("socks4://") || lower.startsWith("socks://")) {
            return p;
        }
        return "http://" + p;
    }
}
