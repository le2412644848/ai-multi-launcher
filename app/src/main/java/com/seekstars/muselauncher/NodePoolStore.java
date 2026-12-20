package com.seekstars.muselauncher;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 代理节点池持久化与账号自动/手动分配策略（支持 JVM 单元测试）。
 */
public final class NodePoolStore {

    private static final String PREF = "ai_launcher_nodes";
    private static final String KEY_SUB_URL = "subscription_url";
    private static final String KEY_NODES = "nodes_json";
    private static final String KEY_RR_ASSIGN = "rr_assignments_json";
    private static final String KEY_SUBSCRIPTIONS = "subscriptions_json";

    /** 一个订阅源。旧版的单一订阅链接对应列表里 url 相同的那一项。 */
    public static final class SubscriptionSource {
        public String id;
        public String name;
        public String url;
        public int nodeCount;
        public long lastUpdatedMs;

        public SubscriptionSource(String id, String name, String url) {
            this(id, name, url, 0, 0L);
        }

        public SubscriptionSource(String id, String name, String url, int nodeCount, long lastUpdatedMs) {
            this.id = id != null ? id.trim() : "";
            this.name = name != null ? name.trim() : "";
            this.url = url != null ? url.trim() : "";
            this.nodeCount = Math.max(0, nodeCount);
            this.lastUpdatedMs = Math.max(0L, lastUpdatedMs);
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("url", url);
                o.put("nodeCount", nodeCount);
                o.put("lastUpdatedMs", lastUpdatedMs);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static SubscriptionSource fromJson(JSONObject o) {
            if (o == null) return null;
            String id = o.optString("id", "").trim();
            String url = o.optString("url", "").trim();
            if (id.isEmpty() || url.isEmpty()) return null;
            return new SubscriptionSource(id, o.optString("name", ""), url,
                    o.optInt("nodeCount", 0), o.optLong("lastUpdatedMs", 0L));
        }

        SubscriptionSource copy() {
            return new SubscriptionSource(id, name, url, nodeCount, lastUpdatedMs);
        }
    }

    private final KeyValueStore kv;
    private String subscriptionUrl = "";
    private final List<ProxyNode> nodes = new ArrayList<>();
    private final List<SubscriptionSource> subscriptions = new ArrayList<>();
    /** 运行期判定为不可用的节点名（不持久化；测通或重新导入后清除） */
    private final Set<String> unhealthy = new HashSet<>();

    private static NodePoolStore shared;

    /** 进程内共享实例：主界面与节点页看到的是同一份节点池，不会互相覆盖。 */
    public static synchronized NodePoolStore get(Context ctx) {
        if (shared == null) shared = new NodePoolStore(ctx.getApplicationContext());
        return shared;
    }

    public NodePoolStore(Context ctx) {
        this(new SharedPreferencesStore(ctx, PREF));
    }

    NodePoolStore(KeyValueStore kv) {
        this.kv = kv;
        load();
    }

    private synchronized void load() {
        subscriptionUrl = kv.getString(KEY_SUB_URL, "");
        if (subscriptionUrl == null) subscriptionUrl = "";
        nodes.clear();
        subscriptions.clear();
        String rawSubs = kv.getString(KEY_SUBSCRIPTIONS, null);
        if (rawSubs != null && !rawSubs.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(rawSubs);
                for (int i = 0; i < arr.length(); i++) {
                    SubscriptionSource s = SubscriptionSource.fromJson(arr.optJSONObject(i));
                    if (s != null && indexOfSubscriptionId(s.id) < 0) subscriptions.add(s);
                }
            } catch (Exception ignored) {
                subscriptions.clear();
            }
        }
        String raw = kv.getString(KEY_NODES, null);
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    ProxyNode n = ProxyNode.fromJson(arr.optJSONObject(i));
                    if (n != null) nodes.add(n);
                }
            } catch (Exception ignored) {
            }
        }
        // 旧版只存了单一订阅链接：迁移成列表里的一项（只在内存里，下次保存时落盘）
        if (!subscriptionUrl.isEmpty() && indexOfSubscriptionUrl(subscriptionUrl) < 0) {
            subscriptions.add(0, new SubscriptionSource(
                    newSubscriptionId(), defaultSubscriptionName(subscriptionUrl), subscriptionUrl, nodes.size(), 0L));
        }
    }

    private synchronized void save() {
        JSONArray arr = new JSONArray();
        for (ProxyNode n : nodes) arr.put(n.toJson());
        JSONArray subs = new JSONArray();
        for (SubscriptionSource s : subscriptions) subs.put(s.toJson());
        kv.putString(KEY_SUB_URL, subscriptionUrl);
        kv.putString(KEY_NODES, arr.toString());
        kv.putString(KEY_SUBSCRIPTIONS, subs.toString());
    }

    public synchronized String getSubscriptionUrl() {
        return subscriptionUrl;
    }

    public synchronized void setSubscriptionUrl(String url) {
        this.subscriptionUrl = url != null ? url.trim() : "";
        ensureLegacySubscriptionListed();
        save();
    }

    // ------------------------------------------------------------------ 多订阅源

    private int indexOfSubscriptionId(String id) {
        if (id == null || id.isEmpty()) return -1;
        for (int i = 0; i < subscriptions.size(); i++) {
            if (id.equals(subscriptions.get(i).id)) return i;
        }
        return -1;
    }

    private int indexOfSubscriptionUrl(String url) {
        if (url == null || url.isEmpty()) return -1;
        for (int i = 0; i < subscriptions.size(); i++) {
            if (url.equals(subscriptions.get(i).url)) return i;
        }
        return -1;
    }

    private String newSubscriptionId() {
        long seed = System.currentTimeMillis();
        while (indexOfSubscriptionId("sub_" + Long.toString(seed, 36)) >= 0) seed++;
        return "sub_" + Long.toString(seed, 36);
    }

    private static String defaultSubscriptionName(String url) {
        try {
            String host = new java.net.URI(url).getHost();
            if (host != null && !host.isEmpty()) return host;
        } catch (Exception ignored) {
        }
        return "订阅";
    }

    /** 旧接口写入的订阅链接也要出现在订阅列表里。 */
    private void ensureLegacySubscriptionListed() {
        if (subscriptionUrl.isEmpty() || indexOfSubscriptionUrl(subscriptionUrl) >= 0) return;
        subscriptions.add(new SubscriptionSource(
                newSubscriptionId(), defaultSubscriptionName(subscriptionUrl), subscriptionUrl));
    }

    /** 所有订阅源（副本，修改后需调用 addOrUpdateSubscription 才会保存）。 */
    public synchronized List<SubscriptionSource> listSubscriptions() {
        List<SubscriptionSource> out = new ArrayList<>();
        for (SubscriptionSource s : subscriptions) out.add(s.copy());
        return out;
    }

    public synchronized SubscriptionSource findSubscription(String id) {
        int i = indexOfSubscriptionId(id != null ? id.trim() : "");
        return i >= 0 ? subscriptions.get(i).copy() : null;
    }

    /**
     * 新增或更新订阅源：先按 id 匹配，id 为空时按 url 匹配，都没有则新增并生成 id。
     * url 为空返回 null。返回保存后的副本。
     */
    public synchronized SubscriptionSource addOrUpdateSubscription(SubscriptionSource source) {
        if (source == null) return null;
        String url = source.url != null ? source.url.trim() : "";
        if (url.isEmpty()) return null;
        String id = source.id != null ? source.id.trim() : "";
        String name = source.name != null ? source.name.trim() : "";
        int idx = indexOfSubscriptionId(id);
        if (idx < 0 && id.isEmpty()) idx = indexOfSubscriptionUrl(url);
        SubscriptionSource stored;
        if (idx >= 0) {
            stored = subscriptions.get(idx);
            String oldName = stored.name;
            if (subscriptionUrl.equals(stored.url)) subscriptionUrl = url;
            stored.url = url;
            if (!name.isEmpty()) stored.name = name;
            stored.nodeCount = Math.max(0, source.nodeCount);
            stored.lastUpdatedMs = Math.max(0L, source.lastUpdatedMs);
            if (!oldName.equals(stored.name)) {
                for (ProxyNode n : nodes) {
                    if (oldName.equals(n.sourceName)) n.sourceName = stored.name;
                }
            }
        } else {
            stored = new SubscriptionSource(id.isEmpty() ? newSubscriptionId() : id,
                    name.isEmpty() ? defaultSubscriptionName(url) : name, url,
                    source.nodeCount, source.lastUpdatedMs);
            subscriptions.add(stored);
            if (subscriptionUrl.isEmpty()) subscriptionUrl = url;
        }
        save();
        return stored.copy();
    }

    public synchronized SubscriptionSource addOrUpdateSubscription(String name, String url) {
        return addOrUpdateSubscription(new SubscriptionSource("", name, url));
    }

    /** 删除订阅源但保留它的节点。 */
    public synchronized boolean removeSubscription(String id) {
        return removeSubscription(id, false);
    }

    /** 删除订阅源；removeNodes 为 true 时连同 sourceName 等于该订阅名的节点一起删除。 */
    public synchronized boolean removeSubscription(String id, boolean removeNodes) {
        int idx = indexOfSubscriptionId(id != null ? id.trim() : "");
        if (idx < 0) return false;
        SubscriptionSource removed = subscriptions.remove(idx);
        if (subscriptionUrl.equals(removed.url)) {
            subscriptionUrl = subscriptions.isEmpty() ? "" : subscriptions.get(0).url;
        }
        if (removeNodes && !removed.name.isEmpty()) {
            for (java.util.Iterator<ProxyNode> it = nodes.iterator(); it.hasNext(); ) {
                ProxyNode n = it.next();
                if (removed.name.equals(n.sourceName)) {
                    unhealthy.remove(n.name);
                    it.remove();
                }
            }
        }
        save();
        return true;
    }

    /**
     * 用某个订阅源刚拉到的节点替换它之前的节点（其它来源的节点不动），并更新该源的节点数与更新时间。
     * 与其它来源重名的节点以新的为准。订阅源不存在返回 false。
     */
    public synchronized boolean replaceNodesForSubscription(String id, List<ProxyNode> incoming) {
        int idx = indexOfSubscriptionId(id != null ? id.trim() : "");
        if (idx < 0) return false;
        SubscriptionSource src = subscriptions.get(idx);
        Map<String, ProxyNode> byName = new LinkedHashMap<>();
        for (ProxyNode existing : nodes) {
            if (!src.name.equals(existing.sourceName)) byName.put(existing.name, existing);
        }
        int count = 0;
        if (incoming != null) {
            Set<String> added = new HashSet<>();
            for (ProxyNode n : incoming) {
                if (n == null) continue;
                n.sourceName = src.name;
                byName.put(n.name, n);
                if (added.add(n.name)) count++;
            }
        }
        nodes.clear();
        nodes.addAll(byName.values());
        unhealthy.retainAll(byName.keySet());
        src.nodeCount = count;
        src.lastUpdatedMs = System.currentTimeMillis();
        save();
        return true;
    }

    public synchronized List<ProxyNode> list() {
        return Collections.unmodifiableList(new ArrayList<>(nodes));
    }

    public synchronized int size() {
        return nodes.size();
    }

    public synchronized void replaceNodes(List<ProxyNode> incoming, String subUrl) {
        nodes.clear();
        if (incoming != null) nodes.addAll(incoming);
        unhealthy.clear();
        if (subUrl != null) {
            this.subscriptionUrl = subUrl.trim();
            ensureLegacySubscriptionListed();
            int idx = indexOfSubscriptionUrl(subscriptionUrl);
            if (idx >= 0) {
                subscriptions.get(idx).nodeCount = nodes.size();
                subscriptions.get(idx).lastUpdatedMs = System.currentTimeMillis();
            }
        }
        save();
    }

    public synchronized void appendNodes(List<ProxyNode> incoming) {
        if (incoming == null || incoming.isEmpty()) return;
        Map<String, ProxyNode> byName = new LinkedHashMap<>();
        for (ProxyNode existing : nodes) byName.put(existing.name, existing);
        for (ProxyNode n : incoming) {
            byName.put(n.name, n);
            unhealthy.remove(n.name);
        }
        nodes.clear();
        nodes.addAll(byName.values());
        save();
    }

    public synchronized void clear() {
        nodes.clear();
        subscriptions.clear();
        unhealthy.clear();
        subscriptionUrl = "";
        save();
    }

    public synchronized ProxyNode findByName(String name) {
        if (name == null || name.isEmpty()) return null;
        for (ProxyNode n : nodes) {
            if (name.equals(n.name)) return n;
        }
        return null;
    }

    public synchronized void updateDelay(String nodeName, int delayMs) {
        for (ProxyNode n : nodes) {
            if (n.name.equals(nodeName)) {
                n.delayMs = delayMs;
                break;
            }
        }
        if (delayMs > 0) unhealthy.remove(nodeName);
    }

    // ------------------------------------------------------------------ 失效节点与自动切换

    /** 标记节点不可用：自动分配与 pickFallbackNode 会跳过它，直到 clearNodeUnhealthy 或测通。 */
    public synchronized void markNodeUnhealthy(String nodeName) {
        if (nodeName != null && !nodeName.isEmpty()) unhealthy.add(nodeName);
    }

    public synchronized void clearNodeUnhealthy(String nodeName) {
        if (nodeName != null) unhealthy.remove(nodeName);
    }

    public synchronized void clearAllUnhealthy() {
        unhealthy.clear();
    }

    public synchronized boolean isNodeUnhealthy(String nodeName) {
        return nodeName != null && unhealthy.contains(nodeName);
    }

    /**
     * 为失效节点挑一个替补：跳过失效节点本身、avoidNames、机场信息占位节点、已标记不可用和测过超时的节点；
     * 优先延迟最低的已测通节点，其次第一个未测节点；没有可用替补返回 null。
     */
    public synchronized ProxyNode pickFallbackNode(String failedNodeName, Set<String> avoidNames) {
        ProxyNode best = null;
        ProxyNode firstUntested = null;
        for (ProxyNode n : nodes) {
            if (n.name.equals(failedNodeName) || (avoidNames != null && avoidNames.contains(n.name))) continue;
            if (n.isInfoNode() || unhealthy.contains(n.name)) continue;
            if (n.isAlive()) {
                if (best == null || n.delayMs < best.delayMs) best = n;
            } else if (n.isUntested() && firstUntested == null) {
                firstUntested = n;
            }
        }
        return best != null ? best : firstUntested;
    }

    // ------------------------------------------------------------------ 筛选与排序

    /**
     * 节点列表筛选/排序（返回新列表，不改动入参）。
     * @param query        空格分隔的关键词，需全部命中（不分大小写，匹配名称/服务器/协议/来源订阅名）；空为不筛选
     * @param regionFilter ProxyNode.inferRegion 的地区代码；null、空串或 "ALL" 为不筛选
     * @param sortByLatency true 时按 已测通（延迟升序）> 未测 > 超时 排序，同级保持原顺序
     */
    public static List<ProxyNode> filterAndSortNodes(List<ProxyNode> nodes, String query, String regionFilter,
                                                     boolean hideInfoNodes, boolean sortByLatency) {
        List<ProxyNode> out = new ArrayList<>();
        if (nodes == null) return out;
        String[] terms = query == null || query.trim().isEmpty()
                ? new String[0] : query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        String region = regionFilter == null ? "" : regionFilter.trim();
        if ("ALL".equalsIgnoreCase(region)) region = "";
        for (ProxyNode n : nodes) {
            if (n == null) continue;
            if (hideInfoNodes && n.isInfoNode()) continue;
            if (!region.isEmpty() && !region.equalsIgnoreCase(ProxyNode.inferRegion(n.name))) continue;
            if (terms.length > 0) {
                String hay = (n.name + "\n" + n.server + "\n" + n.type + "\n"
                        + (n.sourceName != null ? n.sourceName : "")).toLowerCase(Locale.ROOT);
                boolean all = true;
                for (String t : terms) {
                    if (!hay.contains(t)) {
                        all = false;
                        break;
                    }
                }
                if (!all) continue;
            }
            out.add(n);
        }
        if (sortByLatency) {
            Collections.sort(out, (a, b) -> {
                int ra = latencyRank(a);
                int rb = latencyRank(b);
                if (ra != rb) return Integer.compare(ra, rb);
                return ra == 0 ? Integer.compare(a.delayMs, b.delayMs) : 0;
            });
        }
        return out;
    }

    private static int latencyRank(ProxyNode n) {
        return n.isAlive() ? 0 : (n.isUntested() ? 1 : 2);
    }

    public synchronized void persist() {
        save();
    }

    /**
     * 按账号的 nodeMode（manual / auto_rr / auto_fast）解析出实际应使用的节点。
     * 若 nodeMode 为 proxy 或节点池为空，返回 null。
     */
    public synchronized ProxyNode resolveNodeForAccount(Account account, List<Account> allAccounts) {
        if (account == null || nodes.isEmpty()) return null;
        String mode = account.nodeMode != null ? account.nodeMode : Account.NODE_MODE_PROXY;
        if (Account.NODE_MODE_MANUAL.equals(mode)) return findByName(account.nodeName);
        if (Account.NODE_MODE_AUTO_FAST.equals(mode)) return fastestNode();
        if (Account.NODE_MODE_AUTO_RR.equals(mode)) {
            return findByName(assignRoundRobin(account, allAccounts).get(account.id));
        }
        return null;
    }

    /**
     * 统计每个节点当前被多少个账号使用（按 resolveNodeForAccount 的结果）。
     * 返回的 Map 按节点池顺序包含所有节点，没人用的节点计数为 0。
     */
    public synchronized Map<String, Integer> getNodeUsageCounts(List<Account> accounts) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ProxyNode n : nodes) counts.put(n.name, 0);
        if (accounts == null || nodes.isEmpty()) return counts;
        Map<Long, String> rr = null;
        ProxyNode fastest = null;
        for (Account a : accounts) {
            if (a == null || a.nodeMode == null) continue;
            String name = null;
            if (Account.NODE_MODE_MANUAL.equals(a.nodeMode)) {
                name = a.nodeName;
            } else if (Account.NODE_MODE_AUTO_FAST.equals(a.nodeMode)) {
                if (fastest == null) fastest = fastestNode();
                name = fastest != null ? fastest.name : null;
            } else if (Account.NODE_MODE_AUTO_RR.equals(a.nodeMode)) {
                if (rr == null) rr = assignRoundRobin(a, accounts);
                name = rr.get(a.id);
            }
            Integer old = name != null ? counts.get(name) : null;
            if (old != null) counts.put(name, old + 1);
        }
        return counts;
    }

    /** 自动分配的候选：先过滤机场信息占位节点（全为信息节点时回退）；再按已测通 > 未测 > 全部。 */
    private List<ProxyNode> autoCandidates() {
        List<ProxyNode> usable = new ArrayList<>();
        for (ProxyNode n : nodes) {
            if (!n.isInfoNode()) usable.add(n);
        }
        List<ProxyNode> pool = usable.isEmpty() ? nodes : usable;
        if (!unhealthy.isEmpty()) {
            List<ProxyNode> healthy = new ArrayList<>();
            for (ProxyNode n : pool) {
                if (!unhealthy.contains(n.name)) healthy.add(n);
            }
            if (!healthy.isEmpty()) pool = healthy;
        }
        List<ProxyNode> alive = new ArrayList<>();
        List<ProxyNode> untested = new ArrayList<>();
        for (ProxyNode n : pool) {
            if (n.isAlive()) alive.add(n);
            else if (n.isUntested()) untested.add(n);
        }
        return !alive.isEmpty() ? alive : (!untested.isEmpty() ? untested : pool);
    }

    /** auto_fast：延迟最低的已测通节点 > 第一个未测节点 > 第一个超时节点。 */
    private ProxyNode fastestNode() {
        if (nodes.isEmpty()) return null;
        List<ProxyNode> candidates = autoCandidates();
        ProxyNode best = candidates.get(0);
        for (ProxyNode n : candidates) {
            if (n.isAlive() && (!best.isAlive() || n.delayMs < best.delayMs)) best = n;
        }
        return best;
    }

    /**
     * auto_rr 分配（账号 id -> 节点名）。
     * - 粘性：账号已有的分配只要节点仍可用且不超载就保持不变，所以增删别的账号不会让它换节点；
     * - 均衡：每个节点最多承载 ceil(账号数 / 候选节点数) 个 auto_rr 账号；
     * - 尽量独占：新账号按 id 顺序依次落到当前占用最少的节点（手动绑定的账号也算占用）。
     * 分配结果持久化，重启后与另一个 Activity 里的实例保持一致。
     */
    private Map<Long, String> assignRoundRobin(Account subject, List<Account> allAccounts) {
        // 以传入的 subject 为准（配置页预览时它可能尚未保存，或 nodeMode 与列表中的旧值不同）
        Map<Long, Account> byId = new TreeMap<>();
        if (allAccounts != null) {
            for (Account a : allAccounts) {
                if (a != null) byId.put(a.id, a);
            }
        }
        if (subject != null) byId.put(subject.id, subject);

        List<ProxyNode> candidates = autoCandidates();
        Map<String, Integer> load = new LinkedHashMap<>();
        for (ProxyNode n : candidates) load.put(n.name, 0);
        List<Long> rrIds = new ArrayList<>();
        for (Account a : byId.values()) {
            if (Account.NODE_MODE_AUTO_RR.equals(a.nodeMode)) {
                rrIds.add(a.id);
            } else if (Account.NODE_MODE_MANUAL.equals(a.nodeMode) && load.containsKey(a.nodeName)) {
                load.put(a.nodeName, load.get(a.nodeName) + 1);
            }
        }

        Map<Long, String> sticky = loadAssignments();
        Map<Long, String> result = new LinkedHashMap<>();
        if (rrIds.isEmpty() || candidates.isEmpty()) return result;
        int cap = (rrIds.size() + candidates.size() - 1) / candidates.size();
        Map<String, Integer> rrLoad = new HashMap<>();
        for (Long id : rrIds) {
            String prev = sticky.get(id);
            if (prev == null || !load.containsKey(prev)) continue;
            int used = rrLoad.containsKey(prev) ? rrLoad.get(prev) : 0;
            if (used >= cap) continue;
            rrLoad.put(prev, used + 1);
            load.put(prev, load.get(prev) + 1);
            result.put(id, prev);
        }
        for (Long id : rrIds) {
            if (result.containsKey(id)) continue;
            String pick = null;
            int pickLoad = Integer.MAX_VALUE;
            for (Map.Entry<String, Integer> e : load.entrySet()) {
                int used = rrLoad.containsKey(e.getKey()) ? rrLoad.get(e.getKey()) : 0;
                if (used < cap && e.getValue() < pickLoad) {
                    pick = e.getKey();
                    pickLoad = e.getValue();
                }
            }
            if (pick == null) pick = candidates.get(0).name;
            rrLoad.put(pick, (rrLoad.containsKey(pick) ? rrLoad.get(pick) : 0) + 1);
            load.put(pick, load.get(pick) + 1);
            result.put(id, pick);
        }

        // 只清理已删除账号的粘性记录；暂时切到别的模式的账号保留记录，切回 auto_rr 时优先回到原节点
        Map<Long, String> toSave = new LinkedHashMap<>();
        for (Map.Entry<Long, String> e : sticky.entrySet()) {
            if (allAccounts == null || byId.containsKey(e.getKey())) toSave.put(e.getKey(), e.getValue());
        }
        toSave.putAll(result);
        if (!toSave.equals(sticky)) saveAssignments(toSave);
        return result;
    }

    private Map<Long, String> loadAssignments() {
        Map<Long, String> out = new LinkedHashMap<>();
        String raw = kv.getString(KEY_RR_ASSIGN, null);
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONObject o = new JSONObject(raw);
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                String v = o.optString(k, "");
                if (!v.isEmpty()) out.put(Long.parseLong(k), v);
            }
        } catch (Exception ignored) {
            out.clear();
        }
        return out;
    }

    private void saveAssignments(Map<Long, String> assignments) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<Long, String> e : assignments.entrySet()) {
                o.put(String.valueOf(e.getKey()), e.getValue());
            }
        } catch (Exception ignored) {
        }
        kv.putString(KEY_RR_ASSIGN, o.toString());
    }
}
