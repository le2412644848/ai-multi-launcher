package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class ProxyRoutesTest {

    private static Account account(long id, String mode, String proxy, String nodeName) {
        Account a = new Account(id, "acc" + id);
        a.nodeMode = mode;
        a.proxy = proxy;
        a.nodeName = nodeName;
        return a;
    }

    private static ProxyNode node(String name) {
        return ProxyNodeParser.parseSingleUri("trojan://p@" + name.toLowerCase() + ".example.com:443#" + name);
    }

    @Test
    public void plansDirectManualNodeAndRejectRoutes() {
        List<Account> accounts = Arrays.asList(
                account(1, Account.NODE_MODE_PROXY, "", ""),
                account(2, Account.NODE_MODE_PROXY, "http://u:p@1.2.3.4:8080", ""),
                account(3, Account.NODE_MODE_MANUAL, "", "HK"),
                account(4, Account.NODE_MODE_MANUAL, "", "Gone"),
                account(5, Account.NODE_MODE_PROXY, "ftp://1.2.3.4:21", ""));
        ProxyNode hk = node("HK");
        Map<Long, ProxyRoutes.Route> routes = ProxyRoutes.plan(accounts,
                a -> "HK".equals(a.nodeName) ? hk : null);

        assertEquals(ProxyRoutes.DIRECT, routes.get(1L).target);
        assertEquals(ProxyRoutes.manualOutboundName(2), routes.get(2L).target);
        assertTrue(routes.get(2L).manualYaml.contains("server: \"1.2.3.4\""));
        assertEquals("HK", routes.get(3L).target);
        // 节点缺失 / 手动代理无效：一律拒绝，绝不回落直连
        assertEquals(ProxyRoutes.REJECT, routes.get(4L).target);
        assertEquals(ProxyRoutes.Problem.NODE_MISSING, routes.get(4L).problem);
        assertEquals(ProxyRoutes.REJECT, routes.get(5L).target);
        assertEquals(ProxyRoutes.Problem.MANUAL_INVALID, routes.get(5L).problem);
        assertTrue(ProxyRoutes.needsGateway(routes));
    }

    @Test
    public void gatewayOnlyNeededWhenSomeAccountIsNotDirect() {
        List<Account> direct = Arrays.asList(
                account(1, Account.NODE_MODE_PROXY, "", ""),
                account(2, null, "  ", ""));
        assertFalse(ProxyRoutes.needsGateway(ProxyRoutes.plan(direct, a -> null)));
        assertFalse(ProxyRoutes.needsGateway(ProxyRoutes.plan(Collections.emptyList(), a -> null)));
        // 节点模式但没有节点：也要走网关（被拒绝），不能因为没节点就放行直连
        List<Account> nodeless = Collections.singletonList(account(1, Account.NODE_MODE_AUTO_RR, "", ""));
        assertTrue(ProxyRoutes.needsGateway(ProxyRoutes.plan(nodeless, a -> null)));
    }

    @Test
    public void manualProxyYamlSupportsCommonSchemes() {
        String http = ProxyRoutes.manualProxyYaml("m", "127.0.0.1:7890");
        assertTrue(http.contains("type: http\n"));
        assertTrue(http.contains("port: 7890\n"));
        assertFalse(http.contains("username"));

        String https = ProxyRoutes.manualProxyYaml("m", "https://proxy.example.com:443");
        assertTrue(https.contains("type: http\n"));
        assertTrue(https.contains("tls: true\n"));

        String socks = ProxyRoutes.manualProxyYaml("m", "socks5h://user%40x:p%3Aw@[2001:db8::1]:1080");
        assertTrue(socks.contains("type: socks5\n"));
        assertTrue(socks.contains("server: \"2001:db8::1\"\n"));
        assertTrue(socks.contains("username: \"user@x\"\n"));
        assertTrue(socks.contains("password: \"p:w\"\n"));

        assertNull(ProxyRoutes.manualProxyYaml("m", "socks4://1.2.3.4:1080"));
        assertNull(ProxyRoutes.manualProxyYaml("m", "http://1.2.3.4"));
        assertNull(ProxyRoutes.manualProxyYaml("m", ""));
    }

    @Test
    public void rulesUseSafeGroupNamesEvenForNodesWithCommas() {
        List<ProxyRoutes.Route> routes = Collections.singletonList(
                new ProxyRoutes.Route(7, "香港, IEPL 01", null, ProxyRoutes.Problem.NONE));
        assertEquals("rules:\n  - IN-USER,a7,__aml_route_7\n  - MATCH,REJECT\n", ProxyRoutes.rulesYaml(routes));
        assertTrue(ProxyRoutes.proxyGroupsYaml(routes).contains("      - \"香港, IEPL 01\"\n"));
        assertEquals("", ProxyRoutes.proxyGroupsYaml(Collections.emptyList()));
    }
}
