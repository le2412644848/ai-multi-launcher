package com.seekstars.muselauncher;

import java.net.Authenticator;
import java.net.PasswordAuthentication;

/**
 * Java 侧（HttpURLConnection）代理认证。凭证按线程绑定：网关按用户名分流，
 * 若沿用全局 Authenticator.setDefault，不同账号并发下载时会互相串用凭证、走错出口。
 * HttpURLConnection 在调用线程上同步完成 407 应答，所以线程绑定是可靠的。
 */
final class ProxyAuthenticator extends Authenticator {

    private static final ProxyAuthenticator INSTANCE = new ProxyAuthenticator();
    private static final ThreadLocal<PasswordAuthentication> CURRENT = new ThreadLocal<>();
    private static boolean installed;

    private ProxyAuthenticator() {
    }

    /** 为当前线程设置代理凭证；user 为 null 时清除。调用方需在请求结束后 {@link #clear()}。 */
    static void set(String user, String pass) {
        install();
        if (user == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(new PasswordAuthentication(user, (pass != null ? pass : "").toCharArray()));
        }
    }

    static void clear() {
        CURRENT.remove();
    }

    private static synchronized void install() {
        if (installed) return;
        // 允许 HTTPS 隧道（CONNECT）使用 Basic 认证
        System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
        Authenticator.setDefault(INSTANCE);
        installed = true;
    }

    @Override
    protected PasswordAuthentication getPasswordAuthentication() {
        boolean socks = "SOCKS5".equalsIgnoreCase(getRequestingProtocol());
        return getRequestorType() == RequestorType.PROXY || socks ? CURRENT.get() : null;
    }
}
