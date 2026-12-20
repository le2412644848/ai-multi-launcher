package com.seekstars.muselauncher;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 账号配置页：头像（文字/图片） / 名称 / 代理 / 标签，代理测活，桌面快捷方式 */
public class AccountConfigActivity extends AppCompatActivity {

    private static final String TEST_URL = "https://www.gstatic.com/generate_204";
    private static final long TEST_TIMEOUT_MS = 10000;
    /** Clash 默认端口：7890 混合(HTTP+SOCKS) / 7891 纯 HTTP / 7892 纯 SOCKS */
    private static final int[] CLASH_PORTS = {7890, 7891, 7892};
    private static final int PROBE_TIMEOUT_MS = 400;

    private AccountsStore store;
    private NodePoolStore nodePool;
    private Account account;
    private String selectedNodeMode = Account.NODE_MODE_PROXY;
    private String selectedNodeName = "";

    private android.widget.FrameLayout tileFrame;
    private TextView avatarStatus;
    private TextView avatarClearBtn;
    private EditText avatarInput;
    private EditText nameInput;
    private EditText urlInput;
    private TextView modeProxyBtn;
    private TextView modeAutoRrBtn;
    private TextView modeAutoFastBtn;
    private TextView modeManualBtn;
    private View nodePickRow;
    /** 手动代理卡片：内置节点接管时折叠并弱化 */
    private android.view.ViewGroup proxyCard;
    private TextView proxyManagedNote;
    private boolean proxyCardExpanded;
    private TextView nodePickedName;
    private TextView nodePickBtn;
    private TextView nodeHint;
    private EditText proxyInput;
    private EditText tagsInput;
    private TextView detectBtn;
    private TextView testBtn;
    private TextView testStatus;

    /** 头像图片草稿：选择后仅驻内存预览，点保存才写盘（失败/取消不污染正在使用的配置） */
    private byte[] pendingPng;
    private Bitmap pendingPreview;
    private boolean pendingClear;
    private Uri importingUri;
    private Thread imageThread;
    private int imageGeneration;
    private boolean importing;

    private ActivityResultLauncher<String[]> pickImage;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable timeoutRunnable;
    private boolean testing = false;
    private boolean detecting = false;
    /** proxy_save 调试模式：测活通过后自动入库（免触摸配置代理） */
    private boolean pendingSave = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        store = new AccountsStore(this);
        nodePool = new NodePoolStore(this);
        LocaleHelper.applyLanguage(store.getLanguage());
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_config);

        long id = getIntent().getLongExtra("account_id", -1L);
        account = store.findById(id);
        if (account == null) {
            finish();
            return;
        }

        tileFrame = findViewById(R.id.cfgTile);
        avatarStatus = findViewById(R.id.cfgAvatarStatus);
        avatarClearBtn = findViewById(R.id.cfgAvatarClear);
        avatarInput = findViewById(R.id.cfgAvatar);
        nameInput = findViewById(R.id.cfgName);
        urlInput = findViewById(R.id.cfgUrl);
        modeProxyBtn = findViewById(R.id.cfgModeProxy);
        modeAutoRrBtn = findViewById(R.id.cfgModeAutoRr);
        modeAutoFastBtn = findViewById(R.id.cfgModeAutoFast);
        modeManualBtn = findViewById(R.id.cfgModeManual);
        nodePickRow = findViewById(R.id.cfgNodePickRow);
        nodePickedName = findViewById(R.id.cfgNodePickedName);
        nodePickBtn = findViewById(R.id.cfgNodePickBtn);
        nodeHint = findViewById(R.id.cfgNodeHint);
        proxyInput = findViewById(R.id.cfgProxy);
        tagsInput = findViewById(R.id.cfgTags);
        detectBtn = findViewById(R.id.cfgProxyDetect);
        testBtn = findViewById(R.id.cfgProxyTest);
        testStatus = findViewById(R.id.cfgProxyStatus);

        findViewById(R.id.cfgBack).setOnClickListener(v -> finish());
        findViewById(R.id.cfgSave).setOnClickListener(v -> save());
        testBtn.setOnClickListener(v -> testProxy());
        detectBtn.setOnClickListener(v -> detectProxy());

        // 头像图片：系统文件选择器（位图 + SVG），解码裁方后仅存草稿，保存时才写盘
        pickImage = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) onImagePicked(uri);
        });
        findViewById(R.id.cfgAvatarPick).setOnClickListener(v ->
                pickImage.launch(new String[]{"image/*", "image/svg+xml"}));
        avatarClearBtn.setOnClickListener(v -> {
            cancelImageImport();
            pendingPng = null;
            pendingPreview = null;
            pendingClear = true;
            updateTile();
        });
        findViewById(R.id.cfgShortcut).setOnClickListener(v -> createShortcut());

        avatarInput.setText(account.avatar);
        nameInput.setText(account.name);
        urlInput.setText(account.effectiveUrl());
        proxyInput.setText(account.proxy);
        tagsInput.setText(TextUtils.join(", ", account.tags));
        selectedNodeMode = account.nodeMode != null ? account.nodeMode : Account.NODE_MODE_PROXY;
        selectedNodeName = account.nodeName != null ? account.nodeName : "";
        modeProxyBtn.setOnClickListener(v -> {
            selectedNodeMode = Account.NODE_MODE_PROXY;
            updateNodeModeUi();
        });
        modeAutoRrBtn.setOnClickListener(v -> {
            selectedNodeMode = Account.NODE_MODE_AUTO_RR;
            updateNodeModeUi();
        });
        modeAutoFastBtn.setOnClickListener(v -> {
            selectedNodeMode = Account.NODE_MODE_AUTO_FAST;
            updateNodeModeUi();
        });
        modeManualBtn.setOnClickListener(v -> {
            selectedNodeMode = Account.NODE_MODE_MANUAL;
            updateNodeModeUi();
            if (selectedNodeName.isEmpty() && nodePool.size() > 0) showPickNodeDialog();
        });
        nodePickBtn.setOnClickListener(v -> showPickNodeDialog());
        nodePickRow.setOnClickListener(v -> showPickNodeDialog());
        setupProxyManagedNote();
        updateNodeModeUi();
        if (savedInstanceState != null) {
            pendingPng = savedInstanceState.getByteArray("avatar_png");
            pendingPreview = pendingPng != null
                    ? BitmapFactory.decodeByteArray(pendingPng, 0, pendingPng.length) : null;
            pendingClear = savedInstanceState.getBoolean("avatar_clear");
            String uri = savedInstanceState.getString("avatar_import_uri");
            if (uri != null) avatarInput.post(() -> onImagePicked(Uri.parse(uri)));
        }
        updateTile();
        avatarInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateTile();
            }
        });

        if (!ProxyHelper.supported()) {
            testStatus.setText(R.string.config_proxy_unsupported);
            testBtn.setEnabled(false);
            detectBtn.setEnabled(false);
        }

        // 调试入口：预填代理 + 自动测活/自动保存（真机无法 adb 触摸，用于验证与配置代理）
        String preset = getIntent().getStringExtra("proxy_preset");
        if (preset != null) {
            proxyInput.setText(preset);
            if (getIntent().getBooleanExtra("proxy_save", false)) {
                pendingSave = true;
                proxyInput.post(this::testProxy);
            } else if (getIntent().getBooleanExtra("proxy_autotest", false)) {
                proxyInput.post(this::testProxy);
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putByteArray("avatar_png", pendingPng);
        state.putBoolean("avatar_clear", pendingClear);
        if (importingUri != null) state.putString("avatar_import_uri", importingUri.toString());
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onDestroy() {
        cancelImageImport();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** 预览磁贴：图片头像（新选草稿优先）优先，否则文字实时预览（按字宽自动缩放） */
    private void updateTile() {
        Bitmap bmp = pendingPreview;
        if (bmp == null && !pendingClear && account.hasImage) {
            bmp = AvatarStore.load(this, account.id);
        }
        tileFrame.removeAllViews();
        if (bmp != null) {
            tileFrame.addView(AvatarTile.image(this, dp(64), bmp));
        } else {
            tileFrame.addView(AvatarTile.text(this, dp(64), 32f,
                    avatarInput.getText().toString()));
        }
        boolean hasImg = bmp != null;
        avatarStatus.setVisibility(hasImg ? View.VISIBLE : View.GONE);
        avatarClearBtn.setVisibility(hasImg ? View.VISIBLE : View.GONE);
    }

    /** 异步结果按代次发布；清除、退出或新选择不会被旧解码结果覆盖。 */
    private void onImagePicked(Uri uri) {
        cancelImageImport();
        importing = true;
        importingUri = uri;
        int generation = imageGeneration;
        updateSaveButtons();
        imageThread = new Thread(() -> {
            byte[] png = AvatarStore.readAndConvert(getApplicationContext(), uri);
            Bitmap preview = png != null
                    ? BitmapFactory.decodeByteArray(png, 0, png.length) : null;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != imageGeneration) return;
                importing = false;
                importingUri = null;
                imageThread = null;
                updateSaveButtons();
                if (preview == null) {
                    Toast.makeText(this, R.string.toast_avatar_invalid,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                pendingPng = png;
                pendingPreview = preview;
                pendingClear = false;
                updateTile();
            });
        }, "avatar-convert");
        imageThread.start();
    }

    private void cancelImageImport() {
        imageGeneration++;
        if (imageThread != null) imageThread.interrupt();
        imageThread = null;
        importingUri = null;
        importing = false;
        updateSaveButtons();
    }

    private void updateSaveButtons() {
        View save = findViewById(R.id.cfgSave);
        View shortcut = findViewById(R.id.cfgShortcut);
        if (save != null) save.setEnabled(!importing);
        if (shortcut != null) shortcut.setEnabled(!importing);
    }

    /** 创建桌面快捷方式：若有未保存的名称/头像草稿则先自动保存，确保桌面图标与当前预览一致 */
    private void createShortcut() {
        if (importing) return;
        if (hasUnsavedChanges()) {
            if (!persist()) return;
        } else if (!refreshAccount()) {
            return;
        }
        if (account.shortcutToken == null) {
            account.shortcutToken = UUID.randomUUID().toString();
            if (!store.save()) {
                Toast.makeText(this, R.string.toast_config_save_failed, Toast.LENGTH_SHORT).show();
                refreshAccount();
                return;
            }
        }
        boolean ok = ShortcutsHelper.pin(this, account, AvatarStore.shortcutIcon(this, account));
        Toast.makeText(this,
                ok ? R.string.toast_shortcut_requested : R.string.toast_shortcut_unsupported,
                Toast.LENGTH_SHORT).show();
    }

    private boolean hasUnsavedChanges() {
        if (pendingPng != null || pendingClear) return true;
        if (account == null) return false;
        String avatar = AvatarTile.normalize(avatarInput.getText().toString());
        if (!TextUtils.equals(avatar, account.avatar)) return true;
        String name = nameInput.getText().toString().trim();
        if (!name.isEmpty()) {
            String clipped = name.length() > 16 ? name.substring(0, 16) : name;
            if (!TextUtils.equals(clipped, account.name)) return true;
        }
        String proxy = proxyInput.getText().toString().trim();
        if (!TextUtils.equals(proxy, account.proxy != null ? account.proxy : "")) return true;
        if (!TextUtils.equals(selectedNodeMode, account.nodeMode != null ? account.nodeMode : Account.NODE_MODE_PROXY)) return true;
        if (!TextUtils.equals(selectedNodeName, account.nodeName != null ? account.nodeName : "")) return true;
        String tags = TextUtils.join(", ", account.tags);
        return !TextUtils.equals(tagsInput.getText().toString().trim(), tags);
    }

    /**
     * 写盘前重载磁盘最新数据并重取本账号引用：本页持有独立 store 快照，
     * 直接整量 save 会用陈旧数据覆盖主界面期间的改动（甚至复活已删除账号）。
     * 返回 false 表示账号已被删除，直接放弃本次写入。
     */
    private boolean refreshAccount() {
        store.reload();
        Account fresh = store.findById(account.id);
        if (fresh == null) {
            finish();
            return false;
        }
        account = fresh;
        return true;
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private void save() {
        if (persist()) finish();
    }

    /** 图片先原子写入，元数据失败时恢复旧图片；只有两者成功才清除草稿。 */
    private boolean persist() {
        if (importing || !refreshAccount()) return false;
        byte[] previousImage = null;
        if (pendingPng != null) {
            previousImage = AvatarStore.savedBytes(this, account.id);
            if (account.hasImage && previousImage == null
                    || !AvatarStore.persist(this, account.id, pendingPng)) {
                Toast.makeText(this, R.string.toast_avatar_save_failed, Toast.LENGTH_SHORT).show();
                return false;
            }
            account.hasImage = true;
        } else if (pendingClear) {
            account.hasImage = false;
        }
        String oldUrl = account.effectiveUrl();
        String rawUrl = urlInput.getText().toString().trim();
        String newUrl = rawUrl.isEmpty() ? SitePreset.MUSE_URL : SitePreset.normalizeUrl(rawUrl);
        if (newUrl == null) {
            Toast.makeText(this, R.string.toast_invalid_url, Toast.LENGTH_SHORT).show();
            return false;
        }
        boolean urlChanged = !newUrl.equals(oldUrl);
        account.avatar = AvatarTile.normalize(avatarInput.getText().toString());
        String name = nameInput.getText().toString().trim();
        if (!name.isEmpty()) account.name = name.length() > 16 ? name.substring(0, 16) : name;
        account.url = newUrl;
        account.siteId = SitePreset.inferSiteId(account.siteId, newUrl);
        account.proxy = proxyInput.getText().toString().trim();
        account.nodeMode = selectedNodeMode != null ? selectedNodeMode : Account.NODE_MODE_PROXY;
        account.nodeName = selectedNodeName != null ? selectedNodeName : "";
        List<String> tags = new ArrayList<>();
        for (String t : tagsInput.getText().toString().split("[,，]")) {
            String tag = t.trim();
            if (!tag.isEmpty()) tags.add(tag.length() > 8 ? tag.substring(0, 8) : tag);
        }
        account.tags = tags;
        if (!store.save()) {
            if (pendingPng != null) {
                if (previousImage != null) AvatarStore.persist(this, account.id, previousImage);
                else AvatarStore.clear(this, account.id);
            }
            Toast.makeText(this, R.string.toast_config_save_failed, Toast.LENGTH_SHORT).show();
            refreshAccount();
            return false;
        }
        if (pendingClear) AvatarStore.clear(this, account.id);
        pendingPng = null;
        pendingPreview = null;
        pendingClear = false;
        setResult(RESULT_OK, new Intent()
                .putExtra("account_id", account.id)
                .putExtra("url_changed", urlChanged));
        ShortcutsHelper.refresh(this, account, AvatarStore.shortcutIcon(this, account));
        updateTile();
        return true;
    }

    private void updateNodeModeUi() {
        styleModeChip(modeProxyBtn, Account.NODE_MODE_PROXY.equals(selectedNodeMode));
        styleModeChip(modeAutoRrBtn, Account.NODE_MODE_AUTO_RR.equals(selectedNodeMode));
        styleModeChip(modeAutoFastBtn, Account.NODE_MODE_AUTO_FAST.equals(selectedNodeMode));
        styleModeChip(modeManualBtn, Account.NODE_MODE_MANUAL.equals(selectedNodeMode));

        boolean manual = Account.NODE_MODE_MANUAL.equals(selectedNodeMode);
        nodePickRow.setVisibility(manual ? View.VISIBLE : View.GONE);
        if (selectedNodeName != null && !selectedNodeName.isEmpty()) {
            ProxyNode picked = null;
            for (ProxyNode n : nodePool.list()) {
                if (n.name.equals(selectedNodeName)) {
                    picked = n;
                    break;
                }
            }
            if (picked == null) {
                nodePickedName.setText(getString(R.string.config_node_missing_fmt, selectedNodeName));
            } else {
                String meta = picked.type.toUpperCase(java.util.Locale.ROOT);
                android.text.SpannableStringBuilder sb =
                        new android.text.SpannableStringBuilder(picked.name + "  " + meta);
                if (picked.delayMs >= 0) {
                    sb.append(" · ");
                    int from = sb.length();
                    sb.append(MainActivity.latencyText(this, picked.delayMs));
                    sb.setSpan(new android.text.style.ForegroundColorSpan(
                                    MainActivity.latencyColor(this, picked.delayMs)),
                            from, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                sb.setSpan(new android.text.style.RelativeSizeSpan(0.82f),
                        picked.name.length(), sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                nodePickedName.setText(sb);
            }
        } else {
            nodePickedName.setText(R.string.config_node_none_picked);
        }
        updateProxyCardUi();

        if (Account.NODE_MODE_PROXY.equals(selectedNodeMode)) {
            nodeHint.setText(R.string.config_proxy_hint);
            return;
        }
        if (nodePool.size() == 0) {
            nodeHint.setText(R.string.config_node_pool_empty);
            return;
        }
        // 预览当前配置解析出的实际节点
        Account preview = new Account(account.id, account.name);
        preview.nodeMode = selectedNodeMode;
        preview.nodeName = selectedNodeName;
        ProxyNode resolved = nodePool.resolveNodeForAccount(preview, store.all());
        if (Account.NODE_MODE_AUTO_RR.equals(selectedNodeMode)) {
            String base = getString(R.string.config_node_auto_rr_hint);
            nodeHint.setText(resolved != null
                    ? base + "\n" + getString(R.string.config_node_current_fmt, resolved.name)
                    : base);
        } else if (Account.NODE_MODE_AUTO_FAST.equals(selectedNodeMode)) {
            String base = getString(R.string.config_node_auto_fast_hint);
            nodeHint.setText(resolved != null
                    ? base + "\n" + getString(R.string.config_node_current_fmt, resolved.name)
                    : base);
        } else {
            nodeHint.setText(R.string.config_node_manual_hint);
        }
    }

    private void styleModeChip(TextView tv, boolean active) {
        tv.setBackgroundResource(active ? R.drawable.bg_editbtn_ok : R.drawable.bg_editbtn);
        tv.setTextColor(active ? 0xFFFFFFFF : androidx.core.content.ContextCompat.getColor(this, R.color.btn_gray_text));
    }

    /** 在手动代理卡片顶部插入「由内置节点核心接管」提示条（不改布局文件） */
    private void setupProxyManagedNote() {
        if (!(proxyInput.getParent() instanceof android.widget.LinearLayout)) return;
        proxyCard = (android.view.ViewGroup) proxyInput.getParent();
        float d = getResources().getDisplayMetrics().density;
        proxyManagedNote = new TextView(this);
        proxyManagedNote.setTextSize(12f);
        proxyManagedNote.setLineSpacing(0f, 1.25f);
        proxyManagedNote.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_muted));
        proxyManagedNote.setBackgroundResource(R.drawable.bg_input);
        proxyManagedNote.setPadding(Math.round(11 * d), Math.round(9 * d), Math.round(11 * d), Math.round(9 * d));
        proxyManagedNote.setVisibility(View.GONE);
        proxyManagedNote.setOnClickListener(v -> {
            proxyCardExpanded = !proxyCardExpanded;
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            updateProxyCardUi();
        });
        proxyCard.addView(proxyManagedNote, 0, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** 选了内置节点模式且节点池非空时，手动代理只是回退：折叠 + 弱化，避免两处代理设置混淆 */
    private void updateProxyCardUi() {
        if (proxyCard == null || proxyManagedNote == null) return;
        boolean managed = !Account.NODE_MODE_PROXY.equals(selectedNodeMode) && nodePool.size() > 0;
        if (!managed) proxyCardExpanded = false;
        boolean showBody = !managed || proxyCardExpanded;
        if (managed) {
            String title = getString(R.string.config_proxy_managed_note);
            String sub = getString(proxyCardExpanded
                    ? R.string.config_proxy_managed_collapse
                    : R.string.config_proxy_managed_expand);
            android.text.SpannableString ss = new android.text.SpannableString(title + "\n" + sub);
            ss.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    0, title.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ss.setSpan(new android.text.style.ForegroundColorSpan(
                            androidx.core.content.ContextCompat.getColor(this, R.color.text_primary)),
                    0, title.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ss.setSpan(new android.text.style.RelativeSizeSpan(0.9f),
                    title.length(), ss.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            proxyManagedNote.setText(ss);
        }
        proxyManagedNote.setVisibility(managed ? View.VISIBLE : View.GONE);
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < proxyCard.getChildCount(); i++) {
            View child = proxyCard.getChildAt(i);
            if (child == proxyManagedNote) continue;
            child.setVisibility(showBody ? View.VISIBLE : View.GONE);
            child.setAlpha(managed ? 0.6f : 1f);
            if (i == 1 && child.getLayoutParams() instanceof android.widget.LinearLayout.LayoutParams) {
                ((android.widget.LinearLayout.LayoutParams) child.getLayoutParams()).topMargin =
                        managed ? Math.round(10 * d) : 0;
                child.requestLayout();
            }
        }
    }

    private void showPickNodeDialog() {
        List<ProxyNode> nodes = nodePool.list();
        if (nodes.isEmpty()) {
            Toast.makeText(this, R.string.config_node_pool_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        // 其它账号的节点占用情况，方便把账号分散到不同节点
        java.util.Map<String, Integer> usage = new java.util.HashMap<>();
        List<Account> all = store.all();
        for (Account acc : all) {
            if (acc.id == account.id) continue;
            ProxyNode n = nodePool.resolveNodeForAccount(acc, all);
            if (n == null) continue;
            Integer c = usage.get(n.name);
            usage.put(n.name, c == null ? 1 : c + 1);
        }
        MainActivity.showNodePickerDialog(this, this, getString(R.string.config_node_pick_btn),
                nodes, Account.NODE_MODE_MANUAL.equals(selectedNodeMode) ? selectedNodeName : "",
                usage, null, node -> {
                    selectedNodeName = node.name;
                    selectedNodeMode = Account.NODE_MODE_MANUAL;
                    nodePickBtn.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    updateNodeModeUi();
                });
    }

    // ---------- 代理测活 ----------

    private void testProxy() {
        if (testing) return;
        final String proxy = proxyInput.getText().toString().trim();
        if (proxy.isEmpty()) {
            testStatus.setText(R.string.config_proxy_empty);
            return;
        }
        testing = true;
        testBtn.setEnabled(false);
        testBtn.setText(R.string.config_proxy_testing);
        testStatus.setText("");

        // 只在后台线程经被测代理直接请求测试地址；不动 WebView 全局代理（那会让所有账号的页面临时改走被测代理）
        timeoutRunnable = () -> finishTest(false, null, 0);
        handler.postDelayed(timeoutRunnable, TEST_TIMEOUT_MS);
        new Thread(() -> {
            long start = SystemClock.uptimeMillis();
            String err = null;
            try {
                probeProxy(proxy);
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            final String fErr = err;
            final long ms = SystemClock.uptimeMillis() - start;
            runOnUiThread(() -> finishTest(fErr == null, fErr, ms));
        }, "proxy-test").start();
    }

    private void probeProxy(String raw) throws IOException {
        MediaDownloadHelper.ProxySpec spec = MediaDownloadHelper.parseProxy(raw);
        if (spec == null) throw new IOException(getString(R.string.config_proxy_unsupported_address));
        ProxyAuthenticator.set(spec.user, spec.pass);
        HttpURLConnection conn = null;
        try {
            Proxy p = new Proxy(spec.type, InetSocketAddress.createUnresolved(spec.host, spec.port));
            conn = (HttpURLConnection) new URL(TEST_URL).openConnection(p);
            if (spec.type == Proxy.Type.HTTP && spec.user != null) {
                String cred = spec.user + ":" + spec.pass;
                conn.setRequestProperty("Proxy-Authorization", "Basic "
                        + java.util.Base64.getEncoder().encodeToString(cred.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            }
            conn.setConnectTimeout((int) TEST_TIMEOUT_MS);
            conn.setReadTimeout((int) TEST_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            int code = conn.getResponseCode();
            if (code != 204 && code != 200) throw new IOException("HTTP " + code);
        } finally {
            ProxyAuthenticator.clear();
            if (conn != null) conn.disconnect();
        }
    }

    // ---------- Clash 端口探测 ----------

    private void detectProxy() {
        if (detecting) return;
        detecting = true;
        detectBtn.setEnabled(false);
        testStatus.setText(R.string.config_proxy_detecting);
        new Thread(() -> {
            int port = probeLocalProxy();
            runOnUiThread(() -> {
                detecting = false;
                detectBtn.setEnabled(true);
                if (port > 0) {
                    proxyInput.setText(proxyUrlForPort(port));
                    testStatus.setText(getString(R.string.config_proxy_detect_found, port));
                } else {
                    testStatus.setText(R.string.config_proxy_detect_none);
                }
            });
        }).start();
    }

    /** 探测本机 Clash 默认端口，返回首个在监听的端口，未找到返回 0 */
    private static int probeLocalProxy() {
        for (int p : CLASH_PORTS) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", p), PROBE_TIMEOUT_MS);
                return p;
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    private static String proxyUrlForPort(int port) {
        // 7892 是纯 SOCKS，其余按 HTTP 混合端口处理
        return (port == 7892 ? "socks5://" : "http://") + "127.0.0.1:" + port;
    }

    private void finishTest(boolean ok, String err, long ms) {
        if (!testing) return;
        testing = false;
        handler.removeCallbacks(timeoutRunnable);
        testBtn.setEnabled(true);
        testBtn.setText(R.string.config_proxy_test);
        if (ok) {
            testStatus.setText(getString(R.string.config_proxy_ok) + "（" + ms + " ms）");
            if (pendingSave) {
                pendingSave = false;
                persist();
                testStatus.setText(getString(R.string.config_proxy_saved)
                        + " · " + getString(R.string.config_proxy_ok) + "（" + ms + " ms）");
            }
        } else if (err == null) {
            testStatus.setText(R.string.config_proxy_timeout);
        } else {
            testStatus.setText(getString(R.string.config_proxy_fail) + err);
        }
    }
}
