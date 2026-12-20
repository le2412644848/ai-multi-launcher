package com.seekstars.muselauncher;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.util.Log;
import android.util.SparseArray;
import android.webkit.WebView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 端到端：真实 MainActivity 下，各账号在来回切换时保持各自出口。
 * 需要宿主机在 127.0.0.1:27990 跑一个上游代理（模拟器内通过 10.0.2.2 访问），
 * 跑完后在宿主机日志里核对：只有 A 的站点经过上游，B 直连，C（节点缺失）被拒绝。
 */
public class ProxyRoutingE2ETest {

    private static final String TAG = "ProxyE2E";
    private static final String UPSTREAM = "http://10.0.2.2:27990";

    @Test
    public void accountsKeepTheirOwnExitWhileSwitching() throws Exception {
        assumeTrue("host upstream proxy 10.0.2.2:27990 not running", upstreamReachable());
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    ctx.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
        }
        AccountsStore store = new AccountsStore(ctx);
        store.setWebRtcGuardEnabled(true);
        store.setKeepAliveEnabled(true);
        for (Account a : new ArrayList<>(store.all())) store.remove(a.id);
        Account viaUpstream = store.addCustom("https://www.baidu.com/", "viaUpstream", null);
        viaUpstream.proxy = UPSTREAM;
        Account direct = store.addCustom("https://cn.bing.com/", "direct", null);
        Account noNode = store.addCustom("https://www.so.com/", "noNode", null);
        noNode.nodeMode = Account.NODE_MODE_MANUAL;
        noNode.nodeName = "Ghost";
        store.setCurrent(viaUpstream.id);
        store.save();

        try (ActivityScenario<MainActivity> sc = ActivityScenario.launch(MainActivity.class)) {
            assertTrue("A loads through upstream", waitFor(sc, viaUpstream.id, false, 45_000));
            assertTrue("WebRTC blocked for proxied account", eval(sc, viaUpstream.id, RTC_PROBE).contains("blocked"));
            assertTrue("keep-alive service running", keepAliveRunning(ctx));
            switchTo(sc, direct.id);
            assertTrue("B loads directly", waitFor(sc, direct.id, false, 45_000));
            assertTrue("WebRTC allowed for direct account", eval(sc, direct.id, RTC_PROBE).contains("allowed"));
            // B 在前台时，后台的 A 继续发请求（换一个域名，便于在上游日志里辨认），仍应走 A 的出口
            sc.onActivity(act -> {
                WebView a = webView(act, viaUpstream.id);
                Log.i(TAG, "A alive in background: " + (a != null));
                if (a != null) a.loadUrl("https://image.baidu.com/");
            });
            Thread.sleep(8_000);
            switchTo(sc, noNode.id);
            assertTrue("C is blocked (no node, no direct fallback)", waitFor(sc, noNode.id, true, 30_000));
            Log.i(TAG, "core log:\n" + MihomoCoreManager.get().getLastCoreLog());
        }
    }

    private static final String RTC_PROBE =
            "(function(){try{new RTCPeerConnection();return 'allowed'}catch(e){return 'blocked:'+e.name}})()";

    private static String eval(ActivityScenario<MainActivity> sc, long id, String js) throws InterruptedException {
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        AtomicReference<String> out = new AtomicReference<>("");
        sc.onActivity(act -> webView(act, id).evaluateJavascript(js, v -> {
            out.set(v);
            latch.countDown();
        }));
        latch.await(10, java.util.concurrent.TimeUnit.SECONDS);
        Log.i(TAG, "eval account " + id + ": " + out.get());
        return out.get();
    }

    @SuppressWarnings("deprecation")
    private static boolean keepAliveRunning(Context ctx) {
        android.app.ActivityManager am = ctx.getSystemService(android.app.ActivityManager.class);
        for (android.app.ActivityManager.RunningServiceInfo si : am.getRunningServices(50)) {
            if (si.service.getClassName().equals(ProxyKeepAliveService.class.getName()) && si.foreground) return true;
        }
        return false;
    }

    private static boolean upstreamReachable() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("10.0.2.2", 27990), 1500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean waitFor(ActivityScenario<MainActivity> sc, long id, boolean expectError, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        AtomicReference<String> state = new AtomicReference<>("");
        while (System.currentTimeMillis() < deadline) {
            AtomicReference<Boolean> done = new AtomicReference<>(false);
            sc.onActivity(act -> {
                WebView wv = webView(act, id);
                Boolean errored = errored(act, id);
                state.set("progress=" + (wv != null ? wv.getProgress() : -1) + " errored=" + errored
                        + " title=" + (wv != null ? wv.getTitle() : null));
                if (wv == null) return;
                if (expectError) {
                    done.set(Boolean.TRUE.equals(errored));
                } else {
                    done.set(wv.getProgress() == 100 && !Boolean.TRUE.equals(errored)
                            && wv.getTitle() != null && !wv.getTitle().isEmpty());
                }
            });
            if (done.get()) {
                Log.i(TAG, "account " + id + " ok: " + state.get());
                return true;
            }
            Thread.sleep(500);
        }
        Log.i(TAG, "account " + id + " timeout: " + state.get());
        MihomoCoreManager core = MihomoCoreManager.get();
        ProxyRoutes.Route r = core.routeFor(id);
        Log.i(TAG, "diag: alive=" + core.isAlive() + " gatewayRequired=" + core.isGatewayRequired()
                + " gateway=" + core.gatewayProxyUrl() + " route=" + (r != null ? r.target + "/" + r.problem : null)
                + " lastError=" + core.getLastError() + "\ncore log:\n" + core.getLastCoreLog());
        return false;
    }

    private static void switchTo(ActivityScenario<MainActivity> sc, long id) {
        sc.onActivity(act -> {
            try {
                Method m = MainActivity.class.getDeclaredMethod("switchTo", long.class, boolean.class);
                m.setAccessible(true);
                m.invoke(act, id, false);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static WebView webView(MainActivity act, long id) {
        try {
            Field f = MainActivity.class.getDeclaredField("webViews");
            f.setAccessible(true);
            return ((LruAccountRegistry<WebView>) f.get(act)).get(id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Boolean errored(MainActivity act, long id) {
        try {
            Field f = MainActivity.class.getDeclaredField("webErrored");
            f.setAccessible(true);
            return ((SparseArray<Boolean>) f.get(act)).get((int) id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
