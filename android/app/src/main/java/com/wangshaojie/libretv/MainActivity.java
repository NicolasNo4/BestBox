package com.wangshaojie.libretv;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.*;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;

/**
 * 主界面 —— 参考 BT 暗夜影院 TV 交互升级版：
 *   - 极窄左侧深色图标栏（首页 / 电影 / 剧集 / 直播 / 搜索 / 我的）
 *   - 顶栏右上角常驻实时时钟
 *   - 独立常驻「搜索」工作台（26 键 / T9 九宫格 + 拼音首字母联想，绝不丢失输入）
 */
@androidx.media3.common.util.UnstableApi
public final class MainActivity extends Activity {
    private Store store;
    private LinearLayout content;
    private TextView status, emptyTitle, emptyHint, clockView;
    private AbsListView list;
    private boolean gridPressed, gridLongPressed;
    private Runnable gridLongPressTask;
    private LinearLayout sourceRow, groupRow;
    private int liveSourceIndex = 0;
    private final ExecutorService workers = Executors.newFixedThreadPool(5);
    private final List<Catalog.Item> items = new ArrayList<>(), shown = new ArrayList<>();
    private List<JSONObject> liveSources = new ArrayList<>();
    private int generation = 0;
    private String page = "home", group = "全部分组", ipv6Category = Ipv6LiveManager.CAT_ALL;
    private Button backButton;
    private LinearLayout headerView;
    private TextView pageTitle, ipv6SyncBanner;
    private LinearLayout ipv6CatRow;
    private final ExecutorService ipv6SyncExecutor = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean ipv6SyncCancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
    private boolean ipv6SyncRunning = false;
    private String ipv6SyncStatusText = "";
    private List<Catalog.Item> ipv6Channels = new ArrayList<>();
    // 5 列电视台实时静音小窗预览引擎（单实例复用，零多解码器崩溃，离开后自动截帧保鲜）
    private ExoPlayer livePreviewPlayer;
    private TextureView livePreviewTexture;
    private TextView livePreviewBadgeView;
    private String livePreviewBadgeRestText = "IPv4 HD";
    private String livePreviewUrl = "";
    private int livePreviewPos = -1;
    private Runnable pendingPreviewTask;
    private final LruCache<String, Bitmap> previewThumbs = new LruCache<>(24);
    // Infuse 个人媒体库状态
    private List<Catalog.Item> libraryItems = new ArrayList<>();
    private String activeMountFilter = "";
    private String activeLibraryCategory = "全部";
    private LinearLayout libraryCatRow;
    private boolean librarySyncRunning = false;
    private String libraryStatusText = "";
    private TextView libraryBannerView;
    private final Map<String, View> navigation = new LinkedHashMap<>();
    private final List<TextView> navLabels = new ArrayList<>();
    private final Map<String, View> navBars = new LinkedHashMap<>();
    private final Map<String, NavIcon> navIcons = new LinkedHashMap<>();
    private LinearLayout navRail, mainColumn;
    private View navDivider;
    private TextView navBrandSub;
    private boolean navExpanded = true;
    private android.animation.ValueAnimator navWidthAnimator;
    private final List<Future<?>> tasks = new ArrayList<>();
    private final Map<String, List<Catalog.Item>> grouped = new LinkedHashMap<>();
    private JSONObject channelHealth = new JSONObject();
    private boolean onlyAvailable;
    private String catalogType = "movie", catalogGenre = "全部", catalogRegion = "全部", catalogSort = "U";
    private float catalogMinRate = 0f;
    private int catalogOffset, restoreLiveIndex = -1;
    private boolean catalogLoading, catalogDone;
    private String restoreGroup = "";

    /** 常驻搜索工作台：切换页面或返回详情页时不销毁，输入文字与结果永不丢失 */
    private TvSearchView searchView;

    private final ArrayDeque<String> backStack = new ArrayDeque<>();
    private final Map<String, Snapshot> snapshots = new HashMap<>();
    private ScrollView mainScroll;
    private FrameLayout homeHeroSlot;
    private View homeHeroPrimaryBtn;
    private final Map<LinearLayout, TextView> sectionTitles = new IdentityHashMap<>();
    private boolean restoring;
    private boolean focusInitialized;
    private String lastMineTile = "favorites";
    private String sourceFilter = "all";
    private int lastSourceIndex = -1;
    private View lastContentFocus;
    private AppUpdater.ReleaseInfo latestRelease;
    private File pendingInstallApk;
    private boolean checkingUpdate;
    private int homeFavCount = -1, homeHistCount = -1;
    private final Handler clockHandler = new Handler(Looper.getMainLooper());
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (clockView != null && !isFinishing() && !isDestroyed()) {
                clockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
                clockHandler.postDelayed(this, 20000);
            }
        }
    };

    private static final class Snapshot {
        int scrollY, listPosition, listTop;
        String focusKey;
        final Map<String, Integer> hScroll = new HashMap<>();
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        if (Ui.tv(this)) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        else setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        boolean tv = Ui.tv(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(tv ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        Ui.inset(this, root);

        // ---- Disney+ 风格可展开毛玻璃侧边栏（TV）/ 底部玻璃导航栏（手机） ----
        LinearLayout nav = tv ? Ui.column(this) : Ui.row(this);
        navRail = nav;
        if (tv) {
            nav.setClipChildren(false);
            nav.setClipToPadding(false);
            nav.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    new int[]{0xE8161E34, 0xE60D1220, 0xEC080B14}));
            nav.setGravity(Gravity.START);
            nav.setPadding(Ui.dp(this, 8), Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 16));
            // 顶部极简扁平 BEST 品牌标
            LinearLayout brandRow = Ui.row(this);
            brandRow.setGravity(Gravity.CENTER_VERTICAL);
            brandRow.setPadding(Ui.dp(this, 8), 0, 0, Ui.dp(this, 18));
            ImageView mark = new ImageView(this);
            mark.setImageDrawable(new Ui.BrandEmblemDrawable(Ui.dp(this, 42)));
            mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            brandRow.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 36)));
            navBrandSub = Ui.label(this, "BestBox", 15, Ui.TEXT);
            navBrandSub.setTypeface(null, android.graphics.Typeface.BOLD);
            navBrandSub.setPadding(Ui.dp(this, 10), 0, 0, 0);
            brandRow.addView(navBrandSub);
            nav.addView(brandRow);
        } else {
            nav.setBackgroundColor(Ui.NAV_BG);
            nav.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        }

        // 「电视台」选项卡排在最前面；新增 Infuse 风格「媒体库」（网盘 / WebDAV / Emby）
        String[] names = tv
                ? new String[]{"电视台", "首页", "电影", "剧集", "媒体库", "搜索", "我的"}
                : new String[]{"电视台", "首页", "电影", "媒体库", "搜索", "我的"};
        String[] keys = tv
                ? new String[]{"live", "home", "movie", "tv", "library", "search", "my"}
                : new String[]{"live", "home", "movie", "library", "search", "my"};
        Runnable[] actions = tv
                ? new Runnable[]{this::live, this::home, () -> browsePrimary("movie"), () -> browsePrimary("tv"), this::library, this::search, this::mine}
                : new Runnable[]{this::live, this::home, () -> browsePrimary("movie"), this::library, this::search, this::mine};

        for (int n = 0; n < names.length; n++) {
            final Runnable act = actions[n];
            final String key = keys[n];
            if (tv) {
                LinearLayout itemRow = buildDisneyNavItem(names[n], key, () -> {
                    backStack.clear();
                    act.run();
                });
                navigation.put(key, itemRow);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 46));
                lp.setMargins(Ui.dp(this, 4), Ui.dp(this, 3), Ui.dp(this, 4), Ui.dp(this, 3));
                nav.addView(itemRow, lp);
            } else {
                Button button = Ui.navigation(this, names[n], key, () -> {
                    backStack.clear();
                    act.run();
                });
                navigation.put(key, button);
                nav.addView(button, new LinearLayout.LayoutParams(0, Ui.dp(this, 58), 1));
            }
        }
        if (tv) {
            nav.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
            TextView ver = Ui.label(this, "TV", 10, Ui.FAINT);
            ver.setGravity(Gravity.CENTER);
            ver.setPadding(Ui.dp(this, 16), 0, 0, 0);
            nav.addView(ver);
            root.addView(nav, new LinearLayout.LayoutParams(Ui.dp(this, 184), -1));
            View divider = new View(this);
            divider.setBackgroundColor(0x26FFFFFF);
            navDivider = divider;
            root.addView(divider, new LinearLayout.LayoutParams(1, -1));
        }

        // ---- 右侧主内容区（无固定占行标题栏，右上角轻量悬浮实时时钟） ----
        FrameLayout mainWrap = new FrameLayout(this);
        mainWrap.setClipChildren(false);
        mainWrap.setClipToPadding(false);

        LinearLayout main = Ui.column(this);
        mainColumn = main;
        main.setClipChildren(false);
        main.setClipToPadding(false);
        main.setPadding(Ui.dp(this, tv ? 28 : 14), Ui.dp(this, tv ? 14 : 8), Ui.dp(this, tv ? 28 : 14), 0);

        // 二级页面紧凑返回顶栏（一级页面整条 GONE，绝不粘在左上角占位置）
        LinearLayout header = Ui.row(this);
        headerView = header;
        backButton = Ui.icon(this, "back", "返回上一页", this::goBack);
        header.addView(backButton);
        pageTitle = Ui.heading(this, "");
        pageTitle.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(pageTitle, new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        headerView.setVisibility(View.GONE);
        main.addView(header);

        content = Ui.column(this);
        content.setClipChildren(true);
        content.setClipToPadding(true);
        content.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
            if (newFocus != null && isDescendant(newFocus, content)
                    && !(newFocus instanceof ScrollView) && !(newFocus instanceof HorizontalScrollView)) {
                lastContentFocus = newFocus;
            }
            if (tv && newFocus != null && navRail != null) {
                boolean inNav = isDescendant(newFocus, navRail);
                setDisneyNavExpanded(inNav);
            }
        });
        main.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        status = Ui.label(this, "", 12, Ui.FAINT);
        status.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        status.setMaxLines(1);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 10));
        main.addView(status);

        mainWrap.addView(main, new FrameLayout.LayoutParams(-1, -1));
        if (tv) {
            clockView = Ui.label(this, "", 17, 0xCCEDF1F7);
            clockView.setTypeface(null, android.graphics.Typeface.BOLD);
            FrameLayout.LayoutParams clkLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            clkLp.setMargins(0, Ui.dp(this, 16), Ui.dp(this, 28), 0);
            mainWrap.addView(clockView, clkLp);
        }

        root.addView(mainWrap, tv ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, 0, 1));
        if (!tv) {
            View hDiv = new View(this);
            hDiv.setBackgroundColor(Ui.LINE);
            root.addView(hDiv, new LinearLayout.LayoutParams(-1, 1));
            root.addView(nav, new LinearLayout.LayoutParams(-1, Ui.dp(this, 66)));
        }

        setContentView(root);
        channelHealth = store.object("channel-health");
        ipv6Channels = store.cached(Ipv6LiveManager.CACHE_KEY);
        Ipv6LiveManager.SyncStats savedStats = Ipv6LiveManager.SyncStats.from(store.object(Ipv6LiveManager.STATS_KEY));
        if (!savedStats.message.isEmpty()) ipv6SyncStatusText = savedStats.message;
        if (tv) clockTick.run();
        restorePage(b);
        if (!tv) { root.setFocusableInTouchMode(true); root.requestFocus(); }
        // 每次打开 APP 自动后台同步 GitHub IPv4 高清电视台源并测活移除无效源、加入有效源
        startIpv6AutoSync(false);
        syncOfficialSources(false);
        checkUpdate(false);

        String crash = LibreTvApplication.pendingCrash(this);
        if (!crash.isEmpty()) root.post(() -> {
            try {
                LinearLayout box = Ui.column(this);
                box.addView(Ui.label(this, "上次启动时应用异常退出，以下是崩溃现场：", 14, Ui.TEXT));
                box.addView(Ui.gap(this, 10));
                box.addView(Ui.label(this, crash, 11, Ui.MUTED));
                UiDialog.custom(this, "异常记录", box, null, null);
            } catch (Exception ignored) {}
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null) {
            String searchTitle = intent.getStringExtra("searchTitle");
            if (searchTitle != null && !searchTitle.trim().isEmpty()) {
                namedSearch(searchTitle.trim());
            }
        }
    }

    private boolean current(int token) { return generation == token && !isFinishing() && !isDestroyed(); }

    // ================= 页面栈与快照 =================

    private void saveSnapshot() {
        if (page == null || page.isEmpty() || "search".equals(page)) return;
        Snapshot s = snapshots.get(page);
        if (s == null) { s = new Snapshot(); snapshots.put(page, s); }
        s.scrollY = mainScroll == null ? 0 : mainScroll.getScrollY();
        s.listPosition = list == null ? -1 : list.getFirstVisiblePosition();
        s.listTop = list == null ? 0 : list.getTop();
        s.focusKey = focusedKey();
        s.hScroll.clear();
        collectScroll(content, s.hScroll);
    }

    private void restoreSnapshot() {
        if ("search".equals(page)) return;
        Snapshot s = snapshots.get(page);
        if (s == null) return;
        if (mainScroll != null && s.scrollY > 0) mainScroll.post(() -> mainScroll.scrollTo(0, s.scrollY));
        if (list != null && s.listPosition >= 0) list.post(() -> list.setSelectionFromTop(s.listPosition, s.listTop));
        for (Map.Entry<String, Integer> e : s.hScroll.entrySet()) {
            int x = e.getValue();
            if (x <= 0) continue;
            View target = findByTag(content, e.getKey());
            if (target instanceof HorizontalScrollView) ((HorizontalScrollView) target).post(() -> ((HorizontalScrollView) target).scrollTo(x, 0));
        }
        if (s.focusKey != null && s.focusKey.length() > 0) content.post(() -> {
            View v = findByDesc(content, s.focusKey);
            if (v != null) v.requestFocus();
        });
    }

    private String focusedKey() {
        View f = getWindow().getDecorView().findFocus();
        if (f == null || f.getContentDescription() == null) return null;
        String d = f.getContentDescription().toString();
        return d.length() == 0 ? null : d;
    }

    private void collectScroll(View v, Map<String, Integer> out) {
        if (v instanceof HorizontalScrollView && v.getTag() instanceof String) out.put((String) v.getTag(), ((HorizontalScrollView) v).getScrollX());
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int n = 0; n < g.getChildCount(); n++) collectScroll(g.getChildAt(n), out);
        }
    }

    private View findByTag(View v, String tag) {
        if (tag.equals(v.getTag())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int n = 0; n < g.getChildCount(); n++) {
                View r = findByTag(g.getChildAt(n), tag);
                if (r != null) return r;
            }
        }
        return null;
    }

    private View findByDesc(View v, String desc) {
        if (desc.equals(v.getContentDescription()) && v.isFocusable()) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int n = 0; n < g.getChildCount(); n++) {
                View r = findByDesc(g.getChildAt(n), desc);
                if (r != null) return r;
            }
        }
        return null;
    }

    private void pushBack() {
        if (restoring || page == null || page.isEmpty()) return;
        if (!isPrimary(page)) return;
        backStack.push(page);
    }

    /** Disney+ 风格侧栏菜单行：左侧发光竖条指示器 + 矢量图标 + 展开文字标签。 */
    private LinearLayout buildDisneyNavItem(String title, String key, Runnable action) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        Ui.focusable(row, this);
        row.setClickable(true);
        row.setContentDescription(title);

        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, Ui.glassRect(this, 0x38FFFFFF, 0x1EFFFFFF, 0x66FFFFFF, 1, 14));
        bg.addState(new int[]{android.R.attr.state_selected}, Ui.glassRect(this, 0x1EFFFFFF, 0x0EFFFFFF, 0x26FFFFFF, 1, 14));
        bg.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0x00000000));
        row.setBackground(bg);

        // Disney+ 经典左侧发光指示竖条
        View bar = new View(this);
        bar.setBackground(Ui.rounded(this, Ui.ACCENT, 0, 0, 999));
        bar.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(Ui.dp(this, 4), Ui.dp(this, 22));
        barLp.setMargins(0, 0, Ui.dp(this, 12), 0);
        row.addView(bar, barLp);
        navBars.put(key, bar);

        // 矢量图标
        int sz = Ui.dp(this, 22);
        NavIcon icon = new NavIcon(key, sz, Ui.MUTED);
        navIcons.put(key, icon);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(icon);
        iv.setScaleType(ImageView.ScaleType.CENTER);
        row.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)));

        // 侧栏展开文字
        TextView lbl = Ui.label(this, title, 15, Ui.MUTED);
        lbl.setTypeface(null, android.graphics.Typeface.BOLD);
        lbl.setSingleLine(true);
        lbl.setPadding(Ui.dp(this, 14), 0, 0, 0);
        row.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1));
        navLabels.add(lbl);

        row.setTag(lbl);
        row.setOnClickListener(v -> action.run());
        row.setOnFocusChangeListener((v, focused) -> {
            syncDisneyItemVisual(key, row, focused, row.isSelected());
        });
        row.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && event.getAction() == KeyEvent.ACTION_DOWN) {
                return enterContentFromNav();
            }
            return false;
        });
        return row;
    }

    private void syncDisneyItemVisual(String key, View item, boolean focused, boolean selected) {
        View bar = navBars.get(key);
        NavIcon ic = navIcons.get(key);
        Object tag = item.getTag();
        TextView lbl = tag instanceof TextView ? (TextView) tag : null;
        if (bar != null) {
            if (focused) {
                bar.setBackground(Ui.rounded(this, 0xFFFFFFFF, 0, 0, 999));
                bar.setVisibility(View.VISIBLE);
            } else if (selected) {
                bar.setBackground(Ui.rounded(this, Ui.ACCENT, 0, 0, 999));
                bar.setVisibility(View.VISIBLE);
            } else {
                bar.setVisibility(View.INVISIBLE);
            }
        }
        int col = focused ? 0xFFFFFFFF : (selected ? Ui.TEXT : Ui.MUTED);
        if (ic != null) ic.setColor(col);
        if (lbl != null) lbl.setTextColor(col);
    }

    /** Disney+ 侧栏丝滑缓动展收：普通页收起为 78dp 极简图标栏，在沉浸「媒体库」内焦点进入内容区后收起为 0dp 全屏无边视野（对标 EplayerX）。 */
    private void setDisneyNavExpanded(boolean expanded) {
        if (!Ui.tv(this) || navRail == null) return;
        int collapsedW = "library".equals(page) ? 0 : Ui.dp(this, 78);
        int targetW = expanded ? Ui.dp(this, 184) : collapsedW;
        final ViewGroup.LayoutParams lp = navRail.getLayoutParams();
        if (navExpanded == expanded && lp != null && lp.width == targetW) return;
        navExpanded = expanded;
        if (navDivider != null) navDivider.setVisibility(targetW > 0 ? View.VISIBLE : View.GONE);
        if (lp != null) {
            int startW = navRail.getWidth() > 0 ? navRail.getWidth() : lp.width;
            if (navWidthAnimator != null) navWidthAnimator.cancel();
            navWidthAnimator = android.animation.ValueAnimator.ofInt(startW, targetW);
            navWidthAnimator.setDuration(210);
            navWidthAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f));
            navWidthAnimator.addUpdateListener(anim -> {
                lp.width = (Integer) anim.getAnimatedValue();
                navRail.setLayoutParams(lp);
            });
            navWidthAnimator.start();
        }
        for (TextView lbl : navLabels) {
            if (expanded) {
                lbl.setVisibility(View.VISIBLE);
                lbl.setAlpha(0f);
                lbl.animate().alpha(1f).setDuration(190).start();
            } else {
                lbl.setVisibility(View.GONE);
            }
        }
        if (navBrandSub != null) {
            if (expanded) {
                navBrandSub.setVisibility(View.VISIBLE);
                navBrandSub.setAlpha(0f);
                navBrandSub.animate().alpha(1f).setDuration(190).start();
            } else {
                navBrandSub.setVisibility(View.GONE);
            }
        }
    }

    private static boolean isPrimary(String key) {
        return key.equals("live") || key.equals("home") || key.equals("catalog:movie") || key.equals("catalog:tv")
                || key.equals("library") || key.equals("search") || key.equals("my");
    }

    private void goTo(String key) {
        restoring = true;
        try {
            if (key.equals("home")) home();
            else if (key.equals("search") || key.equals("vod")) search();
            else if (key.equals("ipv6") || key.equals("live")) live();
            else if (key.equals("library")) library();
            else if (key.equals("my")) mine();
            else if (key.startsWith("catalog:")) {
                String rest = key.substring(8);
                int cut = rest.indexOf(':');
                String type = cut < 0 ? rest : rest.substring(0, cut);
                browsePrimary(type, catalogGenre, catalogRegion, catalogSort, catalogMinRate);
            } else if (key.equals("favorites")) saved("favorites");
            else if (key.equals("history")) saved("history");
            else if (key.equals("sources")) sources();
        } finally {
            restoring = false;
        }
    }

    private void goBack() {
        if (!backStack.isEmpty()) { String target = backStack.pop(); goTo(target); return; }
        // 二级子页即使返回栈为空也稳稳回到「我的」，绝不越级跳回首页主菜单
        if (page.equals("favorites") || page.equals("history") || page.equals("sources")) {
            goTo("my");
            return;
        }
        if (!page.equals("home")) { goTo("home"); }
    }

    // ================= 首页（纯粹暗夜海报流：最近观看 + 我的收藏 + 推荐） =================

    private void home() {
        reset("home");
        LinearLayout body = Ui.column(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        mainScroll = Ui.scroll(this, body);
        content.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        List<Catalog.Item> history = store.items("history");
        List<Catalog.Item> favorites = store.items("favorites");
        homeHistCount = history.size();
        homeFavCount = favorites.size();
        boolean firstSection = true;

        // ---- Apple TV+ 标志性顶部液态毛玻璃精选 Hero 卡片（冷启动也会在片单返回后自动填满） ----
        homeHeroSlot = null;
        homeHeroPrimaryBtn = null;
        if (Ui.tv(this)) {
            homeHeroSlot = new FrameLayout(this);
            homeHeroSlot.setClipChildren(false);
            homeHeroSlot.setClipToPadding(false);
            body.addView(homeHeroSlot, new LinearLayout.LayoutParams(-1, -2));
            Catalog.Item heroItem = pickHomeHero(history, favorites);
            if (heroItem != null) {
                renderAppleHomeHero(heroItem, !history.isEmpty() && history.get(0) == heroItem);
            } else {
                Catalog.Item fallbackHero = new Catalog.Item();
                fallbackHero.title = "BestBox 家庭影院";
                fallbackHero.category = "IPv4 高清电视台 · 多源点播";
                fallbackHero.remarks = "正在精选今日高分院线大片 · 可直接点击进入 IPv4 高清电视台";
                renderAppleHomeHero(fallbackHero, false);
            }
            body.addView(Ui.gap(this, 14));
            firstSection = false;
        }

        if (!history.isEmpty()) {
            LinearLayout recent = section(body, "最近观看", () -> saved("history"), firstSection);
            posterRow(recent, "recent", history.subList(0, Math.min(10, history.size())));
            firstSection = false;
        }
        if (!favorites.isEmpty()) {
            LinearLayout favBox = section(body, "我的收藏", () -> saved("favorites"), firstSection);
            posterRow(favBox, "favorites", favorites.subList(0, Math.min(10, favorites.size())));
            firstSection = false;
        }
        int token = generation;
        homeSection(body, "高分佳片推荐", "movie", "豆瓣高分", "rank", token, firstSection);
        homeSection(body, "热门电影", "movie", "热门", "recommend", token, false);
        homeSection(body, "热播剧集", "tv", "热门", "recommend", token, false);
        body.addView(Ui.gap(this, 24));
        status.setText("按左键展开 Disney+ 侧边栏 · 长按卡片可单条管理");
    }

    private Catalog.Item pickHomeHero(List<Catalog.Item> history, List<Catalog.Item> favorites) {
        List<Catalog.Item> topMovies = store.cached(Discover.key("movie", "豆瓣高分", "rank"));
        if (!topMovies.isEmpty()) return topMovies.get(0);
        List<Catalog.Item> hotMovies = store.cached(Discover.key("movie", "热门", "recommend"));
        if (!hotMovies.isEmpty()) return hotMovies.get(0);
        if (!favorites.isEmpty()) return favorites.get(0);
        if (!history.isEmpty()) return history.get(0);
        return null;
    }

    private void renderAppleHomeHero(Catalog.Item hero, boolean isResume) {
        if (homeHeroSlot == null || hero == null) return;
        homeHeroSlot.removeAllViews();
        LinearLayout heroCard = buildAppleHomeHero(hero, isResume);
        homeHeroSlot.addView(heroCard);
    }

    /** Apple TV+ 液态玻璃精选横幅卡片：半透磨砂容器 + 1dp 玻璃高光描边 + 纯白主操作胶囊。 */
    private LinearLayout buildAppleHomeHero(Catalog.Item hero, boolean isResume) {
        LinearLayout card = Ui.row(this);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setBackground(Ui.glassRect(this, 0x2EFFFFFF, 0x14FFFFFF, 0x42FFFFFF, 1, 22));
        card.setPadding(Ui.dp(this, 26), Ui.dp(this, 18), Ui.dp(this, 22), Ui.dp(this, 18));
        FrameLayout.LayoutParams wrapLp = new FrameLayout.LayoutParams(-1, Ui.dp(this, 196));
        wrapLp.setMargins(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 86), 0);
        card.setLayoutParams(wrapLp);

        LinearLayout left = Ui.column(this);
        left.setGravity(Gravity.CENTER_VERTICAL);

        // 顶部 Apple TV+ 玻璃微标签
        LinearLayout tagRow = Ui.row(this);
        TextView eyebrow = Ui.label(this, isResume ? "● 继续观看" : "✦ 今日影院精选", 11, 0xFFF5F5F7);
        eyebrow.setTypeface(null, android.graphics.Typeface.BOLD);
        eyebrow.setBackground(Ui.glassRect(this, 0x400A84FF, 0x220A84FF, 0x6664B5FF, 1, 999));
        eyebrow.setPadding(Ui.dp(this, 12), Ui.dp(this, 3), Ui.dp(this, 12), Ui.dp(this, 3));
        tagRow.addView(eyebrow);
        if (hero.rating != null && !hero.rating.isEmpty() && !"0".equals(hero.rating)) {
            TextView r = Ui.label(this, "★ " + hero.rating, 11, Ui.RATING);
            r.setTypeface(null, android.graphics.Typeface.BOLD);
            r.setBackground(Ui.rounded(this, 0x26FFD60A, 0x44FFD60A, 1, 999));
            r.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
            rlp.setMargins(Ui.dp(this, 8), 0, 0, 0);
            tagRow.addView(r, rlp);
        }
        if (hero.category != null && !hero.category.isEmpty()) {
            TextView cat = Ui.label(this, hero.category, 11, Ui.MUTED);
            cat.setBackground(Ui.rounded(this, 0x22FFFFFF, 0x2EFFFFFF, 1, 999));
            cat.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.setMargins(Ui.dp(this, 8), 0, 0, 0);
            tagRow.addView(cat, clp);
        }
        left.addView(tagRow);
        left.addView(Ui.gap(this, 10));

        TextView titleView = Ui.label(this, hero.title, 26, Ui.TEXT);
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        left.addView(titleView);
        left.addView(Ui.gap(this, 6));

        String desc = !hero.remarks.isEmpty() ? hero.remarks : "精选高清多源点播 · 播放超时自动切换流畅源";
        TextView sub = Ui.label(this, desc, 13, Ui.MUTED);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        left.addView(sub);
        left.addView(Ui.gap(this, 16));

        LinearLayout btns = Ui.row(this);
        btns.setClipChildren(false);
        final boolean isPlaceholder = "BestBox 家庭影院".equals(hero.title);
        Button primaryBtn = Ui.actionPrimary(this, "play", isPlaceholder ? "浏览电影" : (isResume ? "继续观看" : "立即观看"),
                () -> { if (isPlaceholder) browsePrimary("movie"); else open(hero); });
        homeHeroPrimaryBtn = primaryBtn;
        btns.addView(primaryBtn);
        Button tvShortcut = Ui.outlineIcon(this, "live", "进入电视台", this::live);
        LinearLayout.LayoutParams slp = (LinearLayout.LayoutParams) tvShortcut.getLayoutParams();
        slp.leftMargin = Ui.dp(this, 10);
        btns.addView(tvShortcut, slp);
        left.addView(btns);

        card.addView(left, new LinearLayout.LayoutParams(0, -1, 1));

        // 右侧玻璃框海报预览
        FrameLayout art = new FrameLayout(this);
        Ui.clipRound(art, 14);
        LinearLayout ph = Ui.column(this);
        ph.setGravity(Gravity.CENTER);
        ph.addView(Ui.label(this, "", 28, Ui.TEXT));
        ph.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 2)));
        ph.addView(Ui.label(this, "", 10, Ui.MUTED));
        art.addView(ph, new FrameLayout.LayoutParams(-1, -1));
        Ui.bindMorandiPlaceholder(this, art, ph, hero);
        ImageView poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(poster, new FrameLayout.LayoutParams(-1, -1));
        if (!hero.poster.isEmpty()) Images.load(this, hero.poster, poster);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(Ui.dp(this, 114), Ui.dp(this, 158));
        artLp.setMargins(Ui.dp(this, 18), 0, 0, 0);
        card.addView(art, artLp);
        return card;
    }

    private LinearLayout section(LinearLayout parent, String name, Runnable more, boolean first) {
        if (!first) parent.addView(Ui.gap(this, 14));
        LinearLayout head = Ui.row(this);
        head.setPadding(Ui.dp(this, 8), 0, first && Ui.tv(this) ? Ui.dp(this, 78) : 0, 0);
        head.addView(Ui.heading(this, name));
        Button moreBtn = Ui.link(this, "更多 ›", more);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 32));
        mp.setMargins(Ui.dp(this, 10), 0, 0, 0);
        head.addView(moreBtn, mp);
        parent.addView(head);
        LinearLayout box = Ui.column(this);
        sectionTitles.put(box, (TextView) head.getChildAt(0));
        parent.addView(box);
        return box;
    }

    private void posterRow(LinearLayout box, String key, List<Catalog.Item> cards) {
        box.removeAllViews();
        box.setClipChildren(false);
        box.setClipToPadding(false);
        LinearLayout row = Ui.row(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 12));
        HorizontalScrollView scroll = Ui.hScroll(this, row);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setTag("h:" + key);
        boolean isLib = key != null && key.startsWith("lib:");
        int screenDp = (int) (getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density);
        int width = Ui.tv(this)
                ? (isLib ? Math.max(176, (screenDp - 64 - 96) / 6) : Math.max(150, (screenDp - 140 - 90) / 6))
                : 106;
        int gapDp = (Ui.tv(this) && isLib) ? 16 : 12;
        final boolean isRecent = "recent".equals(key);
        final boolean isFav = "favorites".equals(key);
        for (Catalog.Item item : cards) {
            View card = Ui.poster(this, item, width, () -> open(item));
            if (isRecent || isFav) {
                attachCardLongPress(card, () -> open(item), () -> homeItemMenu(item, isRecent));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, width), -2);
            lp.setMargins(0, 0, Ui.dp(this, gapDp), 0);
            row.addView(card, lp);
        }
        box.addView(scroll);
    }

    /**
     * 电视遥控器 + 触屏双保险长按检测：
     *   - 短按确定键正常触发 onClick
     *   - 长按确定键（支持系统 FLAG_LONG_PRESS 与 500ms 定时双触发）或按菜单键弹出 onLongPress 菜单
     */
    private static void attachCardLongPress(View card, Runnable onClick, Runnable onLongPress) {
        card.setLongClickable(true);
        card.setOnClickListener(v -> onClick.run());
        card.setOnLongClickListener(v -> { onLongPress.run(); return true; });
        final boolean[] fired = {false};
        final Runnable[] pending = {null};
        card.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                int action = event.getAction();
                if (action == KeyEvent.ACTION_DOWN) {
                    if (event.getRepeatCount() == 0) {
                        fired[0] = false;
                        if (pending[0] != null) v.removeCallbacks(pending[0]);
                        pending[0] = () -> { if (!fired[0]) { fired[0] = true; onLongPress.run(); } };
                        v.postDelayed(pending[0], 500);
                    } else if (event.isLongPress() && !fired[0]) {
                        if (pending[0] != null) { v.removeCallbacks(pending[0]); pending[0] = null; }
                        fired[0] = true;
                        onLongPress.run();
                    }
                    return true;
                }
                if (action == KeyEvent.ACTION_UP) {
                    if (pending[0] != null) { v.removeCallbacks(pending[0]); pending[0] = null; }
                    if (!fired[0] && !event.isCanceled()) onClick.run();
                    return true;
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_UP) {
                onLongPress.run();
                return true;
            }
            return false;
        });
    }

    private void homeItemMenu(Catalog.Item item, boolean fromRecent) {
        if (fromRecent) {
            UiDialog.list(this, item.title, new String[]{"打开详情", store.favorite(item) ? "取消收藏" : "加入收藏", "删除此观看记录"}, -1, n -> {
                if (n == 0) open(item);
                else if (n == 1) { store.toggleFavorite(item); Ui.toast(this, store.favorite(item) ? "已加入收藏" : "已取消收藏"); home(); }
                else UiDialog.confirm(this, "删除这条观看记录？", "「" + item.title + "」将从观看记录中移除，此操作不可撤销。", "继续浏览", "删除", () -> {
                    store.removeHistory(item.url);
                    Ui.toast(this, "已删除该观看记录");
                    home();
                });
            });
        } else {
            UiDialog.list(this, item.title, new String[]{"打开详情", "移出我的收藏"}, -1, n -> {
                if (n == 0) open(item);
                else UiDialog.confirm(this, "移出我的收藏？", "将把「" + item.title + "」从我的收藏中移除。", "保留", "移出", () -> {
                    store.toggleFavorite(item);
                    Ui.toast(this, "已移出我的收藏");
                    home();
                });
            });
        }
    }

    private void homeSection(LinearLayout body, String name, String type, String tag, String sort, int token, boolean first) {
        LinearLayout box = section(body, name, () -> browsePrimary(type, "全部", "全部", "rank".equals(sort) ? "S" : "U", 0f), first);
        List<Catalog.Item> cached = store.cached(Discover.key(type, tag, sort));
        if (!cached.isEmpty()) {
            posterRow(box, name, cached.subList(0, Math.min(12, cached.size())));
        } else {
            LinearLayout skeleton = Ui.row(this);
            for (int n = 0; n < 5; n++) {
                View placeholder = new View(this);
                placeholder.setBackground(Ui.rounded(this, Ui.SURFACE, Ui.LINE, 1, 10));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 186), 1);
                lp.setMargins(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), 0);
                skeleton.addView(placeholder, lp);
            }
            box.addView(skeleton);
        }
        tasks.add(workers.submit(() -> {
            try {
                List<Catalog.Item> cards = Discover.load(store, type, tag, sort, 0);
                runOnUiThread(() -> {
                    if (!current(token)) return;
                    View focused = getCurrentFocus();
                    boolean userInside = focused != null && isDescendant(focused, box);
                    if (!userInside || cached.isEmpty()) {
                        posterRow(box, name, cards.subList(0, Math.min(12, cards.size())));
                    }
                    // 冷启动首次拉回「高分佳片推荐」时，自动升级顶部 Apple TV+ 精选 Hero 卡片
                    if ("高分佳片推荐".equals(name) && !cards.isEmpty() && homeHeroSlot != null
                            && (focused == null || !isDescendant(focused, homeHeroSlot))) {
                        renderAppleHomeHero(cards.get(0), false);
                    }
                    TextView titleView = sectionTitles.get(box);
                    if (titleView != null && !cards.isEmpty() && !cards.get(0).source.isEmpty()) {
                        titleView.setText(type.equals("tv") ? "剧集 · 最近更新" : "电影 · 最近更新");
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!current(token) || !cached.isEmpty()) return;
                    box.removeAllViews();
                    box.addView(Ui.label(this, "片单暂未加载成功，可直接到左侧「搜索」搜片", 14, Ui.MUTED));
                    box.addView(Ui.soft(this, "重新加载", this::home));
                });
            }
        }));
    }

    private static boolean isDescendant(View child, View parent) {
        ViewParent p = child.getParent();
        while (p != null) {
            if (p == parent) return true;
            p = p.getParent();
        }
        return false;
    }

    // ================= 电影 / 剧集一级海报墙 + 类型/地区/排序独立筛选 =================

    private void browsePrimary(String type) {
        browsePrimary(type, "全部", "全部", "U", 0f);
    }

    private void browsePrimary(String type, String genre, String region, String sort, float minRate) {
        reset("catalog:" + type);
        catalogType = type;
        catalogGenre = Discover.isAll(genre) ? "全部" : genre.trim();
        catalogRegion = Discover.isAll(region) ? "全部" : region.trim();
        catalogSort = Discover.normalizeSort(sort);
        catalogMinRate = minRate;
        catalogOffset = 0;

        LinearLayout topRow = Ui.row(this);
        if (Ui.tv(this)) topRow.setPadding(0, 0, Ui.dp(this, 80), 0);

        // 顶部快捷入口：{显示文案, 类型, 地区, 排序}
        String[][] presets = type.equals("movie")
                ? new String[][]{
                        {"热门", "全部", "全部", "U"},
                        {"最新", "全部", "全部", "R"},
                        {"高分", "全部", "全部", "S"},
                        {"华语", "全部", "华语", "U"},
                        {"欧美", "全部", "欧美", "U"},
                        {"科幻", "科幻", "全部", "U"},
                        {"悬疑", "悬疑", "全部", "U"}
                }
                : new String[][]{
                        {"热门", "全部", "全部", "U"},
                        {"国产剧", "全部", "中国大陆", "U"},
                        {"美剧", "全部", "美国", "U"},
                        {"韩剧", "全部", "韩国", "U"},
                        {"日剧", "全部", "日本", "U"},
                        {"综艺", "综艺", "全部", "U"},
                        {"纪录片", "纪录片", "全部", "U"}
                };

        LinearLayout tabs = Ui.row(this);
        boolean matchedPreset = false;
        for (String[] p : presets) {
            final String label = p[0], pg = p[1], pr = p[2], ps = p[3];
            boolean active = catalogGenre.equals(pg) && catalogRegion.equals(pr) && catalogSort.equals(ps) && catalogMinRate <= 0f;
            if (active) matchedPreset = true;
            tabs.addView(Ui.chipOutline(this, label, active, () -> browsePrimary(type, pg, pr, ps, 0f)));
        }
        if (!Ui.tv(this)) {
            tabs.addView(Ui.soft(this, type.equals("movie") ? "切到剧集" : "切到电影",
                    () -> browsePrimary(type.equals("movie") ? "tv" : "movie")));
        }
        HorizontalScrollView categories = Ui.hScroll(this, tabs);
        categories.setTag("h:catalog");
        topRow.addView(categories, new LinearLayout.LayoutParams(0, -2, 1));

        boolean customFiltered = !matchedPreset || (!"全部".equals(catalogGenre) && !"全部".equals(catalogRegion)) || catalogMinRate > 0f;
        Button filterBtn = Ui.filterIcon(this, customFiltered, this::openCatalogFilter);
        topRow.addView(filterBtn);

        content.addView(topRow);
        content.addView(Ui.gap(this, 6));
        createGrid();
        catalogDone = false;
        catalogLoading = false;
        loadCatalog(false);
    }

    private String filterBadge() {
        List<String> parts = new ArrayList<>();
        if (!"全部".equals(catalogGenre)) parts.add(catalogGenre);
        if (!"全部".equals(catalogRegion)) parts.add(catalogRegion);
        if ("S".equals(catalogSort)) parts.add("高分优先");
        else if ("R".equals(catalogSort)) parts.add(catalogType.equals("tv") ? "首播最新" : "首映最新");
        else if ("T".equals(catalogSort)) parts.add("综合排序");
        else if (parts.isEmpty()) parts.add("近期热度");
        if (catalogMinRate > 0f) parts.add(String.format(Locale.US, "%.1f+分", catalogMinRate));
        return android.text.TextUtils.join(" · ", parts);
    }

    private void openCatalogFilter() {
        final boolean isMovie = "movie".equals(catalogType);
        final String[] sortKeys = {"U", "T", "R", "S"};
        final String[] sortNames = {"近期热度", "综合排序", isMovie ? "首映最新" : "首播最新", "高分优先"};
        final String[] genres = isMovie
                ? new String[]{"全部", "动作", "喜剧", "爱情", "科幻", "悬疑", "犯罪", "动画", "惊悚", "奇幻", "恐怖", "纪录片"}
                : new String[]{"全部", "悬疑", "古装", "喜剧", "爱情", "犯罪", "科幻", "动画", "武侠", "家庭", "综艺", "纪录片"};
        final String[] regions = new String[]{"全部", "华语", "中国大陆", "中国香港", "中国台湾", "欧美", "美国", "英国", "韩国", "日本", "泰国", "法国"};
        final float[] rateVals = {0f, 7.0f, 8.0f, 8.5f};
        final String[] rateNames = {"不限", "7.0 分+", "8.0 分+", "8.5 分+"};

        final String[] pickedSort = {catalogSort};
        final String[] pickedGenre = {catalogGenre};
        final String[] pickedRegion = {catalogRegion};
        final float[] pickedRate = {catalogMinRate};

        LinearLayout form = Ui.column(this);
        int cols = Ui.tv(this) ? 6 : 4;

        // 1. 排序方式
        form.addView(Ui.sectionTag(this, "sort", "排序方式"));
        form.addView(Ui.gap(this, 6));
        LinearLayout sortRow = Ui.row(this);
        Button initialFocus = null;
        for (int i = 0; i < sortKeys.length; i++) {
            final int idx = i;
            boolean active = sortKeys[i].equals(pickedSort[0]);
            Button b = Ui.chipOutline(this, sortNames[i], active, () -> {
                pickedSort[0] = sortKeys[idx];
                markChip(sortRow, idx);
            });
            if (active || initialFocus == null) initialFocus = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1);
            lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 2), Ui.dp(this, 3), Ui.dp(this, 2));
            sortRow.addView(b, lp);
        }
        form.addView(sortRow);
        form.addView(Ui.gap(this, 10));

        // 2. 影片 / 剧集类型（独立维度）
        form.addView(Ui.sectionTag(this, "tag", isMovie ? "影片类型" : "剧集类型"));
        form.addView(Ui.gap(this, 6));
        final List<Button> genreButtons = new ArrayList<>();
        addChipGrid(form, genres, cols, pickedGenre[0], genreButtons, val -> pickedGenre[0] = val);
        form.addView(Ui.gap(this, 10));

        // 3. 国家 / 地区（独立维度，可与类型自由组合）
        form.addView(Ui.sectionTag(this, "globe", "国家 / 地区"));
        form.addView(Ui.gap(this, 6));
        final List<Button> regionButtons = new ArrayList<>();
        addChipGrid(form, regions, cols, pickedRegion[0], regionButtons, val -> pickedRegion[0] = val);
        form.addView(Ui.gap(this, 10));

        // 4. 最低评分
        form.addView(Ui.sectionTag(this, "star", "最低评分"));
        form.addView(Ui.gap(this, 6));
        LinearLayout rateRow = Ui.row(this);
        for (int i = 0; i < rateVals.length; i++) {
            final int idx = i;
            boolean active = Math.abs(rateVals[i] - pickedRate[0]) < 0.05f;
            Button b = Ui.chipOutline(this, rateNames[i], active, () -> {
                pickedRate[0] = rateVals[idx];
                markChip(rateRow, idx);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1);
            lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 2), Ui.dp(this, 3), Ui.dp(this, 2));
            rateRow.addView(b, lp);
        }
        form.addView(rateRow);

        ScrollView wrap = Ui.scroll(this, form);

        Runnable resetAll = () -> {
            pickedSort[0] = "U";
            pickedGenre[0] = "全部";
            pickedRegion[0] = "全部";
            pickedRate[0] = 0f;
            markChip(sortRow, 0);
            markChip(rateRow, 0);
            for (Button b : genreButtons) b.setSelected("全部".equals(b.getText().toString()));
            for (Button b : regionButtons) b.setSelected("全部".equals(b.getText().toString()));
        };

        UiDialog.form(this, (isMovie ? "电影" : "剧集") + "筛选", wrap,
                "重置", resetAll, "取消", "应用筛选", initialFocus, true, () -> {
                    browsePrimary(catalogType, pickedGenre[0], pickedRegion[0], pickedSort[0], pickedRate[0]);
                    return true;
                });
    }

    private interface StringPick { void pick(String value); }

    private void addChipGrid(LinearLayout parent, String[] options, int cols, String current, List<Button> outButtons, StringPick onPick) {
        LinearLayout row = null;
        for (int i = 0; i < options.length; i++) {
            if (i % cols == 0) {
                row = Ui.row(this);
                parent.addView(row);
            }
            final String val = options[i];
            Button b = Ui.chipOutline(this, val, val.equals(current), () -> {
                onPick.pick(val);
                for (Button other : outButtons) other.setSelected(val.equals(other.getText().toString()));
            });
            b.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
            outButtons.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 34), 1);
            lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 2), Ui.dp(this, 3), Ui.dp(this, 2));
            row.addView(b, lp);
        }
        if (row != null && options.length % cols != 0) {
            for (int k = options.length % cols; k < cols; k++) {
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            }
        }
    }

    private void loadCatalog(boolean more) {
        if (more && (catalogLoading || catalogDone)) return;
        if (more) catalogLoading = true;
        final int token = generation;
        final int offset = more ? catalogOffset + 24 : 0;
        status.setText(more ? "正在加载更多…" : "正在加载 " + filterBadge() + " 片单…");
        tasks.add(workers.submit(() -> {
            try {
                List<Catalog.Item> cards = Discover.loadFiltered(store, catalogType, catalogGenre, catalogRegion, catalogSort, offset);
                runOnUiThread(() -> {
                    if (!current(token)) { catalogLoading = false; return; }
                    if (!more) shown.clear();
                    Set<String> known = new HashSet<>();
                    for (Catalog.Item i : shown) known.add(Catalog.titleKey(i.title));
                    for (Catalog.Item i : cards) {
                        if (catalogMinRate > 0f && parseRate(i.rating) < catalogMinRate) continue;
                        if (known.add(Catalog.titleKey(i.title))) shown.add(i);
                    }
                    catalogOffset = offset;
                    catalogLoading = false;
                    if (cards.isEmpty()) catalogDone = true;
                    refresh();
                    if (!more) focusGrid();
                    if (!more && catalogMinRate > 0f && shown.size() < 8 && !catalogDone && offset < 48) {
                        loadCatalog(true);
                    }
                    status.setText(catalogDone ? "已经到底了 · 共 " + shown.size() + " 部" : filterBadge() + " · 共 " + shown.size() + " 部 · 到底自动续页");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    catalogLoading = false;
                    if (current(token)) status.setText("片单暂不可用，可重试或使用左侧「搜索」");
                });
            }
        }));
    }

    private static float parseRate(String r) {
        if (r == null || r.trim().isEmpty()) return 0f;
        try { return Float.parseFloat(r.trim()); } catch (Exception e) { return 0f; }
    }

    // ================= 独立搜索一级栏目（常驻不丢失） =================

    private void search() {
        if ("search".equals(page) && searchView != null) {
            searchView.focusInitial();
            return;
        }
        reset("search");
        if (searchView == null) {
            searchView = new TvSearchView(this, store, new TvSearchView.Callbacks() {
                @Override public List<JSONObject> vodSources() { return sourcesOf("vod"); }
                @Override public void openResult(Catalog.Item item, List<Catalog.Item> choices) {
                    if (choices != null && choices.size() > 1) detail(choices.get(0), choices);
                    else detail(item, choices);
                }
                @Override public void openItemMenu(Catalog.Item item) { itemMenu(item); }
                @Override public void onStatus(String message) { if ("search".equals(page)) status.setText(message); }
            });
        } else if (searchView.getParent() instanceof ViewGroup) {
            ((ViewGroup) searchView.getParent()).removeView(searchView);
        }
        content.addView(searchView, new LinearLayout.LayoutParams(-1, 0, 1));
        int count = sourcesOf("vod").size();
        status.setText(count == 0 ? "请先在「我的 → 源管理」添加点播源" : "已启用 " + count + " 个点播源 · 左侧键盘支持首字母联想（如 KB → 狂飙）");
        searchView.focusInitial();
    }

    private void namedSearch(String name) {
        search();
        if (searchView != null) searchView.searchNamed(name);
    }

    // ================= 统一「电视台」栏目（纯 IPv4 高清源 · GitHub 自动更新测活去无效） =================

    private void startIpv6AutoSync(boolean manual) {
        if (ipv6SyncRunning) {
            if (manual) Ui.toast(this, "正在同步并测活 IPv4 高清电视台源，请稍候…");
            return;
        }
        ipv6SyncRunning = true;
        ipv6SyncStatusText = "正在自动更新 IPv4 高清电视台源并剔除失效线路…";
        updateIpv6Banner();
        if (manual) Ui.toast(this, "开始刷新并测活 IPv4 高清电视台源…");
        ipv6SyncExecutor.submit(() -> {
            try {
                Ipv6LiveManager.syncAndPrune(store, ipv6SyncCancelled, new Ipv6LiveManager.SyncListener() {
                    @Override public void onProgress(String text) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            ipv6SyncStatusText = text;
                            updateIpv6Banner();
                        });
                    }
                    @Override public void onUpdated(List<Catalog.Item> channels, Ipv6LiveManager.SyncStats stats, boolean done) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            channelHealth = store.object("channel-health");
                            ipv6Channels = new ArrayList<>(channels);
                            ipv6SyncStatusText = stats.message;
                            if (done) ipv6SyncRunning = false;
                            updateIpv6Banner();
                            if ("live".equals(page)) {
                                renderIpv6Categories();
                                filterIpv6();
                            }
                        });
                    }
                });
            } finally {
                runOnUiThread(() -> {
                    ipv6SyncRunning = false;
                    updateIpv6Banner();
                });
            }
        });
    }

    private void updateIpv6Banner() {
        if (ipv6SyncBanner != null && "live".equals(page)) {
            ipv6SyncBanner.setText(ipv6SyncStatusText.isEmpty() ? "每次打开自动更新 IPv4 有效源并移除失效源" : ipv6SyncStatusText);
        }
    }

    private void live() {
        reset("live");
        boolean tv = Ui.tv(this);
        if (ipv6Channels.isEmpty()) ipv6Channels = store.cached(Ipv6LiveManager.CACHE_KEY);

        // 顶栏：Apple TV+ 玻璃状态胶囊 + 刷新测活按钮
        LinearLayout top = Ui.row(this);
        top.setBackground(Ui.glassRect(this, 0x24FFFFFF, 0x10FFFFFF, Ui.GLASS_RIM, 1, 18));
        top.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(-1, -2);
        topLp.setMargins(0, 0, tv ? Ui.dp(this, 82) : 0, Ui.dp(this, 10));

        TextView badge = Ui.label(this, "IPv4 HD", 11, 0xFF7CE8A0);
        badge.setTypeface(null, android.graphics.Typeface.BOLD);
        badge.setBackground(Ui.rounded(this, 0x2630D158, 0x5530D158, 1, 999));
        badge.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
        bLp.setMargins(0, 0, Ui.dp(this, 12), 0);
        top.addView(badge, bLp);

        ipv6SyncBanner = Ui.label(this,
                ipv6SyncStatusText.isEmpty() ? "正在准备 IPv4 高清电视台源…" : ipv6SyncStatusText,
                13, Ui.TEXT);
        ipv6SyncBanner.setSingleLine(true);
        ipv6SyncBanner.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(ipv6SyncBanner, new LinearLayout.LayoutParams(0, -2, 1));

        top.addView(Ui.softIcon(this, "retry", "刷新测活", () -> startIpv6AutoSync(true)));
        content.addView(top, topLp);

        // 六大分类玻璃胶囊（全部频道 / CCTV 央视 / 各地卫视 / 地方频道 / 港澳台 / 国际高清）
        ipv6CatRow = Ui.row(this);
        HorizontalScrollView catScroll = Ui.hScroll(this, ipv6CatRow);
        catScroll.setTag("h:ipv6Cat");
        content.addView(catScroll);
        content.addView(Ui.gap(this, 10));

        createLivePreviewGrid();
        renderIpv6Categories();
        filterIpv6();
        if (ipv6Channels.isEmpty() && !ipv6SyncRunning) startIpv6AutoSync(false);
    }

    // ================= IPTV6 风格 5 列电视台实时预览网格与单实例静音预览引擎 =================

    private void createLivePreviewGrid() {
        LivePreviewGrid grid = new LivePreviewGrid(this);
        grid.setFocusable(true);
        grid.setFocusableInTouchMode(false);
        int columns = Ui.tv(this) ? 5 : 2;
        grid.setNumColumns(columns);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        grid.setHorizontalSpacing(Ui.dp(this, 10));
        grid.setVerticalSpacing(Ui.dp(this, 12));
        grid.setClipToPadding(false);
        grid.setClipChildren(true);
        grid.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 16));
        int screenDp = (int) (getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density) - (Ui.tv(this) ? 140 : 28);
        final int cardWidth = Math.max(120, (screenDp - (columns - 1) * 10 - 12) / columns);

        grid.setAdapter(new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int p) { return shown.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View old, ViewGroup parent) {
                Catalog.Item item = shown.get(p);
                JSONObject health = channelHealth.optJSONObject(item.url);
                long latency = (health != null && health.optBoolean("ok")) ? health.optLong("millis", 0L) : 0L;
                String qTag = (item.title.contains("4K") || item.title.contains("8K")) ? "4K" : "HD";
                Bitmap thumb = previewThumbs.get(item.url);
                LinearLayout card = Ui.livePreviewCard(
                        MainActivity.this, item, cardWidth, store.favorite(item), qTag,
                        item.allUrls().size(), latency, thumb);
                card.setTag(Integer.valueOf(p));
                card.setSelected(p == grid.getSelectedItemPosition() && grid.isFocused());
                return card;
            }
        });
        grid.setOnItemClickListener((parent, v, p, id) -> {
            if (p >= 0 && p < shown.size()) {
                stopLivePreview(true);
                open(shown.get(p));
            }
        });
        grid.setOnItemLongClickListener((parent, v, p, id) -> {
            if (p >= 0 && p < shown.size()) itemMenu(shown.get(p));
            return true;
        });
        list = grid;
        content.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private final class LivePreviewGrid extends GridView {
        private int savedSel = 0;
        LivePreviewGrid(Context c) { super(c); }
        private void syncPreviewSelection() {
            int sel = getSelectedItemPosition();
            boolean focused = isFocused();
            for (int n = 0; n < getChildCount(); n++) {
                View child = getChildAt(n);
                if (child == null) continue;
                Object tag = child.getTag();
                int pos = tag instanceof Integer ? ((Integer) tag).intValue() : -1;
                boolean on = sel >= 0 && pos == sel && focused;
                if (child.isSelected() != on) {
                    child.setSelected(on);
                    if (Ui.tv(MainActivity.this)) Ui.focusLift(child, on, 1.045f);
                }
            }
            if (focused && sel >= 0 && sel < shown.size() && sel != livePreviewPos) {
                scheduleLivePreview(sel);
            } else if (!focused && livePreviewPos >= 0) {
                stopLivePreview(true);
            }
        }
        @Override protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect prev) {
            if (!gainFocus) {
                int cur = getSelectedItemPosition();
                if (cur >= 0) savedSel = cur;
            }
            super.onFocusChanged(gainFocus, direction, prev);
            if (gainFocus && getCount() > 0) {
                int sel = getSelectedItemPosition();
                if (sel < 0 || sel >= getCount()) setSelection(Math.max(0, Math.min(savedSel, getCount() - 1)));
            }
            syncPreviewSelection();
            invalidate();
        }
        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            int cur = getSelectedItemPosition();
            if (cur >= 0) savedSel = cur;
            syncPreviewSelection();
            super.dispatchDraw(canvas);
        }
    }

    private void scheduleLivePreview(final int position) {
        if (pendingPreviewTask != null) clockHandler.removeCallbacks(pendingPreviewTask);
        livePreviewPos = position;
        pendingPreviewTask = () -> {
            if (!"live".equals(page) || isFinishing() || isDestroyed()) return;
            if (list == null || !list.isFocused() || list.getSelectedItemPosition() != position) return;
            startLivePreviewAt(position);
        };
        clockHandler.postDelayed(pendingPreviewTask, 450);
    }

    private void startLivePreviewAt(int position) {
        if (position < 0 || position >= shown.size() || !(list instanceof GridView)) return;
        Catalog.Item item = shown.get(position);
        if (item.url == null || item.url.isEmpty()) return;
        if (item.url.equals(livePreviewUrl) && livePreviewPlayer != null && livePreviewTexture != null && livePreviewTexture.getParent() != null) {
            return;
        }
        // 先抓取上一个正在预览频道的真实画面缩略图，避免切走后变黑
        capturePreviewSnapshot();

        View targetCard = null;
        for (int n = 0; n < list.getChildCount(); n++) {
            View child = list.getChildAt(n);
            if (child != null && Integer.valueOf(position).equals(child.getTag())) {
                targetCard = child;
                break;
            }
        }
        if (targetCard == null) return;
        View slotView = findByTag(targetCard, "previewSlot");
        if (!(slotView instanceof FrameLayout)) return;
        FrameLayout slot = (FrameLayout) slotView;

        try {
            if (livePreviewTexture == null) {
                livePreviewTexture = new TextureView(this);
                livePreviewTexture.setFocusable(false);
            } else if (livePreviewTexture.getParent() instanceof ViewGroup) {
                ((ViewGroup) livePreviewTexture.getParent()).removeView(livePreviewTexture);
            }
            slot.removeAllViews();
            slot.addView(livePreviewTexture, new FrameLayout.LayoutParams(-1, -1));

            if (livePreviewPlayer == null) {
                DefaultLoadControl lc = new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(4000, 12000, 800, 1500)
                        .build();
                livePreviewPlayer = new ExoPlayer.Builder(this,
                        new DefaultRenderersFactory(this).setEnableDecoderFallback(true))
                        .setLoadControl(lc)
                        .build();
                livePreviewPlayer.setVolume(0f);
            }
            livePreviewPlayer.setVideoTextureView(livePreviewTexture);

            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent(Net.BROWSER_UA)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(5000)
                    .setReadTimeoutMs(6000);
            MediaItem.Builder mb = new MediaItem.Builder().setUri(item.url);
            if (item.url.toLowerCase(Locale.ROOT).split("\\?")[0].endsWith(".m3u8")) {
                mb.setMimeType(MimeTypes.APPLICATION_M3U8);
            }
            livePreviewPlayer.setMediaSource(
                    new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http))
                            .createMediaSource(mb.build()));
            livePreviewPlayer.prepare();
            livePreviewPlayer.setPlayWhenReady(true);
            livePreviewUrl = item.url;

            View badgeView = findByTag(targetCard, "previewBadge");
            if (livePreviewBadgeView != null && livePreviewBadgeView != badgeView) {
                livePreviewBadgeView.setText(livePreviewBadgeRestText);
                livePreviewBadgeView.setTextColor(0xFF7CE8A0);
                livePreviewBadgeView.setBackground(Ui.rounded(this, 0xB8090C12, 0x5530D158, 1, 999));
                livePreviewBadgeView = null;
            }
            if (badgeView instanceof TextView) {
                TextView bt = (TextView) badgeView;
                livePreviewBadgeRestText = (item.title.contains("4K") || item.title.contains("8K")) ? "IPv4 4K" : "IPv4 HD";
                livePreviewBadgeView = bt;
                bt.setText("● LIVE 预览");
                bt.setTextColor(0xFFFFFFFF);
                bt.setBackground(Ui.rounded(this, Ui.GOOGLE_RED, 0, 0, 999));
            }
        } catch (Throwable ignored) {}
    }

    private void capturePreviewSnapshot() {
        if (livePreviewTexture == null || livePreviewUrl.isEmpty()) return;
        try {
            if (livePreviewTexture.isAvailable()) {
                Bitmap bmp = livePreviewTexture.getBitmap(320, 180);
                if (bmp != null) previewThumbs.put(livePreviewUrl, bmp);
            }
        } catch (Throwable ignored) {}
    }

    private void stopLivePreview(boolean captureFrame) {
        if (pendingPreviewTask != null) {
            clockHandler.removeCallbacks(pendingPreviewTask);
            pendingPreviewTask = null;
        }
        if (captureFrame) capturePreviewSnapshot();
        if (livePreviewBadgeView != null) {
            livePreviewBadgeView.setText(livePreviewBadgeRestText);
            livePreviewBadgeView.setTextColor(0xFF7CE8A0);
            livePreviewBadgeView.setBackground(Ui.rounded(this, 0xB8090C12, 0x5530D158, 1, 999));
            livePreviewBadgeView = null;
        }
        livePreviewPos = -1;
        livePreviewUrl = "";
        if (livePreviewTexture != null && livePreviewTexture.getParent() instanceof ViewGroup) {
            ((ViewGroup) livePreviewTexture.getParent()).removeView(livePreviewTexture);
        }
        if (livePreviewPlayer != null) {
            try { livePreviewPlayer.setPlayWhenReady(false); } catch (Throwable ignored) {}
            try { livePreviewPlayer.stop(); } catch (Throwable ignored) {}
            try { livePreviewPlayer.clearMediaItems(); } catch (Throwable ignored) {}
            try { livePreviewPlayer.release(); } catch (Throwable ignored) {}
            livePreviewPlayer = null;
        }
    }

    private boolean libraryAutoSyncedOnce = false;
    private String activeLibNav = "home"; // home(首页) / watchlist(清单) / all(媒体库) / search(媒体库独立搜索)
    private int libHeroIdx = 0;
    private String libSearchQuery = "";

    // ================= Infuse / SenPlayer 影院级个人媒体库（悬浮顶栏 + 8部全屏推荐轮播 + 继续观看 + 我的媒体 + 独立搜索） =================

    private void library() {
        reset("library");
        boolean tv = Ui.tv(this);
        if (libraryItems.isEmpty()) libraryItems = store.cached(MediaLibraryManager.CACHE_KEY);
        List<MediaLibraryManager.Mount> mounts = MediaLibraryManager.loadMounts(store);

        // 若已挂载 Emby 且尚未同步到 v3.6 新数据结构（含透明艺术字 Logo、纯 16:9 横屏大图与极速外挂字幕），静默刷新一次
        boolean hasEmby = false;
        for (MediaLibraryManager.Mount m : mounts) if (MediaLibraryManager.TYPE_EMBY.equals(m.type)) hasEmby = true;
        int schemaVer = store.object("preferences").optInt("lib_schema_v", 0);
        if (hasEmby && !libraryAutoSyncedOnce && !librarySyncRunning
                && (store.array(MediaLibraryManager.VIEWS_KEY).length() == 0 || schemaVer < 3)) {
            libraryAutoSyncedOnce = true;
            try {
                JSONObject prefs = store.object("preferences");
                prefs.put("lib_schema_v", 3);
                store.putObject("preferences", prefs);
            } catch (Exception ignored) {}
            syncMediaLibrary("");
        }

        // 按挂载源筛选，并按 Emby 原生分类归桶
        List<Catalog.Item> mountScoped = new ArrayList<>();
        LinkedHashMap<String, List<Catalog.Item>> byCategory = new LinkedHashMap<>();
        String activeName = "全部媒体库";
        for (MediaLibraryManager.Mount m : mounts) {
            if (m.id.equals(activeMountFilter)) { activeName = m.name; break; }
        }
        if (activeMountFilter.isEmpty() && mounts.size() == 1) activeName = mounts.get(0).name;
        final String activeMountLabel = activeName;
        for (Catalog.Item it : libraryItems) {
            if (activeMountFilter.isEmpty() || it.source.endsWith(":" + activeMountFilter)) {
                mountScoped.add(it);
                String cat = (it.category == null || it.category.trim().isEmpty()) ? "未分类" : it.category.trim();
                if (!byCategory.containsKey(cat)) byCategory.put(cat, new ArrayList<>());
                byCategory.get(cat).add(it);
            }
        }
        if (!"全部".equals(activeLibraryCategory) && !byCategory.containsKey(activeLibraryCategory)) {
            activeLibraryCategory = "全部";
        }
        if (!"全部".equals(activeLibraryCategory) && "home".equals(activeLibNav)) {
            activeLibNav = "all";
        }

        // 构建顶部悬浮毛玻璃导航条（左：媒体库徽标按钮  中：[ 首页 | 清单 | 媒体库 | 设置 | 🔍 ]）
        final View[] navFocusAnchor = {null};
        LinearLayout floatingTopNav = buildLibraryFloatingTopNav(mounts, activeMountLabel, navFocusAnchor);

        // 未挂载或无影片时展示引导卡片
        if (mounts.isEmpty() || mountScoped.isEmpty()) {
            content.addView(floatingTopNav);
            FrameLayout heroWrap = new FrameLayout(this);
            Ui.clipRound(heroWrap, 22);
            heroWrap.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF1F2740, 0xFF121626, 0xFF0A0D16}));
            LinearLayout guide = Ui.column(this);
            guide.setPadding(Ui.dp(this, 36), Ui.dp(this, 34), Ui.dp(this, 36), Ui.dp(this, 34));
            guide.setGravity(Gravity.CENTER_VERTICAL);

            TextView badge = Ui.label(this, "4K  ·  Dolby Vision  ·  HDR10  ·  Atmos", 11, 0xFFFFFFFF);
            badge.setTypeface(null, android.graphics.Typeface.BOLD);
            badge.setBackground(Ui.rounded(this, 0xCC7B2CBF, 0, 0, 999));
            badge.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
            guide.addView(badge, new LinearLayout.LayoutParams(-2, -2));
            guide.addView(Ui.gap(this, 14));

            TextView h = Ui.label(this, mounts.isEmpty() ? "个人 4K 杜比影院媒体库" : "媒体库尚未扫描到影片", 30, 0xFFFFFFFF);
            h.setTypeface(null, android.graphics.Typeface.BOLD);
            guide.addView(h);
            guide.addView(Ui.gap(this, 10));

            TextView desc = Ui.label(this,
                    "直连挂载你的 Emby / Jellyfin、AList 网盘（115 / 夸克 / 阿里云盘 / 百度网盘）或 WebDAV / NAS。\n"
                            + "支持 8 部最新作品全屏轮播、Emby 原生分类、继续观看同步与 4K 杜比视界原画硬解。",
                    14, 0xCCF5F5F7);
            desc.setLineSpacing(Ui.dp(this, 5), 1);
            guide.addView(desc);
            guide.addView(Ui.gap(this, 24));

            LinearLayout btnRow = Ui.row(this);
            Button mainAction = Ui.actionPrimary(this, "plus", mounts.isEmpty() ? "挂载 Emby / 网盘 / WebDAV" : "立即扫描刮削",
                    () -> { if (mounts.isEmpty()) editMountDialog(null, MediaLibraryManager.TYPE_EMBY); else syncMediaLibrary(activeMountFilter); });
            mainAction.setId(View.generateViewId());
            btnRow.addView(mainAction);
            Button bTmdb = Ui.outlineIcon(this, "settings", "TMDB 刮削设置", this::openScraperSettings);
            ((LinearLayout.LayoutParams) bTmdb.getLayoutParams()).leftMargin = Ui.dp(this, 12);
            btnRow.addView(bTmdb);
            guide.addView(btnRow);

            wireRowDownFocus(floatingTopNav, mainAction.getId());
            if (navFocusAnchor[0] != null) mainAction.setNextFocusUpId(navFocusAnchor[0].getId());

            heroWrap.addView(guide, new FrameLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
            glp.setMargins(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), 0);
            content.addView(heroWrap, glp);
            status.setText("点击左上角媒体库按钮可随时挂载或切换 Emby / 网盘 / WebDAV");
            return;
        }

        // ---- 子视图 1：媒体库独立搜索（仅搜索 Emby + 个人网盘，绝不混入在线点播源） ----
        if ("search".equals(activeLibNav)) {
            content.addView(floatingTopNav);
            renderLibrarySearchView(mountScoped, activeMountLabel, navFocusAnchor[0], floatingTopNav);
            return;
        }

        // ---- 子视图 2：媒体库「清单」（展示全部已挂载的不同媒体库源 + 全部 Emby 原生分类库网格，方便一键切换） ----
        if ("watchlist".equals(activeLibNav)) {
            content.addView(floatingTopNav);
            LinearLayout listBody = Ui.column(this);
            listBody.setClipChildren(false);
            listBody.setClipToPadding(false);
            listBody.setPadding(Ui.dp(this, tv ? 32 : 14), Ui.dp(this, 8), Ui.dp(this, tv ? 32 : 14), Ui.dp(this, 32));
            mainScroll = Ui.scroll(this, listBody);
            content.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));

            int firstItemId = View.NO_ID;

            // 1. 已挂载的不同媒体库服务器 / 网盘列表（可一键切换不同库或新增挂载）
            TextView srvTitle = Ui.heading(this, "已挂载媒体库（" + mounts.size() + "）");
            srvTitle.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), 0, Ui.dp(this, 10));
            listBody.addView(srvTitle);

            LinearLayout mountRow = Ui.row(this);
            mountRow.setClipChildren(false);
            mountRow.setClipToPadding(false);
            mountRow.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 24), Ui.dp(this, 12));

            Button allMountChip = Ui.chipOutline(this, "全部媒体库 (" + libraryItems.size() + ")", activeMountFilter.isEmpty(), () -> {
                activeMountFilter = "";
                activeLibraryCategory = "全部";
                activeLibNav = "home";
                library();
            });
            allMountChip.setId(View.generateViewId());
            firstItemId = allMountChip.getId();
            if (navFocusAnchor[0] != null) allMountChip.setNextFocusUpId(navFocusAnchor[0].getId());
            mountRow.addView(allMountChip);

            for (MediaLibraryManager.Mount m : mounts) {
                int mCnt = 0;
                for (Catalog.Item it : libraryItems) if (it.source.endsWith(":" + m.id)) mCnt++;
                Button mChip = Ui.chipOutline(this, m.name + " · " + m.typeBadge() + " (" + mCnt + ")", m.id.equals(activeMountFilter), () -> {
                    activeMountFilter = m.id;
                    activeLibraryCategory = "全部";
                    activeLibNav = "home";
                    library();
                });
                if (navFocusAnchor[0] != null) mChip.setNextFocusUpId(navFocusAnchor[0].getId());
                mountRow.addView(mChip);
            }
            Button addMountChip = Ui.softIcon(this, "plus", "挂载新媒体库", () -> editMountDialog(null, MediaLibraryManager.TYPE_EMBY));
            if (navFocusAnchor[0] != null) addMountChip.setNextFocusUpId(navFocusAnchor[0].getId());
            mountRow.addView(addMountChip);
            listBody.addView(Ui.hScroll(this, mountRow));
            listBody.addView(Ui.gap(this, 14));

            // 2. 当前媒体库下的全部 Emby 原生分类库大网格（4 列 16:9 封面卡，一眼看全所有 20+ 个子库）
            Map<String, String> viewCovers = new HashMap<>();
            JSONArray savedViews = store.array(MediaLibraryManager.VIEWS_KEY);
            for (int i = 0; i < savedViews.length(); i++) {
                JSONObject vo = savedViews.optJSONObject(i);
                if (vo != null) viewCovers.put(vo.optString("name"), vo.optString("cover"));
            }
            TextView libGridTitle = Ui.heading(this, activeMountLabel + " · 媒体库清单（共 " + byCategory.size() + " 个库）");
            libGridTitle.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), 0, Ui.dp(this, 12));
            listBody.addView(libGridTitle);

            int cols = tv ? 4 : 2;
            LinearLayout gridRow = null;
            int idx = 0;
            for (Map.Entry<String, List<Catalog.Item>> entry : byCategory.entrySet()) {
                if (idx % cols == 0) {
                    gridRow = Ui.row(this);
                    gridRow.setClipChildren(false);
                    gridRow.setClipToPadding(false);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.setMargins(0, 0, 0, Ui.dp(this, 18));
                    listBody.addView(gridRow, rlp);
                }
                final String catName = entry.getKey();
                List<Catalog.Item> catList = entry.getValue();
                String cover = viewCovers.containsKey(catName) ? viewCovers.get(catName) : "";
                View vCard = buildMediaCategoryCard(catName, catList.size(), cover, idx, () -> {
                    activeLibraryCategory = catName;
                    activeLibNav = "all";
                    library();
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
                clp.setMargins(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
                gridRow.addView(vCard, clp);
                idx++;
            }
            if (gridRow != null) {
                int rem = idx % cols;
                if (rem != 0) {
                    for (int k = rem; k < cols; k++) {
                        LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(0, 1, 1);
                        spacerLp.setMargins(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
                        gridRow.addView(new View(this), spacerLp);
                    }
                }
            }

            if (firstItemId != View.NO_ID) wireRowDownFocus(floatingTopNav, firstItemId);
            status.setText(activeMountLabel + " · 清单 · 共 " + byCategory.size() + " 个媒体库");
            return;
        }

        // ---- 子视图 3：媒体库全部分类海报墙（按 Emby 原生分类筛选） ----
        if ("all".equals(activeLibNav)) {
            content.addView(floatingTopNav);
            libraryCatRow = Ui.row(this);
            List<String> catOrder = new ArrayList<>();
            catOrder.add("全部");
            catOrder.addAll(byCategory.keySet());
            final List<Button> catButtons = new ArrayList<>();
            for (int i = 0; i < catOrder.size(); i++) {
                final String cat = catOrder.get(i);
                int cnt = "全部".equals(cat) ? mountScoped.size() : byCategory.get(cat).size();
                Button chip = Ui.chipOutline(this, cat + " (" + cnt + ")", cat.equals(activeLibraryCategory), () -> {
                    activeLibraryCategory = cat;
                    for (int k = 0; k < catButtons.size(); k++) {
                        catButtons.get(k).setSelected(catOrder.get(k).equals(activeLibraryCategory));
                    }
                    shown.clear();
                    if ("全部".equals(cat)) shown.addAll(mountScoped);
                    else shown.addAll(byCategory.get(cat));
                    refresh();
                    status.setText(activeMountLabel + " · " + cat + " · 共 " + shown.size() + " 部影片");
                });
                chip.setId(View.generateViewId());
                if (navFocusAnchor[0] != null) chip.setNextFocusUpId(navFocusAnchor[0].getId());
                catButtons.add(chip);
                libraryCatRow.addView(chip);
            }
            content.addView(Ui.hScroll(this, libraryCatRow));
            content.addView(Ui.gap(this, 6));

            shown.clear();
            if ("全部".equals(activeLibraryCategory)) shown.addAll(mountScoped);
            else if (byCategory.containsKey(activeLibraryCategory)) shown.addAll(byCategory.get(activeLibraryCategory));
            createGrid();
            list.setId(View.generateViewId());
            int firstCatId = catButtons.isEmpty() ? list.getId() : catButtons.get(0).getId();
            wireRowDownFocus(floatingTopNav, firstCatId);
            for (Button cb : catButtons) cb.setNextFocusDownId(list.getId());
            list.setNextFocusUpId(firstCatId);
            refresh();
            status.setText(activeMountLabel + " · " + activeLibraryCategory + " · 共 " + shown.size() + " 部影片");
            return;
        }

        // ---- 子视图 4：EplayerX 风格 100% 全屏沉浸媒体库首页 ----
        // 顶部全屏 16:9 大海报直接铺满首屏，悬浮毛玻璃胶囊栏与「继续观看」第一排 4 张 16:9 卡片自然叠加在海报上下边缘！
        FrameLayout homeStage = new FrameLayout(this);
        homeStage.setClipChildren(true);
        homeStage.setClipToPadding(true);

        LinearLayout body = Ui.column(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(0, 0, 0, Ui.dp(this, 32));
        mainScroll = Ui.scroll(this, body);
        homeStage.addView(mainScroll, new FrameLayout.LayoutParams(-1, -1));

        // 悬浮在顶部全屏推荐海报正上方的毛玻璃胶囊导航栏
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        homeStage.addView(floatingTopNav, navLp);
        content.addView(homeStage, new LinearLayout.LayoutParams(-1, 0, 1));

        // 0. 顶部 8 部最新 16:9 作品 100% 满屏海报轮播（按真实屏幕高度动态占满整屏 100%，首屏铺满全屏海报 + 底部「继续观看」！）
        List<Catalog.Item> heroPool = pickLibraryHeroItems(mountScoped, 8);
        if (libHeroIdx >= heroPool.size()) libHeroIdx = 0;
        final View[] heroDetailBtnHolder = {null};
        List<Catalog.Item> resumeList = buildLibraryResumeList();
        int firstBelowHeroId = View.NO_ID;

        int screenH = getResources().getDisplayMetrics().heightPixels;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int stageH = tv ? screenH : Ui.dp(this, 360);
        int cwCardW = tv ? Math.max(Ui.dp(this, 220), (screenW - Ui.dp(this, 56 + 48)) / 4) : Ui.dp(this, 186);
        int cwCardH = cwCardW * 9 / 16;

        FrameLayout heroAndResumeStage = new FrameLayout(this);
        heroAndResumeStage.setClipChildren(true);
        heroAndResumeStage.setClipToPadding(true);

        View heroBanner = buildLibraryHeroCarousel(heroPool, navFocusAnchor[0], heroDetailBtnHolder, !resumeList.isEmpty(), cwCardH);
        heroAndResumeStage.addView(heroBanner, new FrameLayout.LayoutParams(-1, -1));

        // 1. 「继续观看」严格固定高度贴合全屏海报最底端（绝不向上拉伸到顶部！）
        if (!resumeList.isEmpty()) {
            LinearLayout resumeOverlay = Ui.column(this);
            resumeOverlay.setClipChildren(false);
            resumeOverlay.setClipToPadding(false);
            resumeOverlay.setPadding(Ui.dp(this, tv ? 28 : 12), 0, Ui.dp(this, tv ? 28 : 12), Ui.dp(this, 14));

            TextView rTitle = Ui.label(this, "继续观看", tv ? 19 : 16, 0xFFFFFFFF);
            rTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            rTitle.setShadowLayer(6f, 0f, 2f, 0xCC000000);
            rTitle.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 10));
            resumeOverlay.addView(rTitle);

            LinearLayout rRow = Ui.row(this);
            rRow.setClipChildren(false);
            rRow.setClipToPadding(false);
            rRow.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 24), Ui.dp(this, 8));
            for (Catalog.Item rItem : resumeList) {
                View card = buildContinueWatchingCard(rItem, cwCardH);
                if (firstBelowHeroId == View.NO_ID) {
                    card.setId(View.generateViewId());
                    firstBelowHeroId = card.getId();
                }
                if (heroDetailBtnHolder[0] != null) card.setNextFocusUpId(heroDetailBtnHolder[0].getId());
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cwCardW, cwCardH);
                lp.setMargins(0, 0, Ui.dp(this, 16), 0);
                rRow.addView(card, lp);
            }
            HorizontalScrollView rScroll = Ui.hScroll(this, rRow);
            rScroll.setClipChildren(false);
            rScroll.setClipToPadding(false);
            resumeOverlay.addView(rScroll, new LinearLayout.LayoutParams(-1, cwCardH + Ui.dp(this, 16)));

            heroAndResumeStage.addView(resumeOverlay, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        }
        body.addView(heroAndResumeStage, new LinearLayout.LayoutParams(-1, stageH));

        // 下方区域统一加精致左右边距
        LinearLayout lowerBody = Ui.column(this);
        lowerBody.setClipChildren(false);
        lowerBody.setClipToPadding(false);
        lowerBody.setPadding(Ui.dp(this, tv ? 28 : 12), Ui.dp(this, 14), Ui.dp(this, tv ? 28 : 12), 0);
        body.addView(lowerBody, new LinearLayout.LayoutParams(-1, -2));

        // 2. 「我的媒体」Emby 原生分类 16:9 洁净封面卡（绝不叠加重复文字，仅卡片下方居中显示分类名）
        Map<String, String> viewCovers = new HashMap<>();
        JSONArray savedViews = store.array(MediaLibraryManager.VIEWS_KEY);
        for (int i = 0; i < savedViews.length(); i++) {
            JSONObject vo = savedViews.optJSONObject(i);
            if (vo != null) viewCovers.put(vo.optString("name"), vo.optString("cover"));
        }
        if (!byCategory.isEmpty()) {
            TextView mTitle = Ui.heading(this, "我的媒体");
            mTitle.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), 0, Ui.dp(this, 10));
            lowerBody.addView(mTitle);

            LinearLayout mRow = Ui.row(this);
            mRow.setClipChildren(false);
            mRow.setClipToPadding(false);
            mRow.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 24), Ui.dp(this, 14));
            int idx = 0;
            for (Map.Entry<String, List<Catalog.Item>> entry : byCategory.entrySet()) {
                String catName = entry.getKey();
                List<Catalog.Item> catList = entry.getValue();
                String cover = viewCovers.containsKey(catName) ? viewCovers.get(catName) : "";
                View vCard = buildMediaCategoryCard(catName, catList.size(), cover, idx++, () -> {
                    activeLibraryCategory = catName;
                    activeLibNav = "all";
                    library();
                });
                if (firstBelowHeroId == View.NO_ID) {
                    vCard.setId(View.generateViewId());
                    firstBelowHeroId = vCard.getId();
                    if (heroDetailBtnHolder[0] != null) vCard.setNextFocusUpId(heroDetailBtnHolder[0].getId());
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, tv ? 218 : 180), -2);
                lp.setMargins(0, 0, Ui.dp(this, 16), 0);
                mRow.addView(vCard, lp);
            }
            HorizontalScrollView mScroll = Ui.hScroll(this, mRow);
            mScroll.setClipChildren(false);
            mScroll.setClipToPadding(false);
            lowerBody.addView(mScroll);
            lowerBody.addView(Ui.gap(this, 14));
        }

        // 3. 展示前 10 个核心 Emby 分类横向无边框纯海报行（每行 10 部控制内存占用；全部 20+ 分类可在上方「我的媒体」或顶部「清单」随时直达）
        int renderedShelves = 0;
        for (Map.Entry<String, List<Catalog.Item>> entry : byCategory.entrySet()) {
            if (renderedShelves >= 10) break;
            final String catName = entry.getKey();
            List<Catalog.Item> catItems = entry.getValue();
            if (catItems.isEmpty()) continue;
            LinearLayout shelfBox = section(lowerBody, catName, () -> {
                activeLibraryCategory = catName;
                activeLibNav = "all";
                library();
            }, false);
            posterRow(shelfBox, "lib:" + catName, catItems.subList(0, Math.min(10, catItems.size())));
            renderedShelves++;
        }

        // 完整串联焦点：顶部胶囊栏 ↔ 轮播详情按钮 ↔ 继续观看 / 我的媒体，并在进入媒体库时自动聚焦详情键收起左侧边栏进入全屏沉浸！
        if (heroDetailBtnHolder[0] != null) {
            wireRowDownFocus(floatingTopNav, heroDetailBtnHolder[0].getId());
            if (firstBelowHeroId != View.NO_ID) heroDetailBtnHolder[0].setNextFocusDownId(firstBelowHeroId);
            if (tv) {
                final View focusInit = heroDetailBtnHolder[0];
                focusInit.post(() -> {
                    if ("library".equals(page) && focusInit.isShown()) {
                        focusInit.requestFocus();
                        setDisneyNavExpanded(false);
                    }
                });
            }
        } else if (firstBelowHeroId != View.NO_ID) {
            wireRowDownFocus(floatingTopNav, firstBelowHeroId);
        }

        status.setText(activeMountLabel + " · 共 " + byCategory.size() + " 个分类 · " + mountScoped.size() + " 部影片");
    }

    /** 构建参考图一顶部悬浮毛玻璃胶囊栏：左上角当前媒体库标识 + 顶部居中 [ 首页 | 清单 | 媒体库 | 设置 | 🔍 ]。 */
    private LinearLayout buildLibraryFloatingTopNav(List<MediaLibraryManager.Mount> mounts, String activeMountLabel, View[] primaryFocusOut) {
        LinearLayout bar = Ui.row(this);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, Ui.tv(this) ? 84 : 12), Ui.dp(this, 10));

        // 左上角：当前媒体库悬浮玻璃徽标（点击切换/挂载 Emby/网盘）
        Button mountBadge = new Button(this);
        mountBadge.setAllCaps(false);
        mountBadge.setText(mounts.isEmpty() ? "＋ 挂载库" : ("▶  " + activeMountLabel + " ▾"));
        mountBadge.setTextSize(13);
        mountBadge.setTypeface(null, android.graphics.Typeface.BOLD);
        mountBadge.setSingleLine(true);
        mountBadge.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        mountBadge.setMinHeight(Ui.dp(this, 36));
        android.graphics.drawable.StateListDrawable mbBg = new android.graphics.drawable.StateListDrawable();
        mbBg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0, 0, 999));
        mbBg.addState(new int[]{}, Ui.glassRect(this, 0x7A161C2B, 0x5C0E121D, 0x44FFFFFF, 1, 999));
        mountBadge.setBackground(mbBg);
        mountBadge.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {-android.R.attr.state_focused}},
                new int[]{Ui.ON_WHITE, 0xFFF5F5F7}));
        mountBadge.setId(View.generateViewId());
        Ui.focusable(mountBadge, this);
        Ui.plain(mountBadge);
        mountBadge.setOnClickListener(v -> openLibraryDropdown(mounts));
        mountBadge.setOnFocusChangeListener((v, focused) -> { if (Ui.tv(this)) Ui.focusLift(v, focused, 1.05f); });
        bar.addView(mountBadge, new LinearLayout.LayoutParams(-2, Ui.dp(this, 36)));

        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        // 顶部居中悬浮磨砂玻璃胶囊组：[ 首页 | 清单 | 媒体库 | 设置 | 🔍 ]
        LinearLayout pill = Ui.row(this);
        pill.setClipChildren(false);
        pill.setClipToPadding(false);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.glassRect(this, 0xB8181A22, 0xA811131A, 0x3CFFFFFF, 1, 999));
        pill.setPadding(Ui.dp(this, 5), Ui.dp(this, 4), Ui.dp(this, 5), Ui.dp(this, 4));
        if (Build.VERSION.SDK_INT >= 21) pill.setElevation(Ui.dp(this, 10));

        String[][] navDefs = {
                {"home", "首页"},
                {"watchlist", "清单"},
                {"all", "媒体库"},
                {"settings", "设置"},
                {"search", "🔍"}
        };
        for (String[] def : navDefs) {
            final String key = def[0];
            boolean sel = key.equals(activeLibNav);
            Button nb = new Button(this);
            nb.setAllCaps(false);
            nb.setText("search".equals(key) ? "" : def[1]);
            nb.setTextSize(13);
            nb.setTypeface(null, sel ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            nb.setSingleLine(true);
            nb.setMinimumWidth(0);
            nb.setMinWidth(0);
            nb.setMinimumHeight(0);
            nb.setMinHeight(Ui.dp(this, 32));
            nb.setGravity(Gravity.CENTER);
            if ("search".equals(key)) {
                int icSz = Ui.dp(this, 17);
                NavIcon sIcon = new NavIcon("search", icSz, sel ? Ui.ON_WHITE : 0xE6F5F5F7);
                sIcon.setBounds(0, 0, icSz, icSz);
                nb.setCompoundDrawables(sIcon, null, null, null);
                nb.setTag(sIcon);
                nb.setPadding(Ui.dp(this, 11), 0, Ui.dp(this, 11), 0);
                nb.setContentDescription("媒体库独立搜索");
            } else {
                nb.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            }
            android.graphics.drawable.StateListDrawable nBg = new android.graphics.drawable.StateListDrawable();
            nBg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0, 0, 999));
            nBg.addState(new int[]{android.R.attr.state_selected}, Ui.rounded(this, 0x38FFFFFF, 0x4CFFFFFF, 1, 999));
            nBg.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0x00000000));
            nb.setBackground(nBg);
            nb.setSelected(sel);
            nb.setTextColor(new android.content.res.ColorStateList(
                    new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_selected}, {-android.R.attr.state_selected}},
                    new int[]{Ui.ON_WHITE, 0xFFFFFFFF, 0xCCF5F5F7}));
            nb.setId(View.generateViewId());
            Ui.focusable(nb, this);
            Ui.plain(nb);
            nb.setOnFocusChangeListener((v, focused) -> {
                Object t = v.getTag();
                if (t instanceof NavIcon) ((NavIcon) t).setColor(focused ? Ui.ON_WHITE : (v.isSelected() ? 0xFFFFFFFF : 0xE6F5F5F7));
                if (Ui.tv(this)) Ui.focusLift(v, focused, 1.04f);
            });
            nb.setOnClickListener(v -> {
                if ("settings".equals(key)) {
                    openLibrarySettingsMenu(mounts);
                } else {
                    activeLibNav = key;
                    if ("home".equals(key)) activeLibraryCategory = "全部";
                    library();
                }
            });
            if (sel || primaryFocusOut[0] == null) primaryFocusOut[0] = nb;
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams("search".equals(key) ? Ui.dp(this, 38) : -2, Ui.dp(this, 32));
            nlp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            pill.addView(nb, nlp);
        }
        bar.addView(pill);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        return bar;
    }

    private void openLibrarySettingsMenu(List<MediaLibraryManager.Mount> mounts) {
        String[] opts = {
                "刷新刮削当前媒体库",
                "挂载 / 切换 / 管理 Emby 与网盘",
                "TMDB 4K 海报与剧照刮削设置"
        };
        UiDialog.list(this, "媒体库设置", opts, -1, idx -> {
            if (idx == 0) syncMediaLibrary(activeMountFilter);
            else if (idx == 1) openLibraryDropdown(mounts);
            else openScraperSettings();
        });
    }

    private static void wireRowDownFocus(ViewGroup row, int downId) {
        if (row == null || downId == View.NO_ID) return;
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child instanceof ViewGroup) wireRowDownFocus((ViewGroup) child, downId);
            else if (child.isFocusable()) child.setNextFocusDownId(downId);
        }
    }

    /** 严格挑选最多 8 部拥有真实 16:9 横屏剧照（/Images/Backdrop 或 TMDB 横图）的最新媒体库作品，绝不用竖版海报强拉！ */
    private List<Catalog.Item> pickLibraryHeroItems(List<Catalog.Item> all, int maxCount) {
        List<Catalog.Item> withTrueBackdrop = new ArrayList<>();
        List<Catalog.Item> fallback = new ArrayList<>();
        for (Catalog.Item it : all) {
            if (isRealLandscapeBackdrop(it.backdrop)) withTrueBackdrop.add(it);
            else fallback.add(it);
        }
        Comparator<Catalog.Item> cmp = (a, b) -> {
            int al = a.logo.isEmpty() ? 0 : 1;
            int bl = b.logo.isEmpty() ? 0 : 1;
            if (al != bl) return bl - al;
            int yr = b.year.compareTo(a.year);
            if (yr != 0) return yr;
            return b.rating.compareTo(a.rating);
        };
        Collections.sort(withTrueBackdrop, cmp);
        Collections.sort(fallback, cmp);
        List<Catalog.Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Catalog.Item it : withTrueBackdrop) {
            if (out.size() >= maxCount) break;
            if (seen.add(Catalog.titleKey(it.title))) out.add(it);
        }
        for (Catalog.Item it : fallback) {
            if (out.size() >= maxCount) break;
            if (seen.add(Catalog.titleKey(it.title))) out.add(it);
        }
        return out;
    }

    private static boolean isRealLandscapeBackdrop(String url) {
        if (url == null || url.isEmpty()) return false;
        return url.contains("/Images/Backdrop") || url.contains("image.tmdb.org/t/p/original") || url.contains("image.tmdb.org/t/p/w1280");
    }

    /** EplayerX 风格 8 部最新作品 100% 全屏海报推荐轮播（严格裁剪绝不溢出、明亮通透大图、支持透明艺术字 Logo + 8 点指示器）。 */
    private View buildLibraryHeroCarousel(List<Catalog.Item> heroPool, View topNavAnchor, View[] detailBtnOut, boolean hasResumeOverlay, int cwCardH) {
        FrameLayout hero = new FrameLayout(this);
        hero.setClipChildren(true);
        hero.setClipToPadding(true);
        if (heroPool.isEmpty()) return hero;

        final ImageView bgImg = new ImageView(this);
        bgImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgImg.setCropToPadding(true);
        hero.addView(bgImg, new FrameLayout.LayoutParams(-1, -1));

        // EplayerX 通透柔光渐变：顶部与主体区域 92% 保持原画明亮通透，仅底边与左下角轻柔压暗托起文字与「继续观看」
        View vShade = new View(this);
        vShade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x28090B10, 0x00090B10, 0x08090B10, 0x55090B10, 0xCC090B10, 0xFF090B10}));
        hero.addView(vShade, new FrameLayout.LayoutParams(-1, -1));

        View lShade = new View(this);
        lShade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x7A090B10, 0x2A090B10, 0x00090B10, 0x00090B10}));
        hero.addView(lShade, new FrameLayout.LayoutParams(-1, -1));

        // 左侧作品信息 + 透明艺术字片名 Logo + 「ⓘ 详情」纯白胶囊 + 切图圆键（精准悬停在「继续观看」上方）
        LinearLayout info = Ui.column(this);
        info.setClipChildren(false);
        info.setClipToPadding(false);
        int resumeBandPx = hasResumeOverlay ? (cwCardH + Ui.dp(this, 88)) : Ui.dp(this, 44);
        info.setPadding(Ui.dp(this, Ui.tv(this) ? 34 : 16), 0, Ui.dp(this, 26), resumeBandPx);

        final ImageView heroLogoImg = new ImageView(this);
        heroLogoImg.setAdjustViewBounds(true);
        heroLogoImg.setScaleType(ImageView.ScaleType.FIT_START);
        heroLogoImg.setMaxHeight(Ui.dp(this, Ui.tv(this) ? 74 : 50));
        heroLogoImg.setMaxWidth(Ui.dp(this, Ui.tv(this) ? 340 : 220));
        heroLogoImg.setVisibility(View.GONE);
        info.addView(heroLogoImg, new LinearLayout.LayoutParams(-2, -2));

        final TextView titleTv = Ui.label(this, "", Ui.tv(this) ? 34 : 22, 0xFFFFFFFF);
        titleTv.setTypeface(null, android.graphics.Typeface.BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleTv.setShadowLayer(8f, 0f, 2f, 0xCC000000);
        info.addView(titleTv);
        info.addView(Ui.gap(this, 8));

        final LinearLayout metaRow = Ui.row(this);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView typeBadge = Ui.label(this, "", 11, Ui.ON_WHITE);
        typeBadge.setTypeface(null, android.graphics.Typeface.BOLD);
        typeBadge.setBackground(Ui.rounded(this, 0xEBFFFFFF, 0, 0, 5));
        typeBadge.setPadding(Ui.dp(this, 7), Ui.dp(this, 2), Ui.dp(this, 7), Ui.dp(this, 2));
        metaRow.addView(typeBadge);
        final TextView metaTv = Ui.label(this, "", 12, 0xF0FFFFFF);
        metaTv.setTypeface(null, android.graphics.Typeface.BOLD);
        metaTv.setPadding(Ui.dp(this, 8), 0, 0, 0);
        metaTv.setShadowLayer(5f, 0f, 1f, 0xCC000000);
        metaRow.addView(metaTv);
        info.addView(metaRow);
        info.addView(Ui.gap(this, 6));

        final TextView descTv = Ui.label(this, "", 13, 0xECFFFFFF);
        descTv.setMaxLines(2);
        descTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        descTv.setLineSpacing(Ui.dp(this, 3), 1);
        descTv.setShadowLayer(5f, 0f, 1f, 0xCC000000);
        info.addView(descTv, new LinearLayout.LayoutParams(Ui.dp(this, Ui.tv(this) ? 450 : 280), -2));
        info.addView(Ui.gap(this, 14));

        LinearLayout btnRow = Ui.row(this);
        btnRow.setClipChildren(false);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        final Button detailBtn = new Button(this);
        detailBtn.setAllCaps(false);
        detailBtn.setText("ⓘ  详情");
        detailBtn.setTextSize(14);
        detailBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        detailBtn.setPadding(Ui.dp(this, 22), 0, Ui.dp(this, 24), 0);
        detailBtn.setId(View.generateViewId());
        android.graphics.drawable.StateListDrawable dBg = new android.graphics.drawable.StateListDrawable();
        dBg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0x88FFFFFF, 2, 999));
        dBg.addState(new int[]{}, Ui.rounded(this, 0xE6FFFFFF, 0, 0, 999));
        detailBtn.setBackground(dBg);
        detailBtn.setTextColor(Ui.ON_WHITE);
        Ui.focusable(detailBtn, this);
        Ui.plain(detailBtn);
        if (topNavAnchor != null) detailBtn.setNextFocusUpId(topNavAnchor.getId());
        detailBtn.setOnFocusChangeListener((v, focused) -> { if (Ui.tv(this)) Ui.focusLift(v, focused, 1.06f); });
        detailBtn.setOnClickListener(v -> {
            if (!heroPool.isEmpty()) open(heroPool.get(libHeroIdx % heroPool.size()));
        });
        detailBtnOut[0] = detailBtn;
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 40));
        dlp.setMargins(0, 0, Ui.dp(this, 10), 0);
        btnRow.addView(detailBtn, dlp);

        // 底部居中 8 点轮播指示器（恰好悬停在「继续观看」正上方，与 EplayerX 图二完全一致）
        final LinearLayout dotsPill = Ui.row(this);
        dotsPill.setGravity(Gravity.CENTER);
        dotsPill.setBackground(Ui.rounded(this, 0x7A0B0E16, 0x26FFFFFF, 1, 999));
        dotsPill.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        final List<View> dotViews = new ArrayList<>();
        for (int i = 0; i < heroPool.size(); i++) {
            View dot = new View(this);
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Ui.dp(this, 6), Ui.dp(this, 6));
            dotLp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            dotsPill.addView(dot, dotLp);
            dotViews.add(dot);
        }

        final int slideGen = generation;
        final int[] activeSlideSeq = {0};
        final Runnable[] renderSlide = {null};
        renderSlide[0] = () -> {
            int cur = ((libHeroIdx % heroPool.size()) + heroPool.size()) % heroPool.size();
            libHeroIdx = cur;
            final int mySeq = ++activeSlideSeq[0];
            final Catalog.Item item = heroPool.get(cur);
            String pic = isRealLandscapeBackdrop(item.backdrop) ? item.backdrop : item.poster;
            if (!pic.isEmpty()) Images.loadHd(MainActivity.this, pic, bgImg, 1920, 1080);

            heroLogoImg.setVisibility(View.GONE);
            titleTv.setVisibility(View.VISIBLE);
            titleTv.setText(item.title);
            if (!item.logo.isEmpty()) {
                Images.loadLogo(MainActivity.this, item.logo, heroLogoImg, () -> {
                    if (mySeq == activeSlideSeq[0]) {
                        heroLogoImg.setVisibility(View.VISIBLE);
                        titleTv.setVisibility(View.GONE);
                    }
                });
            } else {
                // 后台用 TMDB 免费升级 4K 无字横幅 + 透明中文艺术字片名 Logo（与 EplayerX 同级观感）
                final boolean isTv = "series".equals(item.group) || item.category.contains("剧") || item.category.contains("漫");
                tasks.add(workers.submit(() -> {
                    MediaScraper.TmdbArtwork art = MediaScraper.fetchRichArtwork(store, item.title, item.year, isTv);
                    runOnUiThread(() -> {
                        if (!current(slideGen) || mySeq != activeSlideSeq[0]) return;
                        if (!art.backdrop.isEmpty() && !isRealLandscapeBackdrop(item.backdrop)) {
                            item.backdrop = art.backdrop;
                            Images.loadHd(MainActivity.this, art.backdrop, bgImg, 1920, 1080);
                        }
                        if (!art.logo.isEmpty()) {
                            item.logo = art.logo;
                            Images.loadLogo(MainActivity.this, art.logo, heroLogoImg, () -> {
                                if (mySeq == activeSlideSeq[0]) {
                                    heroLogoImg.setVisibility(View.VISIBLE);
                                    titleTv.setVisibility(View.GONE);
                                }
                            });
                        }
                    });
                }));
            }

            boolean isTv = "series".equals(item.group) || item.category.contains("剧") || item.category.contains("漫");
            typeBadge.setText(isTv ? "电视剧" : "电影");
            List<String> mp = new ArrayList<>();
            if (!item.year.isEmpty()) mp.add(item.year);
            if (!item.category.isEmpty()) mp.add(item.category);
            if (!item.remarks.isEmpty()) mp.add(item.remarks);
            metaTv.setText(android.text.TextUtils.join("  ·  ", mp));
            String sum = item.summary == null ? "" : item.summary.replaceAll("\\s+", " ").trim();
            descTv.setText(sum.isEmpty() ? (item.sourceName + " · 4K 杜比视界直连播放") : sum);
            for (int k = 0; k < dotViews.size(); k++) {
                boolean active = (k == cur);
                dotViews.get(k).setBackground(Ui.rounded(MainActivity.this, active ? 0xFFFFFFFF : 0x55FFFFFF, 0, 0, 999));
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) dotViews.get(k).getLayoutParams();
                lp.width = Ui.dp(MainActivity.this, active ? 16 : 6);
                dotViews.get(k).setLayoutParams(lp);
            }
        };

        // 去除多余的上一张/下一张按钮：焦点停在「详情」按钮上时，直接按遥控器右键切下一张轮播海报、按左键切上一张（第 1 张按左键呼出左侧栏）！
        if (heroPool.size() > 1) {
            detailBtn.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    libHeroIdx = (libHeroIdx + 1) % heroPool.size();
                    renderSlide[0].run();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (libHeroIdx > 0) {
                        libHeroIdx = (libHeroIdx - 1 + heroPool.size()) % heroPool.size();
                        renderSlide[0].run();
                        return true;
                    }
                    // 已在第一张轮播图时按左键，顺滑展开左侧主导航栏
                    setDisneyNavExpanded(true);
                    View navBtn = navigation.get("library");
                    if (navBtn != null) navBtn.post(navBtn::requestFocus);
                    return true;
                }
                return false;
            });
        }

        info.addView(btnRow);
        hero.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.START));

        if (heroPool.size() > 1) {
            FrameLayout.LayoutParams dplp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            dplp.bottomMargin = hasResumeOverlay ? (cwCardH + Ui.dp(this, 64)) : Ui.dp(this, 16);
            hero.addView(dotsPill, dplp);
        }

        renderSlide[0].run();
        // 进入媒体库立即用 VIP 通道静默预热其余 7 张轮播全屏海报与艺术字 Logo，按右键切图 0ms 秒开！
        for (int pi = 0; pi < heroPool.size(); pi++) {
            if (pi == libHeroIdx) continue;
            Catalog.Item pre = heroPool.get(pi);
            String prePic = isRealLandscapeBackdrop(pre.backdrop) ? pre.backdrop : pre.poster;
            if (!prePic.isEmpty()) Images.preloadHd(MainActivity.this, prePic, 1920, 1080, false);
            if (!pre.logo.isEmpty()) Images.preloadHd(MainActivity.this, pre.logo, 900, 360, true);
        }
        return hero;
    }

    /** 媒体库独立搜索视图（本地秒搜 + Emby 服务端实时检索，与全网在线点播搜索完全隔离）。 */
    private void renderLibrarySearchView(List<Catalog.Item> mountScoped, String activeMountLabel, View topNavAnchor, LinearLayout floatingTopNav) {
        LinearLayout searchBar = Ui.row(this);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 10));

        EditText qInput = Ui.input(this, "在「" + activeMountLabel + "」中搜索片名、年份或分类…");
        qInput.setText(libSearchQuery);
        qInput.setId(View.generateViewId());
        if (topNavAnchor != null) qInput.setNextFocusUpId(topNavAnchor.getId());
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1);
        ilp.setMargins(0, 0, Ui.dp(this, 10), 0);
        searchBar.addView(qInput, ilp);

        final int token = generation;
        Runnable doLibSearch = () -> {
            String q = qInput.getText().toString().trim();
            libSearchQuery = q;
            List<Catalog.Item> matched = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String lowQ = q.toLowerCase(Locale.ROOT);
            for (Catalog.Item it : mountScoped) {
                if (lowQ.isEmpty()
                        || it.title.toLowerCase(Locale.ROOT).contains(lowQ)
                        || it.category.toLowerCase(Locale.ROOT).contains(lowQ)
                        || it.year.contains(lowQ)) {
                    if (seen.add(Catalog.titleKey(it.title))) matched.add(it);
                }
            }
            shown.clear();
            shown.addAll(matched);
            refresh();
            status.setText(q.isEmpty()
                    ? (activeMountLabel + " · 输入关键词搜索个人媒体库（共 " + mountScoped.size() + " 部）")
                    : ("媒体库搜索「" + q + "」· 本地命中 " + matched.size() + " 部，正在联机查询 Emby…"));
            if (!q.isEmpty()) {
                tasks.add(workers.submit(() -> {
                    List<Catalog.Item> remote = MediaLibraryManager.searchEmby(store, activeMountFilter, q);
                    runOnUiThread(() -> {
                        if (!current(token) || !"library".equals(page) || !"search".equals(activeLibNav)) return;
                        int added = 0;
                        for (Catalog.Item r : remote) {
                            if (seen.add(Catalog.titleKey(r.title))) {
                                shown.add(r);
                                added++;
                            }
                        }
                        if (added > 0) refresh();
                        status.setText("媒体库搜索「" + q + "」· 共找到 " + shown.size() + " 部匹配影片");
                    });
                }));
            }
        };

        Button searchBtn = Ui.actionPrimary(this, "search", "搜索媒体库", doLibSearch);
        searchBtn.setId(View.generateViewId());
        if (topNavAnchor != null) searchBtn.setNextFocusUpId(topNavAnchor.getId());
        searchBar.addView(searchBtn);

        Button clearBtn = Ui.soft(this, "清空", () -> { qInput.setText(""); doLibSearch.run(); });
        clearBtn.setId(View.generateViewId());
        if (topNavAnchor != null) clearBtn.setNextFocusUpId(topNavAnchor.getId());
        ((LinearLayout.LayoutParams) clearBtn.getLayoutParams()).leftMargin = Ui.dp(this, 8);
        searchBar.addView(clearBtn);

        qInput.setOnEditorActionListener((v, actionId, event) -> { doLibSearch.run(); return true; });
        content.addView(searchBar);

        shown.clear();
        createGrid();
        list.setId(View.generateViewId());
        wireRowDownFocus(floatingTopNav, qInput.getId());
        qInput.setNextFocusDownId(list.getId());
        searchBtn.setNextFocusDownId(list.getId());
        clearBtn.setNextFocusDownId(list.getId());
        list.setNextFocusUpId(qInput.getId());
        doLibSearch.run();
    }

    private List<Catalog.Item> buildLibraryResumeList() {
        List<Catalog.Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Catalog.Item it : store.cached(MediaLibraryManager.RESUME_KEY)) {
            if (activeMountFilter.isEmpty() || it.source.endsWith(":" + activeMountFilter)) {
                if (seen.add(Catalog.titleKey(it.title))) out.add(it);
            }
        }
        for (Catalog.Item h : store.items("history")) {
            if ((h.source.startsWith("emby:") || h.source.startsWith("cloud:"))
                    && (activeMountFilter.isEmpty() || h.source.endsWith(":" + activeMountFilter))) {
                if (seen.add(Catalog.titleKey(Catalog.seriesTitle(h)))) {
                    h.resumeMs = store.position(h.url);
                    out.add(h);
                }
            }
        }
        return out;
    }

    /** 仿 EplayerX 「继续观看」16:9 纯净全幅亮丽阴影横卡（严格锁死精确高度，绝不向上拉伸，仅左下极简进度时间）。 */
    private View buildContinueWatchingCard(Catalog.Item item, int cardHeightPx) {
        FrameLayout card = new FrameLayout(this);
        Ui.clipRound(card, 12);
        if (Build.VERSION.SDK_INT >= 21) card.setElevation(Ui.dp(this, 10));
        Ui.focusable(card, this);
        card.setClickable(true);
        card.setContentDescription(item.title);
        card.setOnClickListener(v -> open(item));

        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String pic = !item.backdrop.isEmpty() ? item.backdrop : item.poster;
        if (!pic.isEmpty()) Images.loadHd(this, pic, img, 800, 450);
        card.addView(img, new FrameLayout.LayoutParams(-1, cardHeightPx));

        View shade = new View(this);
        shade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xB006080D, 0x2206080D, 0x0006080D, 0x0006080D}));
        card.addView(shade, new FrameLayout.LayoutParams(-1, cardHeightPx));

        String posText = "";
        long ms = item.resumeMs > 0 ? item.resumeMs : store.position(item.url);
        if (ms > 0) {
            long s = ms / 1000;
            long hh = s / 3600, mm = (s % 3600) / 60, ss = s % 60;
            posText = hh > 0 ? String.format(Locale.US, "%02d:%02d:%02d", hh, mm, ss) : String.format(Locale.US, "%02d:%02d", mm, ss);
        }
        String subStr = "▶  " + (posText.isEmpty() ? Catalog.seriesTitle(item) : (posText + "  ·  " + Catalog.seriesTitle(item)));
        TextView sub = Ui.label(this, subStr, 11, 0xFFF5F5F7);
        sub.setTypeface(null, android.graphics.Typeface.BOLD);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setShadowLayer(4f, 0f, 1f, 0xCC000000);
        sub.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), Ui.dp(this, 8));
        card.addView(sub, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // 仅聚焦时浮现极细柔和白光晕，常态零边框
        View rim = new View(this);
        android.graphics.drawable.StateListDrawable fg = new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable fRim = new android.graphics.drawable.GradientDrawable();
        fRim.setColor(0x00000000);
        fRim.setCornerRadius(Ui.dp(this, 12));
        fRim.setStroke(Ui.dp(this, 2), 0xE6FFFFFF);
        fg.addState(new int[]{android.R.attr.state_focused}, fRim);
        fg.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0x00000000));
        rim.setBackground(fg);
        rim.setDuplicateParentStateEnabled(true);
        card.addView(rim, new FrameLayout.LayoutParams(-1, cardHeightPx));

        card.setOnFocusChangeListener((v, focused) -> {
            if (Ui.tv(this)) {
                Ui.focusLift(v, focused, 1.06f);
                if (Build.VERSION.SDK_INT >= 21) v.setElevation(Ui.dp(this, focused ? 22 : 10));
            }
        });
        return card;
    }

    /** 仿 EplayerX 「我的媒体」16:9 分类封面卡片：有 Emby 原生封面时纯粹展示封面绝不重叠文字，仅卡片正下方居中显示分类名！ */
    private View buildMediaCategoryCard(String name, int count, String coverUrl, int colorIdx, Runnable onClick) {
        LinearLayout wrap = Ui.column(this);
        wrap.setClipChildren(false);
        wrap.setClipToPadding(false);
        Ui.focusable(wrap, this);
        wrap.setClickable(true);
        wrap.setContentDescription(name);
        wrap.setOnClickListener(v -> onClick.run());

        int[][] palettes = {
                {0xFF1F7A8C, 0xFF134857},
                {0xFF9C7A54, 0xFF634C34},
                {0xFF5D6B82, 0xFF394252},
                {0xFF6B5B95, 0xFF42365E},
                {0xFF3B6E5C, 0xFF234237}
        };
        int[] pal = palettes[Math.abs(colorIdx) % palettes.length];
        boolean hasCover = coverUrl != null && !coverUrl.isEmpty();

        FrameLayout box = new FrameLayout(this);
        Ui.clipRound(box, 12);
        if (Build.VERSION.SDK_INT >= 21) box.setElevation(Ui.dp(this, 10));
        box.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, pal));

        if (hasCover) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Images.load(this, coverUrl, img);
            box.addView(img, new FrameLayout.LayoutParams(-1, -1));
        } else {
            LinearLayout inner = Ui.column(this);
            inner.setGravity(Gravity.CENTER_VERTICAL);
            inner.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
            TextView big = Ui.label(this, name, 17, 0xFFFFFFFF);
            big.setTypeface(null, android.graphics.Typeface.BOLD);
            big.setMaxLines(2);
            big.setEllipsize(android.text.TextUtils.TruncateAt.END);
            inner.addView(big);
            TextView cnt = Ui.label(this, count + " 部", 12, 0xCCF5F5F7);
            cnt.setPadding(0, Ui.dp(this, 4), 0, 0);
            inner.addView(cnt);
            box.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        }

        View rim = new View(this);
        android.graphics.drawable.StateListDrawable fg = new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable fRim = new android.graphics.drawable.GradientDrawable();
        fRim.setColor(0x00000000);
        fRim.setCornerRadius(Ui.dp(this, 12));
        fRim.setStroke(Ui.dp(this, 2), 0xE6FFFFFF);
        fg.addState(new int[]{android.R.attr.state_focused}, fRim);
        fg.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0x00000000));
        rim.setBackground(fg);
        rim.setDuplicateParentStateEnabled(true);
        box.setDuplicateParentStateEnabled(true);
        box.addView(rim, new FrameLayout.LayoutParams(-1, -1));

        wrap.addView(box, new LinearLayout.LayoutParams(-1, Ui.dp(this, Ui.tv(this) ? 123 : 100)));
        TextView cap = Ui.label(this, name, 13, 0xE6F5F5F7);
        cap.setGravity(Gravity.CENTER);
        cap.setSingleLine(true);
        cap.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cap.setPadding(0, Ui.dp(this, 7), 0, 0);
        wrap.addView(cap);

        wrap.setOnFocusChangeListener((v, focused) -> {
            if (Ui.tv(this)) {
                Ui.focusLift(v, focused, 1.06f);
                if (Build.VERSION.SDK_INT >= 21) box.setElevation(Ui.dp(this, focused ? 22 : 10));
            }
        });
        return wrap;
    }

    /** 媒体库统一整合下拉菜单：一个入口切换全部 Emby / 网盘 / WebDAV 源，或新增/编辑/移除挂载。 */
    private void openLibraryDropdown(List<MediaLibraryManager.Mount> mounts) {
        List<String> labels = new ArrayList<>();
        labels.add("全部媒体库（共 " + libraryItems.size() + " 部）");
        int checked = activeMountFilter.isEmpty() ? 0 : -1;
        for (int i = 0; i < mounts.size(); i++) {
            MediaLibraryManager.Mount m = mounts.get(i);
            if (m.id.equals(activeMountFilter)) checked = i + 1;
            labels.add(m.name + "  ·  " + m.typeBadge());
        }
        final int addEmbyIdx = labels.size();
        labels.add("＋ 挂载 Emby / Jellyfin 服务器");
        final int addCloudIdx = labels.size();
        labels.add("＋ 挂载网盘 (AList / WebDAV / NAS)");
        final int manageIdx = labels.size();
        if (!mounts.isEmpty()) labels.add("⚙ 管理 / 编辑 / 移除已挂载源");

        UiDialog.list(this, "切换或管理媒体库", labels.toArray(new String[0]), checked, idx -> {
            if (idx == 0) { activeMountFilter = ""; library(); }
            else if (idx <= mounts.size()) { activeMountFilter = mounts.get(idx - 1).id; library(); }
            else if (idx == addEmbyIdx) editMountDialog(null, MediaLibraryManager.TYPE_EMBY);
            else if (idx == addCloudIdx) editMountDialog(null, MediaLibraryManager.TYPE_ALIST);
            else if (idx == manageIdx) {
                String[] mNames = new String[mounts.size()];
                for (int i = 0; i < mounts.size(); i++) mNames[i] = mounts.get(i).name + " · " + mounts.get(i).typeBadge();
                UiDialog.list(this, "选择要管理的媒体库", mNames, -1, k -> mountOptionsDialog(mounts.get(k)));
            }
        });
    }

    private void mountOptionsDialog(MediaLibraryManager.Mount m) {
        UiDialog.list(this, m.name + " · " + m.typeBadge(),
                new String[]{"立即扫描并刮削此库", "编辑连接配置", "移除此挂载"}, -1, idx -> {
                    if (idx == 0) syncMediaLibrary(m.id);
                    else if (idx == 1) editMountDialog(m, m.type);
                    else UiDialog.confirm(this, "移除媒体库挂载？", "仅移除「" + m.name + "」的连接配置，不会删除你网盘或 Emby 里的任何文件。", "取消", "移除", () -> {
                        MediaLibraryManager.removeMount(store, m.id);
                        if (m.id.equals(activeMountFilter)) activeMountFilter = "";
                        libraryItems = store.cached(MediaLibraryManager.CACHE_KEY);
                        library();
                    });
                });
    }

    private void editMountDialog(MediaLibraryManager.Mount old, String defaultType) {
        LinearLayout fields = Ui.column(this);
        int p = Ui.dp(this, 10);
        fields.setPadding(p, p, p, p);

        final String[] pickedType = {old != null ? old.type : defaultType};
        final LinearLayout typeRow = Ui.row(this);
        Button bEmby = Ui.chipOutline(this, "Emby / Jellyfin", MediaLibraryManager.TYPE_EMBY.equals(pickedType[0]), () -> {
            pickedType[0] = MediaLibraryManager.TYPE_EMBY;
            markChip(typeRow, 0);
        });
        Button bAlist = Ui.chipOutline(this, "AList / OpenList 网盘", MediaLibraryManager.TYPE_ALIST.equals(pickedType[0]), () -> {
            pickedType[0] = MediaLibraryManager.TYPE_ALIST;
            markChip(typeRow, 1);
        });
        Button bDav = Ui.chipOutline(this, "WebDAV / NAS", MediaLibraryManager.TYPE_WEBDAV.equals(pickedType[0]), () -> {
            pickedType[0] = MediaLibraryManager.TYPE_WEBDAV;
            markChip(typeRow, 2);
        });
        typeRow.addView(bEmby);
        typeRow.addView(bAlist);
        typeRow.addView(bDav);
        fields.addView(typeRow);
        fields.addView(Ui.gap(this, 10));

        EditText nameEd = Ui.input(this, "名称（如：家庭 Emby / 115网盘 / 极空间）");
        EditText urlEd = Ui.input(this, "服务器地址（如 http://192.168.31.10:8096 或 http://ip:5244）");
        EditText userEd = Ui.input(this, "用户名（Emby 用 API Key 时可留空）");
        EditText passEd = Ui.input(this, "密码（可选）");
        passEd.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText tokenOrPathEd = Ui.input(this, "Emby API Key 或 网盘/WebDAV 起始目录（如 /电影）");
        if (old != null) {
            nameEd.setText(old.name);
            urlEd.setText(old.url);
            userEd.setText(old.username);
            passEd.setText(old.password);
            tokenOrPathEd.setText(MediaLibraryManager.TYPE_EMBY.equals(old.type) ? old.token : old.path);
        }
        fields.addView(nameEd);
        fields.addView(Ui.gap(this, 8));
        fields.addView(urlEd);
        fields.addView(Ui.gap(this, 8));
        fields.addView(userEd);
        fields.addView(Ui.gap(this, 8));
        fields.addView(passEd);
        fields.addView(Ui.gap(this, 8));
        fields.addView(tokenOrPathEd);

        ScrollView sv = Ui.scroll(this, fields);
        UiDialog.form(this, old == null ? "挂载媒体库 / 网盘" : "编辑媒体库挂载", sv, "取消", "保存并刮削", () -> {
            String rawUrl = Catalog.httpUrl(urlEd.getText().toString(), null);
            if (rawUrl == null) { urlEd.setError("请输入有效的 http:// 或 https:// 地址"); return false; }
            MediaLibraryManager.Mount m = old != null ? old : new MediaLibraryManager.Mount();
            m.type = pickedType[0];
            String n = nameEd.getText().toString().trim();
            m.name = n.isEmpty() ? m.typeBadge() : n;
            m.url = rawUrl;
            m.username = userEd.getText().toString().trim();
            m.password = passEd.getText().toString();
            String extra = tokenOrPathEd.getText().toString().trim();
            if (MediaLibraryManager.TYPE_EMBY.equals(m.type)) {
                m.token = extra;
                m.path = "/";
            } else {
                m.path = extra.isEmpty() ? "/" : extra;
            }
            MediaLibraryManager.addOrUpdateMount(store, m);
            library();
            syncMediaLibrary("");
            return true;
        });
    }

    private void openScraperSettings() {
        LinearLayout fields = Ui.column(this);
        Ui.padding(fields, 8);
        boolean hasBuiltIn = BuildConfig.DEFAULT_TMDB_API_KEY != null && !BuildConfig.DEFAULT_TMDB_API_KEY.isEmpty();
        fields.addView(Ui.label(this,
                hasBuiltIn
                        ? "已内置 TMDB 原画刮削 Key（支持 4K 无字 16:9 横屏大海报、中文透明艺术字片名 Logo 与每集独立剧照）。留空即使用内置 Key，也可填写你自己的 Key 覆盖。"
                        : "配置 TMDB API Key 可获得 4K 无字横屏大海报、艺术字片名 Logo 与每集独立剧照；留空时会自动使用免 Key 豆瓣刮削。",
                13, Ui.MUTED));
        fields.addView(Ui.gap(this, 10));
        EditText keyEd = Ui.input(this, hasBuiltIn ? "留空使用内置 TMDB Key（或输入自定义 Key）" : "TMDB API Key（可选，留空自动用豆瓣）");
        keyEd.setText(store.object("preferences").optString(MediaScraper.PREF_TMDB_KEY, ""));
        fields.addView(keyEd);
        UiDialog.form(this, "Infuse 刮削设置", fields, "取消", "保存", () -> {
            try {
                JSONObject prefs = store.object("preferences");
                prefs.put(MediaScraper.PREF_TMDB_KEY, keyEd.getText().toString().trim());
                store.putObject("preferences", prefs);
                Ui.toast(this, "刮削配置已保存");
            } catch (Exception ignored) {}
            return true;
        });
    }

    private void syncMediaLibrary(String onlyMountId) {
        if (librarySyncRunning) { Ui.toast(this, "正在扫描并刮削媒体库，请稍候…"); return; }
        librarySyncRunning = true;
        libraryStatusText = "正在连接并扫描媒体库…";
        if (libraryBannerView != null && "library".equals(page)) libraryBannerView.setText(libraryStatusText);
        workers.submit(() -> {
            try {
                List<Catalog.Item> scanned = MediaLibraryManager.syncAll(store, onlyMountId, msg -> runOnUiThread(() -> {
                    libraryStatusText = msg;
                    if (libraryBannerView != null && "library".equals(page)) libraryBannerView.setText(msg);
                }));
                runOnUiThread(() -> {
                    librarySyncRunning = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (onlyMountId == null || onlyMountId.isEmpty()) libraryItems = scanned;
                    else libraryItems = store.cached(MediaLibraryManager.CACHE_KEY);
                    libraryStatusText = "刮削完成 · 共 " + scanned.size() + " 部影片（支持 4K / 杜比视界直连）";
                    Ui.toast(this, libraryStatusText);
                    if ("library".equals(page)) library();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    librarySyncRunning = false;
                    if (isFinishing() || isDestroyed()) return;
                    libraryStatusText = "扫描失败：" + error(e);
                    if (libraryBannerView != null && "library".equals(page)) libraryBannerView.setText(libraryStatusText);
                    Ui.message(this, "媒体库扫描失败：" + error(e));
                });
            }
        });
    }

    private void renderIpv6Categories() {
        if (ipv6CatRow == null || !"live".equals(page)) return;
        Map<String, Integer> counts = new HashMap<>();
        for (Catalog.Item it : ipv6Channels) {
            counts.put(it.group, (counts.containsKey(it.group) ? counts.get(it.group) : 0) + 1);
        }
        // 原地更新已有分类胶囊的文案与选中态，绝不 removeAllViews() 销毁当前聚焦按钮（防止焦点丢失跳回左侧侧栏）
        if (ipv6CatRow.getChildCount() == Ipv6LiveManager.CATEGORIES.length) {
            for (int i = 0; i < Ipv6LiveManager.CATEGORIES.length; i++) {
                View child = ipv6CatRow.getChildAt(i);
                if (!(child instanceof Button)) continue;
                String cat = Ipv6LiveManager.CATEGORIES[i];
                int count = Ipv6LiveManager.CAT_ALL.equals(cat) ? ipv6Channels.size() : (counts.containsKey(cat) ? counts.get(cat) : 0);
                String label = count > 0 ? (cat + " (" + count + ")") : cat;
                Button chip = (Button) child;
                if (!label.equals(chip.getText().toString())) chip.setText(label);
                chip.setSelected(cat.equals(ipv6Category));
            }
            return;
        }
        ipv6CatRow.removeAllViews();
        for (int i = 0; i < Ipv6LiveManager.CATEGORIES.length; i++) {
            final String cat = Ipv6LiveManager.CATEGORIES[i];
            int count = Ipv6LiveManager.CAT_ALL.equals(cat) ? ipv6Channels.size() : (counts.containsKey(cat) ? counts.get(cat) : 0);
            String label = count > 0 ? (cat + " (" + count + ")") : cat;
            Button chip = Ui.chipOutline(this, label, cat.equals(ipv6Category), () -> {
                ipv6Category = cat;
                renderIpv6Categories();
                filterIpv6();
            });
            ipv6CatRow.addView(chip);
        }
    }

    private void filterIpv6() {
        shown.clear();
        for (Catalog.Item item : ipv6Channels) {
            if (Ipv6LiveManager.CAT_ALL.equals(ipv6Category) || ipv6Category.equals(item.group)) {
                shown.add(item);
            }
        }
        refresh();
        if (shown.isEmpty()) {
            status.setText(ipv6SyncRunning ? "正在从 GitHub 筛选并测活 IPv4 高清电视台，请稍候…" : "当前分类暂无频道，可点击「刷新测活」重新拉取");
        } else {
            status.setText(ipv6Category + " · 共 " + shown.size() + " 个 IPv4 高清频道 · 超时自动切换备用线路");
        }
    }

    private void markChip(LinearLayout row, int index) {
        for (int n = 0; n < row.getChildCount(); n++)
            if (row.getChildAt(n) instanceof Button) ((Button) row.getChildAt(n)).setSelected(n == index);
    }

    // ================= 我的（BT 极简无边框标题 + 3×3 对称大屏磁贴宫格） =================

    private void mine() {
        reset("my");
        boolean tv = Ui.tv(this);
        LinearLayout body = Ui.column(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 10));
        mainScroll = Ui.scroll(this, body);
        content.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        int favCount = store.array("favorites").length();
        int histCount = store.array("history").length();
        int srcCount = store.array("sources").length();
        boolean cmsOnly = store.object("preferences").optString("discover", "douban").equals("cms");

        // 顶部无框极简标题行（与 BT 风格一致：无多余边框与截断横条，自然留白给右上角实时时钟）
        LinearLayout headerRow = Ui.row(this);
        headerRow.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), tv ? Ui.dp(this, 86) : 0, Ui.dp(this, 14));
        ImageView hatView = new ImageView(this);
        hatView.setImageDrawable(new Ui.BrandEmblemDrawable(Ui.dp(this, 26)));
        hatView.setScaleType(ImageView.ScaleType.CENTER);
        LinearLayout.LayoutParams hatLp = new LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 26));
        hatLp.setMargins(0, 0, Ui.dp(this, 10), 0);
        headerRow.addView(hatView, hatLp);

        TextView brand = Ui.heading(this, "我的");
        headerRow.addView(brand);

        TextView summary = Ui.label(this,
                "   ·   " + favCount + " 收藏   ·   " + histCount + " 记录   ·   " + srcCount + " 片源   ·   v" + BuildConfig.VERSION_NAME,
                13, Ui.MUTED);
        summary.setSingleLine(true);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerRow.addView(summary, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(headerRow);

        // 3×3 完全对称大屏磁贴宫格（每张卡片尺寸、圆角、视觉完全统一，边缘齐平）
        boolean hasNewUpdate = AppUpdater.isNewer(latestRelease, BuildConfig.VERSION_CODE);
        String updateSub = hasNewUpdate
                ? ("发现新版本 v" + latestRelease.versionName + "，点击下载更新")
                : ("当前 v" + BuildConfig.VERSION_NAME + " · 检查 GitHub 新版");
        Object[][] tiles = {
                {"favorites", "star", "我的收藏", "收藏的影片与直播频道", favCount > 0 ? (favCount + " 项") : ""},
                {"history", "history", "观看记录", "点播自动保存续播进度", histCount > 0 ? (histCount + " 条") : ""},
                {"sources", "sources", "源管理", "添加片源、启用与健康检查", srcCount + " 个"},
                {"probe", "probe", "批量测活", "并发检测全部源或直播通道", ""},
                {"discover", "discover", "首页片单来源", cmsOnly ? "当前：仅已启用片源" : "当前：豆瓣热门优先", ""},
                {"transfer", "transfer", "配置导入 / 导出", "备份或迁移源、收藏与记录", ""},
                {"cache", "trash", "清理缓存", "清除片单推荐与封面缓存", ""},
                {"about", "strawhat", "关于与许可", "本地无广告 · 开源许可说明", ""},
                {"update", "update", "检查更新", updateSub, hasNewUpdate ? "有新版" : ""}
        };

        int cols = tv ? 3 : 2;
        LinearLayout gridRow = null;
        final View[] restoreTarget = {null};
        final View[] firstTile = {null};

        int totalRows = (tiles.length + cols - 1) / cols;
        for (int i = 0; i < tiles.length; i++) {
            if (i % cols == 0) {
                gridRow = Ui.row(this);
                gridRow.setClipChildren(false);
                gridRow.setClipToPadding(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                int rowIndex = i / cols;
                rowLp.setMargins(0, 0, 0, rowIndex == totalRows - 1 ? 0 : Ui.dp(this, 12));
                body.addView(gridRow, rowLp);
            }
            final String key = (String) tiles[i][0];
            String iconKey = (String) tiles[i][1];
            String title = (String) tiles[i][2];
            String subtitle = (String) tiles[i][3];
            String badge = (String) tiles[i][4];

            LinearLayout tile = Ui.tvTile(this, iconKey, title, subtitle, badge, "tile:" + key, () -> {
                lastMineTile = key;
                openMineTile(key);
            });
            if (firstTile[0] == null) {
                firstTile[0] = tile;
                tile.setId(View.generateViewId());
            }
            if (key.equals(lastMineTile)) restoreTarget[0] = tile;

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, tv ? 124 : 114), 1);
            int rightMargin = (i % cols == cols - 1) ? 0 : Ui.dp(this, 12);
            lp.setMargins(0, 0, rightMargin, 0);
            gridRow.addView(tile, lp);
        }
        if (gridRow != null && tiles.length % cols != 0) {
            for (int k = tiles.length % cols; k < cols; k++) {
                LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(0, 1, 1);
                padLp.setMargins(0, 0, k == cols - 1 ? 0 : Ui.dp(this, 12), 0);
                gridRow.addView(new View(this), padLp);
            }
        }

        // 从左侧「我的」图标按右键时，直接进入首行首列「我的收藏」而不是跳到底部第三行
        View myNav = navigation.get("my");
        if (tv && myNav != null && firstTile[0] != null) {
            myNav.setNextFocusRightId(firstTile[0].getId());
        }

        // 从子页返回「我的」时，把焦点精准还原回刚才点开的磁贴，不再丢回左侧主菜单
        if (tv && restoring) {
            final View target = restoreTarget[0] != null ? restoreTarget[0] : firstTile[0];
            if (target != null) content.post(() -> { if (!isFinishing() && !isDestroyed()) target.requestFocus(); });
        }
        status.setText("按方向键选择功能 · 从子页按返回键可回到此处");
    }

    private void openMineTile(String key) {
        if ("favorites".equals(key)) saved("favorites");
        else if ("history".equals(key)) saved("history");
        else if ("sources".equals(key)) sources();
        else if ("probe".equals(key)) UiDialog.list(this, "批量测活", new String[]{"所有源地址", "所有直播频道"}, -1, n -> ProbeActivity.launch(this, n == 0 ? "sources" : "allChannels"));
        else if ("discover".equals(key)) recommendSettings();
        else if ("transfer".equals(key)) transfer();
        else if ("cache".equals(key)) confirmClearCache();
        else if ("about".equals(key)) about();
        else if ("update".equals(key)) checkUpdate(true);
    }

    // ================= 应用内检查更新与下载安装（GitHub update.json） =================

    private void checkUpdate(boolean manual) {
        if (checkingUpdate) {
            if (manual) Ui.toast(this, "正在检查更新，请稍候…");
            return;
        }
        checkingUpdate = true;
        if (manual) {
            Ui.toast(this, "正在检查 GitHub 最新版本…");
            if (status != null) status.setText("正在检查 GitHub 更新清单…");
        }
        workers.submit(() -> {
            AppUpdater.ReleaseInfo info = null;
            Exception err = null;
            try {
                info = AppUpdater.fetchLatest();
            } catch (Exception e) {
                err = e;
            }
            final AppUpdater.ReleaseInfo found = info;
            final Exception failure = err;
            runOnUiThread(() -> {
                checkingUpdate = false;
                if (isFinishing() || isDestroyed()) return;
                if (found != null) latestRelease = found;
                if (page.equals("my") && found != null && AppUpdater.isNewer(found, BuildConfig.VERSION_CODE)) {
                    restoring = true;
                    try { mine(); } finally { restoring = false; }
                }
                if (!manual) return;
                if (failure != null || found == null) {
                    if (status != null) status.setText("检查更新失败，请稍后重试");
                    UiDialog.message(this, "检查更新失败",
                            "暂时无法连接到 GitHub 更新清单：" + (failure == null ? "未知错误" : error(failure)) + "\n请检查网络后重试。");
                    return;
                }
                if (AppUpdater.isNewer(found, BuildConfig.VERSION_CODE)) {
                    if (status != null) status.setText("发现新版本 v" + found.versionName);
                    showUpdateDialog(found);
                } else {
                    if (status != null) status.setText("当前已是最新版本 v" + BuildConfig.VERSION_NAME);
                    StringBuilder msg = new StringBuilder();
                    msg.append("当前版本：BestBox v").append(BuildConfig.VERSION_NAME)
                            .append("（Build ").append(BuildConfig.VERSION_CODE).append("）\n")
                            .append("云端最新：v").append(found.versionName);
                    if (!found.publishedAt.isEmpty()) msg.append("（").append(found.publishedAt).append("）");
                    UiDialog.message(this, "已是最新版本", msg.toString());
                }
            });
        });
    }

    private void showUpdateDialog(AppUpdater.ReleaseInfo info) {
        LinearLayout box = Ui.column(this);
        String sizeStr = info.sizeBytes > 0
                ? String.format(Locale.US, " · %.2f MB", info.sizeBytes / (1024f * 1024f))
                : "";
        String dateStr = info.publishedAt.isEmpty() ? "" : (" · " + info.publishedAt);
        box.addView(Ui.label(this,
                "v" + BuildConfig.VERSION_NAME + "  →  v" + info.versionName + sizeStr + dateStr,
                14, Ui.ACCENT_LIGHT));
        box.addView(Ui.gap(this, 10));
        if (!info.notes.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < info.notes.size(); i++) {
                if (i > 0) sb.append("\n");
                sb.append("• ").append(info.notes.get(i));
            }
            TextView notesView = Ui.label(this, sb.toString(), 14, Ui.TEXT);
            notesView.setLineSpacing(Ui.dp(this, 4), 1);
            ScrollView sv = Ui.scroll(this, notesView);
            box.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        } else {
            box.addView(Ui.label(this, "包含功能优化与问题修复，建议更新。", 14, Ui.MUTED));
        }
        UiDialog.form(this, "发现新版本 v" + info.versionName, box, "稍后再说", "立即更新", () -> {
            downloadAndInstallUpdate(info);
            return true;
        });
    }

    private void downloadAndInstallUpdate(AppUpdater.ReleaseInfo info) {
        final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        LinearLayout body = Ui.column(this);
        TextView progText = Ui.label(this, "正在连接下载地址…", 14, Ui.TEXT);
        body.addView(progText);
        body.addView(Ui.gap(this, 12));

        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(
                new Ui.BarDrawable(Ui.ACCENT, Ui.ACCENT_LIGHT, Ui.dp(this, 6)),
                Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{new Ui.TrackDrawable(Ui.CHIP, Ui.dp(this, 6)), clip});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        bar.setProgressDrawable(layers);
        body.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 10)));
        body.addView(Ui.gap(this, 8));
        TextView hint = Ui.label(this, "下载完成后将自动校验 SHA-256 并拉起系统安装器", 12, Ui.MUTED);
        body.addView(hint);

        Dialog dlg = UiDialog.custom(this, "正在下载 v" + info.versionName, body, null, null);
        dlg.setCancelable(false);
        dlg.setOnDismissListener(d -> cancelled.set(true));

        workers.submit(() -> {
            try {
                File apk = AppUpdater.downloadApk(this, info, (done, total) -> runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !dlg.isShowing()) return;
                    if (total > 0) {
                        int pct = (int) Math.min(100, done * 100L / total);
                        bar.setProgress((int) Math.min(1000, done * 1000L / total));
                        progText.setText(String.format(Locale.US, "正在下载 %d%%  ·  %.2f MB / %.2f MB",
                                pct, done / (1024f * 1024f), total / (1024f * 1024f)));
                    } else {
                        progText.setText(String.format(Locale.US, "正在下载 %.2f MB…", done / (1024f * 1024f)));
                    }
                }), cancelled);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    dlg.setOnDismissListener(null);
                    if (dlg.isShowing()) dlg.dismiss();
                    if (cancelled.get()) return;
                    pendingInstallApk = apk;
                    Ui.toast(this, "校验通过，正在拉起安装器…");
                    if (AppUpdater.launchInstall(this, apk)) {
                        pendingInstallApk = null;
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    dlg.setOnDismissListener(null);
                    if (dlg.isShowing()) dlg.dismiss();
                    if (cancelled.get()) {
                        Ui.toast(this, "已取消下载更新");
                        return;
                    }
                    UiDialog.message(this, "下载更新失败", error(e));
                });
            }
        });
    }

    private void confirmClearCache() {
        UiDialog.confirm(this, "清理片单与封面缓存？", "仅清理临时缓存数据，你的片源、收藏、观看记录与续播进度均会保留。", "取消", "清理", () -> {
            int keys = store.clearCaches();
            long bytes = Images.clearCache(this);
            String sizeText = bytes >= 1024 * 1024
                    ? String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
                    : (bytes / 1024) + " KB";
            Ui.toast(this, "已清理 " + keys + " 项片单缓存与 " + sizeText + " 封面缓存");
        });
    }

    private void recommendSettings() {
        UiDialog.list(this, "首页片单来源", new String[]{"豆瓣热门（失败时使用片源）", "仅使用已启用的片源"},
                store.object("preferences").optString("discover", "douban").equals("cms") ? 1 : 0, n -> {
                    try {
                        JSONObject preferences = store.object("preferences");
                        preferences.put("discover", n == 0 ? "douban" : "cms");
                        store.putObject("preferences", preferences);
                        for (String type : new String[]{"movie", "tv"})
                            for (String tag : new String[]{"热门", "最新", "经典", "豆瓣高分", "华语", "欧美", "动画", "国产剧", "美剧", "韩剧", "日剧", "综艺", "纪录片"})
                                store.remove(Discover.key(type, tag));
                        home();
                    } catch (Exception e) { Ui.message(this, error(e)); }
                });
    }

    private void privacy() {
        LinearLayout body = Ui.column(this);
        Ui.padding(body, 4);
        body.addView(Ui.label(this, "源配置、收藏、观看记录和搜索历史保存在设备本地。应用不设置账号，不收集遥测，也没有内置广告。搜索、推荐、封面和播放请求会直接发送到你配置的源及推荐服务。\n\n本项目基于 LibreSpark/LibreTV 与 wangshaojie/LibreTV-App，按 AGPL-3.0-or-later 提供源码。", 14, Ui.MUTED));
        UiDialog.custom(this, "隐私与开源", body, null, null);
    }

    // ================= 核心页面切换 =================

    private void reset(String next) {
        stopLivePreview(true);
        saveSnapshot();
        generation++;
        for (Future<?> task : tasks) task.cancel(true);
        tasks.clear();
        page = next;
        // 媒体库采用 EplayerX 100% 满屏无边影院模式（零外边距、隐藏底部状态条与右上冗余时钟），其他页恢复标准间距
        boolean immersiveLib = "library".equals(next);
        boolean tv = Ui.tv(this);
        if (mainColumn != null) {
            if (immersiveLib) mainColumn.setPadding(0, 0, 0, 0);
            else mainColumn.setPadding(Ui.dp(this, tv ? 28 : 14), Ui.dp(this, tv ? 14 : 8), Ui.dp(this, tv ? 28 : 14), 0);
        }
        if (status != null) status.setVisibility(immersiveLib ? View.GONE : View.VISIBLE);
        if (clockView != null) clockView.setVisibility(immersiveLib ? View.GONE : View.VISIBLE);
        if (tv && !immersiveLib && navRail != null) {
            View f = getCurrentFocus();
            setDisneyNavExpanded(f != null && isDescendant(f, navRail));
        }
        content.removeAllViews();
        items.clear();
        shown.clear();
        grouped.clear();
        list = null;
        lastContentFocus = null;
        emptyTitle = null;
        emptyHint = null;
        group = "全部分组";
        mainScroll = null;
        status.setText("");

        String selected;
        if (next.equals("live") || next.equals("ipv6")) selected = "live";
        else if (next.equals("library")) selected = "library";
        else if (next.equals("search")) selected = "search";
        else if (next.equals("catalog:movie")) selected = "movie";
        else if (next.equals("catalog:tv")) selected = Ui.tv(this) ? "tv" : "movie";
        else if (next.equals("home")) selected = "home";
        else selected = "my";

        for (Map.Entry<String, View> nav : navigation.entrySet()) {
            View v = nav.getValue();
            boolean isSel = nav.getKey().equals(selected);
            if (v instanceof Button) Ui.selectNav((Button) v, isSel);
            else {
                v.setSelected(isSel);
                syncDisneyItemVisual(nav.getKey(), v, v.isFocused(), isSel);
            }
            v.setNextFocusRightId(View.NO_ID);
        }

        boolean primary = isPrimary(next);
        if (headerView != null) headerView.setVisibility(primary ? View.GONE : View.VISIBLE);
        if (pageTitle != null) pageTitle.setText(primary ? "" : titleFor(next));
        if (backButton != null) backButton.setVisibility(primary ? View.GONE : View.VISIBLE);
        content.post(this::restoreSnapshot);
    }

    private String titleFor(String key) {
        if (key.equals("home")) return "首页推荐";
        if (key.startsWith("catalog:tv")) return "热播剧集";
        if (key.startsWith("catalog:")) return "电影片库";
        if (key.equals("live") || key.equals("ipv6")) return "电视台";
        if (key.equals("search")) return "全源搜索";
        if (key.equals("my")) return "我的放映厅";
        if (key.equals("favorites")) return "我的收藏";
        if (key.equals("history")) return "观看记录";
        if (key.equals("sources")) return "源管理";
        return "BestBox";
    }

    private void createList() {
        ListView rows = new ChannelList(this);
        rows.setDivider(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        rows.setDividerHeight(Ui.dp(this, 8));
        rows.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        rows.setSelector(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        rows.setClipToPadding(false);
        rows.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 12));
        rows.setFocusable(true);
        rows.setFocusableInTouchMode(false);
        list = rows;
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int p) { return shown.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View old, ViewGroup parent) {
                Catalog.Item item = shown.get(p);
                JSONObject health = channelHealth.optJSONObject(item.url);
                boolean failed = health != null && !health.optBoolean("ok", true);
                long latency = (health != null && health.optBoolean("ok")) ? health.optLong("millis", 0L) : 0L;
                String qTag = (item.title.contains("4K") || item.title.contains("8K")) ? "4K" : "HD";
                LinearLayout card = Ui.liveChannelCard(
                        MainActivity.this, item, store.favorite(item), true, qTag,
                        item.allUrls().size(), latency, failed);
                card.setTag(Integer.valueOf(p));
                card.setSelected(p == rows.getSelectedItemPosition() && rows.isFocused());
                return card;
            }
        });
        list.setOnItemClickListener((parent, v, p, id) -> open(shown.get(p)));
        list.setOnItemLongClickListener((parent, v, p, id) -> { itemMenu(shown.get(p)); return true; });
        content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void refresh() {
        if (list == null) return;
        int position = list.getFirstVisiblePosition(), offset = list.getTop();
        ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
        if (position > 0) list.post(() -> list.setSelectionFromTop(position, offset));
    }

    private void createGrid() {
        PosterGrid grid = new PosterGrid(this);
        grid.setFocusable(true);
        grid.setFocusableInTouchMode(false);
        boolean isLib = "library".equals(page);
        int screenDp = (int) (getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density);
        int padH = (Ui.tv(this) && isLib) ? 28 : 10;
        int hSpace = (Ui.tv(this) && isLib) ? 16 : 14;
        int width = screenDp - (Ui.tv(this) ? (isLib ? padH * 2 : 160) : 32);
        int columns = Ui.tv(this)
                ? (isLib ? 6 : Math.max(4, Math.min(6, width / 184)))
                : Math.max(3, width / 112);
        grid.setNumColumns(columns);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        grid.setHorizontalSpacing(Ui.dp(this, hSpace));
        grid.setVerticalSpacing(Ui.dp(this, isLib ? 18 : 14));
        grid.setClipToPadding(false);
        grid.setClipChildren(true);
        grid.setPadding(Ui.dp(this, padH), Ui.dp(this, 10), Ui.dp(this, padH), Ui.dp(this, 24));
        int cardWidth = Math.max(96, (width - (columns - 1) * hSpace - 8) / columns);
        grid.setAdapter(new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int p) { return shown.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View old, ViewGroup parent) {
                Catalog.Item item = shown.get(p);
                View card = old instanceof LinearLayout ? old : Ui.poster(MainActivity.this, item, cardWidth, () -> open(item));
                Ui.rebindPoster(MainActivity.this, card, item, () -> open(item));
                card.setOnClickListener(null);
                card.setClickable(false);
                card.setFocusable(false);
                card.setTag(Integer.valueOf(p));
                card.setSelected(p == grid.getSelectedItemPosition());
                return card;
            }
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                if (visible > 0 && first + visible >= total - 3) maybeLoadMore(total - 1);
            }
            @Override public void onScrollStateChanged(AbsListView view, int state) {}
        });
        grid.setOnItemClickListener((parent, v, p, id) -> { if (p >= 0 && p < shown.size()) open(shown.get(p)); });
        grid.setOnItemLongClickListener((parent, v, p, id) -> { if (p >= 0 && p < shown.size()) itemMenu(shown.get(p)); return true; });
        grid.setOnKeyListener((v, key, event) -> {
            int p = grid.getSelectedItemPosition();
            if (p < 0 || p >= shown.size()) return false;
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                int action = event.getAction();
                if (action == KeyEvent.ACTION_DOWN) {
                    if (event.getRepeatCount() == 0) {
                        gridPressed = false;
                        gridLongPressed = false;
                        if (gridLongPressTask != null) grid.removeCallbacks(gridLongPressTask);
                        gridLongPressTask = () -> {
                            if (!gridLongPressed) {
                                gridLongPressed = true;
                                int cur = grid.getSelectedItemPosition();
                                if (cur >= 0 && cur < shown.size()) itemMenu(shown.get(cur));
                            }
                        };
                        grid.postDelayed(gridLongPressTask, 500);
                    } else if (event.isLongPress() && !gridLongPressed) {
                        if (gridLongPressTask != null) { grid.removeCallbacks(gridLongPressTask); gridLongPressTask = null; }
                        gridLongPressed = true;
                        int cur = grid.getSelectedItemPosition();
                        if (cur >= 0 && cur < shown.size()) itemMenu(shown.get(cur));
                    }
                    return true;
                }
                if (action == KeyEvent.ACTION_UP) {
                    if (gridLongPressTask != null) { grid.removeCallbacks(gridLongPressTask); gridLongPressTask = null; }
                    if (!event.isCanceled() && !gridPressed && !gridLongPressed) {
                        gridPressed = true;
                        grid.performItemClick(grid.getSelectedView(), p, grid.getAdapter().getItemId(p));
                    }
                    return true;
                }
                return true;
            }
            if (key == KeyEvent.KEYCODE_MENU) {
                if (event.getAction() == KeyEvent.ACTION_UP) itemMenu(shown.get(p));
                return true;
            }
            return false;
        });
        list = grid;
        content.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout empty = Ui.column(this);
        empty.setGravity(Gravity.CENTER);
        Ui.padding(empty, 24);
        emptyTitle = Ui.heading(this, page.equals("favorites") ? "还没有收藏" : page.equals("history") ? "最近观看会显示在这里" : "正在准备片单");
        emptyTitle.setGravity(Gravity.CENTER);
        empty.addView(emptyTitle);
        empty.addView(Ui.gap(this, 10));
        emptyHint = Ui.label(this, "发现喜欢的故事，随时回来继续看", 14, Ui.MUTED);
        emptyHint.setGravity(Gravity.CENTER);
        empty.addView(emptyHint);
        empty.addView(Ui.gap(this, 16));
        if (page.startsWith("catalog")) empty.addView(Ui.soft(this, "重新加载", () -> loadCatalog(false)));
        else empty.addView(Ui.soft(this, "去发现", this::home));
        content.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        grid.setEmptyView(empty);
    }

    private final class ChannelList extends ListView {
        private int savedSel = 0;
        ChannelList(Context c) { super(c); }
        private void syncListSelection() {
            int sel = getSelectedItemPosition();
            for (int n = 0; n < getChildCount(); n++) {
                View child = getChildAt(n);
                if (child == null) continue;
                Object tag = child.getTag();
                int pos = tag instanceof Integer ? ((Integer) tag).intValue() : -1;
                boolean on = sel >= 0 && pos == sel && isFocused();
                if (child.isSelected() != on) child.setSelected(on);
            }
        }
        @Override protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect prev) {
            if (!gainFocus) {
                int cur = getSelectedItemPosition();
                if (cur >= 0) savedSel = cur;
            }
            super.onFocusChanged(gainFocus, direction, prev);
            if (gainFocus && getCount() > 0) {
                int sel = getSelectedItemPosition();
                if (sel < 0 || sel >= getCount()) {
                    int target = Math.max(0, Math.min(savedSel, getCount() - 1));
                    setSelection(target);
                }
            }
            syncListSelection();
            invalidate();
        }
        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            int cur = getSelectedItemPosition();
            if (cur >= 0) savedSel = cur;
            syncListSelection();
            super.dispatchDraw(canvas);
        }
    }

    private final class PosterGrid extends GridView {
        private int savedSel = 0;
        PosterGrid(Context c) { super(c); }
        @Override protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect prev) {
            if (!gainFocus) {
                int cur = getSelectedItemPosition();
                if (cur >= 0) savedSel = cur;
            }
            super.onFocusChanged(gainFocus, direction, prev);
            if (gainFocus && getCount() > 0) {
                int sel = getSelectedItemPosition();
                if (sel < 0 || sel >= getCount()) {
                    int target = Math.max(0, Math.min(savedSel, getCount() - 1));
                    setSelection(target);
                }
                syncSelection();
                invalidate();
                post(() -> {
                    if (isFocused() && getCount() > 0 && getSelectedItemPosition() < 0) {
                        setSelection(Math.max(0, Math.min(savedSel, getCount() - 1)));
                    }
                    syncSelection();
                    invalidate();
                });
            } else {
                syncSelection();
                invalidate();
            }
        }
        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            super.dispatchDraw(canvas);
            int cur = getSelectedItemPosition();
            if (cur >= 0) savedSel = cur;
            syncSelection();
        }
    }

    /**
     * 左侧主菜单按右键进入右侧内容区：
     *   1. 优先把焦点精准还原到上次在内容区停留的卡片/列表（避免回到主菜单再按右丢失焦点）；
     *   2. 否则按当前栏目直接交给有效的内容控件（绝不落到空 ScrollView 或无选中项的 GridView 上）。
     */
    private boolean enterContentFromNav() {
        if ("search".equals(page) && searchView != null) {
            if (lastContentFocus != null && isDescendant(lastContentFocus, content)
                    && lastContentFocus.isShown() && lastContentFocus.isFocusable()) {
                if (focusContentTarget(lastContentFocus)) return true;
            }
            searchView.focusInitial();
            return true;
        }
        if (lastContentFocus != null && isDescendant(lastContentFocus, content)
                && lastContentFocus.isShown() && lastContentFocus.isFocusable()) {
            if (focusContentTarget(lastContentFocus)) return true;
        }
        if ("home".equals(page) && homeHeroPrimaryBtn != null && homeHeroPrimaryBtn.isShown()) {
            if (focusContentTarget(homeHeroPrimaryBtn)) return true;
        }
        if (list != null && list.isShown() && !shown.isEmpty()) {
            if (focusContentTarget(list)) return true;
        }
        View first = findFirstFocusable(content);
        return first != null && focusContentTarget(first);
    }

    private boolean focusContentTarget(View target) {
        if (target == null || !target.isShown()) return false;
        if (target instanceof AbsListView) {
            AbsListView lv = (AbsListView) target;
            if (lv.getCount() == 0) return false;
            int sel = lv.getSelectedItemPosition();
            if (sel < 0 || sel >= lv.getCount()) {
                lv.setSelection(Math.max(0, lv.getFirstVisiblePosition()));
            }
            boolean ok = lv.requestFocus();
            if (lv instanceof PosterGrid) syncSelection();
            lv.invalidate();
            return ok;
        }
        return target.requestFocus();
    }

    private static View findFirstFocusable(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        if (!(root instanceof ViewGroup) || root instanceof AbsListView) {
            return root.isFocusable() ? root : null;
        }
        if (root.isFocusable() && !(root instanceof ScrollView) && !(root instanceof HorizontalScrollView)) {
            return root;
        }
        ViewGroup g = (ViewGroup) root;
        for (int i = 0; i < g.getChildCount(); i++) {
            View found = findFirstFocusable(g.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    private void syncSelection() {
        if (!(list instanceof PosterGrid)) return;
        PosterGrid grid = (PosterGrid) list;
        int selected = grid.getSelectedItemPosition();
        for (int n = 0; n < grid.getChildCount(); n++) {
            View child = grid.getChildAt(n);
            if (child == null) continue;
            Object tag = child.getTag();
            int position = tag instanceof Integer ? ((Integer) tag).intValue() : -1;
            boolean on = cardSelected(position, selected) && grid.isFocused();
            if (child.isSelected() != on) {
                child.setSelected(on);
                if (Ui.tv(this)) Ui.focusLift(child, on, 1.055f);
            }
        }
        maybeLoadMore(selected);
    }

    static boolean cardSelected(int position, int selected) { return selected >= 0 && position == selected; }
    static boolean shouldLoadMore(boolean catalogPage, int selected, int total) { return catalogPage && selected >= 0 && total > 0 && selected >= total - 3; }
    private void maybeLoadMore(int selected) {
        if (!shouldLoadMore(page.startsWith("catalog"), selected, shown.size())) return;
        loadCatalog(true);
    }
    static boolean shouldFocusGrid(boolean tv, boolean hasItems, boolean gridHasFocus) { return tv && hasItems && !gridHasFocus; }

    private void focusGrid() {
        if (!Ui.tv(this) || !(list instanceof PosterGrid)) return;
        PosterGrid grid = (PosterGrid) list;
        if (shown.isEmpty()) return;
        grid.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            View current = getWindow().getDecorView().findFocus();
            boolean gridHasFocus = current == grid;
            if (grid.getSelectedItemPosition() < 0) grid.setSelection(0);
            if (!shouldFocusGrid(Ui.tv(this), !shown.isEmpty(), gridHasFocus)) return;
            grid.requestFocus();
        });
    }

    private void filter() {
        shown.clear();
        for (Catalog.Item item : items) {
            if ((group.equals("全部分组") || group.equals(item.group))
                    && (!onlyAvailable || channelHealth.optJSONObject(item.url) != null && channelHealth.optJSONObject(item.url).optBoolean("ok"))) {
                shown.add(item);
            }
        }
        refresh();
        status.setText(onlyAvailable && shown.isEmpty() ? "暂无可连接结果，请先测活或切换订阅" : "共 " + shown.size() + " 个频道 · 长按或按菜单键收藏");
    }

    private List<JSONObject> sourcesOf(String type) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray array = store.array("sources");
        for (int n = 0; n < array.length(); n++) {
            JSONObject s = array.optJSONObject(n);
            if (s != null && type.equals(s.optString("type")) && s.optBoolean("enabled", true)) out.add(s);
        }
        return out;
    }

    static String cmsUrl(String base, String action, String key, String value) {
        Uri uri = Uri.parse(base);
        Uri.Builder builder = uri.buildUpon().clearQuery();
        for (String name : uri.getQueryParameterNames())
            if (!Arrays.asList("ac", "wd", "ids", "pg").contains(name))
                for (String v : uri.getQueryParameters(name)) builder.appendQueryParameter(name, v);
        builder.appendQueryParameter("ac", action);
        if (key != null) builder.appendQueryParameter(key, value);
        return builder.build().toString();
    }

    private void saved(String key) {
        pushBack();
        reset(key);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.label(this, key.equals("history") ? "长按确定键或按菜单键可单条删除记录" : "长按确定键或按菜单键可移出收藏", 13, Ui.MUTED), new LinearLayout.LayoutParams(0, -2, 1));
        items.addAll(store.items(key));
        if (key.equals("history") && !items.isEmpty()) head.addView(Ui.outline(this, "清空记录", this::confirmClearHistory));
        content.addView(head);
        createGrid();
        shown.addAll(items);
        refresh();
        focusGrid();
        status.setText((key.equals("history") ? "最近观看" : "我的收藏") + " · " + items.size() + " 项");
    }

    private void confirmClearHistory() {
        int count = store.array("history").length();
        if (count == 0) { Ui.toast(this, "没有可清空的观看记录"); return; }
        UiDialog.confirm(this, "清空全部观看记录？", "将删除 " + count + " 条观看记录及对应的续播进度，此操作不可撤销。", "继续浏览", "清空", () -> {
            store.clearHistory();
            reloadHistory();
            Ui.toast(this, "观看记录已清空");
        });
    }

    private void reloadHistory() {
        items.clear();
        shown.clear();
        items.addAll(store.items("history"));
        shown.addAll(items);
        refresh();
        status.setText("最近观看 · " + items.size() + " 项");
    }

    private void confirmDeleteHistory(Catalog.Item item) {
        UiDialog.confirm(this, "删除这条观看记录？", "「" + item.title + "」将从观看记录中移除，此操作不可撤销。", "继续浏览", "删除", () -> {
            store.removeHistory(item.url);
            dropByUrl(items, item.url);
            dropByUrl(shown, item.url);
            refresh();
            status.setText("最近观看 · " + items.size() + " 项");
            Ui.toast(this, "已删除该记录");
        });
    }

    private static void dropByUrl(List<Catalog.Item> list, String url) {
        for (int n = list.size() - 1; n >= 0; n--) if (list.get(n).url.equals(url)) list.remove(n);
    }

    private void open(Catalog.Item item) {
        // 直播频道直接进入全屏 Infuse 播放器
        if (item.live) {
            stopLivePreview(true);
            if (!item.url.isEmpty() && (page.equals("live") || page.equals("ipv6"))) { play(new ArrayList<>(shown), Math.max(0, shown.indexOf(item))); return; }
            if (!item.url.isEmpty()) { play(Collections.singletonList(item), 0); return; }
        }
        // Emby / 个人网盘影片或剧集：直接进详情页（含 4K/杜比视界直连流）
        if (item.source.startsWith("emby:") || item.source.startsWith("cloud:")) {
            detail(item, null, item.url, "");
            return;
        }
        // 点播影片（含首页/电影/剧集豆瓣推荐、最近观看、我的收藏）：
        // 全部直达影片详情页（若无 source 则由详情页内部自动并发聚合片源，绝不绕道跳搜索页！）
        List<Catalog.Item> choices = grouped.get(Catalog.titleKey(Catalog.seriesTitle(item)));
        if (item.url.isEmpty()) {
            detail(item, choices, "", "");
        } else {
            Catalog.Item seriesItem = Catalog.Item.from(item.json());
            seriesItem.title = Catalog.seriesTitle(item);
            seriesItem.url = "";
            detail(seriesItem, choices, item.url, Catalog.episodeTitle(item));
        }
    }

    private void detail(Catalog.Item item, List<Catalog.Item> choices) {
        detail(item, choices, "", "");
    }

    private void detail(Catalog.Item item, List<Catalog.Item> choices, String hintEpisodeUrl, String hintEpisodeTitle) {
        Intent intent = new Intent(this, DetailActivity.class).putExtra("item", item.json().toString());
        if (hintEpisodeUrl != null && !hintEpisodeUrl.isEmpty()) intent.putExtra("hintEpisodeUrl", hintEpisodeUrl);
        if (hintEpisodeTitle != null && !hintEpisodeTitle.isEmpty()) intent.putExtra("hintEpisodeTitle", hintEpisodeTitle);
        if (choices != null && choices.size() > 1) {
            JSONArray array = new JSONArray();
            for (Catalog.Item choice : choices) array.put(choice.json());
            intent.putExtra("choices", array.toString());
        }
        startActivity(intent);
    }

    private void play(List<Catalog.Item> media, int at) { Playback.open(this, media, at); }

    private void itemMenu(Catalog.Item item) {
        if (item.source.isEmpty() && item.url.isEmpty()) { open(item); return; }
        if (page.equals("history")) {
            UiDialog.list(this, item.title, new String[]{"打开详情", store.favorite(item) ? "取消收藏" : "加入收藏", "删除此记录"}, -1, n -> {
                if (n == 0) open(item);
                else if (n == 1) { store.toggleFavorite(item); Ui.toast(this, "收藏已更新"); refresh(); }
                else confirmDeleteHistory(item);
            });
            return;
        }
        if (page.equals("favorites")) {
            UiDialog.list(this, item.title, new String[]{"打开详情", "移出我的收藏"}, -1, n -> {
                if (n == 0) open(item);
                else UiDialog.confirm(this, "移出我的收藏？", "将把「" + item.title + "」从我的收藏中移除。", "保留", "移出", () -> {
                    store.toggleFavorite(item);
                    Ui.toast(this, "已移出我的收藏");
                    restoring = true;
                    try { saved("favorites"); } finally { restoring = false; }
                });
            });
            return;
        }
        UiDialog.list(this, item.title, new String[]{"打开", store.favorite(item) ? "取消收藏" : "加入收藏"}, -1, n -> {
            if (n == 0) open(item);
            else {
                store.toggleFavorite(item);
                Ui.toast(this, "收藏已更新");
                if (page.equals("favorites")) saved("favorites");
                else refresh();
            }
        });
    }

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        if (key == KeyEvent.KEYCODE_MENU && list != null && list.getSelectedItemPosition() >= 0 && list.getSelectedItemPosition() < shown.size()) {
            itemMenu(shown.get(list.getSelectedItemPosition()));
            return true;
        }
        return super.onKeyDown(key, e);
    }

    // ================= 源管理与配置导入导出 =================

    private void syncOfficialSources(boolean manual) {
        if (!manual) return; // 默认已预置实测精选源，不静默混入不可用源；手动点击「官方清单」才同步
        Ui.toast(this, "正在获取官方源…");
        tasks.add(workers.submit(() -> {
            String failure = ""; int added = 0, updated = 0, total = 0;
            try {
                List<JSONObject> incoming = OfficialSources.parse(OfficialSources.fetch());
                JSONArray local = store.array("sources");
                OfficialSources.Result result = OfficialSources.merge(local, incoming, OfficialSources.readDismissed(store));
                store.put("sources", local);
                OfficialSources.markSynced(store, System.currentTimeMillis());
                added = result.added; updated = result.updated; total = result.total;
            } catch (Exception e) { failure = error(e); }
            final String issue = failure; final int fresh = added, changed = updated, count = total;
            runOnUiThread(() -> {
                if (issue != null && !issue.isEmpty()) {
                    Ui.message(this, "获取官方源失败：" + issue + "\n本地已配置的源不受影响。");
                    return;
                }
                Ui.message(this, count + " 个源可用" + (fresh > 0 ? "，新增 " + fresh + " 个" : "") + (changed > 0 ? "，更新 " + changed + " 个" : ""));
                if (page.equals("sources")) {
                    restoring = true;
                    try { sources(); } finally { restoring = false; }
                }
            });
        }));
    }

    private void sources() {
        pushBack();
        reset("sources");
        boolean tv = Ui.tv(this);
        JSONArray array = store.array("sources");
        JSONObject health = store.object("source-health");

        int vodTotal = 0, liveTotal = 0, enabledTotal = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject s = array.optJSONObject(i);
            if (s == null) continue;
            if ("live".equals(s.optString("type"))) liveTotal++; else vodTotal++;
            if (s.optBoolean("enabled", true)) enabledTotal++;
        }

        // 顶部单行紧凑工具栏：左筛选胶囊（全部 / 点播 / 直播）+ 右操作按钮
        LinearLayout topBar = Ui.row(this);
        LinearLayout filters = Ui.row(this);
        String[][] filterDefs = {
                {"all", "全部 " + array.length()},
                {"vod", "点播 " + vodTotal},
                {"live", "直播 " + liveTotal}
        };
        for (String[] f : filterDefs) {
            final String key = f[0];
            filters.addView(Ui.chipOutline(this, f[1], key.equals(sourceFilter), () -> {
                sourceFilter = key;
                lastSourceIndex = -1;
                restoring = true;
                try { sources(); } finally { restoring = false; }
            }));
        }

        LinearLayout tools = Ui.row(this);
        tools.addView(Ui.soft(this, "全部测活", () -> ProbeActivity.launch(this, "sources")));
        tools.addView(Ui.soft(this, "添加源", () -> editSource(-1)));
        tools.addView(Ui.soft(this, "导入导出", this::transfer));
        tools.addView(Ui.soft(this, "官方清单", () -> syncOfficialSources(true)));

        if (tv) {
            topBar.addView(filters, new LinearLayout.LayoutParams(0, -2, 1));
            topBar.addView(tools);
            content.addView(topBar);
        } else {
            HorizontalScrollView fScroll = Ui.hScroll(this, filters);
            HorizontalScrollView tScroll = Ui.hScroll(this, tools);
            content.addView(fScroll);
            content.addView(tScroll);
        }
        content.addView(Ui.gap(this, 8));

        // 筛选出当前标签下可见的片源索引
        List<Integer> visibleIndices = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject s = array.optJSONObject(i);
            if (s == null) continue;
            boolean isLive = "live".equals(s.optString("type"));
            if ("vod".equals(sourceFilter) && isLive) continue;
            if ("live".equals(sourceFilter) && !isLive) continue;
            visibleIndices.add(i);
        }

        // BT 风格 2 列紧凑大屏网格（1080p TV 一屏可见 10 个源，方向键流畅切换）
        LinearLayout body = Ui.column(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 12));
        mainScroll = Ui.scroll(this, body);
        content.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        if (visibleIndices.isEmpty()) {
            LinearLayout empty = Ui.column(this);
            empty.setGravity(Gravity.CENTER);
            Ui.padding(empty, 36);
            empty.addView(Ui.label(this, "当前分类下还没有片源", 15, Ui.MUTED));
            empty.addView(Ui.gap(this, 12));
            empty.addView(Ui.soft(this, "添加源", () -> editSource(-1)));
            body.addView(empty);
        } else {
            int cols = tv ? 2 : 1;
            LinearLayout gridRow = null;
            final View[] focusTarget = {null};
            final View[] firstCard = {null};

            for (int n = 0; n < visibleIndices.size(); n++) {
                if (n % cols == 0) {
                    gridRow = Ui.row(this);
                    gridRow.setClipChildren(false);
                    gridRow.setClipToPadding(false);
                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                    rowLp.setMargins(0, 0, 0, Ui.dp(this, 8));
                    body.addView(gridRow, rowLp);
                }
                final int at = visibleIndices.get(n);
                JSONObject source = array.optJSONObject(at);
                String name = source.optString("name", "未命名源");
                String url = source.optString("url");
                boolean isLive = "live".equals(source.optString("type"));
                boolean enabled = source.optBoolean("enabled", true);
                JSONObject result = health.optJSONObject(url);

                String stateText;
                int dotColor, stateColor;
                if (!enabled) {
                    stateText = "已停用";
                    dotColor = Ui.FAINT;
                    stateColor = Ui.FAINT;
                } else if (result == null) {
                    stateText = "已启用";
                    dotColor = Ui.ACCENT;
                    stateColor = Ui.MUTED;
                } else if (result.optBoolean("ok")) {
                    stateText = result.optLong("millis") + " ms";
                    dotColor = Ui.ACCENT;
                    stateColor = Ui.ACCENT_LIGHT;
                } else {
                    stateText = "异常";
                    dotColor = Ui.BAD;
                    stateColor = Ui.BAD;
                }

                LinearLayout card = Ui.sourceCard(this, name, url, isLive, enabled,
                        stateText, dotColor, stateColor, "src:" + at,
                        () -> { lastSourceIndex = at; sourceOptions(at); },
                        () -> toggleSourceEnabled(at));

                if (firstCard[0] == null) firstCard[0] = card;
                if (at == lastSourceIndex) focusTarget[0] = card;

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, tv ? 68 : 66), 1);
                int rightMargin = (n % cols == cols - 1) ? 0 : Ui.dp(this, 10);
                lp.setMargins(0, 0, rightMargin, 0);
                gridRow.addView(card, lp);
            }
            if (gridRow != null && visibleIndices.size() % cols != 0) {
                for (int k = visibleIndices.size() % cols; k < cols; k++) {
                    LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(0, 1, 1);
                    padLp.setMargins(0, 0, k == cols - 1 ? 0 : Ui.dp(this, 10), 0);
                    gridRow.addView(new View(this), padLp);
                }
            }
            if (tv) {
                final View target = focusTarget[0] != null ? focusTarget[0] : firstCard[0];
                if (target != null) content.post(() -> { if (!isFinishing() && !isDestroyed()) target.requestFocus(); });
            }
        }
        status.setText("共 " + array.length() + " 个源（已启用 " + enabledTotal + " 个）· 确定键管理 · 菜单/长按快速启停");
    }

    private void toggleSourceEnabled(int at) {
        JSONArray array = store.array("sources");
        JSONObject source = array.optJSONObject(at);
        if (source == null) return;
        try {
            boolean next = !source.optBoolean("enabled", true);
            source.put("enabled", next);
            store.put("sources", array);
            lastSourceIndex = at;
            Ui.toast(this, (next ? "已启用「" : "已停用「") + source.optString("name") + "」");
            restoring = true;
            try { sources(); } finally { restoring = false; }
        } catch (Exception ignored) {}
    }

    private void sourceOptions(int at) {
        JSONObject source = store.array("sources").optJSONObject(at);
        if (source == null) return;
        boolean enabled = source.optBoolean("enabled", true);
        String kind = "live".equals(source.optString("type")) ? "直播源" : "点播源";
        String[] actions = {enabled ? "停用此源" : "启用此源", "测试可用性", "编辑源信息", "删除此源"};
        UiDialog.list(this, source.optString("name") + " · " + kind, actions, -1, n -> {
            if (n == 0) toggleSourceEnabled(at);
            else if (n == 1) testSource(source);
            else if (n == 2) editSource(at);
            else UiDialog.confirm(this, "删除这个源？", "删除后该源不再参与搜索与直播，可以随时重新添加。", "取消", "删除", () -> {
                JSONArray a = store.array("sources"), next = new JSONArray();
                for (int k = 0; k < a.length(); k++) if (k != at) next.put(a.optJSONObject(k));
                store.put("sources", next);
                if (source.optBoolean("official", false)) OfficialSources.dismiss(store, source.optString("type"), source.optString("url"));
                lastSourceIndex = Math.max(0, Math.min(at, next.length() - 1));
                restoring = true;
                try { sources(); } finally { restoring = false; }
            });
        });
    }

    private void editSource(int at) {
        JSONArray array = store.array("sources");
        JSONObject old = at >= 0 ? array.optJSONObject(at) : null;
        LinearLayout fields = Ui.column(this);
        int p = Ui.dp(this, 12);
        fields.setPadding(p, p, p, p);
        EditText name = Ui.input(this, "源名称"), url = Ui.input(this, "https://…（M3U 列表或 CMS API）");
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        final int[] typeIndex = {0};
        final LinearLayout typeRow = Ui.row(this);
        Button live = Ui.chipOutline(this, "直播 M3U / M3U8", true, () -> { typeIndex[0] = 0; markChip(typeRow, 0); });
        Button vod = Ui.chipOutline(this, "点播 Apple CMS JSON", false, () -> { typeIndex[0] = 1; markChip(typeRow, 1); });
        typeRow.addView(live);
        typeRow.addView(vod);
        fields.addView(Ui.label(this, "类型", 13, Ui.MUTED));
        fields.addView(Ui.gap(this, 8));
        fields.addView(typeRow);
        fields.addView(Ui.gap(this, 12));
        fields.addView(name);
        fields.addView(Ui.gap(this, 10));
        fields.addView(url);
        if (old != null) {
            name.setText(old.optString("name"));
            url.setText(old.optString("url"));
            if (old.optString("type").equals("vod")) { typeIndex[0] = 1; markChip(typeRow, 1); }
        }
        UiDialog.form(this, at < 0 ? "添加源" : "编辑源", fields, "取消", "保存", () -> {
            String address = Catalog.httpUrl(url.getText().toString(), null);
            if (address == null) { url.setError("请输入有效的 HTTP/HTTPS 地址"); return false; }
            try {
                JSONObject item = new JSONObject()
                        .put("name", name.getText().toString().trim().isEmpty() ? "自定义源" : name.getText().toString().trim())
                        .put("url", address)
                        .put("type", typeIndex[0] == 0 ? "live" : "vod")
                        .put("enabled", old == null || old.optBoolean("enabled", true));
                if (at >= 0) { array.put(at, item); lastSourceIndex = at; }
                else { array.put(item); lastSourceIndex = array.length() - 1; }
                store.put("sources", array);
                restoring = true;
                try { sources(); } finally { restoring = false; }
                return true;
            } catch (Exception e) { Ui.message(this, error(e)); return false; }
        });
    }

    private void testSource(JSONObject source) {
        Ui.toast(this, "正在检测…");
        int token = generation;
        tasks.add(workers.submit(() -> {
            Probe.Session session = new Probe.Session();
            Catalog.Item item = new Catalog.Item();
            item.title = source.optString("name");
            item.source = source.optString("url");
            item.live = source.optString("type").equals("live");
            item.url = item.live ? item.source : cmsUrl(item.source, "videolist", null, null);
            Probe.Result result = session.check(item, true);
            session.cancel();
            runOnUiThread(() -> {
                JSONObject health = store.object("source-health");
                try { health.put(item.source, result.json()); store.putObject("source-health", health); } catch (Exception ignored) {}
                if (!current(token)) return;
                if (page.equals("sources")) {
                    restoring = true;
                    try { sources(); } finally { restoring = false; }
                }
                Ui.message(this, result.ok ? "可连接 · " + result.count + " 项 · " + result.millis + " ms" : "检测失败：" + result.error);
            });
        }));
    }

    private void transfer() {
        UiDialog.list(this, "源配置迁移", new String[]{"导入 JSON 文件", "导出配置、收藏和记录"}, -1, n -> {
            Intent intent = n == 0
                    ? new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                    : new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "LibreTV-App-settings.json");
            startActivityForResult(intent, n == 0 ? 21 : 22);
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        try {
            if (request == 22) {
                JSONObject json = new JSONObject()
                        .put("version", 1)
                        .put("sources", store.array("sources"))
                        .put("favorites", store.array("favorites"))
                        .put("history", store.array("history"))
                        .put("positions", store.exportPositions())
                        .put("preferences", store.object("preferences"));
                try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                    out.write(json.toString(2).getBytes("UTF-8"));
                }
                Ui.toast(this, "已导出配置");
            } else if (request == 21) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                    byte[] b = new byte[4096]; int n;
                    while ((n = in.read(b)) != -1) {
                        if (out.size() + n > 2 * 1024 * 1024) throw new IOException("配置超过 2 MB");
                        out.write(b, 0, n);
                    }
                }
                JSONObject j = new JSONObject(out.toString("UTF-8"));
                JSONArray imported = new JSONArray();
                appendSources(imported, j.optJSONArray("sources"), "vod");
                appendSources(imported, j.optJSONArray("liveSources"), "live");
                JSONObject settings = j.optJSONObject("settings");
                JSONObject desktop = j.optJSONObject("data");
                if (desktop != null && desktop.optString("libretv-settings").length() > 0) {
                    JSONObject wrapped = new JSONObject(desktop.optString("libretv-settings"));
                    settings = wrapped.optJSONObject("state");
                }
                if (settings != null) {
                    appendSources(imported, settings.optJSONArray("customAPIs"), "vod");
                    appendSources(imported, settings.optJSONArray("liveSubscriptions"), "live");
                }
                if (imported.length() == 0) throw new IOException("配置中没有有效的源");
                UiDialog.confirm(this, "导入 " + imported.length() + " 个源？", "将替换当前源配置，本地收藏与记录不受影响。", "取消", "导入", () -> {
                    store.put("sources", imported);
                    if (j.optJSONArray("favorites") != null) store.put("favorites", j.optJSONArray("favorites"));
                    if (j.optJSONArray("history") != null) store.put("history", j.optJSONArray("history"));
                    store.importPositions(j.optJSONObject("positions"));
                    if (j.optJSONObject("preferences") != null) store.putObject("preferences", j.optJSONObject("preferences"));
                    sources();
                });
            }
        } catch (Exception e) { Ui.message(this, "操作失败：" + error(e)); }
    }

    private void appendSources(JSONArray out, JSONArray sources, String fallback) throws JSONException {
        if (sources == null) return;
        for (int n = 0; n < sources.length(); n++) {
            JSONObject s = sources.optJSONObject(n);
            if (s == null || Catalog.httpUrl(s.optString("url"), null) == null) continue;
            String type = s.optString("type", fallback);
            out.put(new JSONObject()
                    .put("name", s.optString("name", "导入的源"))
                    .put("url", s.optString("url"))
                    .put("type", type.equals("live") ? "live" : "vod")
                    .put("enabled", s.optBoolean("enabled", true)));
        }
    }

    private void about() {
        String mode = Ui.uiMode(this);
        String modeLabel = "tv".equals(mode) ? "强制 TV 大屏模式"
                : ("phone".equals(mode) ? "强制手机模式" : ("自动检测（当前：" + (Ui.tv(this) ? "TV 模式" : "手机模式") + "）"));
        LinearLayout body = Ui.column(this);
        body.addView(Ui.label(this,
                "BestBox v" + BuildConfig.VERSION_NAME + "（Build " + BuildConfig.VERSION_CODE + "）\n"
                        + "Apple TV+ 液态玻璃质感 & Disney+ 侧栏大屏点播与 IPv4 高清电视台平台\n\n"
                        + "当前界面模式：" + modeLabel + "\n"
                        + "（如手机固件魔改的盒子被识别为手机端，可点下方「界面模式」强制切到 TV 模式）\n\n"
                        + "核心特性：\n"
                        + "• 启动自动更新 GitHub IPv4 高清电视台源并剔除失效源\n"
                        + "• 播放源超时或异常自动无缝切换下一线路 / 下一源\n"
                        + "• 本地存储、无账号、无广告、无遥测\n\n"
                        + "开源许可：\n"
                        + "基于 LibreSpark/LibreTV、wangshaojie/LibreTV-App 与 BinTV 衍生优化，遵循 AGPL-3.0-or-later 协议。",
                14, Ui.MUTED));
        UiDialog.custom(this, "关于 BestBox 与开源许可", body, "界面模式", this::pickUiMode);
    }

    private void pickUiMode() {
        final String[] keys = {"auto", "tv", "phone"};
        final String[] labels = {
                "自动检测（默认 · 按系统识别）",
                "强制 TV 大屏模式（适配手机魔改固件盒子）",
                "强制手机触控模式"
        };
        String cur = Ui.uiMode(this);
        int checked = "tv".equals(cur) ? 1 : ("phone".equals(cur) ? 2 : 0);
        UiDialog.list(this, "选择界面模式", labels, checked, idx -> {
            String next = keys[idx];
            if (next.equals(cur)) return;
            Ui.setUiMode(this, next);
            Ui.toast(this, "已切换为" + ("tv".equals(next) ? "强制 TV 模式" : ("phone".equals(next) ? "强制手机模式" : "自动检测")) + "，正在重新加载…");
            Intent restart = new Intent(this, MainActivity.class);
            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(restart);
            finish();
        });
    }

    private String error(Exception e) { return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }

    @Override protected void onResume() {
        super.onResume();
        if (store == null) return;
        // 授权「安装未知应用」后返回时，自动继续拉起刚才下载好的更新包
        if (pendingInstallApk != null && pendingInstallApk.exists()
                && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
            File apk = pendingInstallApk;
            pendingInstallApk = null;
            AppUpdater.launchInstall(this, apk);
        }
        channelHealth = store.object("channel-health");
        // 注意：搜索页绝不在 onResume 重建，防止从详情页回来丢掉搜索词与结果！
        if (page.equals("favorites") || page.equals("history")) {
            restoring = true;
            try { saved(page); } finally { restoring = false; }
        } else if (page.equals("sources")) {
            restoring = true;
            try { sources(); } finally { restoring = false; }
        } else if (page.equals("my")) {
            restoring = true;
            try { mine(); } finally { restoring = false; }
        } else if (page.equals("live") || page.equals("ipv6")) filterIpv6();
        else if (page.equals("home")) {
            int f = store.array("favorites").length(), h = store.array("history").length();
            if (f != homeFavCount || h != homeHistCount) home();
        }
    }

    private void restorePage(Bundle saved) {
        if (saved == null) { live(); return; }
        String next = saved.getString("page", "live");
        String term = saved.getString("query", "");
        if (next.equals("search") || next.equals("vod")) {
            search();
            if (!term.isEmpty() && searchView != null) searchView.searchNamed(term);
        } else if (next.equals("live") || next.equals("ipv6")) {
            ipv6Category = saved.getString("ipv6Category", Ipv6LiveManager.CAT_ALL);
            live();
        } else if (next.equals("library")) library();
        else if (next.equals("sources")) sources();
        else if (next.equals("my")) mine();
        else if (next.equals("history") || next.equals("favorites")) saved(next);
        else if (next.startsWith("catalog")) browsePrimary(
                saved.getString("catalogType", "movie"),
                saved.getString("catalogGenre", "全部"),
                saved.getString("catalogRegion", "全部"),
                saved.getString("catalogSort", "U"),
                saved.getFloat("catalogMinRate", 0f));
        else home();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("page", page);
        out.putString("query", searchView == null ? "" : searchView.currentTerm());
        out.putString("group", group);
        out.putString("ipv6Category", ipv6Category);
        out.putInt("liveSource", liveSourceIndex);
        out.putString("catalogType", catalogType);
        out.putString("catalogGenre", catalogGenre);
        out.putString("catalogRegion", catalogRegion);
        out.putString("catalogSort", catalogSort);
        out.putFloat("catalogMinRate", catalogMinRate);
        super.onSaveInstanceState(out);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (Ui.tv(this) && "library".equals(page) && !navExpanded
                && event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
            View cur = getCurrentFocus();
            if (cur != null && isDescendant(cur, content) && cur.focusSearch(View.FOCUS_LEFT) == null) {
                setDisneyNavExpanded(true);
                View navBtn = navigation.get("library");
                if (navBtn != null) navBtn.post(navBtn::requestFocus);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        // 0. 媒体库子页（清单 / 全部网格 / 搜索）：按返回先回到媒体库全屏首页
        if ("library".equals(page) && !"home".equals(activeLibNav)) {
            activeLibNav = "home";
            activeLibraryCategory = "全部";
            library();
            return;
        }
        // 1. 二级页面（我的收藏 / 观看记录 / 源管理）：优先弹出真实来源页，保底回到「我的」，绝不越级退回首页
        if (!isPrimary(page)) {
            goBack();
            return;
        }
        // 2. 一级页面且焦点在右侧内容区（如「媒体库」、「我的」磁贴、海报墙、直播列表）：
        //    按一次返回先滑出左侧侧边栏并将焦点柔和收回当前栏目导航
        if (Ui.tv(this)) {
            View cur = getCurrentFocus();
            if (cur != null && isDescendant(cur, content)) {
                setDisneyNavExpanded(true);
                String navKey = page.equals("catalog:movie") ? "movie" : page.equals("catalog:tv") ? "tv" : page;
                View navBtn = navigation.get(navKey);
                if (navBtn != null) {
                    navBtn.post(navBtn::requestFocus);
                    return;
                }
            }
        }
        if (!backStack.isEmpty()) { String target = backStack.pop(); goTo(target); return; }
        UiDialog.confirm(this, "退出 BestBox？", "退出后将停止当前浏览，所有收藏与续播进度已保存在本地。", "继续浏览", "退出应用", this::finish, false);
    }

    @Override protected void onPause() {
        stopLivePreview(true);
        super.onPause();
    }

    @Override protected void onDestroy() {
        stopLivePreview(false);
        ipv6SyncCancelled.set(true);
        ipv6SyncExecutor.shutdownNow();
        clockHandler.removeCallbacks(clockTick);
        if (searchView != null) searchView.release();
        generation++;
        workers.shutdownNow();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || !Ui.tv(this) || focusInitialized) return;
        focusInitialized = true;
        getWindow().getDecorView().postDelayed(() -> {
            View first = navigation.get("live");
            if (first != null && getCurrentFocus() == null) first.requestFocus();
        }, 180);
    }
}
