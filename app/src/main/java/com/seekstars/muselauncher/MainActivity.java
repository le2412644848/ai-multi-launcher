package com.seekstars.muselauncher;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.Base64;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.HttpAuthHandler;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.webkit.Profile;
import androidx.webkit.ScriptHandler;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity {

    private static final String START_URL = "https://muse.ai/";
    private static final int REQ_FILE = 10001;
    private static final int REQ_CONFIG = 10002;
    private static final int REQ_WEB_PERMISSION = 10003;
    private static final int REQ_NOTIFICATIONS = 10004;
    /**
     * 走代理账号的 WebRTC 防泄露：WebRTC 走 UDP 直连、不经过 HTTP 代理，
     * 网页可借 STUN 拿到真实出口 IP，因此在文档开始前禁用 RTCPeerConnection（语音通话等功能会不可用）。
     */
    private static final String RTC_GUARD_JS = "(function(){if(window.__amlRtcGuard)return;window.__amlRtcGuard=true;"
            + "var blocked=function(){throw new DOMException('WebRTC is disabled for proxied accounts to protect the real IP','NotAllowedError');};"
            + "['RTCPeerConnection','webkitRTCPeerConnection','mozRTCPeerConnection'].forEach(function(k){"
            + "try{if(window[k])Object.defineProperty(window,k,{value:blocked,writable:false,configurable:false});}catch(e){}});})();";
    private static final long MIN_SPLASH_MS = 500;
    private static final long SPLASH_TIMEOUT_MS = 8000;
    private static final long POPUP_BRIDGE_TIMEOUT_MS = 15000;
    /** muse.ai 登录会话 cookie（httpOnly）。匿名访问只会落下 hatch_native_auth_* 等流程 cookie。 */
    private static final String AUTH_COOKIE_MARKER = "hatch_sess=";

    private AccountsStore store;
    private ProfileStore profileStore;
    private boolean darkTheme = true;

    private View rootFrame;
    private DrawerLayout drawerLayout;
    private View drawerContent;
    private View rail;
    private View edgeSwipe;
    private View mainContentArea;
    private ImageButton btnRailExpand;
    private ImageButton btnThemeToggle;
    private ImageButton btnFullscreen;
    private ImageButton btnRailAdd;
    private ImageButton btnDrawerThemeToggle;
    private ImageButton btnCollapse;
    private LinearLayout railAvatars;
    private LinearLayout accountList;
    private View siteFilterScroll;
    private LinearLayout siteFilterBar;
    /** 当前抽屉平台筛选（空串 = 全部，否则为 siteId） */
    private String selectedSiteFilter = "";
    private View searchBox;
    private ImageView searchIcon;
    private EditText searchInput;
    private TextView drawerTitle;
    private View drawerEmpty;
    private TextView accCount;
    private View btnAddAccount;
    private ImageView addPlusIcon;
    private TextView addAccountTitle;
    private TextView addAccountSub;
    private ImageView shieldIcon;
    private TextView drawerFootnote;
    private FrameLayout webContainer;
    private View emptyState;
    private TextView emptyTile;
    private TextView emptyTitle;
    private TextView emptySub;
    private View splash;
    private TextView splashTile;
    private TextView splashName;
    private TextView splashSub;
    private View errorOverlay;
    private TextView errorTile;
    private TextView errorTitle;
    private TextView errorMsg;
    private TextView errorHint;
    private View btnBackToMuse;
    private ImageView iconBackToMuse;
    private TextView textBackToMuse;
    private ProgressBar webLoadProgress;
    private FrameLayout fullscreenVideoContainer;
    private View customFullscreenView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private Dialog activeContextDialog;
    private View downloadBanner;
    private FrameLayout downloadBadge;
    private ImageView downloadBadgeIcon;
    private TextView textDownloadTitle;
    private TextView textDownloadSaved;
    private ProgressBar downloadProgressBar;
    private TextView btnOpenDownload;
    private View btnTeamChat;
    private ImageView teamChatIcon;
    private TextView teamChatEntryTitle;
    private TextView teamChatBadge;
    private TeamChatStore teamChatStore;
    private TeamChatController teamChatController;
    private View btnProxyNodes;
    private ImageView proxyNodesIcon;
    private TextView proxyNodesTitle;
    private TextView proxyNodesBadge;
    private NodePoolStore nodePool;
    private Dialog nodePoolDialog;
    private View btnBackup;
    private ImageView backupIcon;
    private TextView backupTitle;
    private View btnGlobalSettings;
    private ImageView globalSettingsIcon;
    private TextView globalSettingsTitle;
    private TextView globalSettingsBadge;
    private int autoApproveLevel;
    private Dialog globalSettingsDialog;
    private View updateBadgeDot;
    private TextView updateVersionSub;
    private final TaskBoardStore taskBoard = new TaskBoardStore();
    private boolean taskBoardEnabled;
    private boolean showingTaskTab;
    private boolean taskListDirty = true;
    private View railTaskWrap;
    private ImageButton btnRailTasks;
    private TextView railTaskBadge;
    private View drawerTabBar;
    private TextView tabAccounts;
    private TextView tabTasks;
    private View accountListWrap;
    private View taskBoardPanel;
    private TextView taskBoardSummary;
    private TextView btnClearAllTasks;
    private TextView taskBoardEmpty;
    private LinearLayout taskList;
    private View downloadDirCard;
    private TextView downloadDirTitle;
    private TextView downloadDirPath;
    private TextView btnPickDownloadDir;
    private TextView btnResetDownloadDir;
    private View updateCard;
    private TextView updateCardTitle;
    private TextView btnCheckUpdate;
    private ActivityResultLauncher<Uri> pickDownloadDirLauncher;
    private ActivityResultLauncher<Intent> installPermissionLauncher;

    private static final String UPDATE_DOWNLOAD_TOKEN = "__app_update__";
    /** 闲置 30 秒自动回收下载工作线程，不下载时零后台线程常驻 */
    private final ExecutorService downloadExecutor = new ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    /** 代理核心同步/测速/故障转移专用：不能排在大文件下载后面 */
    private final ExecutorService proxyExecutor = new ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    /** 首次代理路由同步完成前，新建 WebView 的首个页面先不加载，避免冷启动时在代理生效前直连 */
    private boolean proxyReady;
    private final Map<WebView, ScriptHandler> rtcGuards = new java.util.WeakHashMap<>();
    private final List<Runnable> pendingProxyLoads = new ArrayList<>();
    private int proxySyncGeneration;
    private final Map<String, WebDownloadSession> activeWebDownloads = new ConcurrentHashMap<>();
    private String bannerDownloadToken;
    private boolean bannerShowsApkReady;
    private MediaDownloadHelper.SavedMedia lastSavedMedia;
    private AppUpdateHelper.ReleaseInfo availableUpdate;
    private boolean checkingUpdate;
    private Dialog activeUpdateDialog;
    private File pendingInstallApk;
    private AtomicBoolean activeUpdateCancelFlag;
    private final Runnable hideDownloadBannerRunnable = this::hideDownloadBannerAnimated;

    /** 每个账号一个独立 WebView（Profile 只能在 WebView 初始化前设置一次）；按设备内存动态设定常驻上限 */
    private LruAccountRegistry<WebView> webViews = new LruAccountRegistry<>(3);
    private final SparseArray<Boolean> webLoaded = new SparseArray<>();
    /** 主框架加载出错标记（错误遮罩依据），重试成功后清除 */
    private final SparseArray<Boolean> webErrored = new SparseArray<>();
    /** 加载耗时统计起点 */
    private final SparseArray<Long> loadStartAt = new SparseArray<>();
    /** 临时用于捕获 window.open / target="_blank" 的桥接 WebView，防止泄漏 */
    private final Set<WebView> transientPopups = new HashSet<>();
    private WebView currentWebView;
    private Context cachedThemedContext;
    private boolean timersPaused;
    private boolean inBackground;
    private boolean delayedEvictPending;
    private long lastLoggedProbeAt;
    private final Runnable delayedEvictRunnable = () -> {
        delayedEvictPending = false;
        if (inBackground && !isFinishing() && !isDestroyed()) {
            AvatarStore.trimMemory();
            AvatarTile.trimMemory();
            evictInactiveWebViews(true);
        }
    };

    private long editId = -1;
    private long confirmDelId = -1;
    private EditText renameInput;
    private long splashShownAt;
    private final Runnable hideSplashRunnable = this::hideSplash;
    private ValueCallback<Uri[]> fileCallback;
    private File pendingCameraFile;
    private Uri pendingCameraUri;
    private PermissionRequest pendingPermissionRequest;
    private String[] pendingPermissionResources;
    private boolean fullscreen;
    private float edgeStartX;
    private long edgeDownAt;
    private float fabDownRawX;
    private float fabDownRawY;
    private float fabStartTransX;
    private float fabStartTransY;
    private boolean fabDragging;

    /** M4: 登录态分块探测。androidx Profile API 强制主线程调用，无法后台化；
     *  改为主线程分块（每块 20 个账号，块间让出一帧），账号多时不阻塞 UI，脏标记合并请求 */
    private static final int PROBE_CHUNK = 20;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.atomic.AtomicBoolean probeRunning =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicBoolean probeDirty =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private List<Account> probeQueue;
    private int probeIndex;
    private boolean probeChanged;

    private final Runnable probeStep = this::probeStep;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        store = new AccountsStore(this);
        darkTheme = store.isDarkTheme();
        AppCompatDelegate.setDefaultNightMode(
                darkTheme ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        LocaleHelper.applyLanguage(store.getLanguage());
        super.onCreate(savedInstanceState);

        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            showWebViewUpgradeDialog();
            return;
        }
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        setContentView(R.layout.activity_main);
        webViews = new LruAccountRegistry<>(resolveWebViewCapacity());
        checkStoreNotice();
        profileStore = ProfileStore.getInstance();

        rootFrame = findViewById(R.id.rootFrame);
        drawerLayout = findViewById(R.id.drawerLayout);
        drawerContent = findViewById(R.id.drawerContent);
        rail = findViewById(R.id.rail);
        edgeSwipe = findViewById(R.id.edgeSwipe);
        mainContentArea = findViewById(R.id.mainContentArea);
        btnRailExpand = findViewById(R.id.btnRailExpand);
        btnThemeToggle = findViewById(R.id.btnThemeToggle);
        btnFullscreen = findViewById(R.id.btnFullscreen);
        btnRailAdd = findViewById(R.id.btnRailAdd);
        btnDrawerThemeToggle = findViewById(R.id.btnDrawerThemeToggle);
        btnCollapse = findViewById(R.id.btnCollapse);
        railAvatars = findViewById(R.id.railAvatars);
        accountList = findViewById(R.id.accountList);
        siteFilterScroll = findViewById(R.id.siteFilterScroll);
        siteFilterBar = findViewById(R.id.siteFilterBar);
        searchBox = findViewById(R.id.searchBox);
        searchIcon = findViewById(R.id.searchIcon);
        searchInput = findViewById(R.id.drawerSearch);
        drawerTitle = findViewById(R.id.drawerTitle);
        drawerEmpty = findViewById(R.id.drawerEmpty);
        accCount = findViewById(R.id.accCount);
        btnAddAccount = findViewById(R.id.btnAddAccount);
        addPlusIcon = findViewById(R.id.addPlusIcon);
        addAccountTitle = findViewById(R.id.addAccountTitle);
        addAccountSub = findViewById(R.id.addAccountSub);
        shieldIcon = findViewById(R.id.shieldIcon);
        drawerFootnote = findViewById(R.id.drawerFootnote);
        webContainer = findViewById(R.id.webContainer);
        errorOverlay = findViewById(R.id.errorOverlay);
        errorTile = findViewById(R.id.errorTile);
        errorTitle = findViewById(R.id.errorTitle);
        errorMsg = findViewById(R.id.errorMsg);
        errorHint = findViewById(R.id.errorHint);
        emptyState = findViewById(R.id.emptyState);
        emptyTile = findViewById(R.id.emptyTile);
        emptyTitle = findViewById(R.id.emptyTitle);
        emptySub = findViewById(R.id.emptySub);
        splash = findViewById(R.id.splash);
        splashTile = findViewById(R.id.splashTile);
        splashName = findViewById(R.id.splashName);
        splashSub = findViewById(R.id.splashSub);
        btnBackToMuse = findViewById(R.id.btnBackToMuse);
        iconBackToMuse = findViewById(R.id.iconBackToMuse);
        textBackToMuse = findViewById(R.id.textBackToMuse);
        webLoadProgress = findViewById(R.id.webLoadProgress);
        fullscreenVideoContainer = findViewById(R.id.fullscreenVideoContainer);
        downloadBanner = findViewById(R.id.downloadBanner);
        downloadBadge = findViewById(R.id.downloadBadge);
        downloadBadgeIcon = findViewById(R.id.downloadBadgeIcon);
        textDownloadTitle = findViewById(R.id.textDownloadTitle);
        textDownloadSaved = findViewById(R.id.textDownloadSaved);
        downloadProgressBar = findViewById(R.id.downloadProgressBar);
        btnOpenDownload = findViewById(R.id.btnOpenDownload);
        btnTeamChat = findViewById(R.id.btnTeamChat);
        teamChatIcon = findViewById(R.id.teamChatIcon);
        teamChatEntryTitle = findViewById(R.id.teamChatEntryTitle);
        teamChatBadge = findViewById(R.id.teamChatBadge);
        teamChatStore = new TeamChatStore(this);
        btnProxyNodes = findViewById(R.id.btnProxyNodes);
        proxyNodesIcon = findViewById(R.id.proxyNodesIcon);
        proxyNodesTitle = findViewById(R.id.proxyNodesTitle);
        proxyNodesBadge = findViewById(R.id.proxyNodesBadge);
        nodePool = new NodePoolStore(this);
        btnBackup = findViewById(R.id.btnBackup);
        backupIcon = findViewById(R.id.backupIcon);
        backupTitle = findViewById(R.id.backupTitle);
        btnGlobalSettings = findViewById(R.id.btnGlobalSettings);
        globalSettingsIcon = findViewById(R.id.globalSettingsIcon);
        globalSettingsTitle = findViewById(R.id.globalSettingsTitle);
        globalSettingsBadge = findViewById(R.id.globalSettingsBadge);
        autoApproveLevel = store.getAutoApproveLevel();
        updateBadgeDot = findViewById(R.id.updateBadgeDot);
        updateVersionSub = findViewById(R.id.updateVersionSub);
        if (downloadBanner != null) {
            downloadBanner.setOnClickListener(v -> {
                if (bannerDownloadToken != null) return;
                if (bannerShowsApkReady && pendingInstallApk != null && pendingInstallApk.exists()) {
                    requestInstallApk(pendingInstallApk);
                } else {
                    openLastDownloadedMedia();
                }
            });
        }
        if (btnOpenDownload != null) {
            btnOpenDownload.setOnClickListener(v -> {
                if (bannerDownloadToken != null) {
                    cancelActiveDownload(bannerDownloadToken);
                } else if (bannerShowsApkReady && pendingInstallApk != null && pendingInstallApk.exists()) {
                    requestInstallApk(pendingInstallApk);
                } else {
                    openLastDownloadedMedia();
                }
            });
        }
        // 启动时异步清理过期拍照缓存与旧版安装包，避免缓存目录膨胀
        downloadExecutor.execute(() -> {
            long now = System.currentTimeMillis();
            ResourcePolicy.cleanupStaleCacheFiles(
                    new File(getCacheDir(), "captures"), now, ResourcePolicy.CAPTURE_CACHE_MAX_AGE_MS);
            ResourcePolicy.cleanupStaleCacheFiles(
                    new File(getCacheDir(), "updates"), now, 0L);
        });
        pickDownloadDirLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocumentTree(), this::onDownloadDirPicked);
        installPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    File apk = pendingInstallApk;
                    if (apk != null && apk.exists() && getPackageManager().canRequestPackageInstalls()) {
                        launchApkInstaller(apk);
                    }
                });
        if (btnPickDownloadDir != null) {
            btnPickDownloadDir.setOnClickListener(v -> openDownloadDirPicker());
        }
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setOnClickListener(v -> resetDownloadDir());
        }
        View.OnClickListener updateClickListener = v -> {
            if (availableUpdate != null) {
                showUpdateDialog(availableUpdate);
            } else {
                checkForUpdates(true);
            }
        };
        teamChatController = new TeamChatController(
                this,
                findViewById(android.R.id.content),
                new TeamChatController.Host() {
                    @Override
                    public List<Account> getAccounts() {
                        return store.all();
                    }

                    @Override
                    public boolean isDarkTheme() {
                        return darkTheme;
                    }

                    @Override
                    public Context themedContext() {
                        return MainActivity.this.themedContext();
                    }

                    @Override
                    public void prepareAccountWebView(Account account, TeamChatController.WebViewCallback callback) {
                        if (account == null) {
                            callback.onReady(null);
                            return;
                        }
                        switchTo(account.id, false);
                        WebView wv = webViews.get(account.id);
                        if (wv == null) {
                            callback.onReady(null);
                            return;
                        }
                        // 页面是否可发消息由群聊控制器用就绪探测轮询判断，这里不再固定等待
                        wv.post(() -> callback.onReady(wv));
                    }

                    @Override
                    public void peekAccountWebView(Account account) {
                        if (account != null) switchTo(account.id, false);
                    }

                    @Override
                    public void onTeamConfigUpdated() {
                        refreshTeamChatBadgeUi();
                    }
                },
                teamChatStore);
        if (btnTeamChat != null) {
            btnTeamChat.setOnClickListener(v -> {
                haptic(v);
                if (drawerLayout != null && drawerContent != null) {
                    drawerLayout.closeDrawer(drawerContent);
                }
                if (teamChatController != null) teamChatController.open();
            });
        }
        refreshTeamChatBadgeUi();
        if (btnProxyNodes != null) {
            btnProxyNodes.setOnClickListener(v -> showNodePoolDialog());
        }
        refreshProxyNodesBadgeUi();
        if (btnBackup != null) {
            btnBackup.setOnClickListener(v -> showBackupDialog());
        }
        if (btnGlobalSettings != null) {
            btnGlobalSettings.setOnClickListener(v -> showGlobalSettingsDialog());
        }
        refreshGlobalSettingsBadgeUi();
        refreshDownloadDirUi();
        refreshUpdateCardUi();
        // 魔改多 AI 版跳过原仓 seekstars306/muse-launcher 的自动覆盖检查

        btnRailExpand.setOnClickListener(v -> {
            haptic(v);
            drawerLayout.openDrawer(drawerContent);
        });
        btnCollapse.setOnClickListener(v -> {
            haptic(v);
            drawerLayout.closeDrawer(drawerContent);
        });
        drawerLayout.setDrawerElevation(dp(14));
        btnThemeToggle.setOnClickListener(v -> setDarkTheme(!darkTheme, true));
        btnDrawerThemeToggle.setOnClickListener(v -> setDarkTheme(!darkTheme, true));
        btnRailAdd.setOnClickListener(v -> showAddAccountDialog());
        btnAddAccount.setOnClickListener(v -> showAddAccountDialog());
        findViewById(R.id.btnEmptyAdd).setOnClickListener(v -> showAddAccountDialog());
        btnFullscreen.setOnClickListener(v -> enterFullscreen());
        setupBackToMuseButton();
        taskBoardEnabled = store.isTaskBoardEnabled();
        railTaskWrap = findViewById(R.id.railTaskWrap);
        btnRailTasks = findViewById(R.id.btnRailTasks);
        railTaskBadge = findViewById(R.id.railTaskBadge);
        drawerTabBar = findViewById(R.id.drawerTabBar);
        tabAccounts = findViewById(R.id.tabAccounts);
        tabTasks = findViewById(R.id.tabTasks);
        accountListWrap = findViewById(R.id.accountListWrap);
        taskBoardPanel = findViewById(R.id.taskBoardPanel);
        taskBoardSummary = findViewById(R.id.taskBoardSummary);
        btnClearAllTasks = findViewById(R.id.btnClearAllTasks);
        taskBoardEmpty = findViewById(R.id.taskBoardEmpty);
        taskList = findViewById(R.id.taskList);
        if (btnRailTasks != null) {
            btnRailTasks.setOnClickListener(v -> {
                showingTaskTab = true;
                refreshTaskBoardVisibility();
                renderTaskBoard(true);
                drawerLayout.openDrawer(drawerContent);
            });
        }
        if (tabAccounts != null) {
            tabAccounts.setOnClickListener(v -> {
                showingTaskTab = false;
                refreshTaskBoardVisibility();
            });
        }
        if (tabTasks != null) {
            tabTasks.setOnClickListener(v -> {
                showingTaskTab = true;
                refreshTaskBoardVisibility();
                renderTaskBoard(true);
            });
        }
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setOnClickListener(v -> {
                if (taskBoard.clearAll() > 0) {
                    renderTaskBoard(true);
                    toast(getString(R.string.toast_task_board_cleared));
                }
            });
        }
        drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerSlide(@NonNull View drawerView, float slideOffset) {
                // 抽屉滑入时内容同步淡入，开合更顺滑
                if (drawerView == drawerContent) {
                    drawerView.setAlpha(0.35f + 0.65f * Math.min(1f, Math.max(0f, slideOffset)));
                }
            }

            @Override
            public void onDrawerClosed(@NonNull View drawerView) {
                if (drawerView != drawerContent) return;
                drawerView.setAlpha(1f);
                // 收起后撤销未完成的重命名/删除确认，下次打开是干净状态
                if (editId != -1 || confirmDelId != -1) {
                    editId = -1;
                    confirmDelId = -1;
                    renderAccounts();
                }
            }

            @Override
            public void onDrawerOpened(@NonNull View drawerView) {
                if (drawerView == drawerContent && taskBoardEnabled && showingTaskTab && taskListDirty) {
                    renderTaskBoard(true);
                }
            }
        });
        applyThemeToNativeUi();

        // 加载失败遮罩：重试按钮自动检测失效节点并故障转移，再重新加载当前账号页面
        findViewById(R.id.btnRetry).setOnClickListener(v -> {
            long curId = store.getCurrentId();
            if (currentWebView != null && curId >= 0) {
                webErrored.put((int) curId, false);
                hideErrorOverlay();
                loadStartAt.put((int) curId, SystemClock.uptimeMillis());
                Log.i("MusePerf", "load retry id=" + curId);
                Account curAcc = store.findById(curId);
                if (curAcc != null && nodePool != null
                        && !Account.NODE_MODE_PROXY.equals(curAcc.nodeMode)
                        && nodePool.list().size() > 1) {
                    ProxyNode bound = nodePool.resolveNodeForAccount(curAcc, store.all());
                    MihomoCoreManager core = MihomoCoreManager.get();
                    if (bound != null && core.isRunning()) {
                        final String oldName = bound.name;
                        final long targetId = curAcc.id;
                        final boolean isManual = Account.NODE_MODE_MANUAL.equals(curAcc.nodeMode);
                        proxyExecutor.execute(() -> {
                            Set<String> usedByOthers = new HashSet<>();
                            List<Account> all = store.all();
                            for (Account other : all) {
                                if (other.id == targetId) continue;
                                ProxyNode on = nodePool.resolveNodeForAccount(other, all);
                                if (on != null) usedByOthers.add(on.name);
                            }
                            ProxyNode healthy = core.probeAndSelectHealthyNode(oldName, nodePool, usedByOthers);
                            boolean switched = healthy != null && !healthy.name.equals(oldName);
                            if (switched) {
                                if (isManual) {
                                    curAcc.nodeName = healthy.name;
                                    store.save();
                                }
                                // 路由按账号认证分流：重算并热重载即可，其他账号的出口不受影响
                                core.syncRouting(getApplicationContext(), nodePool.list(),
                                        new ArrayList<>(store.all()), nodePool);
                            }
                            final ProxyNode finalHealthy = healthy;
                            mainHandler.post(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                if (switched && finalHealthy != null) {
                                    renderAccounts();
                                    String msg = finalHealthy.delayMs > 0
                                            ? "节点异常，已自动切换至 " + finalHealthy.name + " (" + finalHealthy.delayMs + "ms)"
                                            : "节点异常，已自动切换至 " + finalHealthy.name;
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                                }
                                if (currentWebView != null && store.getCurrentId() == targetId) {
                                    currentWebView.reload();
                                }
                            });
                        });
                        return;
                    }
                }
                currentWebView.reload();
            }
        });

        // 搜索框：输入即时按名称 + 标签过滤
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                renderAccounts();
            }
        });

        edgeSwipe.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    edgeStartX = event.getX();
                    edgeDownAt = SystemClock.uptimeMillis();
                    return true;
                case MotionEvent.ACTION_UP: {
                    float dx = event.getX() - edgeStartX;
                    boolean swipeIn = dx > dp(24);
                    boolean tap = Math.abs(dx) < dp(8)
                            && (SystemClock.uptimeMillis() - edgeDownAt) < 500;
                    if (swipeIn || tap) exitFullscreen();
                    return true;
                }
                default:
                    return true;
            }
        });

        Intent launchIntent = getIntent();
        boolean shortcutIntent = ShortcutsHelper.isShortcutIntent(launchIntent);
        boolean viaShortcut = savedInstanceState == null && handleShortcutIntent(launchIntent);

        if (!viaShortcut) {
            Long cur = store.getCurrentId();
            if (cur == null || cur < 0 || store.findById(cur) == null) {
                if (store.all().isEmpty()) {
                    renderAccounts();
                } else {
                    switchTo(store.all().get(0).id, false);
                }
            } else {
                switchTo(cur, false);
            }
        }

        // 恢复上次的全屏状态；调试 extra 优先
        if (store.isFullscreen()) enterFullscreen();

        // 调试入口：am start --ez show_drawer true / --el start_account <id> / --ez fullscreen true
        if (savedInstanceState == null && launchIntent != null && !shortcutIntent)
            handleLaunchExtras(launchIntent);
        if (shortcutIntent) consumeShortcutIntent(launchIntent);
    }

    @Override
    protected void onNewIntent(Intent launchIntent) {
        super.onNewIntent(launchIntent);
        setIntent(launchIntent);
        if (store == null || drawerLayout == null) return;
        store.reload();
        boolean shortcutIntent = ShortcutsHelper.isShortcutIntent(launchIntent);
        if (shortcutIntent) {
            handleShortcutIntent(launchIntent);
            consumeShortcutIntent(launchIntent);
        } else if (launchIntent != null) {
            handleLaunchExtras(launchIntent);
        }
    }

    /** 消费一次性启动参数，避免退出全屏/切号后重建 Activity 又重放旧快捷方式。 */
    private void consumeShortcutIntent(Intent intent) {
        Intent consumed = new Intent(intent);
        consumed.removeExtra(ShortcutsHelper.EXTRA_ACCOUNT);
        consumed.removeExtra(ShortcutsHelper.EXTRA_TOKEN);
        consumed.setAction(Intent.ACTION_MAIN);
        setIntent(consumed);
    }

    private boolean handleShortcutIntent(Intent i) {
        if (!ShortcutsHelper.isShortcutIntent(i)) return false;
        Account a = ShortcutsHelper.resolve(store, i);
        if (a == null) {
            toast(getString(R.string.toast_shortcut_invalid));
            return false;
        }
        if (!switchTo(a.id, true)) return false;
        enterFullscreen();
        return true;
    }

    private void handleLaunchExtras(Intent launchIntent) {
        // M1: 调试/自动化参数仅 debug 构建响应；release 对 intent extra 不做任何动作，
        // 避免第三方应用通过显式 intent 操纵账号配置（如改写代理）。
        if (!LaunchCommands.enabled(BuildConfig.DEBUG)) return;
        LaunchCommands cmd = LaunchCommands.fromIntent(launchIntent);
        // 先切账号（switchTo 会关抽屉），再处理全屏/主题，最后开抽屉，保证终态符合预期
        if (cmd.startAccount >= 0 && store.findById(cmd.startAccount) != null) {
            switchTo(cmd.startAccount, true);
        }
        if (cmd.hasDarkTheme) {
            setDarkTheme(cmd.darkTheme, false);
        }
        if (cmd.hasFullscreen) {
            if (cmd.fullscreen) {
                enterFullscreen();
            } else {
                exitFullscreen();
            }
        }
        if (cmd.showDrawer) {
            drawerLayout.openDrawer(drawerContent);
        }
        if (cmd.hasOpenConfig) {
            long cfgId = cmd.openConfigId >= 0 ? cmd.openConfigId : store.getCurrentId();
            if (cfgId >= 0) {
                openConfig(cfgId, cmd.proxyPreset, cmd.proxyAutoTest, cmd.proxySave);
            }
        }
        if (launchIntent != null && launchIntent.getBooleanExtra("preview_update_dialog", false)) {
            AppUpdateHelper.ReleaseInfo sample = new AppUpdateHelper.ReleaseInfo(
                    "v1.4", "1.4", "Muse Launcher v1.4",
                    "• 新增：应用内一键检查更新与代理下载安装\n• 新增：可配置自定义下载目录与悬浮实时进度卡\n• 新增：长按图片保存、顶部渐变加载条与视频真全屏\n• 优化：后台延迟回收与 R8 精简（安装包缩至 1.4 MB）",
                    AppUpdateHelper.RELEASES_WEB_URL, "muse-launcher-v1.4.apk", 1450000L,
                    AppUpdateHelper.RELEASES_WEB_URL);
            availableUpdate = sample;
            refreshUpdateCardUi();
            mainHandler.postDelayed(() -> showUpdateDialog(sample), 300L);
        }
        if (launchIntent != null && launchIntent.getBooleanExtra("preview_context_menu", false)) {
            mainHandler.postDelayed(() -> {
                if (currentWebView != null) {
                    showWebContextMenu(currentWebView, store.getCurrentId(),
                            "https://cdn.muse.ai/assets/generated_poster_2026.png",
                            "https://muse.ai/space/demo");
                }
            }, 300L);
        }
        if (cmd.searchQuery != null) {
            searchInput.setText(cmd.searchQuery);
        }
        if (cmd.dumpAuth) {
            dumpAuthState();
        }
        if (cmd.addAccount) {
            addAccount();
        }
        if (cmd.hasDelAccount && cmd.delAccountId >= 0 && store.findById(cmd.delAccountId) != null) {
            deleteAccount(cmd.delAccountId);
        }
    }

    private void dumpAuthState() {
        for (Account a : store.all()) {
            Profile p = profileStore.getProfile(profileName(a.id));
            String cookies = null;
            try {
                cookies = p != null ? p.getCookieManager().getCookie(a.effectiveUrl()) : null;
            } catch (Exception ignored) {
            }
            Log.i("MuseAuth", "acct=" + a.id + " name=" + a.name
                    + " cookies=" + cookieNames(cookies));
            WebView wv = webViews.get(a.id);
            if (wv != null) {
                wv.evaluateJavascript(
                        "(function(){try{return 'LS:'+(Object.keys(localStorage).join(',')||'-')"
                                + "+'|CK:'+document.cookie}catch(e){return 'ERR:'+e}})()",
                        v -> Log.i("MuseAuth", "acct=" + a.id + " js=" + v));
            } else {
                Log.i("MuseAuth", "acct=" + a.id + " js=<no webview>");
            }
        }
    }

    private static String cookieNames(String header) {
        if (header == null) return "null";
        StringBuilder sb = new StringBuilder("[");
        for (String c : header.split(";")) {
            c = c.trim();
            int eq = c.indexOf('=');
            sb.append(eq > 0 ? c.substring(0, eq) : c).append(' ');
        }
        return sb.append(']').toString();
    }

    // ---------- 日夜模式切换（侧栏 + Muse 网页同步） ----------

    private Configuration nightModeConfiguration() {
        Configuration cfg = new Configuration(getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (darkTheme ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return cfg;
    }

    /** 基于当前日夜模式缓存显式配置上下文，避免每次 renderAccounts 重复分配 Context/Resources */
    private Context themedContext() {
        if (cachedThemedContext == null) {
            cachedThemedContext = createConfigurationContext(nightModeConfiguration());
        }
        return cachedThemedContext;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        cachedThemedContext = null;
    }

    private void setDarkTheme(boolean dark, boolean showToast) {
        if (darkTheme == dark) return;
        darkTheme = dark;
        cachedThemedContext = null;
        store.setDarkTheme(dark);
        AppCompatDelegate.setDefaultNightMode(
                dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        applyThemeToNativeUi();
        syncThemeToAllWebViews();
        if (showToast) {
            toast(getString(dark ? R.string.toast_theme_dark : R.string.toast_theme_light));
        }
    }

    /** 设置卡片里的开关按钮：开启为蓝底白字，关闭为灰色，并同步说明文字。 */
    private void styleToggleCard(TextView btn, TextView sub, boolean on, int subOn, int subOff) {
        Context cardCtx = themedContext();
        if (sub != null) sub.setText(on ? subOn : subOff);
        if (btn == null) return;
        btn.setText(on ? R.string.gs_state_on : R.string.gs_state_off);
        btn.setBackground(ContextCompat.getDrawable(cardCtx, on ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btn.setTextColor(on ? 0xFFFFFFFF : ContextCompat.getColor(cardCtx, R.color.btn_gray_text));
    }

    private void showGlobalSettingsDialog() {
        if (isFinishing() || isDestroyed()) return;
        if (globalSettingsDialog != null && globalSettingsDialog.isShowing()) {
            try { globalSettingsDialog.dismiss(); } catch (Exception ignored) {}
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_global_settings, null);
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min((int) (getResources().getDisplayMetrics().widthPixels * 0.90f), dp(420));
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        TextView gsThemeSub = content.findViewById(R.id.gsThemeSub);
        TextView gsBtnTheme = content.findViewById(R.id.gsBtnTheme);
        TextView gsLangSub = content.findViewById(R.id.gsLangSub);
        TextView gsBtnLangSystem = content.findViewById(R.id.gsBtnLangSystem);
        TextView gsBtnLangZh = content.findViewById(R.id.gsBtnLangZh);
        TextView gsBtnLangEn = content.findViewById(R.id.gsBtnLangEn);
        TextView gsAutoApproveBadge = content.findViewById(R.id.gsAutoApproveBadge);
        android.widget.RadioGroup gsGroup = content.findViewById(R.id.gsAutoApproveGroup);
        TextView gsDownloadPath = content.findViewById(R.id.gsDownloadPath);
        TextView gsBtnResetDir = content.findViewById(R.id.gsBtnResetDir);
        TextView gsBtnPickDir = content.findViewById(R.id.gsBtnPickDir);
        TextView gsUpdateSub = content.findViewById(R.id.gsUpdateSub);
        TextView gsBtnCheckUpdate = content.findViewById(R.id.gsBtnCheckUpdate);
        TextView gsBtnClose = content.findViewById(R.id.gsBtnClose);

        // 同步主题文案
        if (gsThemeSub != null) {
            gsThemeSub.setText(darkTheme ? R.string.gs_theme_sub_dark : R.string.gs_theme_sub_light);
        }
        if (gsBtnTheme != null) {
            gsBtnTheme.setText(darkTheme ? R.string.gs_theme_btn_to_light : R.string.gs_theme_btn_to_dark);
            gsBtnTheme.setOnClickListener(v -> {
                setDarkTheme(!darkTheme, true);
                dialog.dismiss();
                showGlobalSettingsDialog();
            });
        }

        // 同步界面语言
        String curLang = store.getLanguage();
        if (gsLangSub != null) {
            gsLangSub.setText(LocaleHelper.LANG_ZH.equals(curLang) ? R.string.gs_lang_sub_zh
                    : LocaleHelper.LANG_EN.equals(curLang) ? R.string.gs_lang_sub_en
                    : R.string.gs_lang_sub_system);
        }
        Runnable refreshLangButtons = () -> {
            String active = store.getLanguage();
            Context cardCtx = themedContext();
            styleLangButton(cardCtx, gsBtnLangSystem, LocaleHelper.LANG_SYSTEM.equals(active));
            styleLangButton(cardCtx, gsBtnLangZh, LocaleHelper.LANG_ZH.equals(active));
            styleLangButton(cardCtx, gsBtnLangEn, LocaleHelper.LANG_EN.equals(active));
        };
        refreshLangButtons.run();
        View.OnClickListener langClick = v -> {
            String chosen = v == gsBtnLangZh ? LocaleHelper.LANG_ZH
                    : v == gsBtnLangEn ? LocaleHelper.LANG_EN
                    : LocaleHelper.LANG_SYSTEM;
            if (chosen.equals(store.getLanguage())) return;
            store.setLanguage(chosen);
            dialog.dismiss();
            boolean changed = LocaleHelper.applyLanguage(chosen);
            if (!changed) {
                toast(getString(R.string.toast_language_changed));
            }
        };
        if (gsBtnLangSystem != null) gsBtnLangSystem.setOnClickListener(langClick);
        if (gsBtnLangZh != null) gsBtnLangZh.setOnClickListener(langClick);
        if (gsBtnLangEn != null) gsBtnLangEn.setOnClickListener(langClick);

        // 同步自动审批分级
        final boolean[] suppress = { true };
        int checkId = autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND ? R.id.gsRbL3
                : autoApproveLevel == AutoApproveHelper.LEVEL_MULTI_ACCOUNT ? R.id.gsRbL2
                : autoApproveLevel == AutoApproveHelper.LEVEL_FOREGROUND ? R.id.gsRbL1
                : R.id.gsRbL0;
        if (gsGroup != null) gsGroup.check(checkId);
        if (gsAutoApproveBadge != null) {
            gsAutoApproveBadge.setText(autoApproveLevel == AutoApproveHelper.LEVEL_OFF
                    ? getString(R.string.gs_auto_approve_off)
                    : "L" + autoApproveLevel + " · " + autoApproveLevelShortName(autoApproveLevel));
        }
        suppress[0] = false;
        if (gsGroup != null) {
            gsGroup.setOnCheckedChangeListener((group, checkedId) -> {
                if (suppress[0]) return;
                int chosen = checkedId == R.id.gsRbL3 ? AutoApproveHelper.LEVEL_FULL_BACKGROUND
                        : checkedId == R.id.gsRbL2 ? AutoApproveHelper.LEVEL_MULTI_ACCOUNT
                        : checkedId == R.id.gsRbL1 ? AutoApproveHelper.LEVEL_FOREGROUND
                        : AutoApproveHelper.LEVEL_OFF;
                if (chosen == autoApproveLevel) return;
                if (autoApproveLevel == AutoApproveHelper.LEVEL_OFF && chosen > AutoApproveHelper.LEVEL_OFF) {
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.gs_auto_approve_confirm_title)
                            .setMessage(getString(R.string.gs_auto_approve_confirm_msg,
                                    chosen, autoApproveLevelShortName(chosen)))
                            .setNegativeButton(R.string.btn_cancel, (d, w) -> {
                                suppress[0] = true;
                                group.check(R.id.gsRbL0);
                                suppress[0] = false;
                            })
                            .setPositiveButton(R.string.gs_auto_approve_confirm_ok, (d, w) -> {
                                setAutoApproveLevel(chosen);
                                if (gsAutoApproveBadge != null) {
                                    gsAutoApproveBadge.setText("L" + chosen + " · " + autoApproveLevelShortName(chosen));
                                }
                            })
                            .show();
                } else {
                    setAutoApproveLevel(chosen);
                    if (gsAutoApproveBadge != null) {
                        gsAutoApproveBadge.setText(chosen == AutoApproveHelper.LEVEL_OFF
                                ? getString(R.string.gs_auto_approve_off)
                                : "L" + chosen + " · " + autoApproveLevelShortName(chosen));
                    }
                }
            });
        }

        // 主任务面板（跨账号简报，默认关闭）
        TextView gsTaskBoardSub = content.findViewById(R.id.gsTaskBoardSub);
        TextView gsBtnTaskBoard = content.findViewById(R.id.gsBtnTaskBoard);
        Runnable refreshTaskBoardCard = () -> {
            Context cardCtx = themedContext();
            if (taskBoardEnabled) {
                if (gsTaskBoardSub != null) {
                    gsTaskBoardSub.setText(R.string.gs_task_board_sub_on);
                }
                if (gsBtnTaskBoard != null) {
                    gsBtnTaskBoard.setText(R.string.gs_state_on);
                    gsBtnTaskBoard.setBackground(ContextCompat.getDrawable(cardCtx, R.drawable.bg_blue_btn));
                    gsBtnTaskBoard.setTextColor(0xFFFFFFFF);
                }
            } else {
                if (gsTaskBoardSub != null) {
                    gsTaskBoardSub.setText(R.string.gs_task_board_sub_off);
                }
                if (gsBtnTaskBoard != null) {
                    gsBtnTaskBoard.setText(R.string.gs_state_off);
                    gsBtnTaskBoard.setBackground(ContextCompat.getDrawable(cardCtx, R.drawable.bg_editbtn));
                    gsBtnTaskBoard.setTextColor(ContextCompat.getColor(cardCtx, R.color.btn_gray_text));
                }
            }
        };
        refreshTaskBoardCard.run();
        if (gsBtnTaskBoard != null) {
            gsBtnTaskBoard.setOnClickListener(v -> {
                setTaskBoardEnabled(!taskBoardEnabled);
                refreshTaskBoardCard.run();
            });
        }

        // 代理隐私：WebRTC 防泄露 / 后台保持运行
        TextView gsBtnWebRtc = content.findViewById(R.id.gsBtnWebRtc);
        TextView gsWebRtcSub = content.findViewById(R.id.gsWebRtcSub);
        TextView gsBtnKeepAlive = content.findViewById(R.id.gsBtnKeepAlive);
        TextView gsKeepAliveSub = content.findViewById(R.id.gsKeepAliveSub);
        Runnable refreshProxyCards = () -> {
            styleToggleCard(gsBtnWebRtc, gsWebRtcSub, store.isWebRtcGuardEnabled(),
                    R.string.gs_webrtc_sub_on, R.string.gs_webrtc_sub_off);
            styleToggleCard(gsBtnKeepAlive, gsKeepAliveSub, store.isKeepAliveEnabled(),
                    R.string.gs_keepalive_sub_on, R.string.gs_keepalive_sub_off);
        };
        refreshProxyCards.run();
        if (gsBtnWebRtc != null) {
            gsBtnWebRtc.setOnClickListener(v -> {
                store.setWebRtcGuardEnabled(!store.isWebRtcGuardEnabled());
                for (Map.Entry<Long, WebView> e : webViews.snapshot().entrySet()) {
                    applyRtcGuard(e.getKey(), e.getValue());
                }
                refreshProxyCards.run();
            });
        }
        if (gsBtnKeepAlive != null) {
            gsBtnKeepAlive.setOnClickListener(v -> {
                store.setKeepAliveEnabled(!store.isKeepAliveEnabled());
                updateKeepAlive();
                refreshProxyCards.run();
            });
        }

        // 同步下载目录
        String treeUri = store.getDownloadTreeUri();
        boolean hasCustomDir = treeUri != null && !treeUri.isEmpty();
        if (gsDownloadPath != null) {
            gsDownloadPath.setText(hasCustomDir
                    ? MediaDownloadHelper.formatTreeUriDisplay(treeUri)
                    : getString(R.string.drawer_download_dir_default));
        }
        if (gsBtnResetDir != null) {
            gsBtnResetDir.setVisibility(hasCustomDir ? View.VISIBLE : View.GONE);
            gsBtnResetDir.setOnClickListener(v -> {
                resetDownloadDir();
                if (gsDownloadPath != null) gsDownloadPath.setText(R.string.drawer_download_dir_default);
                gsBtnResetDir.setVisibility(View.GONE);
            });
        }
        if (gsBtnPickDir != null) {
            gsBtnPickDir.setOnClickListener(v -> {
                dialog.dismiss();
                openDownloadDirPicker();
            });
        }

        // 同步版本更新
        if (gsUpdateSub != null) {
            gsUpdateSub.setText(availableUpdate != null
                    ? getString(R.string.drawer_update_available, availableUpdate.versionName)
                    : getString(R.string.drawer_update_current, BuildConfig.VERSION_NAME));
        }
        if (gsBtnCheckUpdate != null) {
            if (availableUpdate != null) {
                gsBtnCheckUpdate.setText(R.string.drawer_update_go);
                gsBtnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn_ok));
                gsBtnCheckUpdate.setTextColor(Color.WHITE);
            }
            gsBtnCheckUpdate.setOnClickListener(v -> {
                dialog.dismiss();
                if (availableUpdate != null) showUpdateDialog(availableUpdate);
                else checkForUpdates(true);
            });
        }

        if (gsBtnClose != null) gsBtnClose.setOnClickListener(v -> dialog.dismiss());
        globalSettingsDialog = dialog;
        dialog.show();
    }

    private boolean shouldKeepInactiveWebViewAlive(long accountId) {
        return autoApproveLevel >= AutoApproveHelper.LEVEL_MULTI_ACCOUNT
                || (taskBoardEnabled && taskBoard.hasRunningTask(accountId));
    }

    private void setAutoApproveLevel(int level) {
        int clamped = AutoApproveHelper.clampLevel(level);
        autoApproveLevel = clamped;
        store.setAutoApproveLevel(clamped);
        refreshGlobalSettingsBadgeUi();
        String js = AutoApproveHelper.buildSyncScript(clamped);
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long accId = en.getKey();
            WebView wv = en.getValue();
            if (wv == null) continue;
            if (wv != currentWebView) {
                boolean keepAlive = shouldKeepInactiveWebViewAlive(accId);
                wv.setVisibility(keepAlive ? View.INVISIBLE : View.GONE);
                if (keepAlive) wv.onResume();
                else wv.onPause();
            }
            if (wv.getUrl() == null || MuseUrlHelper.isMusePage(wv.getUrl())) {
                wv.evaluateJavascript(js, null);
            }
        }
        if (clamped == AutoApproveHelper.LEVEL_OFF) {
            toast(getString(R.string.toast_auto_approve_off));
        } else {
            toast(getString(R.string.toast_auto_approve_set, clamped, autoApproveLevelShortName(clamped)));
        }
    }

    private void styleLangButton(Context ctx, TextView btn, boolean selected) {
        if (btn == null) return;
        btn.setBackground(ContextCompat.getDrawable(ctx, selected ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btn.setTextColor(selected ? 0xFFFFFFFF : ContextCompat.getColor(ctx, R.color.btn_gray_text));
    }

    private String autoApproveLevelShortName(int level) {
        switch (AutoApproveHelper.clampLevel(level)) {
            case AutoApproveHelper.LEVEL_FOREGROUND:
                return getString(R.string.gs_auto_approve_short_l1);
            case AutoApproveHelper.LEVEL_MULTI_ACCOUNT:
                return getString(R.string.gs_auto_approve_short_l2);
            case AutoApproveHelper.LEVEL_FULL_BACKGROUND:
                return getString(R.string.gs_auto_approve_short_l3);
            default:
                return getString(R.string.gs_auto_approve_short_l0);
        }
    }

    private String localizeTaskText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        switch (raw) {
            case "新对话任务":
                return getString(R.string.task_default_title_new);
            case "重新生成任务":
                return getString(R.string.task_default_title_regen);
            case "等待审批":
                return getString(R.string.task_default_title_waiting);
            case "正在生成回复…":
                return getString(R.string.task_default_summary_generating);
            case "等待审核确认":
                return getString(R.string.task_default_summary_waiting);
            case "回复已完成":
                return getString(R.string.task_default_summary_done);
            case "页面已休眠回收，点击查看最新状态":
                return getString(R.string.task_default_summary_evicted);
            default:
                return raw;
        }
    }

    private void setTaskBoardEnabled(boolean enabled) {
        if (taskBoardEnabled == enabled) return;
        taskBoardEnabled = enabled;
        store.setTaskBoardEnabled(enabled);
        if (!enabled) {
            showingTaskTab = false;
            taskBoard.clearAll();
        }
        String js = TaskProbeHelper.buildSyncScript(enabled);
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long accId = en.getKey();
            WebView wv = en.getValue();
            if (wv == null) continue;
            if (wv != currentWebView && !shouldKeepInactiveWebViewAlive(accId)) {
                wv.setVisibility(View.GONE);
                wv.onPause();
            }
            if (wv.getUrl() == null || MuseUrlHelper.isMusePage(wv.getUrl())) {
                wv.evaluateJavascript(js, null);
            }
        }
        refreshTaskBoardVisibility();
        renderTaskBoard();
        refreshGlobalSettingsBadgeUi();
        toast(getString(enabled ? R.string.toast_task_board_on : R.string.toast_task_board_off));
    }

    private void refreshGlobalSettingsBadgeUi() {
        if (globalSettingsBadge == null) return;
        if (autoApproveLevel > AutoApproveHelper.LEVEL_OFF && taskBoardEnabled) {
            globalSettingsBadge.setText(getString(R.string.gs_badge_both, autoApproveLevel));
            globalSettingsBadge.setVisibility(View.VISIBLE);
        } else if (autoApproveLevel > AutoApproveHelper.LEVEL_OFF) {
            globalSettingsBadge.setText(getString(R.string.gs_badge_approve, autoApproveLevel));
            globalSettingsBadge.setVisibility(View.VISIBLE);
        } else if (taskBoardEnabled) {
            globalSettingsBadge.setText(R.string.gs_badge_task);
            globalSettingsBadge.setVisibility(View.VISIBLE);
        } else {
            globalSettingsBadge.setVisibility(View.GONE);
        }
    }

    private void applyThemeToNativeUi() {
        Context tc = themedContext();
        int bg = ContextCompat.getColor(tc, R.color.bg);
        int chatBg = ContextCompat.getColor(tc, R.color.chat_bg);
        int railBg = ContextCompat.getColor(tc, R.color.rail_bg);
        int drawerBg = ContextCompat.getColor(tc, R.color.drawer_bg);
        int splashBg = ContextCompat.getColor(tc, R.color.splash_bg);
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int textDim = ContextCompat.getColor(tc, R.color.text_dim);
        int iconPrimary = ContextCompat.getColor(tc, R.color.icon_primary);
        int iconSearch = ContextCompat.getColor(tc, R.color.icon_search);
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int fabText = ContextCompat.getColor(tc, R.color.fab_text);

        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(bg);
            window.setNavigationBarColor(bg);
            WindowInsetsControllerCompat insets =
                    WindowCompat.getInsetsController(window, window.getDecorView());
            if (insets != null) {
                insets.setAppearanceLightStatusBars(!darkTheme);
                insets.setAppearanceLightNavigationBars(!darkTheme);
            }
        }

        if (rootFrame != null) rootFrame.setBackgroundColor(bg);
        if (drawerLayout != null) drawerLayout.setBackgroundColor(bg);
        if (rail != null) rail.setBackgroundColor(railBg);
        if (drawerContent != null) drawerContent.setBackgroundColor(drawerBg);
        if (mainContentArea != null) mainContentArea.setBackgroundColor(chatBg);
        if (webContainer != null) webContainer.setBackgroundColor(chatBg);
        if (emptyState != null) emptyState.setBackgroundColor(chatBg);
        if (errorOverlay != null) errorOverlay.setBackgroundColor(chatBg);
        if (splash != null) splash.setBackgroundColor(splashBg);

        int toggleIcon = darkTheme ? R.drawable.ic_sun : R.drawable.ic_moon;
        String toggleCd = getString(darkTheme ? R.string.cd_theme_to_light : R.string.cd_theme_to_dark);
        ColorStateList iconPrimaryTint = ColorStateList.valueOf(iconPrimary);
        ColorStateList iconSearchTint = ColorStateList.valueOf(iconSearch);
        ColorStateList blueTint = ColorStateList.valueOf(blue);

        if (btnRailExpand != null) {
            btnRailExpand.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnRailExpand.setImageTintList(iconPrimaryTint);
        }
        if (btnThemeToggle != null) {
            btnThemeToggle.setImageResource(toggleIcon);
            btnThemeToggle.setContentDescription(toggleCd);
            btnThemeToggle.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnThemeToggle.setImageTintList(iconPrimaryTint);
        }
        if (btnFullscreen != null) {
            btnFullscreen.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnFullscreen.setImageTintList(iconPrimaryTint);
        }
        if (btnRailAdd != null) {
            btnRailAdd.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_add));
            btnRailAdd.setImageTintList(blueTint);
        }
        if (btnDrawerThemeToggle != null) {
            btnDrawerThemeToggle.setImageResource(toggleIcon);
            btnDrawerThemeToggle.setContentDescription(toggleCd);
            btnDrawerThemeToggle.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnDrawerThemeToggle.setImageTintList(iconPrimaryTint);
        }
        if (btnCollapse != null) {
            btnCollapse.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnCollapse.setImageTintList(iconPrimaryTint);
        }
        if (drawerTitle != null) drawerTitle.setTextColor(textPrimary);
        if (accCount != null) accCount.setTextColor(textMuted);
        if (searchBox != null) searchBox.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_search));
        if (searchIcon != null) searchIcon.setImageTintList(iconSearchTint);
        if (searchInput != null) {
            searchInput.setTextColor(textPrimary);
            searchInput.setHintTextColor(textDim);
        }
        if (drawerEmpty instanceof TextView) ((TextView) drawerEmpty).setTextColor(textMuted);
        if (btnAddAccount != null) {
            btnAddAccount.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_addcard));
        }
        if (addPlusIcon != null) addPlusIcon.setImageTintList(blueTint);
        if (addAccountTitle != null) addAccountTitle.setTextColor(textPrimary);
        if (addAccountSub != null) addAccountSub.setTextColor(textMuted);
        if (shieldIcon != null) shieldIcon.setImageTintList(iconSearchTint);
        if (drawerFootnote != null) drawerFootnote.setTextColor(textMuted);

        if (emptyTile != null) emptyTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (emptyTitle != null) emptyTitle.setTextColor(textPrimary);
        if (emptySub != null) emptySub.setTextColor(textMuted);
        if (splashTile != null) splashTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (splashName != null) splashName.setTextColor(textPrimary);
        if (splashSub != null) splashSub.setTextColor(textMuted);
        if (errorTile != null) errorTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (errorTitle != null) errorTitle.setTextColor(textPrimary);
        if (errorMsg != null) errorMsg.setTextColor(textMuted);
        if (errorHint != null) errorHint.setTextColor(textMuted);

        if (btnBackToMuse != null) {
            btnBackToMuse.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_fab_muse));
        }
        if (iconBackToMuse != null) iconBackToMuse.setImageTintList(blueTint);
        if (textBackToMuse != null) textBackToMuse.setTextColor(fabText);
        if (downloadBanner != null) {
            downloadBanner.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_banner));
        }
        if (textDownloadTitle != null) textDownloadTitle.setTextColor(fabText);
        if (textDownloadSaved != null) textDownloadSaved.setTextColor(textMuted);
        if (downloadProgressBar != null) {
            downloadProgressBar.setProgressDrawable(
                    ContextCompat.getDrawable(tc, R.drawable.bg_download_progress));
        }
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        if (downloadBadge != null && downloadBadgeIcon != null) {
            boolean active = bannerDownloadToken != null;
            downloadBadge.setBackground(ContextCompat.getDrawable(tc,
                    active ? R.drawable.bg_download_badge_active : R.drawable.bg_download_badge_done));
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(active ? blue : Color.WHITE));
        }
        if (btnOpenDownload != null) {
            boolean active = bannerDownloadToken != null;
            btnOpenDownload.setBackground(ContextCompat.getDrawable(tc,
                    active ? R.drawable.bg_pill_btn_muted : R.drawable.bg_pill_btn_primary));
            btnOpenDownload.setTextColor(active ? btnGrayText : Color.WHITE);
        }
        View bottomDivider = findViewById(R.id.drawerBottomDivider);
        if (bottomDivider != null) {
            bottomDivider.setBackgroundColor(ContextCompat.getColor(tc, R.color.line));
        }
        if (btnTeamChat != null) {
            btnTeamChat.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (teamChatIcon != null) teamChatIcon.setImageTintList(ColorStateList.valueOf(blue));
        if (teamChatEntryTitle != null) teamChatEntryTitle.setTextColor(textPrimary);
        if (teamChatBadge != null) teamChatBadge.setTextColor(blue);
        if (teamChatController != null) teamChatController.applyTheme();
        refreshTeamChatBadgeUi();
        if (btnProxyNodes != null) {
            btnProxyNodes.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (proxyNodesIcon != null) proxyNodesIcon.setImageTintList(ColorStateList.valueOf(blue));
        if (proxyNodesTitle != null) proxyNodesTitle.setTextColor(textPrimary);
        if (proxyNodesBadge != null) proxyNodesBadge.setTextColor(blue);
        refreshProxyNodesBadgeUi();
        if (btnBackup != null) {
            btnBackup.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (backupIcon != null) backupIcon.setImageTintList(ColorStateList.valueOf(blue));
        if (backupTitle != null) backupTitle.setTextColor(textPrimary);
        if (btnGlobalSettings != null) {
            btnGlobalSettings.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (globalSettingsIcon != null) globalSettingsIcon.setImageTintList(ColorStateList.valueOf(textMuted));
        if (globalSettingsTitle != null) globalSettingsTitle.setTextColor(textPrimary);
        if (globalSettingsBadge != null) globalSettingsBadge.setTextColor(blue);
        refreshGlobalSettingsBadgeUi();
        if (downloadDirCard != null) {
            downloadDirCard.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (downloadDirTitle != null) downloadDirTitle.setTextColor(textPrimary);
        if (downloadDirPath != null) downloadDirPath.setTextColor(textMuted);
        if (btnPickDownloadDir != null) {
            btnPickDownloadDir.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnPickDownloadDir.setTextColor(btnGrayText);
        }
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnResetDownloadDir.setTextColor(btnGrayText);
        }
        if (btnRailTasks != null) {
            btnRailTasks.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnRailTasks.setImageTintList(ColorStateList.valueOf(iconPrimary));
        }
        if (taskBoardSummary != null) taskBoardSummary.setTextColor(textMuted);
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnClearAllTasks.setTextColor(btnGrayText);
        }
        if (taskBoardEmpty != null) taskBoardEmpty.setTextColor(textMuted);
        refreshTaskBoardVisibility();
        renderTaskBoard();
        refreshUpdateCardUi();

        renderAccounts();
    }

    private void syncThemeCookie(long accountId) {
        if (profileStore == null) return;
        Account acc = store != null ? store.findById(accountId) : null;
        if (acc != null && !acc.isMuse()) return;
        try {
            Profile p = profileStore.getProfile(profileName(accountId));
            if (p == null) return;
            CookieManager cm = p.getCookieManager();
            String existing = cm.getCookie(START_URL);
            cm.setCookie(START_URL, ThemeCookieHelper.buildClearHostThemeCookieHeader());
            cm.setCookie(START_URL, ThemeCookieHelper.buildThemeCookieHeader(existing, darkTheme));
            cm.flush();
        } catch (Exception ignored) {
        }
    }

    private void syncThemeToAllWebViews() {
        Configuration cfg = nightModeConfiguration();
        int chatBg = ContextCompat.getColor(themedContext(), R.color.chat_bg);
        String js = ThemeCookieHelper.buildDomThemeSyncScript(darkTheme);
        // 仅同步当前存活 WebView 的 Cookie 与 DOM（休眠账号打开时会自动同步主题 Cookie，免主线程全量刷盘）
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            syncThemeCookie(entry.getKey());
            WebView wv = entry.getValue();
            if (wv == null) continue;
            wv.setBackgroundColor(chatBg);
            wv.invalidate();
            try {
                wv.dispatchConfigurationChanged(cfg);
            } catch (Exception ignored) {
            }
            String url = wv.getUrl();
            if (url == null || MuseUrlHelper.isMusePage(url)) {
                wv.evaluateJavascript(js, null);
            }
        }
    }

    // ---------- 外部页面悬浮返回 Muse 按钮 ----------

    private void setupBackToMuseButton() {
        if (btnBackToMuse == null) return;
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        btnBackToMuse.setOnClickListener(v -> returnToMuse());
        btnBackToMuse.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    fabDownRawX = event.getRawX();
                    fabDownRawY = event.getRawY();
                    fabStartTransX = v.getTranslationX();
                    fabStartTransY = v.getTranslationY();
                    fabDragging = false;
                    v.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - fabDownRawX;
                    float dy = event.getRawY() - fabDownRawY;
                    if (!fabDragging && Math.hypot(dx, dy) > touchSlop) {
                        fabDragging = true;
                        v.setPressed(false);
                    }
                    if (fabDragging && mainContentArea != null) {
                        float nextX = fabStartTransX + dx;
                        float nextY = fabStartTransY + dy;
                        int margin = dp(8);
                        float minTransX = -(v.getLeft() - margin);
                        float maxTransX = (mainContentArea.getWidth() - v.getRight()) - margin;
                        float minTransY = -(v.getTop() - margin);
                        float maxTransY = (mainContentArea.getHeight() - v.getBottom()) - margin;
                        if (minTransX > maxTransX) {
                            float tmp = minTransX;
                            minTransX = maxTransX;
                            maxTransX = tmp;
                        }
                        if (minTransY > maxTransY) {
                            float tmp = minTransY;
                            minTransY = maxTransY;
                            maxTransY = tmp;
                        }
                        v.setTranslationX(Math.max(minTransX, Math.min(maxTransX, nextX)));
                        v.setTranslationY(Math.max(minTransY, Math.min(maxTransY, nextY)));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    v.setPressed(false);
                    if (!fabDragging) {
                        v.performClick();
                    }
                    fabDragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    fabDragging = false;
                    return true;
                default:
                    return false;
            }
        });
    }

    private void updateBackToMuseButton() {
        if (btnBackToMuse == null) return;
        Account cur = store != null ? store.findById(store.getCurrentId()) : null;
        String accountUrl = cur != null ? cur.effectiveUrl() : START_URL;
        String url = currentWebView != null ? currentWebView.getUrl() : null;
        boolean show = currentWebView != null
                && !store.all().isEmpty()
                && MuseUrlHelper.isExternalPage(url, accountUrl);
        if (show && textBackToMuse != null && cur != null) {
            textBackToMuse.setText(getString(R.string.btn_back_to_site_fmt, cur.siteLabel()));
        }
        btnBackToMuse.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void returnToMuse() {
        if (currentWebView == null) return;
        long curId = store.getCurrentId();
        Account cur = store.findById(curId);
        String accountUrl = cur != null ? cur.effectiveUrl() : START_URL;
        if (curId >= 0) webErrored.put((int) curId, false);
        hideErrorOverlay();

        WebBackForwardList list = currentWebView.copyBackForwardList();
        int step = 0;
        if (list != null && list.getSize() > 0) {
            List<String> urls = new ArrayList<>(list.getSize());
            for (int i = 0; i < list.getSize(); i++) {
                WebHistoryItem item = list.getItemAtIndex(i);
                urls.add(item != null ? item.getUrl() : null);
            }
            step = MuseUrlHelper.findLastSiteHistoryStep(urls, list.getCurrentIndex(), accountUrl);
        }
        if (step < 0 && currentWebView.canGoBackOrForward(step)) {
            currentWebView.goBackOrForward(step);
        } else {
            currentWebView.loadUrl(accountUrl);
        }
        btnBackToMuse.setVisibility(View.GONE);
    }

    // ---------- 全屏模式 ----------

    private void enterFullscreen() {
        if (fullscreen) return;
        fullscreen = true;
        store.setFullscreen(true);
        rail.setVisibility(View.GONE);
        edgeSwipe.setVisibility(View.VISIBLE);
        // 锁定抽屉，避免左缘手势先被抽屉拦截
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        drawerLayout.closeDrawer(drawerContent);
    }

    private void exitFullscreen() {
        if (!fullscreen) return;
        fullscreen = false;
        store.setFullscreen(false);
        rail.setVisibility(View.VISIBLE);
        edgeSwipe.setVisibility(View.GONE);
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED);
    }

    // ---------- WebView（每账号独立实例） ----------

    /** WebView 底色跟随当前主题表面色，页面首帧绘制前不露白（夜间模式切换账号不闪白） */
    private void applyWebViewSurfaceColor(WebView wv) {
        if (wv == null) return;
        wv.setBackgroundColor(ContextCompat.getColor(themedContext(), R.color.chat_bg));
    }

    private WebView getOrCreateWebView(final Account a) {
        WebView wv = webViews.get(a.id);
        if (wv != null) return wv;

        wv = new WebView(this);
        wv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        applyWebViewSurfaceColor(wv);

        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        // 支持 window.open / target="_blank"（空间与外链打开依赖）
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        // 允许语音通话与空间媒体直接播放，不被自动播放策略拦截
        s.setMediaPlaybackRequiresUserGesture(false);
        // muse.ai 原生支持日夜主题，禁用算法强行反色避免画面发灰/失真
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, false);
        }
        // 去掉 WebView 标识（; wv / Version/4.0），否则 muse.ai 会把页面重定向到 Play 商店
        String ua = s.getUserAgentString();
        if (ua != null) {
            String chromeUa = ua.replace("; wv", "");
            chromeUa = chromeUa.replaceAll("\\s*Version/[\\d.]+", "");
            s.setUserAgentString(chromeUa);
        }

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (webErrored.get((int) a.id, false)) {
                    // 新一次加载开始：清错误标记，失败会由 onReceivedError 重新置位
                    webErrored.put((int) a.id, false);
                }
                if (a.id == store.getCurrentId()) {
                    updateBackToMuseButton();
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (a.id == store.getCurrentId()) {
                    updateBackToMuseButton();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                webLoaded.put((int) a.id, true);
                Long st = loadStartAt.get((int) a.id);
                if (st != null) {
                    Log.i("MusePerf", "load end id=" + a.id + " cost="
                            + (SystemClock.uptimeMillis() - st) + "ms errored="
                            + webErrored.get((int) a.id, false));
                    loadStartAt.remove((int) a.id);
                }
                if (MuseUrlHelper.isMusePage(url)) {
                    view.evaluateJavascript(ThemeCookieHelper.buildDomThemeSyncScript(darkTheme), null);
                    if (autoApproveLevel > AutoApproveHelper.LEVEL_OFF) {
                        view.evaluateJavascript(AutoApproveHelper.buildSyncScript(autoApproveLevel), null);
                    }
                    if (taskBoardEnabled) {
                        view.evaluateJavascript(TaskProbeHelper.buildStartScript(), null);
                    }
                }
                view.evaluateJavascript(MediaDownloadHelper.buildRevokeObjectUrlGuardScript(), null);
                if (a.id != store.getCurrentId()) return;
                if (webErrored.get((int) a.id, false)) {
                    showErrorOverlay(null); // 错误页已渲染，保持遮罩等用户重试
                } else {
                    hideErrorOverlay();
                }
                updateBackToMuseButton();
                long elapsed = SystemClock.uptimeMillis() - splashShownAt;
                webContainer.postDelayed(hideSplashRunnable,
                        Math.max(0, MIN_SPLASH_MS - elapsed));
                if (MuseUrlHelper.isAccountSitePage(url, a.effectiveUrl())) {
                    refreshLogged(false);
                }
            }

            @Override
            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler,
                                                  String host, String realm) {
                if (!answerGatewayAuth(a.id, handler, host)) {
                    super.onReceivedHttpAuthRequest(view, handler, host, realm);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (!request.isForMainFrame()) return;
                webErrored.put((int) a.id, true);
                Log.i("MusePerf", "load error id=" + a.id
                        + " desc=" + error.getDescription());
                if (a.id == store.getCurrentId()) {
                    showErrorOverlay(describeLoadError(a.id, error));
                    updateBackToMuseButton();
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // M2: 渲染进程崩溃时销毁并重建该账号的 WebView，返回 true 拦截，避免拖垮整个应用。
                // 账号的 Profile 数据不受影响，重建后仍是同一隔离环境（登录态保留）。
                Long crashedId = null;
                for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
                    if (en.getValue() == view) {
                        crashedId = en.getKey();
                        break;
                    }
                }
                webViews.remove(crashedId != null ? crashedId : -1L);
                if (crashedId != null) webLoaded.remove(crashedId.intValue());
                destroyWebView(view);

                boolean wasCurrent = crashedId != null
                        && crashedId.longValue() == store.getCurrentId();
                if (wasCurrent) {
                    currentWebView = null;
                    Account ca = store.findById(crashedId);
                    WebView nv = ca != null ? getOrCreateWebView(ca) : null;
                    if (nv != null) {
                        nv.setVisibility(View.VISIBLE);
                        currentWebView = nv;
                    }
                    updateBackToMuseButton();
                }
                if (crashedId != null) {
                    Log.i("MuseWebview", "renderer gone, id=" + crashedId + " rebuilt=" + wasCurrent);
                    toast(getString(R.string.toast_webview_recovered));
                }
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                if (u == null) return false;
                // 放行 http/https 以及 about/blob/data/javascript（空间 iframe 与前端路由依赖）
                if (MuseUrlHelper.isWebViewInternalScheme(u.getScheme())) return false;
                if (!request.isForMainFrame()) return true;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                return handleShowFileChooser(callback, params);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message resultMsg) {
                return handleCreateWindow(view, a.id, resultMsg);
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> handleWebPermissionRequest(request));
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                runOnUiThread(() -> {
                    if (pendingPermissionRequest == request) {
                        pendingPermissionRequest = null;
                        pendingPermissionResources = null;
                    }
                });
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (a.id == store.getCurrentId()) {
                    updatePageLoadProgress(newProgress);
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                enterCustomFullscreenVideo(view, callback);
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreenVideo();
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (BuildConfig.DEBUG && consoleMessage != null) {
                    Log.d("MuseConsole", consoleMessage.messageLevel() + ": "
                            + consoleMessage.message() + " (" + consoleMessage.sourceId()
                            + ":" + consoleMessage.lineNumber() + ")");
                }
                return super.onConsoleMessage(consoleMessage);
            }
        });

        wv.addJavascriptInterface(new MuseDownloadBridge(), "MuseDownload");
        wv.addJavascriptInterface(new MuseTaskBridge(a.id), "MuseTask");
        final WebView downloadWebView = wv;
        wv.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) ->
                handleWebDownload(downloadWebView, a.id, url, userAgent, contentDisposition, mimeType));
        wv.setOnLongClickListener(v -> handleWebLongClick(downloadWebView, a.id));

        // Profile 必须在任何页面加载前设置，且每个 WebView 只能设置一次
        try {
            WebViewCompat.setProfile(wv, profileName(a.id));
        } catch (Exception e) {
            wv.destroy();
            toast(getString(R.string.toast_profile_create_failed, e.getMessage()));
            return null;
        }

        // 允许第三方 Cookie（muse.ai 空间 iframe 托管在 *.metaaiusercontent.com，默认禁用三方 Cookie 会导致空间打不开）
        try {
            Profile p = profileStore.getProfile(profileName(a.id));
            if (p != null) {
                CookieManager cm = p.getCookieManager();
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(wv, true);
            }
        } catch (Exception ignored) {
        }
        if (a.isMuse()) {
            syncThemeCookie(a.id);
        }

        loadStartAt.put((int) a.id, SystemClock.uptimeMillis());
        Log.i("MusePerf", "load start id=" + a.id + " url=" + a.effectiveUrl());
        applyRtcGuard(a.id, wv);
        loadWhenProxyReady(a.id, wv, a.effectiveUrl());
        webContainer.addView(wv);
        webViews.put(a.id, wv);
        return wv;
    }

    /**
     * 捕获 window.open / target="_blank"（空间与外链打开）：
     * 使用绑定同一账号 Profile 的临时桥接 WebView 获取目标 URL 后在当前 WebView 打开，
     * 既不丢隔离态，也不会让 window.open 静默失效。
     */
    private boolean handleCreateWindow(final WebView parentView, long accountId, Message resultMsg) {
        if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
            return false;
        }
        final WebView child = new WebView(this);
        applyWebViewSurfaceColor(child);
        WebSettings cs = child.getSettings();
        cs.setJavaScriptEnabled(true);
        try {
            WebViewCompat.setProfile(child, profileName(accountId));
        } catch (Exception e) {
            child.destroy();
            return false;
        }
        transientPopups.add(child);
        final boolean[] routed = {false};
        final Runnable cleanup = () -> destroyTransientPopup(child);
        mainHandler.postDelayed(cleanup, POPUP_BRIDGE_TIMEOUT_MS);

        final java.util.function.Consumer<Uri> routeTarget = uri -> {
            if (routed[0] || uri == null) return;
            String scheme = uri.getScheme();
            String urlStr = uri.toString();
            if ("about".equalsIgnoreCase(scheme) || urlStr.isEmpty()) return;
            routed[0] = true;
            mainHandler.removeCallbacks(cleanup);
            child.stopLoading();
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                parentView.loadUrl(urlStr);
            } else if (!MuseUrlHelper.isWebViewInternalScheme(scheme)) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {
                }
            }
            mainHandler.post(cleanup);
        };

        child.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                if (u != null) {
                    routeTarget.accept(u);
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && !url.isEmpty() && !"about:blank".equals(url)) {
                    routeTarget.accept(Uri.parse(url));
                }
            }

            @Override
            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler,
                                                  String host, String realm) {
                if (!answerGatewayAuth(accountId, handler, host)) {
                    super.onReceivedHttpAuthRequest(view, handler, host, realm);
                }
            }
        });

        ((WebView.WebViewTransport) resultMsg.obj).setWebView(child);
        resultMsg.sendToTarget();
        return true;
    }

    private void destroyTransientPopup(WebView popup) {
        if (popup == null) return;
        if (transientPopups.remove(popup)) {
            try {
                popup.stopLoading();
                popup.destroy();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------- 附件上传（修复 + 号上传失败） ----------

    private boolean handleShowFileChooser(ValueCallback<Uri[]> callback,
                                          WebChromeClient.FileChooserParams params) {
        if (fileCallback != null) {
            fileCallback.onReceiveValue(null);
            fileCallback = null;
        }
        clearPendingCameraCapture();
        fileCallback = callback;

        Uri cameraUri = null;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            cameraUri = createCameraOutputUri();
        }
        Intent intent = FileChooserHelper.buildPickerIntent(
                params, cameraUri, getString(R.string.chooser_pick_file));
        try {
            startActivityForResult(intent, REQ_FILE);
            return true;
        } catch (Exception primaryErr) {
            clearPendingCameraCapture();
            try {
                startActivityForResult(FileChooserHelper.buildFallbackDocumentIntent(params), REQ_FILE);
                return true;
            } catch (Exception fallbackErr) {
                fileCallback = null;
                toast(getString(R.string.toast_no_filechooser));
                return false;
            }
        }
    }

    private Uri createCameraOutputUri() {
        try {
            File dir = new File(getCacheDir(), "captures");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File file = File.createTempFile("muse_upload_", ".jpg", dir);
            pendingCameraFile = file;
            pendingCameraUri = FileProvider.getUriForFile(
                    this, BuildConfig.APPLICATION_ID + ".fileprovider", file);
            return pendingCameraUri;
        } catch (IOException | IllegalArgumentException e) {
            clearPendingCameraCapture();
            return null;
        }
    }

    private void clearPendingCameraCapture() {
        if (pendingCameraFile != null && pendingCameraFile.exists() && pendingCameraFile.length() == 0) {
            //noinspection ResultOfMethodCallIgnored
            pendingCameraFile.delete();
        }
        pendingCameraFile = null;
        pendingCameraUri = null;
    }

    // ---------- 网页麦克风 / 摄像头权限（启动器有权限即可直接放行） ----------

    private void handleWebPermissionRequest(PermissionRequest request) {
        if (request == null) return;
        String[] requested = request.getResources();
        if (requested == null || requested.length == 0) {
            request.deny();
            return;
        }
        List<String> supported = new ArrayList<>();
        for (String res : requested) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    || PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    || PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) {
                supported.add(res);
            }
        }
        if (supported.isEmpty()) {
            request.deny();
            return;
        }
        final String[] grantCandidates = supported.toArray(new String[0]);
        String origin = request.getOrigin() != null ? request.getOrigin().toString() : null;

        Account curAcc = store != null ? store.findById(store.getCurrentId()) : null;
        String curSiteUrl = curAcc != null ? curAcc.effectiveUrl() : START_URL;
        if (MuseUrlHelper.isTrustedWebPermissionOrigin(origin, curSiteUrl)) {
            grantOrRequestAndroidPermissions(request, grantCandidates);
            return;
        }

        // 非 Muse 的第三方网页需要用户确认一次
        boolean wantsAudio = supported.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE);
        boolean wantsVideo = supported.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
        if (!wantsAudio && !wantsVideo) {
            request.grant(grantCandidates);
            return;
        }
        int msgRes = wantsAudio && wantsVideo ? R.string.perm_dialog_msg_both
                : wantsAudio ? R.string.perm_dialog_msg_mic : R.string.perm_dialog_msg_cam;
        new AlertDialog.Builder(this)
                .setTitle(R.string.perm_dialog_title)
                .setMessage(getString(msgRes, MuseUrlHelper.displayHost(origin)))
                .setPositiveButton(R.string.btn_allow,
                        (d, w) -> grantOrRequestAndroidPermissions(request, grantCandidates))
                .setNegativeButton(R.string.btn_deny, (d, w) -> request.deny())
                .setOnCancelListener(d -> request.deny())
                .show();
    }

    private void grantOrRequestAndroidPermissions(PermissionRequest request, String[] resources) {
        List<String> missingAndroidPerms = new ArrayList<>();
        for (String res : resources) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                missingAndroidPerms.add(Manifest.permission.RECORD_AUDIO);
            } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                missingAndroidPerms.add(Manifest.permission.CAMERA);
            }
        }
        if (missingAndroidPerms.isEmpty()) {
            try {
                request.grant(resources);
            } catch (Exception ignored) {
            }
            return;
        }
        if (pendingPermissionRequest != null) {
            try {
                pendingPermissionRequest.deny();
            } catch (Exception ignored) {
            }
        }
        pendingPermissionRequest = request;
        pendingPermissionResources = resources;
        ActivityCompat.requestPermissions(this,
                missingAndroidPerms.toArray(new String[0]), REQ_WEB_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        if (requestCode == REQ_WEB_PERMISSION && pendingPermissionRequest != null) {
            PermissionRequest req = pendingPermissionRequest;
            String[] candidates = pendingPermissionResources;
            pendingPermissionRequest = null;
            pendingPermissionResources = null;

            List<String> granted = new ArrayList<>();
            boolean wantedAudio = false;
            if (candidates != null) {
                for (String res : candidates) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        wantedAudio = true;
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED) {
                            granted.add(res);
                        }
                    } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                                == PackageManager.PERMISSION_GRANTED) {
                            granted.add(res);
                        }
                    } else {
                        granted.add(res);
                    }
                }
            }
            try {
                if (!granted.isEmpty()) {
                    req.grant(granted.toArray(new String[0]));
                } else {
                    req.deny();
                    toast(getString(wantedAudio ? R.string.toast_mic_denied : R.string.toast_perm_denied));
                }
            } catch (Exception ignored) {
            }
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    private void showErrorOverlay(String msg) {
        if (msg != null && !msg.isEmpty()) {
            errorMsg.setText(msg);
        } else {
            errorMsg.setText(R.string.error_generic);
        }
        errorOverlay.setVisibility(View.VISIBLE);
    }

    private void hideErrorOverlay() {
        errorOverlay.setVisibility(View.GONE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE && fileCallback != null) {
            boolean cameraReady = pendingCameraFile != null
                    && pendingCameraFile.exists()
                    && pendingCameraFile.length() > 0;
            Uri[] results = FileChooserHelper.extractUris(
                    resultCode, data, pendingCameraUri, cameraReady);
            if (!cameraReady) clearPendingCameraCapture();
            else {
                pendingCameraFile = null;
                pendingCameraUri = null;
            }
            ValueCallback<Uri[]> cb = fileCallback;
            fileCallback = null;
            cb.onReceiveValue(results);
            return;
        }
        if (requestCode == REQ_CONFIG && resultCode == RESULT_OK && store != null) {
            store.reload();
            syncProxyRouting();
            // 头像图片可能已更新，失效该账号的内存缓存再重渲染
            long changedId = data != null ? data.getLongExtra("account_id", -1) : -1;
            if (changedId >= 0) AvatarStore.evict(changedId);
            boolean urlChanged = data != null && data.getBooleanExtra("url_changed", false);
            if (urlChanged && changedId >= 0) {
                Account changedAcc = store.findById(changedId);
                WebView wv = webViews.get(changedId);
                if (changedAcc != null && wv != null) {
                    webErrored.put((int) changedId, false);
                    wv.loadUrl(changedAcc.effectiveUrl());
                }
                refreshLogged(true);
            }
            renderAccounts();
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onStart() {
        super.onStart();
        inBackground = false;
        cancelDelayedEviction();
        resumeWebViewTimersIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (store == null || drawerLayout == null) return;
        inBackground = false;
        cancelDelayedEviction();
        resumeWebViewTimersIfNeeded();
        if (currentWebView != null) currentWebView.onResume();
        // 元数据刷新不能依赖 Cookie 状态发生变化。
        store.reload();
        checkStoreNotice();
        renderAccounts();
        refreshLogged(false);
        syncProxyRouting();
    }

    @Override
    protected void onPause() {
        if (currentWebView != null && autoApproveLevel < AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            currentWebView.onPause();
        }
        // 只刷新存在存活 WebView 的账号 Cookie，避免遍历全部账号造成主线程无谓 IPC 与磁盘刷写
        try {
            if (profileStore != null) {
                for (Long aliveId : webViews.snapshot().keySet()) {
                    Profile p = profileStore.getProfile(profileName(aliveId));
                    if (p != null) p.getCookieManager().flush();
                }
            }
        } catch (Exception ignored) {
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        inBackground = true;
        if (!isChangingConfigurations() && autoApproveLevel < AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            scheduleDelayedEviction();
        }
        // 退到后台且无正在进行的语音通话/文件下载/L3 全后台保活时暂停 WebView 定时器，降低耗电
        if (currentWebView != null && !timersPaused
                && autoApproveLevel < AutoApproveHelper.LEVEL_FULL_BACKGROUND
                && activeWebDownloads.isEmpty() && !hasActiveAudioRecording()) {
            try {
                currentWebView.pauseTimers();
                timersPaused = true;
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (ResourcePolicy.shouldTrimBitmapCache(level)) {
            AvatarStore.trimMemory();
            AvatarTile.trimMemory();
        }
        if (ResourcePolicy.shouldEvictInactiveWebViewsImmediately(level)) {
            cancelDelayedEviction();
            evictInactiveWebViews(false);
        } else if (ResourcePolicy.shouldScheduleDelayedEviction(level)) {
            scheduleDelayedEviction();
        }
    }

    private void scheduleDelayedEviction() {
        if (delayedEvictPending || isFinishing() || isDestroyed()) return;
        if (webViews == null || webViews.size() <= 1) return;
        delayedEvictPending = true;
        mainHandler.postDelayed(delayedEvictRunnable, ResourcePolicy.BACKGROUND_EVICT_DELAY_MS);
        Log.i("MuseWebview", "scheduled delayed eviction in "
                + (ResourcePolicy.BACKGROUND_EVICT_DELAY_MS / 1000L) + "s");
    }

    private void cancelDelayedEviction() {
        if (delayedEvictPending) {
            mainHandler.removeCallbacks(delayedEvictRunnable);
            delayedEvictPending = false;
        }
    }

    private void resumeWebViewTimersIfNeeded() {
        if (timersPaused && currentWebView != null) {
            try {
                currentWebView.resumeTimers();
            } catch (Exception ignored) {
            }
            timersPaused = false;
        }
    }

    private boolean hasActiveAudioRecording() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            return am != null && !am.getActiveRecordingConfigurations().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private int resolveWebViewCapacity() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return ResourcePolicy.recommendedWebViewCapacity(mi.totalMem, am.isLowRamDevice());
            }
        } catch (Exception ignored) {
        }
        return 2;
    }

    /** 回收全部隐藏态非当前 WebView（保留当前账号页与所有账号的 Profile 登录数据），立即释放渲染进程内存 */
    private void evictInactiveWebViews(boolean respectRunningTasks) {
        if (webViews == null) return;
        int evicted = 0;
        boolean markedTask = false;
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            WebView wv = entry.getValue();
            if (wv == null || wv == currentWebView) continue;
            long id = entry.getKey();
            if (respectRunningTasks && taskBoardEnabled && taskBoard.hasRunningTask(id)) {
                continue;
            }
            WebView removed = webViews.remove(id);
            if (removed != null) {
                webLoaded.remove((int) id);
                destroyWebView(removed);
                evicted++;
                if (taskBoardEnabled && taskBoard.hasRunningTask(id)) {
                    taskBoard.markEvicted(id);
                    markedTask = true;
                }
            }
        }
        if (markedTask) {
            renderTaskBoard();
        }
        if (evicted > 0) {
            Log.i("MuseWebview", "trim evicted inactive count=" + evicted);
        }
    }

    private void destroyWebView(WebView view) {
        if (view == null) return;
        try {
            view.stopLoading();
            view.removeJavascriptInterface("MuseDownload");
            view.removeJavascriptInterface("MuseTask");
            view.setWebChromeClient(null);
            view.setWebViewClient(new WebViewClient());
            view.setDownloadListener(null);
            view.setOnLongClickListener(null);
            if (webContainer != null) webContainer.removeView(view);
            view.loadUrl("about:blank");
            view.removeAllViews();
            view.destroy();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        exitCustomFullscreenVideo();
        if (activeContextDialog != null) {
            try {
                activeContextDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeContextDialog = null;
        }
        if (activeUpdateDialog != null) {
            try {
                activeUpdateDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
        if (activeUpdateCancelFlag != null) {
            activeUpdateCancelFlag.set(true);
            activeUpdateCancelFlag = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        if (teamChatController != null) {
            teamChatController.destroy();
        }
        if (webContainer != null) webContainer.removeCallbacks(hideSplashRunnable);
        probeQueue = null;
        for (WebView popup : new ArrayList<>(transientPopups)) {
            destroyTransientPopup(popup);
        }
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            WebView view = webViews.remove(entry.getKey());
            destroyWebView(view);
        }
        currentWebView = null;
        if (fileCallback != null) {
            fileCallback.onReceiveValue(null);
            fileCallback = null;
        }
        clearPendingCameraCapture();
        if (pendingPermissionRequest != null) {
            try {
                pendingPermissionRequest.deny();
            } catch (Exception ignored) {
            }
            pendingPermissionRequest = null;
            pendingPermissionResources = null;
        }
        for (WebDownloadSession session : activeWebDownloads.values()) {
            if (session.pending != null) session.pending.abort();
        }
        activeWebDownloads.clear();
        MihomoCoreManager.get().stop();
        ProxyKeepAliveService.sync(this, false, 0);
        downloadExecutor.shutdownNow();
        proxyExecutor.shutdownNow();
        super.onDestroy();
    }

    // ---------- 下载目录配置 + 媒体与文件下载 ----------

    private void openDownloadDirPicker() {
        if (pickDownloadDirLauncher == null) return;
        try {
            String current = store != null ? store.getDownloadTreeUri() : "";
            Uri initial = (current != null && !current.isEmpty()) ? Uri.parse(current) : null;
            pickDownloadDirLauncher.launch(initial);
        } catch (Exception e) {
            toast(getString(R.string.toast_download_dir_pick_failed));
        }
    }

    private void onDownloadDirPicked(Uri treeUri) {
        if (treeUri == null || store == null) return;
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            getContentResolver().takePersistableUriPermission(treeUri, flags);
        } catch (Exception ignored) {
        }
        String old = store.getDownloadTreeUri();
        String next = treeUri.toString();
        if (old != null && !old.isEmpty() && !old.equals(next)) {
            try {
                getContentResolver().releasePersistableUriPermission(Uri.parse(old), flags);
            } catch (Exception ignored) {
            }
        }
        store.setDownloadTreeUri(next);
        refreshDownloadDirUi();
        toast(getString(R.string.toast_download_dir_set,
                MediaDownloadHelper.formatTreeUriDisplay(next)));
    }

    private void resetDownloadDir() {
        if (store == null) return;
        String old = store.getDownloadTreeUri();
        if (old != null && !old.isEmpty()) {
            try {
                getContentResolver().releasePersistableUriPermission(
                        Uri.parse(old),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        store.setDownloadTreeUri("");
        refreshDownloadDirUi();
        toast(getString(R.string.toast_download_dir_reset));
    }

    private void refreshDownloadDirUi() {
        if (downloadDirPath == null || store == null) return;
        String custom = store.getDownloadTreeUri();
        boolean hasCustom = custom != null && !custom.isEmpty();
        downloadDirPath.setText(hasCustom
                ? MediaDownloadHelper.formatTreeUriDisplay(custom)
                : getString(R.string.drawer_download_dir_default));
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setVisibility(hasCustom ? View.VISIBLE : View.GONE);
        }
    }

    private static final class WebDownloadSession {
        final String token;
        final long accountId;
        final String url;
        final String userAgent;
        final String referer;
        final String contentDisposition;
        final String mimeType;
        final CookieManager cookieManager;
        final String proxy;
        final String customTreeUri;
        volatile String displayName;
        volatile boolean cancelled;
        volatile long downloadedBytes;
        volatile long totalBytes;
        volatile long lastProgressUiAt;
        MediaDownloadHelper.PendingMedia pending;

        WebDownloadSession(String token, long accountId, String url, String userAgent, String referer,
                           String contentDisposition, String mimeType,
                           CookieManager cookieManager, String proxy, String customTreeUri,
                           String displayName) {
            this.token = token;
            this.accountId = accountId;
            this.url = url;
            this.userAgent = userAgent;
            this.referer = referer;
            this.contentDisposition = contentDisposition;
            this.mimeType = mimeType;
            this.cookieManager = cookieManager;
            this.proxy = proxy;
            this.customTreeUri = customTreeUri;
            this.displayName = displayName;
        }
    }

    private void handleWebDownload(WebView view, long accountId, String url,
                                   String userAgent, String contentDisposition, String mimeType) {
        if (url == null || url.trim().isEmpty()) return;
        final String customTreeUri = store != null ? store.getDownloadTreeUri() : "";
        MediaDownloadHelper.Destination preview = MediaDownloadHelper.resolveDestination(
                url, contentDisposition, mimeType, null);

        // 1. data: URL 直接本地解码写入（优先用户配置目录，未配置走默认 MediaStore）
        if (url.regionMatches(true, 0, "data:", 0, 5)) {
            showDownloadProgressBanner(null, preview.fileName, 0L, 0L);
            downloadExecutor.execute(() -> {
                MediaDownloadHelper.PendingMedia pending = null;
                try {
                    MediaDownloadHelper.DataUrlPayload payload = MediaDownloadHelper.parseDataUrl(url);
                    if (payload == null || payload.bytes.length == 0) {
                        throw new IOException("Invalid data URL");
                    }
                    MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                            url, contentDisposition, payload.mimeType, null);
                    pending = MediaDownloadHelper.openPendingDownload(
                            getApplicationContext(), dest, customTreeUri);
                    pending.out.write(payload.bytes);
                    MediaDownloadHelper.SavedMedia saved = pending.commit();
                    runOnUiThread(() -> showDownloadSavedBanner(saved));
                } catch (Exception e) {
                    if (pending != null) pending.abort();
                    Log.w("MuseDownload", "data download failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        hideDownloadBannerAnimated();
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
            return;
        }

        // 在主线程提取该账号的 Profile CookieManager 与代理（androidx ProfileStore 要求主线程访问）
        CookieManager accountCookies = null;
        String accountProxy = "";
        try {
            Profile p = profileStore != null ? profileStore.getProfile(profileName(accountId)) : null;
            if (p != null) accountCookies = p.getCookieManager();
            accountProxy = MihomoCoreManager.get().proxyUrlForAccount(accountId);
        } catch (Exception ignored) {
        }

        // 2. blob: 与 http(s): 优先在当前 WebView 内流式 fetch（复用账号独立 Profile Cookie 与代理）
        //    若 http(s): 遇跨域 CORS 失败，onFetchFailed 会自动无缝回退原生流式下载或公共 DownloadManager
        String token = UUID.randomUUID().toString();
        String referer = view != null ? view.getUrl() : START_URL;
        WebDownloadSession session = new WebDownloadSession(
                token, accountId, url, userAgent, referer, contentDisposition, mimeType,
                accountCookies, accountProxy, customTreeUri, preview.fileName);
        activeWebDownloads.put(token, session);
        showDownloadProgressBanner(token, preview.fileName, 0L, 0L);
        if (view != null) {
            view.evaluateJavascript(MediaDownloadHelper.buildWebFetchDownloadScript(token, url), null);
        } else {
            fallbackNativeDownload(session);
        }
    }

    private void notifyDownloadProgressThrottled(WebDownloadSession session, boolean force) {
        if (session == null || session.cancelled) return;
        long now = SystemClock.uptimeMillis();
        if (!force && (now - session.lastProgressUiAt) < 150L) return;
        session.lastProgressUiAt = now;
        final String token = session.token;
        final String name = session.displayName;
        final long done = session.downloadedBytes;
        final long total = session.totalBytes;
        runOnUiThread(() -> {
            if (!session.cancelled && token.equals(bannerDownloadToken)) {
                showDownloadProgressBanner(token, name, done, total);
            }
        });
    }

    private void cancelActiveDownload(String token) {
        if (token == null) return;
        if (UPDATE_DOWNLOAD_TOKEN.equals(token)) {
            if (activeUpdateCancelFlag != null) {
                activeUpdateCancelFlag.set(true);
                activeUpdateCancelFlag = null;
            }
            if (token.equals(bannerDownloadToken)) {
                bannerDownloadToken = null;
                bannerShowsApkReady = false;
                hideDownloadBannerAnimated();
            }
            toast(getString(R.string.toast_download_cancelled));
            return;
        }
        WebDownloadSession session = activeWebDownloads.remove(token);
        if (session != null) {
            session.cancelled = true;
            downloadExecutor.execute(() -> {
                if (session.pending != null) {
                    session.pending.abort();
                    session.pending = null;
                }
            });
        }
        if (token.equals(bannerDownloadToken)) {
            bannerDownloadToken = null;
            bannerShowsApkReady = false;
            hideDownloadBannerAnimated();
        }
        toast(getString(R.string.toast_download_cancelled));
    }

    private final class MuseTaskBridge {
        private final long accountId;

        MuseTaskBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onTaskEvent(String json) {
            if (!taskBoardEnabled || json == null || json.length() > 16_384) return;
            TaskBoardStore.ParsedTaskEvent ev = TaskBoardStore.parseEventJson(json);
            if (ev == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || !taskBoardEnabled) return;
                if (store.findById(accountId) == null) return;
                WebView wv = webViews.snapshot().get(accountId);
                if (wv == null) return;
                String currentUrl = wv.getUrl();
                if (currentUrl != null && !currentUrl.isEmpty() && !MuseUrlHelper.isMusePage(currentUrl)) {
                    return;
                }
                boolean changed = taskBoard.reportEvent(
                        accountId,
                        ev.type,
                        ev.url,
                        ev.title,
                        ev.summary,
                        System.currentTimeMillis());
                if (!changed) return;
                if ("completed".equals(ev.type)
                        && wv != currentWebView
                        && !shouldKeepInactiveWebViewAlive(accountId)) {
                    wv.onPause();
                    wv.setVisibility(View.GONE);
                }
                renderTaskBoard();
            });
        }
    }

    private final class MuseDownloadBridge {
        @JavascriptInterface
        public boolean isCancelled(String token) {
            WebDownloadSession session = activeWebDownloads.get(token);
            return session == null || session.cancelled;
        }

        @JavascriptInterface
        public void onBegin(String token, String contentType, String contentDisposition, long length) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled) return;
            session.totalBytes = Math.max(0L, length);
            downloadExecutor.execute(() -> {
                if (session.cancelled || !activeWebDownloads.containsKey(token)) return;
                try {
                    String cd = (contentDisposition != null && !contentDisposition.isEmpty())
                            ? contentDisposition : session.contentDisposition;
                    String mime = (contentType != null && !contentType.isEmpty())
                            ? contentType : session.mimeType;
                    MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                            session.url, cd, mime, null);
                    session.displayName = dest.fileName;
                    session.pending = MediaDownloadHelper.openPendingDownload(
                            getApplicationContext(), dest, session.customTreeUri);
                    notifyDownloadProgressThrottled(session, true);
                } catch (Exception e) {
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "openPendingDownload failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onChunk(String token, String base64Chunk) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled || base64Chunk == null) return;
            downloadExecutor.execute(() -> {
                if (session.cancelled || session.pending == null) return;
                try {
                    byte[] bytes = Base64.decode(base64Chunk, Base64.DEFAULT);
                    session.pending.out.write(bytes);
                    session.downloadedBytes += bytes.length;
                    notifyDownloadProgressThrottled(session, false);
                } catch (Exception e) {
                    session.pending.abort();
                    session.pending = null;
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "write chunk failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onEnd(String token) {
            WebDownloadSession session = activeWebDownloads.remove(token);
            if (session == null || session.cancelled) return;
            downloadExecutor.execute(() -> {
                if (session.cancelled) {
                    if (session.pending != null) {
                        session.pending.abort();
                        session.pending = null;
                    }
                    return;
                }
                if (session.pending == null) return;
                try {
                    MediaDownloadHelper.SavedMedia saved = session.pending.commit();
                    session.pending = null;
                    runOnUiThread(() -> showDownloadSavedBanner(saved));
                } catch (Exception e) {
                    session.pending.abort();
                    session.pending = null;
                    Log.w("MuseDownload", "commit failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onFetchFailed(String token, String reason) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled) {
                activeWebDownloads.remove(token);
                return;
            }
            downloadExecutor.execute(() -> {
                if (session.pending != null) {
                    session.pending.abort();
                    session.pending = null;
                }
                if (session.cancelled) {
                    activeWebDownloads.remove(token);
                    return;
                }
                if (session.url.regionMatches(true, 0, "http://", 0, 7)
                        || session.url.regionMatches(true, 0, "https://", 0, 8)) {
                    Log.i("MuseDownload", "web fetch failed (" + reason + "), fallback to native HTTP");
                    fallbackNativeDownload(session);
                } else {
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "blob fetch failed: " + reason);
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }
    }

    /** 兜底路径：先原生带代理+Cookie 流式写入 MediaStore，失败再回退系统 DownloadManager（公共 Download/Muse/） */
    private void fallbackNativeDownload(WebDownloadSession session) {
        downloadExecutor.execute(() -> {
            if (session.cancelled) {
                activeWebDownloads.remove(session.token);
                return;
            }
            session.downloadedBytes = 0L;
            session.totalBytes = 0L;
            try {
                MediaDownloadHelper.SavedMedia saved = MediaDownloadHelper.downloadHttpToMediaStore(
                        getApplicationContext(),
                        session.url,
                        session.userAgent,
                        session.referer,
                        session.contentDisposition,
                        session.mimeType,
                        session.cookieManager,
                        session.proxy,
                        session.customTreeUri,
                        new MediaDownloadHelper.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloadedBytes, long totalBytes) {
                                session.downloadedBytes = downloadedBytes;
                                session.totalBytes = Math.max(0L, totalBytes);
                                notifyDownloadProgressThrottled(session, downloadedBytes == 0L);
                            }

                            @Override
                            public boolean isCancelled() {
                                return session.cancelled;
                            }
                        });
                activeWebDownloads.remove(session.token);
                runOnUiThread(() -> showDownloadSavedBanner(saved));
                return;
            } catch (MediaDownloadHelper.DownloadCancelledException cancelled) {
                activeWebDownloads.remove(session.token);
                return;
            } catch (Exception nativeErr) {
                Log.w("MuseDownload", "native HTTP fallback failed: " + nativeErr.getMessage());
            }

            activeWebDownloads.remove(session.token);
            if (session.cancelled) return;
            // 最终兜底：系统 DownloadManager 明确落盘到公共 Download/Muse/（绝不进私有隐藏缓存）
            runOnUiThread(() -> {
                if (session.token.equals(bannerDownloadToken)) {
                    bannerDownloadToken = null;
                    hideDownloadBannerAnimated();
                }
                // 系统 DownloadManager 不走 App 代理，代理账号用它会暴露真实 IP
                if (MihomoCoreManager.get().isProxiedAccount(session.accountId)) {
                    toast(getString(R.string.toast_download_blocked_proxied));
                    return;
                }
                enqueuePublicDownloadManager(session, session.cookieManager);
            });
        });
    }

    private void enqueuePublicDownloadManager(WebDownloadSession session, CookieManager cm) {
        try {
            MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                    session.url, session.contentDisposition, session.mimeType, null);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(session.url));
            req.setTitle(dest.fileName);
            req.setDescription("Download/Muse/" + dest.fileName);
            req.setMimeType(dest.mimeType);
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "Muse/" + dest.fileName);
            if (session.userAgent != null && !session.userAgent.isEmpty()) {
                req.addRequestHeader("User-Agent", session.userAgent);
            }
            if (session.referer != null && !session.referer.isEmpty()) {
                req.addRequestHeader("Referer", session.referer);
            }
            if (cm != null) {
                String cookies = cm.getCookie(session.url);
                if (cookies != null && !cookies.isEmpty()) {
                    req.addRequestHeader("Cookie", cookies);
                }
            }
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(req);
            toast(getString(R.string.toast_download_fallback_dm, dest.fileName));
        } catch (Exception e) {
            Log.w("MuseDownload", "DownloadManager fallback failed: " + e.getMessage());
            toast(getString(R.string.toast_download_failed));
        }
    }

    private void showDownloadProgressBanner(String token, String fileName,
                                            long downloadedBytes, long totalBytes) {
        if (isFinishing() || isDestroyed() || downloadBanner == null) return;
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        bannerDownloadToken = token;
        bannerShowsApkReady = false;
        Context tc = themedContext();
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        if (downloadBadge != null && downloadBadgeIcon != null) {
            downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_active));
            downloadBadgeIcon.setImageResource(R.drawable.ic_download);
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(blue));
        }
        String title;
        if (totalBytes > 0) {
            title = getString(R.string.download_title_active_ratio,
                    MediaDownloadHelper.formatBytes(downloadedBytes),
                    MediaDownloadHelper.formatBytes(totalBytes));
        } else if (downloadedBytes > 0) {
            title = getString(R.string.download_title_active_bytes,
                    MediaDownloadHelper.formatBytes(downloadedBytes));
        } else {
            title = getString(R.string.download_title_active);
        }
        if (textDownloadTitle != null) textDownloadTitle.setText(title);
        if (textDownloadSaved != null) {
            textDownloadSaved.setText(fileName != null ? fileName : "");
        }
        if (downloadProgressBar != null) {
            downloadProgressBar.setVisibility(View.VISIBLE);
            int pct = MediaDownloadHelper.computeProgressPercent(downloadedBytes, totalBytes);
            if (pct >= 0) {
                downloadProgressBar.setIndeterminate(false);
                downloadProgressBar.setProgress(pct, true);
            } else {
                downloadProgressBar.setIndeterminate(true);
            }
        }
        if (btnOpenDownload != null) {
            if (token != null) {
                btnOpenDownload.setVisibility(View.VISIBLE);
                btnOpenDownload.setText(R.string.btn_cancel);
                btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_muted));
                btnOpenDownload.setTextColor(btnGrayText);
            } else {
                btnOpenDownload.setVisibility(View.GONE);
            }
        }
        revealDownloadBannerAnimated();
    }

    private void showDownloadSavedBanner(MediaDownloadHelper.SavedMedia saved) {
        if (isFinishing() || isDestroyed() || saved == null) return;
        bannerDownloadToken = null;
        bannerShowsApkReady = false;
        lastSavedMedia = saved;
        Context tc = themedContext();
        String title;
        if (saved.customDirFallback) {
            title = getString(R.string.download_title_custom_fallback);
        } else if (!saved.usedCustomDir && (saved.destination.category == MediaDownloadHelper.Category.IMAGE
                || saved.destination.category == MediaDownloadHelper.Category.VIDEO)) {
            title = getString(R.string.download_title_saved_gallery);
        } else {
            title = getString(R.string.download_title_saved_file);
        }
        String subtitle = saved.destination.relativePath + "/" + saved.destination.fileName;

        if (downloadBanner != null && textDownloadSaved != null) {
            if (downloadBadge != null && downloadBadgeIcon != null) {
                downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_done));
                downloadBadgeIcon.setImageResource(R.drawable.ic_check);
                downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            }
            if (textDownloadTitle != null) textDownloadTitle.setText(title);
            textDownloadSaved.setText(subtitle);
            if (downloadProgressBar != null) {
                downloadProgressBar.setIndeterminate(false);
                downloadProgressBar.setVisibility(View.GONE);
            }
            if (btnOpenDownload != null) {
                btnOpenDownload.setVisibility(View.VISIBLE);
                btnOpenDownload.setText(R.string.btn_open_download);
                btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_primary));
                btnOpenDownload.setTextColor(Color.WHITE);
            }
            revealDownloadBannerAnimated();
            mainHandler.removeCallbacks(hideDownloadBannerRunnable);
            mainHandler.postDelayed(hideDownloadBannerRunnable, 6000);
        } else {
            Toast.makeText(this, title + " · " + subtitle, Toast.LENGTH_LONG).show();
        }
    }

    private void revealDownloadBannerAnimated() {
        if (downloadBanner == null) return;
        downloadBanner.animate().cancel();
        if (downloadBanner.getVisibility() != View.VISIBLE) {
            downloadBanner.setAlpha(0f);
            downloadBanner.setTranslationY(-dp(10));
            downloadBanner.setVisibility(View.VISIBLE);
            downloadBanner.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180)
                    .start();
        } else {
            downloadBanner.setAlpha(1f);
            downloadBanner.setTranslationY(0f);
        }
    }

    private void hideDownloadBannerAnimated() {
        if (downloadBanner == null || downloadBanner.getVisibility() != View.VISIBLE) return;
        downloadBanner.animate().cancel();
        downloadBanner.animate()
                .alpha(0f)
                .translationY(-dp(10))
                .setDuration(160)
                .withEndAction(() -> {
                    if (downloadBanner != null) {
                        downloadBanner.setVisibility(View.GONE);
                        downloadBanner.setAlpha(1f);
                        downloadBanner.setTranslationY(0f);
                    }
                })
                .start();
    }

    private void openLastDownloadedMedia() {
        MediaDownloadHelper.SavedMedia saved = lastSavedMedia;
        if (saved == null) return;
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        hideDownloadBannerAnimated();
        try {
            Intent viewIntent = new Intent(Intent.ACTION_VIEW);
            viewIntent.setDataAndType(saved.uri, saved.destination.mimeType);
            viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(viewIntent);
        } catch (Exception e) {
            toast(getString(R.string.toast_cannot_open_file, saved.destination.relativePath));
        }
    }

    // ---------- 顶部加载进度条 / 视频真全屏 / 长按图片与链接操作面板 ----------

    private void updatePageLoadProgress(int progress) {
        if (webLoadProgress == null) return;
        if (progress <= 0 || progress >= 100) {
            if (webLoadProgress.getVisibility() == View.VISIBLE) {
                webLoadProgress.setProgress(100, true);
                webLoadProgress.animate().cancel();
                webLoadProgress.animate()
                        .alpha(0f)
                        .setDuration(200)
                        .withEndAction(() -> {
                            if (webLoadProgress != null) {
                                webLoadProgress.setVisibility(View.GONE);
                                webLoadProgress.setProgress(0);
                                webLoadProgress.setAlpha(1f);
                            }
                        })
                        .start();
            }
            return;
        }
        webLoadProgress.animate().cancel();
        webLoadProgress.setAlpha(1f);
        if (webLoadProgress.getVisibility() != View.VISIBLE) {
            webLoadProgress.setVisibility(View.VISIBLE);
        }
        webLoadProgress.setProgress(Math.max(8, progress), true);
    }

    private void resetPageLoadProgress() {
        if (webLoadProgress == null) return;
        webLoadProgress.animate().cancel();
        webLoadProgress.setVisibility(View.GONE);
        webLoadProgress.setProgress(0);
        webLoadProgress.setAlpha(1f);
    }

    private void enterCustomFullscreenVideo(View view, WebChromeClient.CustomViewCallback callback) {
        if (view == null || fullscreenVideoContainer == null) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        if (customFullscreenView != null) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        customFullscreenView = view;
        customViewCallback = callback;
        fullscreenVideoContainer.removeAllViews();
        fullscreenVideoContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fullscreenVideoContainer.setVisibility(View.VISIBLE);
        fullscreenVideoContainer.setKeepScreenOn(true);
        setSystemBarsVisible(false);
    }

    private void exitCustomFullscreenVideo() {
        if (customFullscreenView == null) return;
        View view = customFullscreenView;
        WebChromeClient.CustomViewCallback cb = customViewCallback;
        customFullscreenView = null;
        customViewCallback = null;
        if (fullscreenVideoContainer != null) {
            fullscreenVideoContainer.removeView(view);
            fullscreenVideoContainer.setVisibility(View.GONE);
            fullscreenVideoContainer.setKeepScreenOn(false);
        }
        setSystemBarsVisible(true);
        if (cb != null) {
            try {
                cb.onCustomViewHidden();
            } catch (Exception ignored) {
            }
        }
    }

    private void setSystemBarsVisible(boolean visible) {
        Window window = getWindow();
        if (window == null) return;
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller == null) return;
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private boolean handleWebLongClick(WebView view, long accountId) {
        if (view == null || isFinishing() || isDestroyed()) return false;
        WebView.HitTestResult hit = view.getHitTestResult();
        if (hit == null) return false;
        int type = hit.getType();
        String extra = hit.getExtra();
        if (type == WebView.HitTestResult.IMAGE_TYPE) {
            if (extra == null || extra.trim().isEmpty()) return false;
            showWebContextMenu(view, accountId, extra.trim(), null);
            return true;
        }
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            if (extra == null || extra.trim().isEmpty()) return false;
            showWebContextMenu(view, accountId, null, extra.trim());
            return true;
        }
        if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            final String fallbackImg = extra != null ? extra.trim() : null;
            Message msg = Message.obtain(new Handler(Looper.getMainLooper()) {
                @Override
                public void handleMessage(@NonNull Message m) {
                    Bundle data = m.getData();
                    String href = data != null ? data.getString("url") : null;
                    String src = data != null ? data.getString("src") : null;
                    String imgUrl = (src != null && !src.trim().isEmpty()) ? src.trim() : fallbackImg;
                    String linkUrl = (href != null && !href.trim().isEmpty()) ? href.trim() : null;
                    if (imgUrl != null || linkUrl != null) {
                        showWebContextMenu(view, accountId, imgUrl, linkUrl);
                    }
                }
            });
            view.requestFocusNodeHref(msg);
            return true;
        }
        return false;
    }

    private void showWebContextMenu(WebView view, long accountId, String imageUrl, String linkUrl) {
        if (isFinishing() || isDestroyed()) return;
        if (activeContextDialog != null) {
            try {
                activeContextDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeContextDialog = null;
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_web_context_menu, null);
        TextView badge = content.findViewById(R.id.sheetBadge);
        TextView subtitle = content.findViewById(R.id.sheetSubtitle);
        LinearLayout actionsCard = content.findViewById(R.id.sheetActionsCard);
        TextView cancelBtn = content.findViewById(R.id.sheetCancel);

        boolean hasImage = imageUrl != null && !imageUrl.isEmpty();
        boolean hasLink = linkUrl != null && !linkUrl.isEmpty();
        badge.setText(hasImage ? R.string.sheet_badge_image : R.string.sheet_badge_link);
        String previewUrl = hasImage ? imageUrl : linkUrl;
        if (previewUrl != null && previewUrl.regionMatches(true, 0, "data:", 0, 5)) {
            subtitle.setText("data:image/...");
        } else {
            subtitle.setText(previewUrl != null ? previewUrl : "");
        }

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        int blue = ContextCompat.getColor(tc, R.color.blue);
        int iconColor = ContextCompat.getColor(tc, R.color.icon_primary);
        int textColor = ContextCompat.getColor(tc, R.color.text_primary);
        int lineColor = ContextCompat.getColor(tc, R.color.line);

        List<View> rows = new ArrayList<>();
        if (hasImage) {
            rows.add(makeSheetActionRow(tc, R.drawable.ic_download, blue,
                    getString(R.string.sheet_action_save_image), textColor, true, v -> {
                        dialog.dismiss();
                        String ua = view.getSettings() != null ? view.getSettings().getUserAgentString() : null;
                        handleWebDownload(view, accountId, imageUrl, ua, null, "image/*");
                    }));
            rows.add(makeSheetActionRow(tc, R.drawable.ic_copy, iconColor,
                    getString(R.string.sheet_action_copy_image_url), textColor, false, v -> {
                        dialog.dismiss();
                        copyTextToClipboard(imageUrl);
                    }));
        }
        if (hasLink) {
            rows.add(makeSheetActionRow(tc, R.drawable.ic_copy, iconColor,
                    getString(R.string.sheet_action_copy_link), textColor, false, v -> {
                        dialog.dismiss();
                        copyTextToClipboard(linkUrl);
                    }));
            if (linkUrl.regionMatches(true, 0, "http://", 0, 7)
                    || linkUrl.regionMatches(true, 0, "https://", 0, 8)) {
                rows.add(makeSheetActionRow(tc, R.drawable.ic_open_external, iconColor,
                        getString(R.string.sheet_action_open_external), textColor, false, v -> {
                            dialog.dismiss();
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(linkUrl)));
                            } catch (Exception ignored) {
                            }
                        }));
            }
        }

        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                View divider = new View(tc);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                dlp.leftMargin = dp(48);
                dlp.rightMargin = dp(14);
                divider.setLayoutParams(dlp);
                divider.setBackgroundColor(lineColor);
                actionsCard.addView(divider);
            }
            actionsCard.addView(rows.get(i));
        }

        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> {
            if (activeContextDialog == dialog) activeContextDialog = null;
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        activeContextDialog = dialog;
        dialog.show();
    }

    private View makeSheetActionRow(Context tc, int iconRes, int iconTint, String label,
                                    int textColor, boolean bold, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(tc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(onClick);

        ImageView iv = new ImageView(tc);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(20), dp(20));
        iv.setLayoutParams(ilp);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(iconTint));
        row.addView(iv);

        TextView tv = new TextView(tc);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        tv.setLayoutParams(tlp);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(14.5f);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(tv);
        return row;
    }

    private void copyTextToClipboard(String text) {
        if (text == null || text.isEmpty()) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Muse", text));
                toast(getString(R.string.toast_copied));
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- 应用内在线检查更新与一键安装（方案 A） ----------

    private void refreshUpdateCardUi() {
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        if (updateBadgeDot != null) {
            updateBadgeDot.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_update_dot));
            updateBadgeDot.setVisibility(availableUpdate != null ? View.VISIBLE : View.GONE);
        }
        if (updateVersionSub != null) {
            updateVersionSub.setText("v" + BuildConfig.VERSION_NAME);
            updateVersionSub.setTextColor(textMuted);
        }
        if (updateCard == null) return;
        updateCard.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        if (updateCardTitle != null) updateCardTitle.setTextColor(textPrimary);
        if (updateVersionSub != null) {
            if (availableUpdate != null) {
                updateVersionSub.setText(getString(R.string.drawer_update_available, availableUpdate.versionName));
                updateVersionSub.setTextColor(blue);
            } else {
                updateVersionSub.setText(getString(R.string.drawer_update_current, BuildConfig.VERSION_NAME));
                updateVersionSub.setTextColor(textMuted);
            }
        }
        if (btnCheckUpdate != null) {
            if (checkingUpdate) {
                btnCheckUpdate.setText(R.string.drawer_update_checking);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnCheckUpdate.setTextColor(textMuted);
                btnCheckUpdate.setEnabled(false);
            } else if (availableUpdate != null) {
                btnCheckUpdate.setText(R.string.drawer_update_go);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn_ok));
                btnCheckUpdate.setTextColor(Color.WHITE);
                btnCheckUpdate.setEnabled(true);
            } else {
                btnCheckUpdate.setText(R.string.drawer_update_check);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnCheckUpdate.setTextColor(btnGrayText);
                btnCheckUpdate.setEnabled(true);
            }
        }
    }

    private String currentAccountProxy() {
        if (store == null) return "";
        return MihomoCoreManager.get().proxyUrlForAccount(store.getCurrentId());
    }

    private void checkForUpdates(boolean userInitiated) {
        if (checkingUpdate || isFinishing() || isDestroyed()) return;
        checkingUpdate = true;
        refreshUpdateCardUi();
        final String proxy = currentAccountProxy();
        downloadExecutor.execute(() -> {
            try {
                AppUpdateHelper.ReleaseInfo info = AppUpdateHelper.fetchLatestRelease(proxy);
                if (store != null) store.setLastUpdateCheckAt(System.currentTimeMillis());
                boolean newer = AppUpdateHelper.isNewerVersion(info.versionName, BuildConfig.VERSION_NAME);
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (newer) {
                        availableUpdate = info;
                        refreshUpdateCardUi();
                        String skipped = store != null ? store.getSkippedUpdateTag() : "";
                        if (userInitiated || !info.tagName.equalsIgnoreCase(skipped)) {
                            showUpdateDialog(info);
                        }
                    } else {
                        availableUpdate = null;
                        refreshUpdateCardUi();
                        if (userInitiated) {
                            toast(getString(R.string.toast_update_latest, BuildConfig.VERSION_NAME));
                        }
                    }
                });
            } catch (Exception e) {
                Log.w("MuseUpdate", "check update failed: " + e.getMessage());
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    refreshUpdateCardUi();
                    if (userInitiated && !isFinishing() && !isDestroyed()) {
                        toast(getString(R.string.toast_update_check_failed));
                    }
                });
            }
        });
    }

    private void showUpdateDialog(AppUpdateHelper.ReleaseInfo info) {
        if (info == null || isFinishing() || isDestroyed()) return;
        if (activeUpdateDialog != null) {
            try {
                activeUpdateDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_app_update, null);
        TextView verBadge = content.findViewById(R.id.updateDialogVersion);
        TextView notesView = content.findViewById(R.id.updateDialogNotes);
        View notesScroll = content.findViewById(R.id.updateDialogNotesScroll);
        TextView btnNow = content.findViewById(R.id.btnUpdateNow);
        TextView btnLater = content.findViewById(R.id.btnUpdateLater);
        TextView btnSkip = content.findViewById(R.id.btnUpdateSkip);
        TextView btnBrowser = content.findViewById(R.id.btnUpdateBrowser);

        if (info.apkSizeBytes > 0) {
            verBadge.setText(getString(R.string.update_dialog_version_size_fmt,
                    BuildConfig.VERSION_NAME, info.versionName,
                    MediaDownloadHelper.formatBytes(info.apkSizeBytes)));
        } else {
            verBadge.setText(getString(R.string.update_dialog_version_fmt,
                    BuildConfig.VERSION_NAME, info.versionName));
        }
        String notes = (info.notes != null && !info.notes.isEmpty())
                ? info.notes : getString(R.string.update_notes_default);
        notesView.setText(notes);
        // 限制更新日志卡片最大高度，确保小屏不溢出
        notesView.post(() -> {
            int maxH = dp(210);
            if (notesScroll.getHeight() > maxH) {
                ViewGroup.LayoutParams lp = notesScroll.getLayoutParams();
                lp.height = maxH;
                notesScroll.setLayoutParams(lp);
            }
        });

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        btnNow.setOnClickListener(v -> {
            dialog.dismiss();
            if (drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent)) {
                drawerLayout.closeDrawer(drawerContent);
            }
            startApkUpdateDownload(info);
        });
        btnLater.setOnClickListener(v -> dialog.dismiss());
        btnSkip.setOnClickListener(v -> {
            if (store != null) store.setSkippedUpdateTag(info.tagName);
            dialog.dismiss();
        });
        btnBrowser.setOnClickListener(v -> {
            dialog.dismiss();
            openExternalUrl(info.htmlUrl);
        });
        dialog.setOnDismissListener(d -> {
            if (activeUpdateDialog == dialog) activeUpdateDialog = null;
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            int screenW = getResources().getDisplayMetrics().widthPixels;
            lp.width = Math.min(dp(336), Math.max(dp(260), screenW - dp(40)));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.48f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        activeUpdateDialog = dialog;
        dialog.show();
    }

    private void startApkUpdateDownload(AppUpdateHelper.ReleaseInfo info) {
        if (info == null) return;
        if (info.apkUrl == null || info.apkUrl.isEmpty()) {
            toast(getString(R.string.toast_update_no_apk));
            openExternalUrl(info.htmlUrl);
            return;
        }
        if (activeUpdateCancelFlag != null) {
            activeUpdateCancelFlag.set(true);
        }
        final AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeUpdateCancelFlag = cancelFlag;
        final String fileName = (info.apkName != null && !info.apkName.isEmpty())
                ? info.apkName : ("muse-launcher-" + info.tagName + ".apk");
        final File destFile = new File(new File(getCacheDir(), "updates"), fileName);
        final String proxy = currentAccountProxy();
        final long[] lastUiAt = {0L};

        showDownloadProgressBanner(UPDATE_DOWNLOAD_TOKEN, fileName, 0L, info.apkSizeBytes);
        downloadExecutor.execute(() -> {
            try {
                File apk = AppUpdateHelper.downloadApkToFile(
                        info.apkUrl, destFile, proxy,
                        new MediaDownloadHelper.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloadedBytes, long totalBytes) {
                                if (cancelFlag.get()) return;
                                long now = SystemClock.uptimeMillis();
                                if (downloadedBytes > 0 && (now - lastUiAt[0]) < 150L) return;
                                lastUiAt[0] = now;
                                long displayTotal = totalBytes > 0 ? totalBytes : info.apkSizeBytes;
                                runOnUiThread(() -> {
                                    if (!cancelFlag.get() && UPDATE_DOWNLOAD_TOKEN.equals(bannerDownloadToken)) {
                                        showDownloadProgressBanner(
                                                UPDATE_DOWNLOAD_TOKEN, fileName, downloadedBytes, displayTotal);
                                    }
                                });
                            }

                            @Override
                            public boolean isCancelled() {
                                return cancelFlag.get();
                            }
                        });
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                    if (cancelFlag.get() || isFinishing() || isDestroyed()) return;
                    pendingInstallApk = apk;
                    showUpdateReadyBanner(apk);
                    requestInstallApk(apk);
                });
            } catch (MediaDownloadHelper.DownloadCancelledException ignored) {
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                });
            } catch (Exception e) {
                Log.w("MuseUpdate", "APK download failed: " + e.getMessage());
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                    if (UPDATE_DOWNLOAD_TOKEN.equals(bannerDownloadToken)) {
                        bannerDownloadToken = null;
                        bannerShowsApkReady = false;
                        hideDownloadBannerAnimated();
                    }
                    if (!isFinishing() && !isDestroyed()) {
                        toast(getString(R.string.toast_update_download_failed));
                    }
                });
            }
        });
    }

    private void showUpdateReadyBanner(File apkFile) {
        if (isFinishing() || isDestroyed() || downloadBanner == null || apkFile == null) return;
        bannerDownloadToken = null;
        bannerShowsApkReady = true;
        Context tc = themedContext();
        if (downloadBadge != null && downloadBadgeIcon != null) {
            downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_done));
            downloadBadgeIcon.setImageResource(R.drawable.ic_check);
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        }
        if (textDownloadTitle != null) textDownloadTitle.setText(R.string.update_banner_ready);
        if (textDownloadSaved != null) textDownloadSaved.setText(apkFile.getName());
        if (downloadProgressBar != null) {
            downloadProgressBar.setIndeterminate(false);
            downloadProgressBar.setVisibility(View.GONE);
        }
        if (btnOpenDownload != null) {
            btnOpenDownload.setVisibility(View.VISIBLE);
            btnOpenDownload.setText(R.string.update_btn_install);
            btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_primary));
            btnOpenDownload.setTextColor(Color.WHITE);
        }
        revealDownloadBannerAnimated();
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        mainHandler.postDelayed(hideDownloadBannerRunnable, 8000);
    }

    private void requestInstallApk(File apkFile) {
        if (apkFile == null || !apkFile.exists() || isFinishing() || isDestroyed()) return;
        pendingInstallApk = apkFile;
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast(getString(R.string.toast_update_install_permission));
            try {
                Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                installPermissionLauncher.launch(permIntent);
            } catch (Exception e) {
                toast(getString(R.string.toast_update_install_failed));
            }
            return;
        }
        launchApkInstaller(apkFile);
    }

    private void launchApkInstaller(File apkFile) {
        if (apkFile == null || !apkFile.exists()) return;
        try {
            Uri uri = FileProvider.getUriForFile(
                    this, BuildConfig.APPLICATION_ID + ".fileprovider", apkFile);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(install);
        } catch (Exception e) {
            Log.w("MuseUpdate", "launch installer failed: " + e.getMessage());
            toast(getString(R.string.toast_update_install_failed));
        }
    }

    private void openExternalUrl(String url) {
        if (url == null || url.trim().isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())));
        } catch (Exception ignored) {
        }
    }

    private void refreshTeamChatBadgeUi() {
        if (teamChatBadge == null || teamChatController == null) return;
        List<Account> all = store.all();
        if (all.isEmpty()) {
            teamChatBadge.setVisibility(View.GONE);
            return;
        }
        teamChatBadge.setText(teamChatController.badgeText());
        teamChatBadge.setVisibility(View.VISIBLE);
    }

    @Override
    public void onBackPressed() {
        if (teamChatController != null && teamChatController.isOpen()) {
            teamChatController.close();
            return;
        }
        if (customFullscreenView != null) {
            exitCustomFullscreenVideo();
        } else if (drawerLayout == null) {
            finish();
        } else if (fullscreen) {
            exitFullscreen();
        } else if (drawerLayout.isDrawerOpen(drawerContent)) {
            drawerLayout.closeDrawer(drawerContent);
        } else if (currentWebView != null && currentWebView.canGoBack()) {
            currentWebView.goBack();
        } else {
            moveTaskToBack(true);
        }
    }

    // ---------- 账号操作 ----------

    private void openConfig(long id) {
        openConfig(id, null, false, false);
    }

    private void openConfig(long id, String proxyPreset, boolean autoTest, boolean autoSave) {
        Intent i = new Intent(this, AccountConfigActivity.class);
        i.putExtra("account_id", id);
        if (proxyPreset != null) {
            i.putExtra("proxy_preset", proxyPreset);
            i.putExtra("proxy_autotest", autoTest);
            i.putExtra("proxy_save", autoSave);
        }
        startActivityForResult(i, REQ_CONFIG);
    }

    private void addAccount() {
        addAccountForPreset(SitePreset.MUSE);
    }

    private void addAccountForPreset(SitePreset preset) {
        // 新环境继承当前账号的代理：国内直连外网 AI 平台不通，新环境沿用可用网络路径
        Account prev = store.findById(store.getCurrentId());
        Account a = store.addForPreset(preset, prev != null ? prev.proxy : null);
        if (!selectedSiteFilter.isEmpty() && !selectedSiteFilter.equals(a.siteId)) {
            selectedSiteFilter = "";
        }
        editId = -1;
        confirmDelId = -1;
        switchTo(a.id, true);
        toast(getString(R.string.toast_created, a.name));
    }

    private void addCustomAccount(String rawUrl, String customName) {
        Account prev = store.findById(store.getCurrentId());
        Account a = store.addCustom(rawUrl, customName, prev != null ? prev.proxy : null);
        if (a == null) {
            toast(getString(R.string.toast_invalid_url));
            return;
        }
        if (!selectedSiteFilter.isEmpty() && !selectedSiteFilter.equals(a.siteId)) {
            selectedSiteFilter = "";
        }
        editId = -1;
        confirmDelId = -1;
        switchTo(a.id, true);
        toast(getString(R.string.toast_created, a.name));
    }

    /** 清理该账号 WebView 的 HTTP 缓存；不动 Cookie 与站点存储，登录状态保留 */
    private void clearAccountCache(Account a) {
        if (a == null) return;
        if (webViews.get(a.id) == null && !switchTo(a.id, true)) return;
        WebView wv = webViews.get(a.id);
        if (wv == null) return;
        wv.clearCache(true);
        toast(getString(R.string.toast_cache_cleared_fmt, a.name));
    }

    // ---------- 配置备份与恢复 ----------

    private void showBackupDialog() {
        if (store == null || isFinishing() || isDestroyed()) return;
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int textDim = ContextCompat.getColor(tc, R.color.text_dim);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_update_dialog));
        root.setPadding(dp(16), dp(16), dp(16), dp(14));
        root.setFocusableInTouchMode(true);

        TextView title = new TextView(tc);
        title.setText(R.string.backup_dialog_title);
        title.setTextColor(textPrimary);
        title.setTextSize(16.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView desc = new TextView(tc);
        desc.setText(R.string.backup_dialog_desc);
        desc.setTextColor(textMuted);
        desc.setTextSize(12f);
        desc.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(6);
        root.addView(desc, dLp);

        root.addView(makeBackupSectionLabel(tc, R.string.backup_section_export, textDim));
        LinearLayout exportRow = new LinearLayout(tc);
        exportRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(exportRow);
        TextView btnExport = makeDialogChipBtn(tc, getString(R.string.backup_btn_export), true, btnGrayText);
        TextView btnShare = makeDialogChipBtn(tc, getString(R.string.backup_btn_share), false, btnGrayText);
        addWeightedBtn(exportRow, btnExport, 0);
        addWeightedBtn(exportRow, btnShare, dp(6));

        TextView exportStatus = makeBackupStatus(tc, textMuted);
        root.addView(exportStatus);

        LinearLayout importHead = new LinearLayout(tc);
        importHead.setOrientation(LinearLayout.HORIZONTAL);
        importHead.setGravity(Gravity.BOTTOM);
        importHead.addView(makeBackupSectionLabel(tc, R.string.backup_section_import, textDim),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView btnPaste = makePastePill(tc);
        importHead.addView(btnPaste);
        root.addView(importHead);

        EditText input = new EditText(tc);
        input.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_input));
        input.setHint(R.string.backup_import_hint);
        input.setHintTextColor(textDim);
        input.setTextColor(textPrimary);
        input.setTextSize(12f);
        input.setTypeface(Typeface.MONOSPACE);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMinLines(3);
        input.setMaxLines(6);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inLp.topMargin = dp(6);
        root.addView(input, inLp);

        TextView importStatus = makeBackupStatus(tc, textMuted);
        root.addView(importStatus);

        TextView btnImport = makeDialogChipBtn(tc, getString(R.string.backup_btn_import), true, btnGrayText);
        LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        biLp.topMargin = dp(8);
        root.addView(btnImport, biLp);

        btnExport.setOnClickListener(v -> {
            haptic(v);
            List<Account> accounts = new ArrayList<>(store.all());
            List<TeamChatModels.TeamRoom> rooms = backupRooms();
            String json = BackupManager.exportJson(accounts, rooms);
            boolean copied = false;
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Muse backup", json));
                    copied = true;
                }
            } catch (Exception ignored) {
            }
            exportStatus.setText(copied
                    ? getString(R.string.backup_export_done_fmt, accounts.size(), rooms.size())
                    : getString(R.string.backup_export_failed));
            exportStatus.setVisibility(View.VISIBLE);
        });
        btnShare.setOnClickListener(v -> {
            haptic(v);
            shareBackupJson(BackupManager.exportJson(new ArrayList<>(store.all()), backupRooms()));
        });
        btnPaste.setOnClickListener(v -> {
            String clip = readClipboardText();
            if (clip.isEmpty()) {
                toast(getString(R.string.toast_clipboard_empty));
                return;
            }
            haptic(v);
            input.setText(clip);
            input.setSelection(input.getText().length());
        });

        // 二次点按确认：第一次解析并说明将发生什么，第二次才真正写入；期间改动输入则重新确认
        final BackupManager.BackupPayload[] pending = {null};
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence cs, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence cs, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                if (pending[0] == null) return;
                pending[0] = null;
                btnImport.setText(R.string.backup_btn_import);
                importStatus.setVisibility(View.GONE);
            }
        });
        btnImport.setOnClickListener(v -> {
            haptic(v);
            if (pending[0] != null) {
                BackupManager.BackupPayload payload = pending[0];
                pending[0] = null;
                if (applyBackup(payload)) {
                    dialog.dismiss();
                    toast(getString(R.string.backup_import_done_fmt,
                            payload.accounts.size(), payload.rooms.size()));
                } else {
                    btnImport.setText(R.string.backup_btn_import);
                    importStatus.setTextColor(LATENCY_RED);
                    importStatus.setText(R.string.backup_import_save_failed);
                    importStatus.setVisibility(View.VISIBLE);
                }
                return;
            }
            BackupManager.BackupPayload payload = BackupManager.importJson(input.getText().toString());
            importStatus.setVisibility(View.VISIBLE);
            if (!payload.isValid() || payload.isEmpty()) {
                importStatus.setTextColor(LATENCY_RED);
                importStatus.setText(backupErrorText(payload));
                return;
            }
            pending[0] = payload;
            importStatus.setTextColor(textMuted);
            importStatus.setText(getString(R.string.backup_import_confirm_fmt,
                    payload.accounts.size(), payload.rooms.size()));
            btnImport.setText(R.string.backup_btn_import_confirm);
        });

        android.widget.ScrollView scroll = new android.widget.ScrollView(tc);
        scroll.addView(root);
        dialog.setContentView(scroll);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int maxW = Math.min(getResources().getDisplayMetrics().widthPixels - dp(24), dp(380));
            dialog.getWindow().setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private TextView makeBackupSectionLabel(Context tc, int textRes, int color) {
        TextView tv = new TextView(tc);
        tv.setText(textRes);
        tv.setTextColor(color);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(14), 0, dp(6));
        return tv;
    }

    private TextView makeBackupStatus(Context tc, int color) {
        TextView tv = new TextView(tc);
        tv.setTextColor(color);
        tv.setTextSize(12f);
        tv.setLineSpacing(dp(2), 1f);
        tv.setPadding(0, dp(7), 0, 0);
        tv.setVisibility(View.GONE);
        return tv;
    }

    private List<TeamChatModels.TeamRoom> backupRooms() {
        return teamChatStore != null
                ? teamChatStore.listRooms() : new ArrayList<TeamChatModels.TeamRoom>();
    }

    private String backupErrorText(BackupManager.BackupPayload payload) {
        if (payload.isValid()) return getString(R.string.backup_error_nothing);
        if (BackupManager.ERROR_EMPTY.equals(payload.error)) return getString(R.string.backup_error_empty);
        if (BackupManager.ERROR_WRONG_FORMAT.equals(payload.error)) return getString(R.string.backup_error_format);
        if (BackupManager.ERROR_UNSUPPORTED_VERSION.equals(payload.error)) {
            return getString(R.string.backup_error_version);
        }
        return getString(R.string.backup_error_invalid);
    }

    private void shareBackupJson(String json) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.backup_share_title));
            send.putExtra(Intent.EXTRA_TEXT, json);
            startActivity(Intent.createChooser(send, getString(R.string.backup_share_title)));
        } catch (Exception e) {
            toast(getString(R.string.backup_export_failed));
        }
    }

    /** 合并写入备份：账号按「名称 + 网址」对上的更新、其余新增；群按名称对上的更新、其余新建。 */
    private boolean applyBackup(BackupManager.BackupPayload payload) {
        boolean wasEmpty = store.all().isEmpty();
        Map<Long, Long> idMap = store.mergeImported(payload.accounts);
        if (idMap == null) return false;
        if (teamChatStore != null) {
            List<Account> accounts = store.all();
            for (TeamChatModels.TeamRoom in : payload.rooms) {
                TeamChatModels.TeamRoom target = null;
                for (TeamChatModels.TeamRoom ex : teamChatStore.listRooms()) {
                    if (ex.name.equals(in.name)) {
                        target = ex;
                        break;
                    }
                }
                if (target == null) {
                    target = teamChatStore.createRoom(
                            in.name, TeamChatModels.TEMPLATE_BLANK, null, accounts);
                }
                long roomId = target.id;
                teamChatStore.updateRoomBriefAndMemory(roomId, in.brief, in.sharedMemory);
                teamChatStore.updateRoomContextSettings(
                        roomId, in.contextBudgetMode, in.threadIsolationMode);
                teamChatStore.updateAutonomousSettings(
                        roomId, in.autonomousChief, in.maxAutonomousSteps, in.allowDynamicRoleAssign);
                teamChatStore.clearPinnedFacts(roomId);
                for (String fact : in.pinnedFacts) teamChatStore.pinMessageToMemory(roomId, fact);
                teamChatStore.saveRoomConfig(roomId, BackupManager.remapConfig(in.config, idMap));
            }
        }
        renderAccounts();
        refreshTeamChatBadgeUi();
        refreshLogged(true);
        long cur = store.getCurrentId();
        if (wasEmpty && cur >= 0) switchTo(cur, true);
        return true;
    }

    private void showAddAccountDialog() {
        if (isFinishing() || isDestroyed()) return;
        Context tc = themedContext();
        int colorText = ContextCompat.getColor(tc, R.color.text_primary);
        int colorMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorDim = ContextCompat.getColor(tc, R.color.text_dim);
        int colorBlue = ContextCompat.getColor(tc, R.color.blue);
        int colorGreen = ContextCompat.getColor(tc, R.color.green);
        int colorLine = ContextCompat.getColor(tc, R.color.line);
        int colorCard = ContextCompat.getColor(tc, R.color.card_bg);

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(16));
        root.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_update_dialog));

        TextView title = new TextView(tc);
        title.setText(R.string.add_site_dialog_title);
        title.setTextColor(colorText);
        title.setTextSize(16.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        // 各平台已有账号数，卡片上直接可见
        Map<String, Integer> existing = new java.util.HashMap<>();
        for (Account acc : store.all()) {
            String sid = acc.siteId != null && !acc.siteId.isEmpty() ? acc.siteId : SitePreset.ID_MUSE;
            Integer c = existing.get(sid);
            existing.put(sid, c == null ? 1 : c + 1);
        }

        // 内置 AI 平台 2 列卡片网格
        List<SitePreset> presets = SitePreset.allPresets();
        LinearLayout grid = new LinearLayout(tc);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = dp(12);
        grid.setLayoutParams(glp);

        for (int i = 0; i < presets.size(); i += 2) {
            LinearLayout row = new LinearLayout(tc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);
            row.setLayoutParams(rlp);

            for (int col = 0; col < 2; col++) {
                int idx = i + col;
                if (idx >= presets.size()) {
                    View spacer = new View(tc);
                    row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                final SitePreset preset = presets.get(idx);
                int accent = presetAccent(preset.id, colorBlue);

                LinearLayout card = new LinearLayout(tc);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setBackground(pressableBg(tc, colorCard, dp(14), colorLine));
                card.setPadding(dp(10), dp(10), dp(10), dp(10));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col == 0) clp.rightMargin = dp(8);
                card.setLayoutParams(clp);

                ImageView badge = new ImageView(tc);
                badge.setImageBitmap(SiteIconHelper.renderPlatformBadge(tc, preset.id, 36, darkTheme));
                badge.setScaleType(ImageView.ScaleType.FIT_CENTER);
                card.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));

                LinearLayout texts = new LinearLayout(tc);
                texts.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                tlp.leftMargin = dp(9);
                card.addView(texts, tlp);

                Integer have = existing.get(preset.id);
                TextView pName = new TextView(tc);
                if (have != null && have > 0) {
                    String cnt = getString(R.string.add_site_existing_fmt, have);
                    SpannableString ns = new SpannableString(preset.label + "  " + cnt);
                    int from = preset.label.length() + 2;
                    ns.setSpan(new ForegroundColorSpan(accent), from, ns.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ns.setSpan(new android.text.style.RelativeSizeSpan(0.72f), from, ns.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    pName.setText(ns);
                } else {
                    pName.setText(preset.label);
                }
                pName.setTextColor(colorText);
                pName.setTextSize(14f);
                pName.setTypeface(Typeface.DEFAULT_BOLD);
                pName.setMaxLines(1);
                pName.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(pName);

                TextView pHost = new TextView(tc);
                pHost.setText(MuseUrlHelper.displayHost(preset.url));
                pHost.setTextColor(colorMuted);
                pHost.setTextSize(10.5f);
                pHost.setMaxLines(1);
                pHost.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(pHost);

                card.setContentDescription(preset.label + " " + MuseUrlHelper.displayHost(preset.url));
                attachPressScale(card);
                card.setOnClickListener(v -> {
                    haptic(v);
                    dialog.dismiss();
                    addAccountForPreset(preset);
                });
                row.addView(card);
            }
            grid.addView(row);
        }
        root.addView(grid);

        // 自定义网址区：标题 + 粘贴快捷键
        LinearLayout customHead = new LinearLayout(tc);
        customHead.setOrientation(LinearLayout.HORIZONTAL);
        customHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chlp.topMargin = dp(6);
        root.addView(customHead, chlp);

        TextView customTitle = new TextView(tc);
        customTitle.setText(R.string.add_site_custom_title);
        customTitle.setTextColor(colorMuted);
        customTitle.setTextSize(12f);
        customTitle.setTypeface(Typeface.DEFAULT_BOLD);
        customHead.addView(customTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pasteBtn = makePastePill(tc);
        customHead.addView(pasteBtn);

        EditText urlEt = new EditText(tc);
        urlEt.setHint(R.string.add_site_custom_url_hint);
        urlEt.setTextColor(colorText);
        urlEt.setHintTextColor(colorDim);
        urlEt.setTextSize(13.5f);
        urlEt.setSingleLine(true);
        urlEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlEt.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        urlEt.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_input));
        urlEt.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(6);
        urlEt.setLayoutParams(ulp);
        root.addView(urlEt);

        // 实时预览规范化后的网址，输入域名即可
        TextView preview = new TextView(tc);
        preview.setTextSize(11f);
        preview.setMaxLines(1);
        preview.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams pvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pvlp.topMargin = dp(5);
        pvlp.leftMargin = dp(2);
        root.addView(preview, pvlp);

        LinearLayout customBottom = new LinearLayout(tc);
        customBottom.setOrientation(LinearLayout.HORIZONTAL);
        customBottom.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cblp.topMargin = dp(8);
        customBottom.setLayoutParams(cblp);

        EditText nameEt = new EditText(tc);
        nameEt.setHint(R.string.add_site_custom_name_hint);
        nameEt.setTextColor(colorText);
        nameEt.setHintTextColor(colorDim);
        nameEt.setTextSize(13.5f);
        nameEt.setSingleLine(true);
        nameEt.setInputType(InputType.TYPE_CLASS_TEXT);
        nameEt.setImeOptions(EditorInfo.IME_ACTION_DONE);
        nameEt.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_input));
        nameEt.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nlp.rightMargin = dp(8);
        nameEt.setLayoutParams(nlp);
        customBottom.addView(nameEt);

        TextView addBtn = new TextView(tc);
        addBtn.setText(R.string.add_site_custom_add);
        addBtn.setTextColor(0xFFFFFFFF);
        addBtn.setTextSize(13.5f);
        addBtn.setTypeface(Typeface.DEFAULT_BOLD);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_blue_btn));
        addBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        attachPressScale(addBtn);
        customBottom.addView(addBtn);
        root.addView(customBottom);

        Runnable refreshPreview = () -> {
            String raw = urlEt.getText().toString().trim();
            String normalized = SitePreset.normalizeUrl(raw);
            if (raw.isEmpty()) {
                preview.setText(R.string.add_site_url_tip);
                preview.setTextColor(colorDim);
            } else if (normalized == null) {
                preview.setText(R.string.add_site_url_invalid);
                preview.setTextColor(LATENCY_RED);
            } else {
                SitePreset hit = SitePreset.matchByUrl(normalized);
                preview.setText(hit != null
                        ? getString(R.string.add_site_url_preview_site_fmt, normalized, hit.label)
                        : getString(R.string.add_site_url_preview_fmt, normalized));
                preview.setTextColor(colorGreen);
            }
            addBtn.setAlpha(normalized != null ? 1f : 0.45f);
        };
        urlEt.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refreshPreview.run();
            }
        });
        refreshPreview.run();

        Runnable submit = () -> {
            String normalized = SitePreset.normalizeUrl(urlEt.getText().toString().trim());
            if (normalized == null) {
                toast(getString(R.string.toast_invalid_url));
                urlEt.requestFocus();
                return;
            }
            haptic(addBtn);
            dialog.dismiss();
            addCustomAccount(normalized, nameEt.getText().toString().trim());
        };
        addBtn.setOnClickListener(v -> submit.run());
        nameEt.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });
        pasteBtn.setOnClickListener(v -> {
            String url = firstUrlIn(readClipboardText());
            if (url == null) {
                toast(getString(R.string.toast_clipboard_no_url));
                return;
            }
            haptic(v);
            urlEt.setText(url);
            urlEt.setSelection(urlEt.getText().length());
        });

        android.widget.ScrollView scroll = new android.widget.ScrollView(tc);
        scroll.addView(root);
        dialog.setContentView(scroll);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int maxW = Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(360));
            dialog.getWindow().setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private boolean switchTo(long id, boolean animate) {
        Account a = store.findById(id);
        if (a == null) return false;
        Account previous = store.findById(store.getCurrentId());
        // 路由是全局的（按账号认证分流），切换账号不改代理；只有新账号还不在路由表里时才需要同步
        if (MihomoCoreManager.get().routeFor(a.id) == null) syncProxyRouting();
        WebView target = getOrCreateWebView(a);
        if (target == null) return false;
        // 目标准备成功后才发布选中账号，避免失败时画面/代理/账号互相错位。
        store.setCurrent(id);
        renderAccounts();
        if (currentWebView != null && currentWebView != target
                && (previous == null || !shouldKeepInactiveWebViewAlive(previous.id))) {
            currentWebView.onPause();
        }

        boolean changed = currentWebView != target;
        applyWebViewSurfaceColor(target);
        target.animate().cancel();
        target.setVisibility(View.VISIBLE);
        target.onResume();
        if (changed && animate) {
            // 切换账号：新页面轻微淡入 + 上浮，避免生硬跳变
            target.setAlpha(0f);
            target.setTranslationY(dp(6));
            target.animate().alpha(1f).translationY(0f).setDuration(200)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .withEndAction(() -> {
                        target.setAlpha(1f);
                        target.setTranslationY(0f);
                    }).start();
        } else {
            target.setAlpha(1f);
            target.setTranslationY(0f);
        }
        currentWebView = target;
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            if (en.getValue() != target) {
                en.getValue().setVisibility(
                        shouldKeepInactiveWebViewAlive(en.getKey()) ? View.INVISIBLE : View.GONE);
            }
        }
        // M4: LRU 驱逐超出上限的旧账号页面（Profile 数据保留，仅页面状态丢弃）
        boolean markedEvicted = false;
        for (long evictedId : webViews.touchAndEvict(a.id, target)) {
            WebView old = webViews.remove(evictedId);
            if (old != null) {
                webLoaded.remove((int) evictedId);
                destroyWebView(old);
                Log.i("MuseWebview", "lru evict id=" + evictedId);
            }
            if (taskBoardEnabled && taskBoard.hasRunningTask(evictedId)) {
                taskBoard.markEvicted(evictedId);
                markedEvicted = true;
            }
        }
        if (markedEvicted) renderTaskBoard();

        // 目标页面若处于错误态：自动重新加载，避免停留在无法恢复的错误页（问题 1）
        if (webErrored.get((int) a.id, false)) {
            webErrored.put((int) a.id, false);
            loadStartAt.put((int) a.id, SystemClock.uptimeMillis());
            Log.i("MusePerf", "load reload-on-switch id=" + a.id);
            target.reload();
        }
        hideErrorOverlay();
        resetPageLoadProgress();
        updateBackToMuseButton();

        if (animate) showSplashFor(a);
        drawerLayout.closeDrawer(drawerContent);
        return true;
    }

    private void commitRename(long id) {
        Account a = store.findById(id);
        editId = -1;
        if (a == null) {
            renderAccounts();
            return;
        }
        String name = renameInput != null ? renameInput.getText().toString().trim() : "";
        if (name.length() > 16) name = name.substring(0, 16);
        if (name.isEmpty() || name.equals(a.name)) {
            renderAccounts();
            return;
        }
        if (!store.rename(id, name)) {
            renderAccounts();
            toast(getString(R.string.toast_config_save_failed));
            return;
        }
        // 已固定的桌面快捷方式同步新名称（图标不变，仅刷新 label）
        ShortcutsHelper.refresh(this, a, null);
        renderAccounts();
        toast(getString(R.string.toast_renamed, name));
    }

    private void deleteAccount(long id) {
        Account a = store.findById(id);
        if (a == null) return;
        if (!store.remove(id)) {
            toast(getString(R.string.toast_config_save_failed));
            return;
        }
        try {
            Profile p = profileStore.getProfile(profileName(id));
            if (p != null) {
                p.getCookieManager().removeAllCookies(null);
                p.getCookieManager().flush();
                p.getWebStorage().deleteAllData();
            }
            profileStore.deleteProfile(profileName(id));
        } catch (Exception ignored) {
        }
        // 销毁该账号的 WebView 实例
        WebView wv = webViews.remove(id);
        if (wv != null) {
            if (wv == currentWebView) currentWebView = null;
            webLoaded.remove((int) id);
            destroyWebView(wv);
        }
        // 同步清理：头像图片文件 + 桌面上残留的快捷方式（置灰失效）
        AvatarStore.clear(this, id);
        ShortcutsHelper.disable(this, id);
        editId = -1;
        confirmDelId = -1;
        taskBoard.removeByAccount(id);
        renderTaskBoard();
        renderAccounts();
        toast(getString(R.string.toast_deleted));
        long cur = store.getCurrentId();
        if (cur >= 0) switchTo(cur, true);
        else updateBackToMuseButton();
    }

    private void refreshLogged(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && lastLoggedProbeAt > 0
                && (now - lastLoggedProbeAt) < ResourcePolicy.LOGGED_PROBE_THROTTLE_MS) {
            return;
        }
        if (!probeRunning.compareAndSet(false, true)) {
            probeDirty.set(true); // 已有一轮在跑，结束后补一轮
            return;
        }
        lastLoggedProbeAt = now;
        probeQueue = new ArrayList<>(store.all());
        probeIndex = 0;
        probeChanged = false;
        probeStep();
    }

    private void probeStep() {
        if (probeQueue == null || probeIndex >= probeQueue.size()) {
            if (probeChanged && editId == -1 && confirmDelId == -1) renderAccounts();
            probeQueue = null;
            probeRunning.set(false);
            probeChanged = false;
            if (probeDirty.compareAndSet(true, false)) refreshLogged(true);
            return;
        }
        int end = Math.min(probeIndex + PROBE_CHUNK, probeQueue.size());
        for (int i = probeIndex; i < end; i++) {
            Account a = probeQueue.get(i);
            try {
                Profile p = profileStore.getProfile(profileName(a.id));
                String targetUrl = a.effectiveUrl();
                String cookies = p != null ? p.getCookieManager().getCookie(targetUrl) : null;
                boolean logged = SitePreset.hasLikelyLoginCookie(targetUrl, cookies);
                if (logged != a.logged) {
                    a.logged = logged;
                    probeChanged = true;
                }
            } catch (Exception ignored) {
            }
        }
        probeIndex = end;
        mainHandler.postDelayed(probeStep, 16); // 让出一帧再继续下一块
    }

    private String profileName(long id) {
        return "acct_" + id;
    }

    // ---------- 渲染 ----------

    private void renderAccounts() {
        if (railAvatars == null || accountList == null) return;
        Context tc = themedContext();
        renderSiteFilterBar(tc);
        railAvatars.removeAllViews();
        accountList.removeAllViews();
        String q = query();
        int shown = 0;
        for (Account a : store.all()) {
            if (!matches(a, q)) continue;
            shown++;
            railAvatars.addView(makeRailAvatar(tc, a));
            accountList.addView(makeDrawerRow(tc, a));
        }
        accCount.setText(getString(R.string.accounts_count_fmt, store.all().size()));
        emptyState.setVisibility(store.all().isEmpty() ? View.VISIBLE : View.GONE);
        drawerEmpty.setVisibility((!q.isEmpty() || !selectedSiteFilter.isEmpty()) && shown == 0
                ? View.VISIBLE : View.GONE);
        updateBackToMuseButton();
    }

    private void renderSiteFilterBar(Context tc) {
        if (siteFilterScroll == null || siteFilterBar == null) return;
        java.util.LinkedHashMap<String, Integer> counts = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, String> labels = new java.util.LinkedHashMap<>();
        for (Account a : store.all()) {
            String key = a.siteId != null && !a.siteId.isEmpty() ? a.siteId : SitePreset.ID_MUSE;
            Integer cur = counts.get(key);
            counts.put(key, cur == null ? 1 : cur + 1);
            if (!labels.containsKey(key)) {
                labels.put(key, SitePreset.ID_CUSTOM.equals(key)
                        ? getString(R.string.add_site_custom_title) : a.siteLabel());
            }
        }
        if (counts.size() <= 1) {
            selectedSiteFilter = "";
            siteFilterScroll.setVisibility(View.GONE);
            siteFilterBar.removeAllViews();
            return;
        }
        if (!selectedSiteFilter.isEmpty() && !counts.containsKey(selectedSiteFilter)) {
            selectedSiteFilter = "";
        }
        siteFilterScroll.setVisibility(View.VISIBLE);
        siteFilterBar.removeAllViews();
        siteFilterBar.addView(makeFilterChip(tc, "",
                getString(R.string.filter_all) + " (" + store.all().size() + ")"));
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            String key = entry.getKey();
            String label = labels.get(key) + " (" + entry.getValue() + ")";
            siteFilterBar.addView(makeFilterChip(tc, key, label));
        }
    }

    private TextView makeFilterChip(Context tc, String siteId, String text) {
        boolean active = siteId.equals(selectedSiteFilter);
        TextView chip = new TextView(tc);
        chip.setText(text);
        chip.setTextSize(11.5f);
        chip.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        chip.setTextColor(active ? 0xFFFFFFFF : ContextCompat.getColor(tc, R.color.btn_gray_text));
        chip.setBackground(ContextCompat.getDrawable(tc,
                active ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        chip.setPadding(dp(10), dp(5), dp(10), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> {
            if (!siteId.equals(selectedSiteFilter)) {
                selectedSiteFilter = siteId;
                renderAccounts();
            }
        });
        return chip;
    }

    private void refreshTaskBoardVisibility() {
        if (railTaskWrap != null) {
            railTaskWrap.setVisibility(taskBoardEnabled ? View.VISIBLE : View.GONE);
        }
        if (drawerTabBar != null) {
            drawerTabBar.setVisibility(taskBoardEnabled ? View.VISIBLE : View.GONE);
        }
        if (!taskBoardEnabled) {
            showingTaskTab = false;
        }
        boolean showTasks = taskBoardEnabled && showingTaskTab;
        if (accountListWrap != null) {
            accountListWrap.setVisibility(showTasks ? View.GONE : View.VISIBLE);
        }
        if (taskBoardPanel != null) {
            taskBoardPanel.setVisibility(showTasks ? View.VISIBLE : View.GONE);
        }
        Context tc = themedContext();
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        if (tabAccounts != null) {
            tabAccounts.setBackground(ContextCompat.getDrawable(tc, showTasks ? R.drawable.bg_editbtn : R.drawable.bg_blue_btn));
            tabAccounts.setTextColor(showTasks ? grayText : 0xFFFFFFFF);
        }
        if (tabTasks != null) {
            tabTasks.setBackground(ContextCompat.getDrawable(tc, showTasks ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
            tabTasks.setTextColor(showTasks ? 0xFFFFFFFF : grayText);
        }
    }

    private void renderTaskBoard() {
        renderTaskBoard(false);
    }

    private void renderTaskBoard(boolean forceList) {
        if (!taskBoardEnabled) {
            if (railTaskBadge != null) railTaskBadge.setVisibility(View.GONE);
            if (tabTasks != null) tabTasks.setText(R.string.tab_tasks);
            if (taskList != null && taskList.getChildCount() > 0) taskList.removeAllViews();
            taskListDirty = false;
            return;
        }
        TaskBoardStore.Snapshot snap = taskBoard.snapshot();
        if (railTaskBadge != null) {
            if (snap.totalCount() == 0) {
                railTaskBadge.setVisibility(View.GONE);
            } else {
                railTaskBadge.setVisibility(View.VISIBLE);
                railTaskBadge.setText(snap.totalCount() > 99 ? "99+" : String.valueOf(snap.totalCount()));
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(8));
                int color = snap.needsReviewCount > 0 ? 0xFFF59E0B
                        : (snap.runningCount > 0 ? 0xFF3B82F6 : 0xFF16A34A);
                bg.setColor(color);
                railTaskBadge.setBackground(bg);
            }
        }
        if (tabTasks != null) {
            tabTasks.setText(snap.totalCount() > 0
                    ? getString(R.string.tab_tasks_count, snap.totalCount())
                    : getString(R.string.tab_tasks));
        }
        if (taskList == null) return;

        boolean listVisible = forceList
                || (taskBoardEnabled && showingTaskTab
                && drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent));
        if (!listVisible) {
            taskListDirty = true;
            return;
        }
        taskListDirty = false;

        if (taskBoardSummary != null) {
            if (snap.totalCount() == 0) {
                taskBoardSummary.setText(R.string.task_board_empty_summary);
            } else {
                StringBuilder sb = new StringBuilder();
                if (snap.needsReviewCount > 0) {
                    sb.append(getString(R.string.task_summary_review, snap.needsReviewCount));
                }
                if (snap.runningCount > 0) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(getString(R.string.task_summary_running, snap.runningCount));
                }
                if (snap.completedCount > 0) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(getString(R.string.task_summary_completed, snap.completedCount));
                }
                taskBoardSummary.setText(sb.toString());
            }
        }
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setVisibility(snap.totalCount() > 0 ? View.VISIBLE : View.GONE);
        }
        if (taskBoardEmpty != null) {
            taskBoardEmpty.setVisibility(snap.totalCount() == 0 ? View.VISIBLE : View.GONE);
        }

        taskList.removeAllViews();
        if (snap.totalCount() == 0) return;

        Context tc = themedContext();
        List<TaskBoardStore.TaskBrief> inProgress = new ArrayList<>();
        List<TaskBoardStore.TaskBrief> done = new ArrayList<>();
        for (TaskBoardStore.TaskBrief b : snap.tasks) {
            if (b.state == TaskBoardStore.State.COMPLETED) done.add(b);
            else inProgress.add(b);
        }
        if (!inProgress.isEmpty()) {
            taskList.addView(makeTaskSectionHeader(tc, getString(R.string.task_section_in_progress, inProgress.size())));
            for (TaskBoardStore.TaskBrief b : inProgress) {
                taskList.addView(makeTaskCard(tc, b));
            }
        }
        if (!done.isEmpty()) {
            taskList.addView(makeTaskSectionHeader(tc, getString(R.string.task_section_completed, done.size())));
            for (TaskBoardStore.TaskBrief b : done) {
                taskList.addView(makeTaskCard(tc, b));
            }
        }
    }

    private View makeTaskSectionHeader(Context tc, String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
        tv.setTextSize(11f);
        tv.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(6);
        lp.leftMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View makeTaskCard(Context tc, TaskBoardStore.TaskBrief brief) {
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        card.setPadding(dp(11), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(8);
        card.setLayoutParams(clp);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        Account acct = store.findById(brief.accountId);
        if (acct != null) {
            topRow.addView(makeTile(tc, acct, dp(22), 11f));
            View gap = new View(this);
            topRow.addView(gap, new LinearLayout.LayoutParams(dp(6), 1));
        }

        TextView accName = new TextView(this);
        accName.setText(acct != null ? acct.name : getString(R.string.task_account_fallback, brief.accountId));
        accName.setTextColor(textPrimary);
        accName.setTextSize(12f);
        accName.setTypeface(null, Typeface.BOLD);
        accName.setMaxLines(1);
        accName.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(accName, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String statusLabel;
        int statusColor;
        if (brief.state == TaskBoardStore.State.NEEDS_REVIEW) {
            statusLabel = getString(R.string.task_status_review);
            statusColor = 0xFFD97706;
        } else if (brief.evicted) {
            statusLabel = getString(R.string.task_status_evicted);
            statusColor = 0xFF64748B;
        } else if (brief.state == TaskBoardStore.State.COMPLETED) {
            statusLabel = getString(R.string.task_status_completed);
            statusColor = 0xFF16A34A;
        } else {
            statusLabel = getString(R.string.task_status_running);
            statusColor = 0xFF2563EB;
        }
        TextView badge = new TextView(this);
        badge.setText(statusLabel);
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(10f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.RECTANGLE);
        badgeBg.setCornerRadius(dp(6));
        badgeBg.setColor(statusColor);
        badge.setBackground(badgeBg);
        topRow.addView(badge);

        TextView btnRemove = new TextView(this);
        btnRemove.setText("×");
        btnRemove.setTextColor(textMuted);
        btnRemove.setTextSize(16f);
        btnRemove.setTypeface(null, Typeface.BOLD);
        btnRemove.setGravity(Gravity.CENTER);
        btnRemove.setMinWidth(dp(26));
        btnRemove.setPadding(dp(4), 0, dp(4), 0);
        btnRemove.setOnClickListener(v -> {
            taskBoard.remove(brief.key);
            renderTaskBoard();
        });
        topRow.addView(btnRemove);

        card.addView(topRow);

        TextView titleView = new TextView(this);
        titleView.setText(localizeTaskText(brief.title));
        titleView.setTextColor(textPrimary);
        titleView.setTextSize(13f);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(5);
        titleView.setLayoutParams(tlp);
        card.addView(titleView);

        if (brief.summary != null && !brief.summary.isEmpty()) {
            TextView summaryView = new TextView(this);
            summaryView.setText(localizeTaskText(brief.summary));
            summaryView.setTextColor(textMuted);
            summaryView.setTextSize(11.5f);
            summaryView.setMaxLines(2);
            summaryView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(2);
            summaryView.setLayoutParams(slp);
            card.addView(summaryView);
        }

        card.setOnClickListener(v -> openTaskBrief(brief));
        return card;
    }

    private void openTaskBrief(TaskBoardStore.TaskBrief brief) {
        taskBoard.remove(brief.key);
        renderTaskBoard();
        Account a = store.findById(brief.accountId);
        if (a == null) {
            toast(getString(R.string.toast_account_missing));
            return;
        }
        boolean ok = switchTo(a.id, false);
        if (ok && currentWebView != null && MuseUrlHelper.isMusePage(brief.chatUrl)) {
            String curUrl = currentWebView.getUrl();
            String curNorm = TaskBoardStore.normalizeChatUrl(curUrl);
            if (!brief.chatUrl.equals(curNorm)
                    && (!START_URL.equals(brief.chatUrl) || !MuseUrlHelper.isMusePage(curUrl))) {
                currentWebView.loadUrl(brief.chatUrl);
            }
        }
    }

    private String query() {
        return searchInput != null ? searchInput.getText().toString().trim() : "";
    }

    /** 按 平台筛选 + 名称 + 标签 + 站点 过滤（忽略大小写，空 query 全匹配） */
    private boolean matches(Account a, String q) {
        if (!selectedSiteFilter.isEmpty()) {
            String sid = a.siteId != null ? a.siteId : SitePreset.ID_MUSE;
            if (!selectedSiteFilter.equals(sid)) return false;
        }
        if (q.isEmpty()) return true;
        String key = q.toLowerCase();
        if (a.name.toLowerCase().contains(key)) return true;
        if (a.siteLabel().toLowerCase().contains(key)) return true;
        if (a.siteHost().toLowerCase().contains(key)) return true;
        for (String t : a.tags) {
            if (t.toLowerCase().contains(key)) return true;
        }
        return false;
    }

    private void showSplashFor(Account a) {
        splashName.setText(a.name);
        splash.animate().cancel();
        if (splash.getVisibility() != View.VISIBLE) {
            splash.setAlpha(0f);
            splash.setVisibility(View.VISIBLE);
        }
        splash.animate().alpha(1f).setDuration(120).start();
        splashShownAt = SystemClock.uptimeMillis();
        webContainer.removeCallbacks(hideSplashRunnable);
        // 已加载过的账号不会再次触发 onPageFinished，直接短延时收起
        Boolean loaded = webLoaded.get((int) a.id);
        if (loaded != null && loaded) {
            webContainer.postDelayed(hideSplashRunnable, 450);
        }
        // 兜底：加载异常时也不会卡在过渡层
        webContainer.postDelayed(hideSplashRunnable, SPLASH_TIMEOUT_MS);
    }

    private void hideSplash() {
        webContainer.removeCallbacks(hideSplashRunnable);
        if (splash.getVisibility() != View.VISIBLE) return;
        splash.animate().cancel();
        splash.animate().alpha(0f).setDuration(180).withEndAction(() -> {
            splash.setVisibility(View.GONE);
            splash.setAlpha(1f);
        }).start();
    }

    private View makeRailAvatar(Context tc, Account a) {
        boolean active = a.id == store.getCurrentId();

        FrameLayout row = new FrameLayout(this);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        rlp.topMargin = dp(2);
        rlp.bottomMargin = dp(2);
        row.setLayoutParams(rlp);

        // 左侧边缘高对比选中指示条（类似 Discord / Slack，收缩态一眼辨认当前会话）
        if (active) {
            View bar = new View(this);
            bar.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_indicator));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    Math.max(dp(4), Math.round(getResources().getDisplayMetrics().density * 3.5f)),
                    dp(24),
                    Gravity.START | Gravity.CENTER_VERTICAL);
            row.addView(bar, blp);
        }

        // 外框 44dp + 内头像 36dp，留出完整 2dp 蓝环 + 2dp 呼吸间距，不再被头像本体遮挡
        FrameLayout wrap = new FrameLayout(this);
        wrap.setBackground(ContextCompat.getDrawable(tc,
                active ? R.drawable.bg_rail_active : R.drawable.bg_rail_btn));
        row.addView(wrap, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));

        View tile = makeTile(tc, a, dp(36), 19f);
        if (!active) {
            tile.setAlpha(darkTheme ? 0.68f : 0.82f);
        }
        wrap.addView(tile, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));

        View dot = new View(this);
        dot.setBackground(ContextCompat.getDrawable(tc,
                a.logged ? R.drawable.bg_dot_on : R.drawable.bg_dot_off));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(11), dp(11),
                Gravity.BOTTOM | Gravity.END);
        dlp.rightMargin = dp(2);
        dlp.bottomMargin = dp(2);
        wrap.addView(dot, dlp);

        row.setContentDescription(a.name);
        // 整行可点，按压回弹作用在头像框上
        attachPressScale(row, wrap);
        row.setOnClickListener(v -> {
            if (a.id != store.getCurrentId()) haptic(v);
            switchTo(a.id, true);
        });
        row.setOnLongClickListener(v -> showAccountQuickMenu(a, v));
        return row;
    }

    private View makeDrawerRow(Context tc, Account a) {
        int colorText = ContextCompat.getColor(tc, R.color.text_primary);
        int colorMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorDim = ContextCompat.getColor(tc, R.color.text_dim);
        int colorIcon = ContextCompat.getColor(tc, R.color.icon_gray);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(4);
        row.setLayoutParams(rlp);

        // 删除确认态
        if (confirmDelId == a.id) {
            row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
            TextView msg = new TextView(this);
            msg.setText(getString(R.string.confirm_delete_fmt, a.name));
            msg.setTextColor(colorText);
            msg.setTextSize(12.5f);
            msg.setLineSpacing(dp(2), 1f);
            row.addView(msg, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(makeTextBtn(tc, getString(R.string.btn_delete), true,
                    v -> deleteAccount(a.id)));
            row.addView(makeTextBtn(tc, getString(R.string.btn_cancel), false,
                    v -> {
                        confirmDelId = -1;
                        renderAccounts();
                    }));
            return row;
        }

        // 重命名编辑态
        if (editId == a.id) {
            row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
            row.addView(makeTile(tc, a, dp(40), 20f));

            EditText input = new EditText(this);
            input.setText(a.name);
            input.setTextColor(colorText);
            input.setHintTextColor(colorDim);
            input.setHint(R.string.rename_hint);
            input.setTextSize(13.5f);
            input.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rename));
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setPadding(dp(10), dp(7), dp(10), dp(7));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ilp.leftMargin = dp(8);
            input.setLayoutParams(ilp);
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    commitRename(a.id);
                    return true;
                }
                return false;
            });
            row.addView(input);
            renameInput = input;

            row.addView(makeIconBtn(tc, R.drawable.ic_check, 0xFFFFFFFF, R.drawable.bg_editbtn_ok,
                    getString(R.string.cd_rename), v -> commitRename(a.id)));
            row.addView(makeIconBtn(tc, R.drawable.ic_close, colorIcon, R.drawable.bg_editbtn,
                    getString(R.string.btn_cancel), v -> {
                        editId = -1;
                        renderAccounts();
                    }));
            row.post(() -> {
                input.requestFocus();
                input.selectAll();
            });
            return row;
        }

        // 常规态
        row.setBackground(ContextCompat.getDrawable(tc, a.id == store.getCurrentId()
                ? R.drawable.bg_row_active : R.drawable.bg_row));
        row.addView(makeTile(tc, a, dp(40), 20f));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = dp(11);
        info.setLayoutParams(ilp);

        TextView name = new TextView(this);
        name.setText(a.name);
        name.setTextColor(colorText);
        name.setTextSize(14.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(name);

        TextView sub = new TextView(this);
        sub.setText(accountStatusLine(tc, a));
        sub.setTextColor(colorMuted);
        sub.setTextSize(11.5f);
        sub.setPadding(0, dp(3), 0, 0);
        sub.setMaxLines(1);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(sub);

        row.addView(info);
        row.addView(makeIconBtn(tc, R.drawable.ic_settings, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_config), v -> openConfig(a.id)));
        row.addView(makeIconBtn(tc, R.drawable.ic_pencil, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_rename), v -> {
                    editId = a.id;
                    confirmDelId = -1;
                    renderAccounts();
                }));
        row.addView(makeIconBtn(tc, R.drawable.ic_trash, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_delete), v -> {
                    confirmDelId = a.id;
                    editId = -1;
                    renderAccounts();
                }));

        row.setOnClickListener(v -> {
            haptic(v);
            switchTo(a.id, true);
        });
        row.setOnLongClickListener(v -> showAccountQuickMenu(a, v));
        return row;
    }

    /** 账号头像磁贴：图片头像（圆角位图）优先，否则文字磁贴（按字宽自动缩放，双字不换行不裁切） */
    private View makeTile(Context tc, Account a, int sizePx, float textSp) {
        return AvatarTile.create(tc, sizePx, textSp, a);
    }

    private ImageButton makeIconBtn(Context tc, int icon, int tint, int bg, String cd,
                                    View.OnClickListener onClick) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setBackground(ContextCompat.getDrawable(tc, bg));
        b.setContentDescription(cd);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(5), dp(5), dp(5), dp(5));
        b.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(26), dp(26));
        lp.leftMargin = dp(3);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------- 交互与节点 UI 公共部件（AccountConfigActivity 也复用） ----------

    static final int LATENCY_FAST_MS = 150;
    static final int LATENCY_SLOW_MS = 400;
    static final int LATENCY_AMBER = 0xFFE39B0B;
    static final int LATENCY_RED = 0xFFE5484D;

    interface NodePickListener {
        void onPick(ProxyNode node);
    }

    /** 延迟分级配色：<150ms 绿，150–400ms 琥珀，>400ms 或超时红 */
    static int latencyColor(Context tc, int delayMs) {
        if (delayMs <= 0 || delayMs > LATENCY_SLOW_MS) return LATENCY_RED;
        if (delayMs >= LATENCY_FAST_MS) return LATENCY_AMBER;
        return ContextCompat.getColor(tc, R.color.green);
    }

    static final int DRAWER_LATENCY_FAST_MS = 300;
    static final int DRAWER_LATENCY_SLOW_MS = 800;

    /** 侧栏账号行的节点状态色：<300ms 绿，300–800ms 琥珀，超时/不可达/更慢红，未测速灰 */
    static int nodeStatusColor(Context tc, ProxyNode node) {
        if (node == null || node.isUntested()) return ContextCompat.getColor(tc, R.color.dot_off);
        if (!node.isAlive() || node.delayMs > DRAWER_LATENCY_SLOW_MS) return LATENCY_RED;
        if (node.delayMs >= DRAWER_LATENCY_FAST_MS) return LATENCY_AMBER;
        return ContextCompat.getColor(tc, R.color.green);
    }

    static String latencyText(Context tc, int delayMs) {
        return delayMs > 0 ? delayMs + "ms" : tc.getString(R.string.nodes_delay_timeout);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    static int dpOf(Context c, float v) {
        return Math.round(c.getResources().getDisplayMetrics().density * v);
    }

    static GradientDrawable roundRect(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    /** 圆角底 + 水波纹按压反馈；strokeColor 为 0 时不描边 */
    static android.graphics.drawable.Drawable pressableBg(Context tc, int color, float radiusPx,
                                                         int strokeColor) {
        GradientDrawable content = roundRect(color, radiusPx);
        if (strokeColor != 0) content.setStroke(Math.max(1, dpOf(tc, 1)), strokeColor);
        int ripple = withAlpha(ContextCompat.getColor(tc, R.color.text_primary), 0x24);
        return new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(ripple), content, roundRect(Color.WHITE, radiusPx));
    }

    /** 按下轻微缩小、松开回弹的触感反馈（不拦截点击） */
    static void attachPressScale(View v) {
        attachPressScale(v, v);
    }

    /** 触摸 source 时让 target 缩放（source 与 target 可为同一视图） */
    static void attachPressScale(View source, View target) {
        final float pressed = source == target ? 0.965f : 0.9f;
        source.setOnTouchListener((view, e) -> {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                target.animate().scaleX(pressed).scaleY(pressed).setDuration(80).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                target.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            }
            return false;
        });
    }

    static void hapticOn(View v) {
        if (v != null) v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    /** 小号着色胶囊（延迟、占用数等） */
    static TextView makePill(Context tc, String text, int color) {
        TextView pill = new TextView(tc);
        pill.setText(text);
        pill.setTextColor(color);
        pill.setTextSize(10.5f);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setIncludeFontPadding(false);
        pill.setMaxLines(1);
        pill.setBackground(roundRect(withAlpha(color, 0x26), dpOf(tc, 9)));
        pill.setPadding(dpOf(tc, 7), dpOf(tc, 3), dpOf(tc, 7), dpOf(tc, 3));
        return pill;
    }

    /** 延迟胶囊；未测速返回 null */
    static TextView makeLatencyPill(Context tc, int delayMs) {
        if (delayMs < 0) return null;
        return makePill(tc, latencyText(tc, delayMs), latencyColor(tc, delayMs));
    }

    static boolean nodeMatches(ProxyNode n, String query) {
        if (query == null || query.isEmpty()) return true;
        String key = query.toLowerCase(java.util.Locale.ROOT);
        return n.name.toLowerCase(java.util.Locale.ROOT).contains(key)
                || n.type.toLowerCase(java.util.Locale.ROOT).contains(key)
                || n.server.toLowerCase(java.util.Locale.ROOT).contains(key);
    }

    /** 可用节点按延迟升序在前，其次未测速，超时垫底；同档保持订阅原顺序 */
    static List<ProxyNode> sortNodesByLatency(List<ProxyNode> nodes) {
        List<ProxyNode> out = new ArrayList<>(nodes);
        java.util.Collections.sort(out, (a, b) -> {
            int ra = a.delayMs > 0 ? 0 : (a.delayMs < 0 ? 1 : 2);
            int rb = b.delayMs > 0 ? 0 : (b.delayMs < 0 ? 1 : 2);
            if (ra != rb) return ra - rb;
            return ra == 0 ? Integer.compare(a.delayMs, b.delayMs) : 0;
        });
        return out;
    }

    /**
     * 节点行：名称 + 协议/地址 + 角标（当前 / 占用数）+ 延迟胶囊 + 选中勾。
     * usedBadge / currentBadge 为 null 时不显示对应角标。
     */
    static View makeNodeRow(Context tc, ProxyNode n, boolean selected, String usedBadge,
                            String currentBadge) {
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int blue = ContextCompat.getColor(tc, R.color.blue);

        LinearLayout item = new LinearLayout(tc);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setBackground(pressableBg(tc,
                ContextCompat.getColor(tc, selected ? R.color.row_active : R.color.card_bg),
                dpOf(tc, 12), selected ? blue : 0));
        item.setPadding(dpOf(tc, 11), dpOf(tc, 9), dpOf(tc, 10), dpOf(tc, 9));
        item.setMinimumHeight(dpOf(tc, 48));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dpOf(tc, 6);
        item.setLayoutParams(ilp);

        LinearLayout left = new LinearLayout(tc);
        left.setOrientation(LinearLayout.VERTICAL);
        item.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout nameRow = new LinearLayout(tc);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        left.addView(nameRow);

        TextView nameTv = new TextView(tc);
        nameTv.setText(n.name);
        nameTv.setTextColor(textPrimary);
        nameTv.setTextSize(13f);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        nameTv.setMaxLines(1);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        // 限制名称最大宽度：过长时省略，角标始终完整可见
        nameRow.addView(nameTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f));
        nameTv.setMaxWidth(dpOf(tc, 170));
        if (currentBadge != null) {
            TextView b = makePill(tc, currentBadge, blue);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dpOf(tc, 6);
            nameRow.addView(b, blp);
        }
        if (usedBadge != null) {
            TextView b = makePill(tc, usedBadge, textMuted);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dpOf(tc, 6);
            nameRow.addView(b, blp);
        }

        TextView metaTv = new TextView(tc);
        metaTv.setText(n.type.toUpperCase(java.util.Locale.ROOT) + " · " + n.server + ":" + n.port);
        metaTv.setTextColor(textMuted);
        metaTv.setTextSize(11f);
        metaTv.setMaxLines(1);
        metaTv.setEllipsize(TextUtils.TruncateAt.END);
        metaTv.setPadding(0, dpOf(tc, 2), 0, 0);
        left.addView(metaTv);

        TextView pill = makeLatencyPill(tc, n.delayMs);
        if (pill != null) {
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.leftMargin = dpOf(tc, 8);
            item.addView(pill, plp);
        }
        if (selected) {
            ImageView check = new ImageView(tc);
            check.setImageResource(R.drawable.ic_check);
            check.setImageTintList(ColorStateList.valueOf(blue));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dpOf(tc, 18), dpOf(tc, 18));
            clp.leftMargin = dpOf(tc, 6);
            item.addView(check, clp);
        }
        return item;
    }

    static EditText makeSearchField(Context tc, int hintRes) {
        EditText et = new EditText(tc);
        et.setHint(hintRes);
        et.setTextColor(ContextCompat.getColor(tc, R.color.text_primary));
        et.setHintTextColor(ContextCompat.getColor(tc, R.color.text_dim));
        et.setTextSize(13f);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        et.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_input));
        android.graphics.drawable.Drawable icon = ContextCompat.getDrawable(tc, R.drawable.ic_search);
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(ContextCompat.getColor(tc, R.color.icon_search));
            icon.setBounds(0, 0, dpOf(tc, 16), dpOf(tc, 16));
            et.setCompoundDrawablesRelative(icon, null, null, null);
            et.setCompoundDrawablePadding(dpOf(tc, 7));
        }
        et.setPadding(dpOf(tc, 10), dpOf(tc, 8), dpOf(tc, 10), dpOf(tc, 8));
        return et;
    }

    /**
     * 可搜索、按延迟排序的节点选择器。
     * usage：节点名 → 其他账号占用数（可为 null）；header：列表上方的附加区域（可为 null）。
     */
    static Dialog showNodePickerDialog(android.app.Activity act, Context tc, CharSequence titleText,
                                       List<ProxyNode> nodes, String selectedName,
                                       Map<String, Integer> usage, View header,
                                       NodePickListener listener) {
        Dialog dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_update_dialog));
        root.setPadding(dpOf(tc, 16), dpOf(tc, 16), dpOf(tc, 16), dpOf(tc, 12));
        // 搜索框不抢初始焦点，避免一打开就弹出键盘遮住列表
        root.setFocusableInTouchMode(true);

        TextView title = new TextView(tc);
        title.setText(titleText);
        title.setTextColor(ContextCompat.getColor(tc, R.color.text_primary));
        title.setTextSize(16f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(title);

        if (header != null) {
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dpOf(tc, 10);
            root.addView(header, hlp);
        }

        EditText search = makeSearchField(tc, R.string.node_search_hint);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dpOf(tc, 10);
        root.addView(search, slp);

        TextView countTv = new TextView(tc);
        countTv.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
        countTv.setTextSize(11f);
        LinearLayout.LayoutParams ctlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctlp.topMargin = dpOf(tc, 7);
        root.addView(countTv, ctlp);

        android.widget.ScrollView scroll = new android.widget.ScrollView(tc);
        int listH = Math.min(dpOf(tc, 340),
                Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.42f));
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listH);
        sclp.topMargin = dpOf(tc, 6);
        root.addView(scroll, sclp);

        LinearLayout listBox = new LinearLayout(tc);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);

        final List<ProxyNode> sorted = sortNodesByLatency(nodes);
        Runnable render = () -> {
            listBox.removeAllViews();
            String q = search.getText().toString().trim();
            int shown = 0;
            for (ProxyNode n : sorted) {
                if (!nodeMatches(n, q)) continue;
                shown++;
                boolean selected = n.name.equals(selectedName);
                Integer used = usage != null ? usage.get(n.name) : null;
                View row = makeNodeRow(tc, n, selected,
                        used != null && used > 0
                                ? tc.getString(R.string.nodes_badge_used_fmt, used) : null,
                        null);
                row.setOnClickListener(v -> {
                    hapticOn(v);
                    dialog.dismiss();
                    listener.onPick(n);
                });
                listBox.addView(row);
            }
            countTv.setText(shown == 0
                    ? tc.getString(R.string.node_search_empty)
                    : tc.getString(R.string.node_picker_count_fmt, shown, sorted.size()));
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                render.run();
            }
        });
        render.run();

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int maxW = Math.min(act.getResources().getDisplayMetrics().widthPixels - dpOf(tc, 24),
                    dpOf(tc, 380));
            dialog.getWindow().setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
        return dialog;
    }

    /** 文本内嵌的圆角胶囊（账号行状态里的延迟） */
    private static final class PillSpan extends android.text.style.ReplacementSpan {
        private final int color;
        private final float padPx;
        private final float radiusPx;

        PillSpan(int color, float padPx, float radiusPx) {
            this.color = color;
            this.padPx = padPx;
            this.radiusPx = radiusPx;
        }

        @Override
        public int getSize(@NonNull android.graphics.Paint paint, CharSequence text, int start,
                           int end, android.graphics.Paint.FontMetricsInt fm) {
            return Math.round(measure(paint, text, start, end) + padPx * 2);
        }

        private float measure(android.graphics.Paint paint, CharSequence text, int start, int end) {
            float old = paint.getTextSize();
            paint.setTextSize(old * 0.9f);
            paint.setFakeBoldText(true);
            float w = paint.measureText(text, start, end);
            paint.setFakeBoldText(false);
            paint.setTextSize(old);
            return w;
        }

        @Override
        public void draw(@NonNull android.graphics.Canvas canvas, CharSequence text, int start,
                         int end, float x, int top, int y, int bottom,
                         @NonNull android.graphics.Paint paint) {
            int oldColor = paint.getColor();
            float oldSize = paint.getTextSize();
            float w = measure(paint, text, start, end);
            android.graphics.Paint.FontMetrics m = paint.getFontMetrics();
            android.graphics.RectF r = new android.graphics.RectF(
                    x, y + m.ascent - padPx * 0.15f, x + w + padPx * 2, y + m.descent + padPx * 0.15f);
            paint.setColor(withAlpha(color, 0x2B));
            canvas.drawRoundRect(r, radiusPx, radiusPx, paint);
            paint.setColor(color);
            paint.setTextSize(oldSize * 0.9f);
            paint.setFakeBoldText(true);
            canvas.drawText(text, start, end, x + padPx, y, paint);
            paint.setFakeBoldText(false);
            paint.setTextSize(oldSize);
            paint.setColor(oldColor);
        }
    }

    private void haptic(View v) {
        hapticOn(v != null ? v : getWindow().getDecorView());
    }

    private static int presetAccent(String siteId, int fallback) {
        if (SitePreset.ID_MUSE.equals(siteId)) return 0xFF2F7CF6;
        if (SitePreset.ID_CUE.equals(siteId)) return 0xFF12A5C6;
        if (SitePreset.ID_CHATGPT.equals(siteId)) return 0xFF10A37F;
        if (SitePreset.ID_CLAUDE.equals(siteId)) return 0xFFD97757;
        if (SitePreset.ID_GEMINI.equals(siteId)) return 0xFF8E75F0;
        if (SitePreset.ID_DEEPSEEK.equals(siteId)) return 0xFF4D6BFE;
        return fallback;
    }

    private TextView makePastePill(Context tc) {
        TextView b = new TextView(tc);
        b.setText(R.string.btn_paste);
        b.setTextColor(ContextCompat.getColor(tc, R.color.blue));
        b.setTextSize(12f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setBackground(pressableBg(tc,
                withAlpha(ContextCompat.getColor(tc, R.color.blue), 0x22), dp(9), 0));
        b.setPadding(dp(12), dp(5), dp(12), dp(5));
        {
            android.graphics.drawable.Drawable icon = ContextCompat.getDrawable(tc, R.drawable.ic_copy);
            if (icon != null) {
                icon = icon.mutate();
                icon.setTint(ContextCompat.getColor(tc, R.color.blue));
                icon.setBounds(0, 0, dp(13), dp(13));
                b.setCompoundDrawablesRelative(icon, null, null, null);
                b.setCompoundDrawablePadding(dp(4));
            }
        }
        return b;
    }

    /** 仅在用户点「粘贴」时读取剪贴板，避免系统反复弹出读取提示 */
    private String readClipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            return text != null ? text.toString().trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** 从任意文本里取第一段可规范化为 http(s) 网址的内容，取不到返回 null */
    private static String firstUrlIn(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("https?://[^\\s\"'<>]+", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(text);
        if (m.find() && SitePreset.normalizeUrl(m.group()) != null) return m.group();
        for (String token : text.trim().split("\\s+")) {
            if (!token.contains("://") && SitePreset.normalizeUrl(token) != null) return token;
        }
        return null;
    }

    /** 节点名 → 当前解析到该节点的账号数（节点分布一眼可见） */
    private Map<String, Integer> nodeUsage(long excludeAccountId) {
        Map<String, Integer> usage = new java.util.HashMap<>();
        if (nodePool == null || store == null || nodePool.size() == 0) return usage;
        List<Account> all = store.all();
        for (Account acc : all) {
            if (acc.id == excludeAccountId) continue;
            ProxyNode n = nodePool.resolveNodeForAccount(acc, all);
            if (n == null) continue;
            Integer c = usage.get(n.name);
            usage.put(n.name, c == null ? 1 : c + 1);
        }
        return usage;
    }

    private String nodeModeLabel(String mode) {
        if (Account.NODE_MODE_AUTO_RR.equals(mode)) return getString(R.string.config_node_mode_auto_rr);
        if (Account.NODE_MODE_AUTO_FAST.equals(mode)) return getString(R.string.config_node_mode_auto_fast);
        if (Account.NODE_MODE_MANUAL.equals(mode)) return getString(R.string.config_node_mode_manual);
        return getString(R.string.config_node_mode_proxy);
    }

    /** 修改账号的节点模式/绑定节点并立刻生效；失败回滚 */
    private boolean bindAccountNode(Account a, String mode, String nodeName, View source) {
        if (a == null) return false;
        String oldMode = a.nodeMode;
        String oldName = a.nodeName;
        a.nodeMode = mode;
        if (Account.NODE_MODE_MANUAL.equals(mode)) a.nodeName = nodeName != null ? nodeName : "";
        if (!store.save()) {
            a.nodeMode = oldMode;
            a.nodeName = oldName;
            toast(getString(R.string.toast_config_save_failed));
            return false;
        }
        syncProxyRouting();
        renderAccounts();
        haptic(source);
        toast(Account.NODE_MODE_MANUAL.equals(mode)
                ? getString(R.string.toast_node_bound_fmt, a.name, a.nodeName)
                : getString(R.string.toast_node_mode_fmt, a.name, nodeModeLabel(mode)));
        return true;
    }

    /** 长按菜单「快速切换节点」：模式快捷键 + 可搜索节点列表 */
    private void showQuickNodePicker(Account a) {
        if (a == null || nodePool == null || isFinishing() || isDestroyed()) return;
        if (nodePool.size() == 0) {
            toast(getString(R.string.config_node_pool_empty));
            showNodePoolDialog();
            return;
        }
        Context tc = themedContext();
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        String mode = a.nodeMode != null ? a.nodeMode : Account.NODE_MODE_PROXY;

        LinearLayout modes = new LinearLayout(tc);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        final Dialog[] holder = new Dialog[1];
        String[] ids = {Account.NODE_MODE_AUTO_RR, Account.NODE_MODE_AUTO_FAST, Account.NODE_MODE_PROXY};
        for (int i = 0; i < ids.length; i++) {
            final String id = ids[i];
            TextView chip = makeDialogChipBtn(tc, nodeModeLabel(id), id.equals(mode), grayText);
            chip.setMaxLines(1);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                bindAccountNode(a, id, null, v);
            });
            addWeightedBtn(modes, chip, i == 0 ? 0 : dp(6));
        }

        ProxyNode resolved = nodePool.resolveNodeForAccount(a, store.all());
        holder[0] = showNodePickerDialog(this, tc,
                getString(R.string.quick_node_title_fmt, a.name),
                nodePool.list(), resolved != null ? resolved.name : "",
                nodeUsage(a.id), modes,
                n -> bindAccountNode(a, Account.NODE_MODE_MANUAL, n.name, null));
    }

    private void reloadAccountPage(Account a) {
        if (a == null) return;
        if (a.id != store.getCurrentId() && !switchTo(a.id, true)) return;
        WebView wv = webViews.get(a.id);
        if (wv == null) return;
        webErrored.put((int) a.id, false);
        hideErrorOverlay();
        loadStartAt.put((int) a.id, SystemClock.uptimeMillis());
        wv.reload();
        if (drawerLayout != null) drawerLayout.closeDrawer(drawerContent);
        toast(getString(R.string.toast_page_reloading, a.name));
    }

    /** 账号当前所在页面网址（未加载过则用起始网址） */
    private String accountCurrentUrl(Account a) {
        WebView wv = webViews.get(a.id);
        String url = wv != null ? wv.getUrl() : null;
        return url != null && (url.startsWith("http://") || url.startsWith("https://"))
                ? url : a.effectiveUrl();
    }

    /** 侧栏/图标栏长按账号：底部快捷菜单，单手可达 */
    private boolean showAccountQuickMenu(Account a, View anchor) {
        if (a == null || isFinishing() || isDestroyed()) return false;
        if (anchor != null) anchor.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        Context tc = themedContext();
        int colorText = ContextCompat.getColor(tc, R.color.text_primary);
        int colorMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorIcon = ContextCompat.getColor(tc, R.color.icon_primary);

        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_sheet_surface));
        root.setPadding(dp(12), dp(8), dp(12), dp(14));

        View handle = new View(tc);
        handle.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_sheet_handle));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(10);
        root.addView(handle, hlp);

        LinearLayout head = new LinearLayout(tc);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(6), 0, dp(6), dp(8));
        head.addView(makeTile(tc, a, dp(40), 20f), new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout headText = new LinearLayout(tc);
        headText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        htlp.leftMargin = dp(11);
        head.addView(headText, htlp);
        TextView name = new TextView(tc);
        name.setText(a.name);
        name.setTextColor(colorText);
        name.setTextSize(15f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        headText.addView(name);
        TextView sub = new TextView(tc);
        sub.setText(accountStatusLine(tc, a));
        sub.setTextColor(colorMuted);
        sub.setTextSize(11.5f);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(3), 0, 0);
        headText.addView(sub);
        root.addView(head);

        root.addView(makeSheetItem(tc, R.drawable.ic_shield, null,
                getString(R.string.quick_switch_node), colorIcon, colorText, v -> {
                    sheet.dismiss();
                    showQuickNodePicker(a);
                }));
        root.addView(makeSheetItem(tc, 0, "\u21BB",
                getString(R.string.quick_reload_page), colorIcon, colorText, v -> {
                    sheet.dismiss();
                    reloadAccountPage(a);
                }));
        root.addView(makeSheetItem(tc, R.drawable.ic_trash, null,
                getString(R.string.quick_clear_cache), colorIcon, colorText, v -> {
                    sheet.dismiss();
                    clearAccountCache(a);
                }));
        root.addView(makeSheetItem(tc, R.drawable.ic_settings, null,
                getString(R.string.cd_config), colorIcon, colorText, v -> {
                    sheet.dismiss();
                    openConfig(a.id);
                }));
        root.addView(makeSheetItem(tc, R.drawable.ic_copy, null,
                getString(R.string.quick_copy_url), colorIcon, colorText, v -> {
                    sheet.dismiss();
                    copyTextToClipboard(accountCurrentUrl(a));
                }));
        final boolean[] armed = {false};
        final View[] delItem = new View[1];
        delItem[0] = makeSheetItem(tc, R.drawable.ic_trash, null,
                getString(R.string.cd_delete), LATENCY_RED, LATENCY_RED, v -> {
                    if (!armed[0]) {
                        // 二次点按确认，防误删
                        armed[0] = true;
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        TextView label = v.findViewWithTag("sheet_label");
                        if (label != null) {
                            label.setText(getString(R.string.quick_delete_confirm_fmt, a.name));
                        }
                        v.setBackground(pressableBg(tc, withAlpha(LATENCY_RED, 0x22), dp(12), 0));
                        return;
                    }
                    sheet.dismiss();
                    deleteAccount(a.id);
                });
        root.addView(delItem[0]);

        sheet.setContentView(root);
        Window w = sheet.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels, dp(520)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
        }
        sheet.show();
        return true;
    }

    private View makeSheetItem(Context tc, int iconRes, String glyph, String text, int iconColor,
                               int textColor, View.OnClickListener onClick) {
        LinearLayout item = new LinearLayout(tc);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setBackground(pressableBg(tc, Color.TRANSPARENT, dp(12), 0));
        item.setPadding(dp(12), 0, dp(12), 0);
        item.setMinimumHeight(dp(50));
        item.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        if (iconRes != 0) {
            ImageView iv = new ImageView(tc);
            iv.setImageResource(iconRes);
            iv.setImageTintList(ColorStateList.valueOf(iconColor));
            item.addView(iv, new LinearLayout.LayoutParams(dp(20), dp(20)));
        } else {
            TextView gv = new TextView(tc);
            gv.setText(glyph);
            gv.setTextColor(iconColor);
            gv.setTextSize(18f);
            gv.setGravity(Gravity.CENTER);
            gv.setIncludeFontPadding(false);
            item.addView(gv, new LinearLayout.LayoutParams(dp(20), dp(24)));
        }

        TextView label = new TextView(tc);
        label.setTag("sheet_label");
        label.setText(text);
        label.setTextColor(textColor);
        label.setTextSize(14.5f);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.leftMargin = dp(14);
        item.addView(label, llp);
        item.setOnClickListener(onClick);
        return item;
    }

    /** 账号状态行：登录点 + 状态 + 节点名（或站点域名）+ 已测速时的延迟胶囊 */
    private CharSequence accountStatusLine(Context tc, Account a) {
        ProxyNode node = nodePool != null ? nodePool.resolveNodeForAccount(a, store.all()) : null;
        String suffix = node != null ? node.name : a.siteHost();
        String status = getString(a.logged
                ? R.string.status_logged_site_fmt : R.string.status_not_logged_site_fmt, suffix);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("●  " + status);
        sb.setSpan(new ForegroundColorSpan(ContextCompat.getColor(tc,
                        a.logged ? R.color.green : R.color.dot_off)),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (node != null) {
            sb.append("  ");
            int from = sb.length();
            sb.append(node.isUntested()
                    ? getString(R.string.drawer_node_untested) : latencyText(tc, node.delayMs));
            sb.setSpan(new PillSpan(nodeStatusColor(tc, node), dp(5), dp(7)),
                    from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    // ---------- 内置 Mihomo 代理节点管理 ----------

    private void refreshProxyNodesBadgeUi() {
        if (proxyNodesBadge == null || nodePool == null) return;
        int count = nodePool.size();
        if (count > 0) {
            proxyNodesBadge.setText(getString(R.string.nodes_entry_count_fmt, count));
            proxyNodesBadge.setVisibility(View.VISIBLE);
        } else {
            proxyNodesBadge.setVisibility(View.GONE);
        }
    }

    /**
     * 账号/节点配置变化后调用：后台同步核心配置，再在主线程更新 WebView 全局代理。
     * 需要代理时先立即指向网关（核心还没就绪时页面打不开，但不会漏到直连），就绪后放行待加载的页面。
     */
    private void syncProxyRouting() {
        if (store == null) return;
        final List<Account> all = new ArrayList<>(store.all());
        final List<ProxyNode> nodes = nodePool != null ? nodePool.list() : new ArrayList<>();
        final MihomoCoreManager core = MihomoCoreManager.get();
        final int gen = ++proxySyncGeneration;
        boolean needGateway = ProxyRoutes.needsGateway(ProxyRoutes.plan(all,
                acc -> nodePool != null ? nodePool.resolveNodeForAccount(acc, all) : null));
        if (needGateway) ProxyHelper.applyGateway(core.gatewayProxyUrl(), null);
        proxyExecutor.execute(() -> {
            core.syncRouting(getApplicationContext(), nodes, all, nodePool);
            mainHandler.post(() -> {
                if (gen != proxySyncGeneration || isFinishing() || isDestroyed()) return;
                Runnable ready = () -> mainHandler.post(this::onProxyRoutingReady);
                if (core.isGatewayRequired()) {
                    ProxyHelper.applyGateway(core.gatewayProxyUrl(), ready);
                } else {
                    ProxyHelper.clear(ready);
                }
            });
        });
    }

    private void onProxyRoutingReady() {
        proxyReady = true;
        // 先装好 WebRTC 防护，再放行首次加载
        for (Map.Entry<Long, WebView> e : webViews.snapshot().entrySet()) applyRtcGuard(e.getKey(), e.getValue());
        updateKeepAlive();
        if (pendingProxyLoads.isEmpty()) return;
        List<Runnable> run = new ArrayList<>(pendingProxyLoads);
        pendingProxyLoads.clear();
        for (Runnable r : run) r.run();
    }

    /** 按设置与账号路由给 WebView 装上/摘掉 WebRTC 防护脚本（从下一次页面加载起生效）。 */
    private void applyRtcGuard(long accountId, WebView wv) {
        if (wv == null || store == null || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            return;
        }
        boolean want = store.isWebRtcGuardEnabled() && MihomoCoreManager.get().isProxiedAccount(accountId);
        ScriptHandler h = rtcGuards.get(wv);
        try {
            if (want && h == null) {
                rtcGuards.put(wv, WebViewCompat.addDocumentStartJavaScript(
                        wv, RTC_GUARD_JS, java.util.Collections.singleton("*")));
            } else if (!want && h != null) {
                h.remove();
                rtcGuards.remove(wv);
            }
        } catch (Exception e) {
            Log.w("MuseProxy", "WebRTC guard: " + e.getMessage());
        }
    }

    /** 有账号走代理且开启保活时运行前台服务，否则停止。 */
    private void updateKeepAlive() {
        if (store == null) return;
        MihomoCoreManager core = MihomoCoreManager.get();
        boolean wanted = store.isKeepAliveEnabled() && core.isGatewayRequired();
        if (wanted && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
                && !store.isNotificationPermissionAsked()
                && ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            store.setNotificationPermissionAsked();
            ActivityCompat.requestPermissions(this,
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        }
        ProxyKeepAliveService.sync(this, wanted, core.proxiedAccountCount());
    }

    /** 页面首次加载等代理路由就绪（且该账号已进入网关路由表）后再发出。 */
    private void loadWhenProxyReady(long accountId, WebView wv, String url) {
        MihomoCoreManager core = MihomoCoreManager.get();
        if (proxyReady && (!core.isGatewayRequired() || core.routeFor(accountId) != null)) {
            wv.loadUrl(url);
            return;
        }
        pendingProxyLoads.add(() -> {
            if (webViews.snapshot().containsValue(wv)) wv.loadUrl(url);
        });
        // 已就绪但这个账号还不在路由表里（新建账号）：补一次同步，完成后放行
        if (proxyReady) syncProxyRouting();
    }

    /** 本地网关的代理认证：用该账号自己的凭证应答，网关据此把它送到对应出口。 */
    private boolean answerGatewayAuth(long accountId, HttpAuthHandler handler, String host) {
        String[] cred = MihomoCoreManager.get().gatewayCredentials(accountId, host);
        if (cred == null) return false;
        handler.proceed(cred[0], cred[1]);
        return true;
    }

    /** 加载失败时优先说明代理侧原因（节点缺失 / 手动代理无效 / 核心异常）。 */
    private String describeLoadError(long accountId, WebResourceError error) {
        String desc = error != null && error.getDescription() != null ? error.getDescription().toString() : null;
        MihomoCoreManager core = MihomoCoreManager.get();
        if (!core.isGatewayRequired()) return desc;
        ProxyRoutes.Route r = core.routeFor(accountId);
        String why = null;
        if (r != null && r.problem == ProxyRoutes.Problem.NODE_MISSING) {
            why = getString(R.string.error_proxy_node_missing);
        } else if (r != null && r.problem == ProxyRoutes.Problem.MANUAL_INVALID) {
            why = getString(R.string.error_proxy_manual_invalid);
        } else if (!core.getLastError().isEmpty()) {
            why = getString(R.string.error_proxy_core_fmt, core.getLastError());
        }
        if (why == null) return desc;
        return desc != null ? why + "\n" + desc : why;
    }

    private void showNodePoolDialog() {
        if (nodePool == null || store == null) return;
        if (nodePoolDialog != null && nodePoolDialog.isShowing()) {
            nodePoolDialog.dismiss();
        }
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int textDim = ContextCompat.getColor(tc, R.color.text_dim);
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        nodePoolDialog = dialog;

        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_update_dialog));
        root.setPadding(dp(16), dp(16), dp(16), dp(14));
        // 输入框不抢初始焦点，打开弹窗时不弹键盘
        root.setFocusableInTouchMode(true);

        LinearLayout titleRow = new LinearLayout(tc);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(titleRow);

        TextView title = new TextView(tc);
        title.setText(R.string.nodes_dialog_title);
        title.setTextColor(textPrimary);
        title.setTextSize(16.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnPaste = makePastePill(tc);
        titleRow.addView(btnPaste);

        EditText input = new EditText(tc);
        input.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_input));
        input.setHint(R.string.nodes_input_hint);
        input.setHintTextColor(textDim);
        input.setTextColor(textPrimary);
        input.setTextSize(12.5f);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_VARIATION_URI);
        input.setMinLines(2);
        input.setMaxLines(4);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setPadding(dp(10), dp(9), dp(10), dp(9));
        if (!nodePool.getSubscriptionUrl().isEmpty()) {
            input.setText(nodePool.getSubscriptionUrl());
        }
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inLp.topMargin = dp(10);
        root.addView(input, inLp);

        LinearLayout row1 = new LinearLayout(tc);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r1Lp.topMargin = dp(8);
        root.addView(row1, r1Lp);

        TextView btnImport = makeDialogChipBtn(tc, getString(R.string.nodes_btn_import), true, btnGrayText);
        TextView btnRefresh = makeDialogChipBtn(tc, getString(R.string.nodes_btn_refresh), false, btnGrayText);
        TextView btnTest = makeDialogChipBtn(tc, getString(R.string.nodes_btn_test), false, btnGrayText);
        addWeightedBtn(row1, btnImport, 0);
        addWeightedBtn(row1, btnRefresh, dp(6));
        addWeightedBtn(row1, btnTest, dp(6));

        LinearLayout row2 = new LinearLayout(tc);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dp(6);
        root.addView(row2, r2Lp);

        TextView btnAutoAll = makeDialogChipBtn(tc, getString(R.string.nodes_btn_auto_all), false, btnGrayText);
        TextView btnClear = makeDialogChipBtn(tc, getString(R.string.nodes_btn_clear), false, btnGrayText);
        addWeightedBtn(row2, btnAutoAll, 0);
        addWeightedBtn(row2, btnClear, dp(6));

        // 导入/测速进行中的进度条 + 状态文案
        ProgressBar progress = new ProgressBar(tc, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(blue));
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        pgLp.topMargin = dp(8);
        root.addView(progress, pgLp);

        TextView statusTv = new TextView(tc);
        statusTv.setTextColor(textMuted);
        statusTv.setTextSize(12f);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(6);
        root.addView(statusTv, stLp);

        EditText search = makeSearchField(tc, R.string.node_search_hint);
        LinearLayout.LayoutParams seLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seLp.topMargin = dp(8);
        root.addView(search, seLp);

        // 地区筛选条 + 隐藏信息节点 / 按延迟排序开关
        android.widget.HorizontalScrollView filterScroll = new android.widget.HorizontalScrollView(tc);
        filterScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout filterChips = new LinearLayout(tc);
        filterChips.setOrientation(LinearLayout.HORIZONTAL);
        filterChips.setGravity(Gravity.CENTER_VERTICAL);
        filterScroll.addView(filterChips);
        LinearLayout.LayoutParams fsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fsLp.topMargin = dp(7);
        root.addView(filterScroll, fsLp);

        final String[] selectedRegion = {"ALL"};
        final boolean[] hideInfoNodes = {true};
        final boolean[] sortByLatency = {false};

        // 说明「点按节点 = 绑定到当前账号」，并显示当前账号正在用的节点
        TextView bindTip = new TextView(tc);
        bindTip.setTextColor(textDim);
        bindTip.setTextSize(11f);
        bindTip.setMaxLines(1);
        bindTip.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btLp.topMargin = dp(7);
        root.addView(bindTip, btLp);

        android.widget.ScrollView listScroll = new android.widget.ScrollView(tc);
        int listH = Math.min(dp(260),
                Math.round(getResources().getDisplayMetrics().heightPixels * 0.32f));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listH);
        scLp.topMargin = dp(6);
        root.addView(listScroll, scLp);

        LinearLayout listBox = new LinearLayout(tc);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listBox);

        final boolean[] busy = {false};
        final Runnable[] renderRef = new Runnable[1];
        Runnable renderList = () -> {
            listBox.removeAllViews();
            List<ProxyNode> nodes = nodePool.list();
            refreshProxyNodesBadgeUi();
            boolean hasNodes = !nodes.isEmpty();
            search.setVisibility(hasNodes ? View.VISIBLE : View.GONE);
            filterScroll.setVisibility(hasNodes ? View.VISIBLE : View.GONE);
            bindTip.setVisibility(hasNodes ? View.VISIBLE : View.GONE);
            listScroll.setVisibility(hasNodes ? View.VISIBLE : View.GONE);
            if (!hasNodes) {
                if (!busy[0]) statusTv.setText(R.string.nodes_status_empty);
                return;
            }
            // 重建地区与排序筛选胶囊
            filterChips.removeAllViews();
            String[] regionOrder = {"ALL", "HK", "JP", "SG", "US", "TW", "EU", "OTHER"};
            Map<String, Integer> regionCounts = new java.util.HashMap<>();
            for (ProxyNode n : nodes) {
                if (hideInfoNodes[0] && n.isInfoNode()) continue;
                String r = ProxyNode.inferRegion(n.name);
                Integer c = regionCounts.get(r);
                regionCounts.put(r, c == null ? 1 : c + 1);
            }
            if (!"ALL".equals(selectedRegion[0]) && !regionCounts.containsKey(selectedRegion[0])) {
                selectedRegion[0] = "ALL";
            }
            int chipIdx = 0;
            for (String reg : regionOrder) {
                if (!"ALL".equals(reg) && !regionCounts.containsKey(reg)) continue;
                String label = "ALL".equals(reg) ? "全部" : (reg + " " + regionCounts.get(reg));
                boolean active = reg.equals(selectedRegion[0]);
                TextView chip = makeFilterChip(tc, label, active, blue, btnGrayText);
                chip.setOnClickListener(v -> {
                    selectedRegion[0] = reg;
                    if (renderRef[0] != null) renderRef[0].run();
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
                if (chipIdx++ > 0) cp.leftMargin = dp(5);
                filterChips.addView(chip, cp);
            }
            TextView sortChip = makeFilterChip(tc, sortByLatency[0] ? "按延迟✓" : "按延迟",
                    sortByLatency[0], blue, btnGrayText);
            sortChip.setOnClickListener(v -> {
                sortByLatency[0] = !sortByLatency[0];
                if (renderRef[0] != null) renderRef[0].run();
            });
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
            spLp.leftMargin = dp(8);
            filterChips.addView(sortChip, spLp);

            TextView hideChip = makeFilterChip(tc, hideInfoNodes[0] ? "滤杂节点✓" : "含杂节点",
                    hideInfoNodes[0], blue, btnGrayText);
            hideChip.setOnClickListener(v -> {
                hideInfoNodes[0] = !hideInfoNodes[0];
                if (renderRef[0] != null) renderRef[0].run();
            });
            LinearLayout.LayoutParams hiLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
            hiLp.leftMargin = dp(5);
            filterChips.addView(hideChip, hiLp);

            Account cur = store.findById(store.getCurrentId());
            ProxyNode curNode = cur != null ? nodePool.resolveNodeForAccount(cur, store.all()) : null;
            String curNodeName = curNode != null ? curNode.name : "";
            if (cur == null) {
                bindTip.setVisibility(View.GONE);
            } else if (curNode != null) {
                bindTip.setText(getString(R.string.nodes_bind_tip_cur_fmt, cur.name, curNode.name));
            } else {
                bindTip.setText(getString(R.string.nodes_bind_tip_fmt, cur.name));
            }
            Map<String, Integer> usage = nodeUsage(cur != null ? cur.id : -1L);
            String q = search.getText().toString().trim();
            List<ProxyNode> filtered = NodePoolStore.filterAndSortNodes(
                    nodes, q, selectedRegion[0], hideInfoNodes[0], sortByLatency[0]);
            for (ProxyNode n : filtered) {
                boolean isCur = n.name.equals(curNodeName);
                Integer used = usage.get(n.name);
                View item = makeNodeRow(tc, n, isCur,
                        used != null && used > 0 ? getString(R.string.nodes_badge_used_fmt, used) : null,
                        isCur ? getString(R.string.nodes_badge_current) : null);
                item.setOnClickListener(v -> {
                    Account target = store.findById(store.getCurrentId());
                    if (target == null) return;
                    if (bindAccountNode(target, Account.NODE_MODE_MANUAL, n.name, v)
                            && renderRef[0] != null) {
                        renderRef[0].run();
                    }
                });
                listBox.addView(item);
            }
            if (filtered.isEmpty()) {
                TextView empty = new TextView(tc);
                empty.setText(R.string.node_search_empty);
                empty.setTextColor(textMuted);
                empty.setTextSize(12f);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, dp(24), 0, dp(24));
                listBox.addView(empty);
            }
        };
        renderRef[0] = renderList;

        Runnable showSummary = () -> {
            List<ProxyNode> nodes = nodePool.list();
            if (nodes.isEmpty()) return;
            int tested = 0;
            int alive = 0;
            for (ProxyNode n : nodes) {
                if (n.delayMs >= 0) tested++;
                if (n.delayMs > 0) alive++;
            }
            statusTv.setText(tested > 0
                    ? getString(R.string.nodes_summary_tested_fmt, nodes.size(), alive)
                    : getString(R.string.nodes_entry_count_fmt, nodes.size()));
        };

        View[] actionBtns = {btnImport, btnRefresh, btnTest, btnAutoAll, btnClear, btnPaste};
        Runnable syncBusyUi = () -> {
            progress.setVisibility(busy[0] ? View.VISIBLE : View.GONE);
            for (View b : actionBtns) {
                b.setEnabled(!busy[0]);
                b.setAlpha(busy[0] ? 0.45f : 1f);
            }
        };

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                renderList.run();
            }
        });

        showSummary.run();
        renderList.run();

        Runnable doImport = () -> {
            String raw = input.getText().toString().trim();
            if (raw.isEmpty()) {
                Toast.makeText(this, R.string.nodes_status_parse_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            busy[0] = true;
            syncBusyUi.run();
            statusTv.setText(R.string.nodes_status_importing);
            proxyExecutor.execute(() -> {
                try {
                    String content = raw;
                    String subUrlToSave = null;
                    if (ProxyNodeParser.isSubscriptionUrl(raw)) {
                        subUrlToSave = raw;
                        content = MihomoCoreManager.fetchSubscription(raw);
                    }
                    List<ProxyNode> parsed = ProxyNodeParser.parse(content);
                    if (parsed.isEmpty()) {
                        mainHandler.post(() -> {
                            busy[0] = false;
                            syncBusyUi.run();
                            statusTv.setText(R.string.nodes_status_parse_empty);
                        });
                        return;
                    }
                    nodePool.replaceNodes(parsed, subUrlToSave);
                    boolean coreOk = MihomoCoreManager.get().syncAndEnsureRunning(
                            getApplicationContext(), nodePool.list(), store.all(), nodePool);
                    mainHandler.post(() -> {
                        busy[0] = false;
                        if (isFinishing() || isDestroyed()) return;
                        syncBusyUi.run();
                        statusTv.setText(getString(coreOk
                                ? R.string.nodes_status_imported_fmt
                                : R.string.nodes_status_imported_no_core_fmt, parsed.size()));
                        search.setText("");
                        renderList.run();
                        syncProxyRouting();
                        renderAccounts();
                    });
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    mainHandler.post(() -> {
                        busy[0] = false;
                        syncBusyUi.run();
                        statusTv.setText(getString(R.string.nodes_status_import_fail, msg));
                    });
                }
            });
        };

        btnPaste.setOnClickListener(v -> {
            String clip = readClipboardText();
            if (clip.isEmpty()) {
                toast(getString(R.string.toast_clipboard_empty));
                return;
            }
            haptic(v);
            input.setText(clip);
            input.setSelection(input.getText().length());
        });
        btnImport.setOnClickListener(v -> doImport.run());
        btnRefresh.setOnClickListener(v -> {
            String savedSub = nodePool.getSubscriptionUrl();
            if (!savedSub.isEmpty()) {
                input.setText(savedSub);
            }
            doImport.run();
        });
        btnTest.setOnClickListener(v -> {
            List<ProxyNode> nodes = nodePool.list();
            if (nodes.isEmpty()) {
                Toast.makeText(this, R.string.nodes_status_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            busy[0] = true;
            syncBusyUi.run();
            statusTv.setText(getString(R.string.nodes_status_testing_fmt, nodes.size()));
            proxyExecutor.execute(() -> {
                Map<String, Integer> delays = MihomoCoreManager.get().testAllDelays(
                        getApplicationContext(), nodes, store.all(), nodePool);
                int okCount = 0;
                for (Map.Entry<String, Integer> e : delays.entrySet()) {
                    nodePool.updateDelay(e.getKey(), e.getValue());
                    if (e.getValue() > 0) okCount++;
                }
                nodePool.persist();
                int finalOk = okCount;
                mainHandler.post(() -> {
                    busy[0] = false;
                    if (isFinishing() || isDestroyed()) return;
                    syncBusyUi.run();
                    statusTv.setText(getString(R.string.nodes_status_tested_fmt, finalOk, nodes.size()));
                    renderList.run();
                    syncProxyRouting();
                    renderAccounts();
                });
            });
        });
        btnAutoAll.setOnClickListener(v -> {
            List<Account> all = store.all();
            for (Account a : all) {
                a.nodeMode = Account.NODE_MODE_AUTO_RR;
            }
            store.save();
            syncProxyRouting();
            renderAccounts();
            renderList.run();
            haptic(v);
            Toast.makeText(this, getString(R.string.nodes_toast_auto_all_fmt, all.size()),
                    Toast.LENGTH_SHORT).show();
        });
        // 清空是破坏性操作：需 3 秒内再点一次确认
        final boolean[] clearArmed = {false};
        final Runnable disarmClear = () -> {
            clearArmed[0] = false;
            btnClear.setText(R.string.nodes_btn_clear);
            btnClear.setTextColor(btnGrayText);
        };
        btnClear.setOnClickListener(v -> {
            if (nodePool.size() > 0 && !clearArmed[0]) {
                clearArmed[0] = true;
                btnClear.setText(R.string.nodes_btn_clear_confirm);
                btnClear.setTextColor(LATENCY_RED);
                mainHandler.postDelayed(disarmClear, 3000);
                return;
            }
            mainHandler.removeCallbacks(disarmClear);
            disarmClear.run();
            nodePool.clear();
            MihomoCoreManager.get().stop();
            input.setText("");
            search.setText("");
            syncProxyRouting();
            renderAccounts();
            renderList.run();
        });
        dialog.setOnDismissListener(d -> mainHandler.removeCallbacks(disarmClear));

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int maxW = Math.min(getResources().getDisplayMetrics().widthPixels - dp(24), dp(380));
            dialog.getWindow().setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private TextView makeDialogChipBtn(Context tc, String label, boolean primary, int grayTextColor) {
        TextView tv = new TextView(tc);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(8), dp(8), dp(8), dp(8));
        tv.setBackground(ContextCompat.getDrawable(tc, primary ? R.drawable.bg_editbtn_ok : R.drawable.bg_editbtn));
        tv.setTextColor(primary ? Color.WHITE : grayTextColor);
        return tv;
    }

    private TextView makeFilterChip(Context tc, String label, boolean active, int accentBlue, int grayTextColor) {
        TextView tv = new TextView(tc);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(11.5f);
        tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tv.setPadding(dp(10), 0, dp(10), 0);
        tv.setBackground(ContextCompat.getDrawable(tc,
                active ? R.drawable.bg_pill_btn_primary : R.drawable.bg_pill_btn_muted));
        tv.setTextColor(active ? Color.WHITE : grayTextColor);
        return tv;
    }

    private void addWeightedBtn(LinearLayout row, View btn, int leftMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(btn, lp);
    }

    private TextView makeTextBtn(Context tc, String text, boolean danger,
                                 View.OnClickListener onClick) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(danger ? 0xFFFFFFFF : ContextCompat.getColor(tc, R.color.btn_gray_text));
        b.setTextSize(12);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ContextCompat.getDrawable(tc,
                danger ? R.drawable.bg_delbtn_ok : R.drawable.bg_editbtn));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------- 其他 ----------

    private void showWebViewUpgradeDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.webview_need_update_title)
                .setMessage(R.string.webview_need_update_msg)
                .setCancelable(false)
                .setPositiveButton(R.string.webview_update_btn, (d, w) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse("market://details?id=com.google.android.webview")));
                    } catch (Exception e) {
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                                    "https://play.google.com/store/apps/details?id=com.google.android.webview")));
                        } catch (Exception ignored) {
                        }
                    }
                    finish();
                })
                .setNegativeButton(R.string.btn_exit, (d, w) -> finish())
                .show();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** M3: 账号存储损坏/自愈提示（takeLoadNotice 取走即清，不重复弹） */
    private void checkStoreNotice() {
        String n = store.takeLoadNotice();
        if ("recovered".equals(n)) {
            toast(getString(R.string.toast_store_recovered));
        } else if ("corrupt".equals(n)) {
            toast(getString(R.string.toast_store_corrupt));
        }
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
