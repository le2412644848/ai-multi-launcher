package com.seekstars.muselauncher;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.HttpAuthHandler;
import android.webkit.WebResourceError;
import android.webkit.WebView;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.ScriptHandler;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 主界面与代理核心之间的胶水层：同步账号路由、设置 WebView 全局代理、首屏加载放行、
 * 代理认证应答、加载失败原因、WebRTC 防护与后台保活。
 */
final class ProxyRoutingController {

    interface Host {
        AccountsStore store();

        NodePoolStore pool();

        /** 当前存活的账号 WebView（id → WebView）。 */
        Map<Long, WebView> liveWebViews();
    }

    static final int REQ_NOTIFICATIONS = 10004;

    /**
     * 走代理账号的 WebRTC 防泄露：WebRTC 走 UDP 直连、不经过 HTTP 代理，
     * 网页可借 STUN 拿到真实出口 IP，因此在文档开始前禁用 RTCPeerConnection（语音通话等功能会不可用）。
     */
    static final String RTC_GUARD_JS = "(function(){if(window.__amlRtcGuard)return;window.__amlRtcGuard=true;"
            + "var blocked=function(){throw new DOMException('WebRTC is disabled for proxied accounts to protect the real IP','NotAllowedError');};"
            + "['RTCPeerConnection','webkitRTCPeerConnection','mozRTCPeerConnection'].forEach(function(k){"
            + "try{if(window[k])Object.defineProperty(window,k,{value:blocked,writable:false,configurable:false});}catch(e){}});})();";

    private final Activity activity;
    private final Host host;
    private final MihomoCoreManager core = MihomoCoreManager.get();
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 代理核心同步/测速/故障转移专用：不能排在大文件下载后面 */
    private final ExecutorService executor = new ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    /** 首次路由同步完成前，新建 WebView 的首个页面先不加载，避免冷启动时在代理生效前直连 */
    private boolean ready;
    private final List<Runnable> pendingLoads = new ArrayList<>();
    private int generation;
    private final Map<WebView, ScriptHandler> rtcGuards = new WeakHashMap<>();

    ProxyRoutingController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    ExecutorService executor() {
        return executor;
    }

    void shutdown() {
        executor.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }

    private boolean usable() {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    /**
     * 账号/节点配置变化后调用：后台同步核心配置，再在主线程更新 WebView 全局代理。
     * 需要代理时先立即指向网关（核心还没就绪时页面打不开，但不会漏到直连），就绪后放行待加载的页面。
     */
    void sync() {
        AccountsStore store = host.store();
        if (store == null) return;
        NodePoolStore pool = host.pool();
        final List<Account> all = new ArrayList<>(store.all());
        final List<ProxyNode> nodes = pool != null ? pool.list() : new ArrayList<>();
        final int gen = ++generation;
        boolean needGateway = ProxyRoutes.needsGateway(ProxyRoutes.plan(all,
                acc -> pool != null ? pool.resolveNodeForAccount(acc, all) : null));
        if (needGateway) ProxyHelper.applyGateway(core.gatewayProxyUrl(), null);
        executor.execute(() -> {
            core.syncRouting(activity.getApplicationContext(), nodes, all, pool);
            main.post(() -> {
                if (gen != generation || !usable()) return;
                Runnable done = () -> main.post(this::onReady);
                if (core.isGatewayRequired()) {
                    ProxyHelper.applyGateway(core.gatewayProxyUrl(), done);
                } else {
                    ProxyHelper.clear(done);
                }
            });
        });
    }

    private void onReady() {
        ready = true;
        // 先装好 WebRTC 防护，再放行首次加载
        refreshRtcGuards();
        updateKeepAlive();
        if (pendingLoads.isEmpty()) return;
        List<Runnable> run = new ArrayList<>(pendingLoads);
        pendingLoads.clear();
        for (Runnable r : run) r.run();
    }

    /** 页面首次加载等代理路由就绪（且该账号已进入网关路由表）后再发出。 */
    void loadWhenReady(long accountId, WebView wv, String url) {
        if (ready && (!core.isGatewayRequired() || core.routeFor(accountId) != null)) {
            wv.loadUrl(url);
            return;
        }
        pendingLoads.add(() -> {
            if (host.liveWebViews().containsValue(wv)) wv.loadUrl(url);
        });
        // 已就绪但这个账号还不在路由表里（新建账号）：补一次同步，完成后放行
        if (ready) sync();
    }

    /** 本地网关的代理认证：用该账号自己的凭证应答，网关据此把它送到对应出口。 */
    boolean answerAuth(long accountId, HttpAuthHandler handler, String authHost) {
        String[] cred = core.gatewayCredentials(accountId, authHost);
        if (cred == null) return false;
        handler.proceed(cred[0], cred[1]);
        return true;
    }

    /** 加载失败时优先说明代理侧原因（节点缺失 / 手动代理无效 / 核心异常）。 */
    String describeLoadError(long accountId, WebResourceError error) {
        String desc = error != null && error.getDescription() != null ? error.getDescription().toString() : null;
        if (!core.isGatewayRequired()) return desc;
        ProxyRoutes.Route r = core.routeFor(accountId);
        String why = null;
        if (r != null && r.problem == ProxyRoutes.Problem.NODE_MISSING) {
            why = activity.getString(R.string.error_proxy_node_missing);
        } else if (r != null && r.problem == ProxyRoutes.Problem.MANUAL_INVALID) {
            why = activity.getString(R.string.error_proxy_manual_invalid);
        } else if (!core.getLastError().isEmpty()) {
            why = activity.getString(R.string.error_proxy_core_fmt, core.getLastError());
        }
        if (why == null) return desc;
        return desc != null ? why + "\n" + desc : why;
    }

    void refreshRtcGuards() {
        for (Map.Entry<Long, WebView> e : host.liveWebViews().entrySet()) applyRtcGuard(e.getKey(), e.getValue());
    }

    /** 按设置与账号路由给 WebView 装上/摘掉 WebRTC 防护脚本（从下一次页面加载起生效）。 */
    void applyRtcGuard(long accountId, WebView wv) {
        AccountsStore store = host.store();
        if (wv == null || store == null || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            return;
        }
        boolean want = store.isWebRtcGuardEnabled() && core.isProxiedAccount(accountId);
        ScriptHandler h = rtcGuards.get(wv);
        try {
            if (want && h == null) {
                rtcGuards.put(wv, WebViewCompat.addDocumentStartJavaScript(wv, RTC_GUARD_JS, Collections.singleton("*")));
            } else if (!want && h != null) {
                h.remove();
                rtcGuards.remove(wv);
            }
        } catch (Exception e) {
            Log.w("MuseProxy", "WebRTC guard: " + e.getMessage());
        }
    }

    /** 有账号走代理且开启保活时运行前台服务，否则停止。 */
    void updateKeepAlive() {
        AccountsStore store = host.store();
        if (store == null) return;
        boolean wanted = store.isKeepAliveEnabled() && core.isGatewayRequired();
        if (wanted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !store.isNotificationPermissionAsked()
                && ContextCompat.checkSelfPermission(activity, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            store.setNotificationPermissionAsked();
            ActivityCompat.requestPermissions(activity,
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        }
        ProxyKeepAliveService.sync(activity, wanted, core.proxiedAccountCount());
    }
}
