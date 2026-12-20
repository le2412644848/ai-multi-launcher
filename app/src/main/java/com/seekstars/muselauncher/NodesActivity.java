package com.seekstars.muselauncher;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 代理节点页（全屏）：核心状态、为账号选择出口、导入订阅/节点、搜索筛选与测速。
 * 路由变化后立即热重载核心，后台账号的出口也随之生效；主界面回到前台时会再同步一次。
 */
public class NodesActivity extends AppCompatActivity {

    static final String EXTRA_ACCOUNT_ID = "account_id";
    private static final String[] REGION_ORDER = {"HK", "TW", "JP", "SG", "US", "EU", "OTHER"};

    private final MihomoCoreManager core = MihomoCoreManager.get();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private AccountsStore store;
    private NodePoolStore pool;
    private long targetAccountId = -1;
    private String regionFilter = "ALL";
    private boolean hideInfoNodes = true;
    private boolean sortByLatency;
    private boolean busy;
    private boolean suppressModeEvents;

    private TextView coreStatusText;
    private ImageView coreStatusIcon;
    private MaterialAutoCompleteTextView accountPicker;
    private ChipGroup modeChips;
    private TextView accountRouteText;
    private TextInputEditText importInput;
    private MaterialButton btnImport;
    private MaterialButton btnRefresh;
    private LinearProgressIndicator progress;
    private TextView statusText;
    private TextInputEditText search;
    private ChipGroup filterChips;
    private TextView emptyText;
    private ExtendedFloatingActionButton fabTest;
    private MaterialToolbar toolbar;
    private final NodeAdapter adapter = new NodeAdapter();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_nodes);
        store = new AccountsStore(this);
        pool = NodePoolStore.get(this);
        targetAccountId = getIntent().getLongExtra(EXTRA_ACCOUNT_ID, store.getCurrentId());

        toolbar = findViewById(R.id.nodesToolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.inflateMenu(R.menu.menu_nodes);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.actionAutoAll) {
                autoAssignAll();
                return true;
            }
            if (item.getItemId() == R.id.actionClear) {
                confirmClear();
                return true;
            }
            return false;
        });

        coreStatusText = findViewById(R.id.coreStatusText);
        coreStatusIcon = findViewById(R.id.coreStatusIcon);
        findViewById(R.id.btnCoreLog).setOnClickListener(v -> showCoreLog());

        accountPicker = findViewById(R.id.accountPicker);
        modeChips = findViewById(R.id.modeChips);
        accountRouteText = findViewById(R.id.accountRouteText);
        modeChips.setOnCheckedStateChangeListener((group, ids) -> {
            if (suppressModeEvents || ids.isEmpty()) return;
            applyMode(modeForChip(ids.get(0)));
        });

        importInput = findViewById(R.id.importInput);
        TextInputLayout importLayout = findViewById(R.id.importLayout);
        importLayout.setEndIconOnClickListener(v -> pasteClipboard());
        String savedSub = pool.getSubscriptionUrl();
        if (!savedSub.isEmpty()) importInput.setText(savedSub);
        btnImport = findViewById(R.id.btnImport);
        btnRefresh = findViewById(R.id.btnRefresh);
        btnImport.setOnClickListener(v -> doImport(textOf(importInput)));
        btnRefresh.setOnClickListener(v -> {
            String sub = pool.getSubscriptionUrl();
            if (!sub.isEmpty()) importInput.setText(sub);
            doImport(textOf(importInput));
        });
        progress = findViewById(R.id.nodesProgress);
        statusText = findViewById(R.id.nodesStatus);

        search = findViewById(R.id.nodeSearch);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                renderList();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        filterChips = findViewById(R.id.filterChips);
        emptyText = findViewById(R.id.nodesEmpty);

        RecyclerView list = findViewById(R.id.nodeList);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        fabTest = findViewById(R.id.fabTest);
        fabTest.setOnClickListener(v -> testAll());
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy > 6) fabTest.shrink();
                else if (dy < -6) fabTest.extend();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        store.reload();
        if (store.findById(targetAccountId) == null) targetAccountId = store.getCurrentId();
        renderAll();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------------------------------------------------------------------------------------------
    // 渲染
    // ---------------------------------------------------------------------------------------------

    private void renderAll() {
        renderCoreStatus();
        renderAccountSection();
        renderList();
        if (!busy) renderSummary();
    }

    private void renderCoreStatus() {
        boolean alive = core.isAlive();
        String err = core.getLastError();
        int proxied = core.proxiedAccountCount();
        int blocked = core.blockedAccountCount();
        int tint;
        String text;
        if (!core.isGatewayRequired() && !alive) {
            text = getString(R.string.core_status_off);
            tint = MaterialColors.getColor(coreStatusIcon, com.google.android.material.R.attr.colorOnSurfaceVariant);
        } else if (!alive && !err.isEmpty()) {
            text = getString(R.string.core_status_error_fmt, err);
            tint = MaterialColors.getColor(coreStatusIcon, com.google.android.material.R.attr.colorError);
        } else if (!alive) {
            text = getString(R.string.core_status_starting);
            tint = MaterialColors.getColor(coreStatusIcon, com.google.android.material.R.attr.colorOnSurfaceVariant);
        } else {
            text = getString(R.string.core_status_running_fmt, proxied, pool.size());
            if (blocked > 0) text += getString(R.string.core_status_blocked_fmt, blocked);
            tint = MaterialColors.getColor(coreStatusIcon, com.google.android.material.R.attr.colorPrimary);
        }
        coreStatusText.setText(text);
        coreStatusIcon.setImageTintList(ColorStateList.valueOf(tint));
    }

    private void renderAccountSection() {
        List<Account> accounts = store.all();
        List<String> labels = new ArrayList<>();
        for (Account a : accounts) labels.add(a.name + " · " + a.siteLabel());
        accountPicker.setSimpleItems(labels.toArray(new String[0]));
        accountPicker.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos >= 0 && pos < accounts.size()) {
                targetAccountId = accounts.get(pos).id;
                renderAccountSection();
                renderList();
            }
        });
        Account a = store.findById(targetAccountId);
        boolean has = a != null;
        modeChips.setEnabled(has);
        for (int i = 0; i < modeChips.getChildCount(); i++) modeChips.getChildAt(i).setEnabled(has);
        if (!has) {
            accountPicker.setText("", false);
            accountRouteText.setText(R.string.nodes_no_account);
            return;
        }
        accountPicker.setText(a.name + " · " + a.siteLabel(), false);
        suppressModeEvents = true;
        modeChips.check(chipForMode(a.nodeMode));
        suppressModeEvents = false;
        accountRouteText.setText(describeRoute(a));
    }

    private String describeRoute(Account a) {
        String mode = a.nodeMode != null ? a.nodeMode : Account.NODE_MODE_PROXY;
        if (Account.NODE_MODE_PROXY.equals(mode)) {
            String p = a.proxy != null ? a.proxy.trim() : "";
            return p.isEmpty() ? getString(R.string.route_direct)
                    : getString(R.string.route_manual_proxy_fmt, maskProxy(p));
        }
        if (Account.NODE_MODE_MANUAL.equals(mode) && (a.nodeName == null || a.nodeName.isEmpty())) {
            return getString(R.string.route_pick_node);
        }
        ProxyNode n = pool.resolveNodeForAccount(a, store.all());
        if (n == null) return getString(R.string.route_no_node);
        return n.delayMs > 0 ? getString(R.string.route_node_latency_fmt, n.name, n.delayMs)
                : getString(R.string.route_node_fmt, n.name);
    }

    /** 手动代理地址里的账密不在界面上显示。 */
    static String maskProxy(String p) {
        int at = p.lastIndexOf('@');
        if (at < 0) return p;
        int scheme = p.indexOf("://");
        return (scheme >= 0 ? p.substring(0, scheme + 3) : "") + "***@" + p.substring(at + 1);
    }

    private void renderList() {
        List<ProxyNode> nodes = pool.list();
        renderFilters(nodes);
        Account a = store.findById(targetAccountId);
        ProxyNode bound = a != null && !Account.NODE_MODE_PROXY.equals(a.nodeMode)
                ? pool.resolveNodeForAccount(a, store.all()) : null;
        String q = search.getText() != null ? search.getText().toString().trim() : "";
        List<ProxyNode> filtered = NodePoolStore.filterAndSortNodes(nodes, q, regionFilter, hideInfoNodes, sortByLatency);
        adapter.submit(filtered, pool.getNodeUsageCounts(store.all()), bound != null ? bound.name : null);
        if (nodes.isEmpty()) {
            emptyText.setText(R.string.nodes_empty_hint);
            emptyText.setVisibility(View.VISIBLE);
        } else if (filtered.isEmpty()) {
            emptyText.setText(R.string.node_search_empty);
            emptyText.setVisibility(View.VISIBLE);
        } else {
            emptyText.setVisibility(View.GONE);
        }
        findViewById(R.id.nodesFilterBar).setVisibility(nodes.isEmpty() ? View.GONE : View.VISIBLE);
        fabTest.setVisibility(nodes.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void renderFilters(List<ProxyNode> nodes) {
        filterChips.removeAllViews();
        if (nodes.isEmpty()) return;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ProxyNode n : nodes) {
            if (hideInfoNodes && n.isInfoNode()) continue;
            String r = ProxyNode.inferRegion(n.name);
            Integer c = counts.get(r);
            counts.put(r, c == null ? 1 : c + 1);
        }
        if (!"ALL".equals(regionFilter) && !counts.containsKey(regionFilter)) regionFilter = "ALL";
        addFilterChip(getString(R.string.nodes_filter_all), "ALL".equals(regionFilter), v -> {
            regionFilter = "ALL";
            renderList();
        });
        for (String r : REGION_ORDER) {
            if (!counts.containsKey(r)) continue;
            addFilterChip(r + " " + counts.get(r), r.equals(regionFilter), v -> {
                regionFilter = r;
                renderList();
            });
        }
        addFilterChip(getString(R.string.nodes_filter_sort_latency), sortByLatency, v -> {
            sortByLatency = !sortByLatency;
            renderList();
        });
        addFilterChip(getString(R.string.nodes_filter_hide_info), hideInfoNodes, v -> {
            hideInfoNodes = !hideInfoNodes;
            renderList();
        });
    }

    private void addFilterChip(String label, boolean checked, View.OnClickListener onClick) {
        Chip chip = (Chip) LayoutInflater.from(this).inflate(R.layout.item_filter_chip, filterChips, false);
        chip.setText(label);
        chip.setCheckable(true);
        chip.setChecked(checked);
        chip.setCheckedIconVisible(true);
        chip.setOnClickListener(onClick);
        filterChips.addView(chip);
    }

    private void renderSummary() {
        List<ProxyNode> nodes = pool.list();
        if (nodes.isEmpty()) {
            statusText.setText(R.string.nodes_status_empty);
            return;
        }
        int tested = 0;
        int alive = 0;
        for (ProxyNode n : nodes) {
            if (n.delayMs >= 0) tested++;
            if (n.delayMs > 0) alive++;
        }
        String s = tested > 0 ? getString(R.string.nodes_summary_tested_fmt, nodes.size(), alive)
                : getString(R.string.nodes_entry_count_fmt, nodes.size());
        String info = formatSubscriptionInfo(MihomoCoreManager.getLastSubscriptionUserInfo());
        statusText.setText(info.isEmpty() ? s : s + " · " + info);
    }

    /** subscription-userinfo（upload=..; download=..; total=..; expire=..）→「已用 12.3 GB / 100 GB · 2027-01-01 到期」。 */
    String formatSubscriptionInfo(String header) {
        if (header == null || header.isEmpty()) return "";
        long up = 0, down = 0, total = 0, expire = 0;
        for (String part : header.split(";")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) continue;
            long v;
            try {
                v = (long) Double.parseDouble(kv[1].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            switch (kv[0].trim().toLowerCase(Locale.ROOT)) {
                case "upload": up = v; break;
                case "download": down = v; break;
                case "total": total = v; break;
                case "expire": expire = v; break;
                default: break;
            }
        }
        if (total <= 0 && expire <= 0) return "";
        StringBuilder sb = new StringBuilder();
        if (total > 0) {
            sb.append(getString(R.string.nodes_sub_used_fmt,
                    MediaDownloadHelper.formatBytes(up + down), MediaDownloadHelper.formatBytes(total)));
        }
        if (expire > 0) {
            if (sb.length() > 0) sb.append(" · ");
            String date = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date(expire * 1000L));
            sb.append(getString(R.string.nodes_sub_expire_fmt, date));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------------------------------
    // 账号出口
    // ---------------------------------------------------------------------------------------------

    private static String modeForChip(int id) {
        if (id == R.id.chipModeManual) return Account.NODE_MODE_MANUAL;
        if (id == R.id.chipModeAutoRr) return Account.NODE_MODE_AUTO_RR;
        if (id == R.id.chipModeAutoFast) return Account.NODE_MODE_AUTO_FAST;
        return Account.NODE_MODE_PROXY;
    }

    private static int chipForMode(String mode) {
        if (Account.NODE_MODE_MANUAL.equals(mode)) return R.id.chipModeManual;
        if (Account.NODE_MODE_AUTO_RR.equals(mode)) return R.id.chipModeAutoRr;
        if (Account.NODE_MODE_AUTO_FAST.equals(mode)) return R.id.chipModeAutoFast;
        return R.id.chipModeDirect;
    }

    private void applyMode(String mode) {
        Account a = store.findById(targetAccountId);
        if (a == null || mode.equals(a.nodeMode)) return;
        // 切到「指定节点」时沿用它当前实际在用的节点，避免切过去就断网
        ProxyNode previous = pool.resolveNodeForAccount(a, store.all());
        a.nodeMode = mode;
        if (Account.NODE_MODE_MANUAL.equals(mode) && (a.nodeName == null || a.nodeName.isEmpty())
                && previous != null) {
            a.nodeName = previous.name;
        }
        if (!store.save()) {
            Toast.makeText(this, R.string.toast_config_save_failed, Toast.LENGTH_SHORT).show();
            store.reload();
            renderAccountSection();
            return;
        }
        Chip chip = findViewById(chipForMode(mode));
        Toast.makeText(this, getString(R.string.toast_node_mode_fmt, a.name, chip.getText()), Toast.LENGTH_SHORT).show();
        afterRoutingChange();
    }

    private void bindNode(ProxyNode n) {
        Account a = store.findById(targetAccountId);
        if (a == null) {
            Toast.makeText(this, R.string.nodes_no_account, Toast.LENGTH_SHORT).show();
            return;
        }
        a.nodeMode = Account.NODE_MODE_MANUAL;
        a.nodeName = n.name;
        if (!store.save()) {
            Toast.makeText(this, R.string.toast_config_save_failed, Toast.LENGTH_SHORT).show();
            store.reload();
            return;
        }
        Toast.makeText(this, getString(R.string.toast_node_bound_fmt, a.name, n.name), Toast.LENGTH_SHORT).show();
        afterRoutingChange();
    }

    private void autoAssignAll() {
        List<Account> all = store.all();
        for (Account a : all) a.nodeMode = Account.NODE_MODE_AUTO_RR;
        store.save();
        Toast.makeText(this, getString(R.string.nodes_toast_auto_all_fmt, all.size()), Toast.LENGTH_SHORT).show();
        afterRoutingChange();
    }

    private void confirmClear() {
        if (pool.size() == 0) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.nodes_clear_confirm_title)
                .setMessage(R.string.nodes_clear_confirm_msg)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_delete, (d, w) -> {
                    pool.clear();
                    afterRoutingChange();
                })
                .show();
    }

    /** 账号路由或节点池变了：立即刷新界面，并在后台热重载核心、更新 WebView 全局代理。 */
    private void afterRoutingChange() {
        renderAll();
        final List<Account> all = new ArrayList<>(store.all());
        final List<ProxyNode> nodes = pool.list();
        final Context app = getApplicationContext();
        executor.execute(() -> {
            core.syncRouting(app, nodes, all, pool);
            main.post(this::onCoreSynced);
        });
    }

    private void onCoreSynced() {
        if (isFinishing() || isDestroyed()) return;
        if (core.isGatewayRequired()) ProxyHelper.applyGateway(core.gatewayProxyUrl(), null);
        else ProxyHelper.clear(null);
        renderCoreStatus();
        renderAccountSection();
    }

    // ---------------------------------------------------------------------------------------------
    // 导入 / 测速
    // ---------------------------------------------------------------------------------------------

    private void doImport(String raw) {
        if (busy) return;
        if (raw.isEmpty()) {
            statusText.setText(R.string.nodes_status_parse_empty);
            return;
        }
        setBusy(true, getString(R.string.nodes_status_importing));
        importInput.clearFocus();
        android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(importInput.getWindowToken(), 0);
        final List<Account> all = new ArrayList<>(store.all());
        final Context app = getApplicationContext();
        executor.execute(() -> {
            try {
                String content = raw;
                String subUrl = null;
                if (ProxyNodeParser.isSubscriptionUrl(raw)) {
                    subUrl = raw;
                    content = MihomoCoreManager.fetchSubscription(raw);
                }
                List<ProxyNode> parsed = ProxyNodeParser.parse(content);
                if (parsed.isEmpty()) {
                    main.post(() -> {
                        setBusy(false, getString(R.string.nodes_status_parse_empty));
                    });
                    return;
                }
                pool.replaceNodes(parsed, subUrl);
                boolean ok = core.syncAndEnsureRunning(app, pool.list(), all, pool);
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    search.setText("");
                    onCoreSynced();
                    renderList();
                    setBusy(false, getString(ok ? R.string.nodes_status_imported_fmt
                            : R.string.nodes_status_imported_no_core_fmt, parsed.size()));
                });
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                main.post(() -> setBusy(false, getString(R.string.nodes_status_import_fail, msg)));
            }
        });
    }

    private void testAll() {
        if (busy) return;
        List<ProxyNode> nodes = pool.list();
        if (nodes.isEmpty()) return;
        setBusy(true, getString(R.string.nodes_status_testing_fmt, nodes.size()));
        final List<Account> all = new ArrayList<>(store.all());
        final Context app = getApplicationContext();
        executor.execute(() -> {
            Map<String, Integer> delays = core.testAllDelays(app, nodes, all, pool);
            int ok = 0;
            for (Map.Entry<String, Integer> e : delays.entrySet()) {
                pool.updateDelay(e.getKey(), e.getValue());
                if (e.getValue() > 0) ok++;
            }
            pool.persist();
            // 「自动最快」的账号可能因此换节点
            core.syncRouting(app, pool.list(), all, pool);
            final int alive = ok;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                onCoreSynced();
                renderList();
                setBusy(false, getString(R.string.nodes_status_tested_fmt, alive, nodes.size()));
            });
        });
    }

    private void setBusy(boolean b, String status) {
        busy = b;
        progress.setVisibility(b ? View.VISIBLE : View.GONE);
        btnImport.setEnabled(!b);
        btnRefresh.setEnabled(!b);
        fabTest.setEnabled(!b);
        if (status != null) statusText.setText(status);
        if (!b) renderCoreStatus();
    }

    private void showCoreLog() {
        String log = core.getLastCoreLog();
        TextView tv = new TextView(this);
        tv.setText(log.isEmpty() ? getString(R.string.core_log_empty) : log);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11f);
        tv.setTextIsSelectable(true);
        int pad = Math.round(getResources().getDisplayMetrics().density * 20);
        tv.setPadding(pad, pad / 2, pad, 0);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.core_log_title)
                .setView(sv)
                .setNegativeButton(R.string.btn_close, null)
                .setPositiveButton(R.string.btn_copy, (d, w) -> {
                    ClipboardManager cm = getSystemService(ClipboardManager.class);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("mihomo", log));
                    Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void pasteClipboard() {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        CharSequence clip = null;
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        }
        if (clip == null || clip.toString().trim().isEmpty()) {
            Toast.makeText(this, R.string.toast_clipboard_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        importInput.setText(clip.toString().trim());
    }

    private static String textOf(TextInputEditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    /** 协议徽标用的短名。 */
    static String shortType(String type) {
        String t = type == null ? "" : type.toLowerCase(Locale.ROOT);
        switch (t) {
            case "shadowsocks":
            case "ss":
                return "SS";
            case "hysteria2":
                return "HY2";
            case "hysteria":
                return "HY";
            case "wireguard":
                return "WG";
            case "socks5":
                return "SOCKS";
            default:
                return t.isEmpty() ? "?" : t.toUpperCase(Locale.ROOT);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 列表
    // ---------------------------------------------------------------------------------------------

    private final class NodeAdapter extends RecyclerView.Adapter<NodeAdapter.VH> {
        private List<ProxyNode> items = new ArrayList<>();
        private Map<String, Integer> usage = new LinkedHashMap<>();
        private String boundName;

        @SuppressWarnings("NotifyDataSetChanged")
        void submit(List<ProxyNode> nodes, Map<String, Integer> usageCounts, String bound) {
            items = nodes;
            usage = usageCounts != null ? usageCounts : new LinkedHashMap<>();
            boundName = bound;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_node_m3, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            ProxyNode n = items.get(position);
            Context c = h.itemView.getContext();
            h.type.setText(shortType(n.type));
            h.name.setText(n.name);
            Integer used = usage.get(n.name);
            String sub = n.server + ":" + n.port;
            if (used != null && used > 0) sub += " · " + getString(R.string.nodes_badge_used_fmt, used);
            h.sub.setText(sub);
            if (n.isUntested()) {
                h.latency.setText("—");
                h.latency.setTextColor(MaterialColors.getColor(h.latency, com.google.android.material.R.attr.colorOnSurfaceVariant));
            } else {
                h.latency.setText(n.isAlive() ? n.delayMs + " ms" : getString(R.string.nodes_delay_timeout));
                h.latency.setTextColor(MainActivity.latencyColor(c, n.delayMs));
            }
            boolean bound = n.name.equals(boundName);
            h.card.setChecked(bound);
            h.card.setStrokeColor(MaterialColors.getColor(h.card, bound
                    ? com.google.android.material.R.attr.colorPrimary
                    : com.google.android.material.R.attr.colorOutlineVariant));
            h.card.setStrokeWidth(Math.round(c.getResources().getDisplayMetrics().density * (bound ? 2 : 1)));
            h.check.setVisibility(bound ? View.VISIBLE : View.GONE);
            h.card.setOnClickListener(v -> bindNode(n));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final TextView type;
            final TextView name;
            final TextView sub;
            final TextView latency;
            final ImageView check;

            VH(View v) {
                super(v);
                card = (MaterialCardView) v;
                type = v.findViewById(R.id.nodeType);
                name = v.findViewById(R.id.nodeName);
                sub = v.findViewById(R.id.nodeSub);
                latency = v.findViewById(R.id.nodeLatency);
                check = v.findViewById(R.id.nodeCheck);
            }
        }
    }
}
