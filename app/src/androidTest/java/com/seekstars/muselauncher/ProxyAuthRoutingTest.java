package com.seekstars.muselauncher;

import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.webkit.HttpAuthHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewCompat;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 验证按账号独立出口的前提：全局只有一个代理覆盖，不同 Profile 的 WebView
 * 各自用自己的凭证应答代理认证，mihomo 按 IN-USER 分流，且凭证不会在 Profile 之间共用。
 */
public class ProxyAuthRoutingTest {

    private static final String TEST_URL = "https://www.baidu.com/";

    @Test
    public void profilesAuthenticateIndependentlyAndRouteByUser() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        File dir = new File(ctx.getCacheDir(), "mihomo-auth-test");
        dir.mkdirs();
        File cfg = new File(dir, "config.yaml");
        String yaml = "allow-lan: false\nmode: rule\nlog-level: info\nipv6: false\nfind-process-mode: off\n"
                + "listeners:\n"
                + "  - name: gateway\n    type: mixed\n    port: " + port + "\n    listen: 127.0.0.1\n"
                + "    users:\n"
                + "      - username: a1\n        password: p1\n"
                + "      - username: a2\n        password: p2\n"
                + "rules:\n  - IN-USER,a1,DIRECT\n  - IN-USER,a2,REJECT\n  - MATCH,REJECT\n";
        try (FileOutputStream fos = new FileOutputStream(cfg)) {
            fos.write(yaml.getBytes(StandardCharsets.UTF_8));
        }
        File bin = new File(ctx.getApplicationInfo().nativeLibraryDir, "libmihomo.so");
        Process core = new ProcessBuilder(bin.getAbsolutePath(), "-d", dir.getAbsolutePath(), "-f", cfg.getAbsolutePath())
                .redirectErrorStream(true).start();
        List<String> log = new ArrayList<>();
        Thread drain = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(core.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    synchronized (log) {
                        log.add(line);
                    }
                }
            } catch (Exception ignored) {
            }
        });
        drain.setDaemon(true);
        drain.start();
        try {
            Thread.sleep(1500);
            CountDownLatch applied = new CountDownLatch(1);
            final int gw = port;
            inst.runOnMainSync(() -> ProxyController.getInstance().setProxyOverride(
                    new ProxyConfig.Builder().addProxyRule("http://127.0.0.1:" + gw).build(),
                    Runnable::run, applied::countDown));
            assertTrue(applied.await(10, TimeUnit.SECONDS));

            Probe a = new Probe("auth-test-a", "a1", "p1");
            Probe b = new Probe("auth-test-b", "a2", "p2");
            inst.runOnMainSync(() -> {
                a.create(ctx);
                b.create(ctx);
                a.view.loadUrl(TEST_URL);
                b.view.loadUrl(TEST_URL);
            });
            assertTrue("A finished", a.done.await(40, TimeUnit.SECONDS));
            assertTrue("B finished", b.done.await(40, TimeUnit.SECONDS));

            // 第二轮：凭证已缓存，A 仍走 DIRECT，B 仍被拒绝（没有借用 A 的凭证）
            Probe a2 = new Probe("auth-test-a", "a1", "p1");
            Probe b2 = new Probe("auth-test-b", "a2", "p2");
            inst.runOnMainSync(() -> {
                a2.create(ctx);
                b2.create(ctx);
                a2.view.loadUrl(TEST_URL + "?r=2");
                b2.view.loadUrl(TEST_URL + "?r=2");
            });
            assertTrue(a2.done.await(40, TimeUnit.SECONDS));
            assertTrue(b2.done.await(40, TimeUnit.SECONDS));

            String joined;
            synchronized (log) {
                joined = String.join("\n", log);
            }
            android.util.Log.i("ProxyAuthTest", "A ok=" + a.ok.get() + " auth=" + a.authCalls.get()
                    + " | B ok=" + b.ok.get() + " auth=" + b.authCalls.get()
                    + " | A2 ok=" + a2.ok.get() + " auth=" + a2.authCalls.get()
                    + " | B2 ok=" + b2.ok.get() + " auth=" + b2.authCalls.get());
            android.util.Log.i("ProxyAuthTest", "core log:\n" + joined);

            assertTrue("A should load via DIRECT", a.ok.get());
            assertTrue("B should be rejected", !b.ok.get());
            assertTrue("A answered proxy auth", a.authCalls.get() > 0);
            assertTrue("B answered proxy auth", b.authCalls.get() > 0);
            assertTrue("A2 should load", a2.ok.get());
            assertTrue("B2 must not reuse A's credentials", !b2.ok.get());
            assertTrue("core saw user a1", joined.contains("InUser(a1)"));
            assertTrue("core saw user a2", joined.contains("InUser(a2)") || joined.contains("InUser/a2"));
            inst.runOnMainSync(() -> {
                a.view.destroy();
                b.view.destroy();
                a2.view.destroy();
                b2.view.destroy();
            });
        } finally {
            core.destroy();
            CountDownLatch cleared = new CountDownLatch(1);
            inst.runOnMainSync(() -> ProxyController.getInstance().clearProxyOverride(Runnable::run, cleared::countDown));
            cleared.await(5, TimeUnit.SECONDS);
        }
    }

    private static final class Probe {
        final String profile;
        final String user;
        final String pass;
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicBoolean ok = new AtomicBoolean(false);
        final AtomicInteger authCalls = new AtomicInteger();
        WebView view;

        Probe(String profile, String user, String pass) {
            this.profile = profile;
            this.user = user;
            this.pass = pass;
        }

        void create(Context ctx) {
            view = new WebView(ctx);
            WebViewCompat.setProfile(view, profile);
            view.setWebViewClient(new WebViewClient() {
                @Override
                public void onReceivedHttpAuthRequest(WebView v, HttpAuthHandler handler, String host, String realm) {
                    authCalls.incrementAndGet();
                    android.util.Log.i("ProxyAuthTest", profile + " auth host=" + host + " realm=" + realm);
                    handler.proceed(user, pass);
                }

                @Override
                public void onPageFinished(WebView v, String url) {
                    if (done.getCount() > 0) {
                        ok.compareAndSet(false, !errored);
                        done.countDown();
                    }
                }

                boolean errored;

                @Override
                public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                    if (req.isForMainFrame()) {
                        errored = true;
                        android.util.Log.i("ProxyAuthTest", profile + " error " + err.getErrorCode() + " " + err.getDescription());
                    }
                }
            });
        }
    }
}
