package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 新增分享链接：Hysteria v1 / SSR / WireGuard / VLESS xhttp。 */
public class ProtocolLinkTest {

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    static final String HYSTERIA = "hysteria://1.2.3.4:443?protocol=udp&auth=pw&peer=a.com&insecure=1"
            + "&upmbps=30&downmbps=100&alpn=h3&obfs=xplus&obfsParam=secret#HY1";
    static final String SSR = "ssr://" + b64("1.2.3.4:8388:auth_aes128_md5:aes-256-cfb:tls1.2_ticket_auth:"
            + b64("pass") + "/?obfsparam=" + b64("b.com") + "&protoparam=" + b64("1:x")
            + "&remarks=" + b64("SSR 香港") + "&group=" + b64("g"));
    static final String WIREGUARD = "wireguard://eCtXsJZ27%2B4PbhDkHnB923tkUn2Gj59wZw5wFA75MnU%3D@1.2.3.4:51820"
            + "?publickey=Cr8hWlKvtDt7nrvf%2Bf0brNQQzabAqrjfBvas9pmowjo%3D&address=10.0.0.2%2F32,fd00::2%2F128"
            + "&reserved=1,2,3&mtu=1420#WG";
    static final String XHTTP = "vless://0a8b5f1e-7c3d-4e2a-9b6f-1d2c3e4f5a6b@a.com:443?type=xhttp&security=tls"
            + "&sni=a.com&path=%2Fxh&host=a.com&mode=auto#XH";

    @Test
    public void parsesHysteriaV1() {
        ProxyNode n = ProxyNodeParser.parseSingleUri(HYSTERIA);
        assertNotNull(n);
        assertEquals("HY1", n.name);
        assertEquals("hysteria", n.type);
        String y = n.yamlBlock;
        assertTrue(y, y.contains("type: \"hysteria\""));
        assertTrue(y, y.contains("auth-str: \"pw\""));
        assertTrue(y, y.contains("up: \"30 Mbps\""));
        assertTrue(y, y.contains("down: \"100 Mbps\""));
        assertTrue(y, y.contains("sni: \"a.com\""));
        assertTrue(y, y.contains("skip-cert-verify: true"));
        // obfs=xplus 是类型，真正的混淆密码来自 obfsParam
        assertTrue(y, y.contains("obfs: \"secret\""));
    }

    @Test
    public void parsesShadowsocksR() {
        ProxyNode n = ProxyNodeParser.parseSingleUri(SSR);
        assertNotNull(n);
        assertEquals("SSR 香港", n.name);
        String y = n.yamlBlock;
        assertTrue(y, y.contains("type: \"ssr\""));
        assertTrue(y, y.contains("port: 8388"));
        assertTrue(y, y.contains("cipher: \"aes-256-cfb\""));
        assertTrue(y, y.contains("password: \"pass\""));
        assertTrue(y, y.contains("obfs: \"tls1.2_ticket_auth\""));
        assertTrue(y, y.contains("protocol: \"auth_aes128_md5\""));
        assertTrue(y, y.contains("obfs-param: \"b.com\""));
        assertTrue(y, y.contains("protocol-param: \"1:x\""));

        ProxyNode v6 = ProxyNodeParser.parseSingleUri("ssr://" + b64("2001:db8::1:443:origin:aes-128-ctr:plain:" + b64("p")));
        assertNotNull(v6);
        assertEquals("2001:db8::1", v6.server);
        assertNull(ProxyNodeParser.parseSingleUri("ssr://" + b64("garbage")));
    }

    @Test
    public void parsesWireGuard() {
        ProxyNode n = ProxyNodeParser.parseSingleUri(WIREGUARD);
        assertNotNull(n);
        String y = n.yamlBlock;
        assertTrue(y, y.contains("type: \"wireguard\""));
        assertTrue(y, y.contains("ip: \"10.0.0.2\""));
        assertTrue(y, y.contains("ipv6: \"fd00::2\""));
        // Base64 私钥里的 + 不能被当成空格
        assertTrue(y, y.contains("private-key: \"eCtXsJZ27+4PbhDkHnB923tkUn2Gj59wZw5wFA75MnU=\""));
        assertTrue(y, y.contains("public-key: \"Cr8hWlKvtDt7nrvf+f0brNQQzabAqrjfBvas9pmowjo=\""));
        assertTrue(y, y.contains("reserved: [1, 2, 3]"));
        assertTrue(y, y.contains("mtu: 1420"));
        assertNotNull(ProxyNodeParser.parseSingleUri(WIREGUARD.replace("wireguard://", "wg://")));
        assertNull(ProxyNodeParser.parseSingleUri("wireguard://k@1.2.3.4:51820?address=10.0.0.2"));
    }

    @Test
    public void parsesVlessXhttp() {
        ProxyNode n = ProxyNodeParser.parseSingleUri(XHTTP);
        assertNotNull(n);
        String y = n.yamlBlock;
        assertTrue(y, y.contains("network: \"xhttp\""));
        assertTrue(y, y.contains("xhttp-opts: {path: \"/xh\", host: \"a.com\", mode: \"auto\"}"));
        assertTrue(y, y.contains("servername: \"a.com\""));
    }

    /** 用真实 mihomo 校验生成的配置（设置 MIHOMO_TEST_BIN 指向本机 mihomo 可执行文件时运行）。 */
    @Test
    public void generatedConfigPassesRealMihomo() throws Exception {
        String bin = System.getenv("MIHOMO_TEST_BIN");
        assumeTrue("MIHOMO_TEST_BIN not set", bin != null && new File(bin).canExecute());
        List<ProxyNode> nodes = new ArrayList<>();
        for (String link : Arrays.asList(HYSTERIA, SSR, WIREGUARD, XHTTP)) nodes.add(ProxyNodeParser.parseSingleUri(link));
        List<ProxyRoutes.Route> routes = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            routes.add(new ProxyRoutes.Route(i + 1, nodes.get(i).name, null, ProxyRoutes.Problem.NONE));
        }
        String manual = ProxyRoutes.manualProxyYaml(ProxyRoutes.manualOutboundName(9), "socks5://u:p@10.0.0.9:1080");
        routes.add(new ProxyRoutes.Route(9, ProxyRoutes.manualOutboundName(9), manual, ProxyRoutes.Problem.NONE));
        routes.add(new ProxyRoutes.Route(10, ProxyRoutes.DIRECT, null, ProxyRoutes.Problem.NONE));
        routes.add(new ProxyRoutes.Route(11, ProxyRoutes.REJECT, null, ProxyRoutes.Problem.NODE_MISSING));
        String yaml = MihomoCoreManager.buildConfigYaml(nodes, routes, 27890, 27891, "s3cret", id -> "pw" + id);

        File dir = Files.createTempDirectory("mihomo-test").toFile();
        File cfg = new File(dir, "config.yaml");
        Files.write(cfg.toPath(), yaml.getBytes(StandardCharsets.UTF_8));
        Process p = new ProcessBuilder(bin, "-t", "-d", dir.getAbsolutePath(), "-f", cfg.getAbsolutePath())
                .redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(20, TimeUnit.SECONDS));
        assertEquals(out + "\n---\n" + yaml, 0, p.exitValue());
    }
}
