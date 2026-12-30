package com.wangshaojie.libretv;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.*;
import android.text.Html;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 * 影片详情页 —— Infuse / Apple TV+ 全屏海报沉浸式设计：
 *   - 底层全屏铺满高清横幅/海报背景，叠加柔光渐变遮罩（上半屏完整展示海报视觉，下半屏文字清晰通透）
 *   - 左侧：大号影院片名 + 精简年份/分类/技术参数行 + 两三行内联简介
 *   - 右侧：Infuse 标志性宽幅纯白主播放大按钮（播放 + 集数/进度副标题）+ 下方极简功能行（统一片源下拉选择器 + 收藏 + 更多）+ 评分/4K/杜比徽标
 *   - 底部：横向 16:9 宽幅选集剧照卡片流（支持多线路下拉切换与长剧分季/分段下拉）
 *   - 兼容点播（就地并发聚合全网多源，绝不跳搜索页）、Emby / Jellyfin 原画流、网盘 / WebDAV 媒体库
 */
@androidx.media3.common.util.UnstableApi
public final class DetailActivity extends Activity {
    private final ExecutorService worker = Executors.newFixedThreadPool(6);
    private final Handler clockHandler = new Handler(Looper.getMainLooper());
    private Catalog.Item item;
    private String hintEpisodeUrl = "", hintEpisodeTitle = "";

    private ImageView backdropView, titleLogoView;
    private LinearLayout body, episodeBox, similarBox, ratingRow;
    private TextView state, titleView, metaLineView, synopsisView, clockView;
    private String tmdbRating = "";
    private final Map<Integer, MediaScraper.EpisodeMeta> tmdbEpisodes = new HashMap<>();
    private TextView playPrimaryText, playSubText;
    private LinearLayout playHeroBtn;
    private Button sourceDropBtn, routeDropBtn;
    private ImageButton favoriteBtn, moreBtn;
    private ScrollView scroll;

    private int savedScroll;
    private final List<Catalog.Item> choices = new ArrayList<>();
    private final LinkedHashMap<String, List<Catalog.Item>> currentRoutes = new LinkedHashMap<>();
    private String activeRouteName = "";
    private int active = -1;
    private boolean userPickedSource = false;
    private Store store;
    private List<Catalog.Item> selected = new ArrayList<>();
    private int resumeIndex = 0;
    private int generation = 0;
    private int aggregateGeneration = 0;
    private String fullSummary = "";
    private int pageStart = 0;
    private static final int PAGE_SIZE = 30;

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (clockView != null && !isFinishing() && !isDestroyed()) {
                clockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
                clockHandler.postDelayed(this, 20000);
            }
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = new Store(this);
        boolean tv = Ui.tv(this);
        boolean pad = Ui.tablet(this);
        boolean phone = !tv && !pad;
        if (tv) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        else if (phone) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        try {
            item = Catalog.Item.from(new JSONObject(getIntent().getStringExtra("item")));
        } catch (Exception e) {
            finish();
            return;
        }
        String hUrl = getIntent().getStringExtra("hintEpisodeUrl");
        String hTitle = getIntent().getStringExtra("hintEpisodeTitle");
        if (hUrl != null) hintEpisodeUrl = hUrl;
        if (hTitle != null) hintEpisodeTitle = hTitle;

        try {
            JSONArray array = new JSONArray(getIntent().getStringExtra("choices"));
            for (int n = 0; n < array.length(); n++)
                if (array.optJSONObject(n) != null) choices.add(Catalog.Item.from(array.optJSONObject(n)));
        } catch (Exception ignored) {}
        if (choices.size() > 1) {
            Collections.sort(choices, (a, b) -> Integer.compare(sourcePriority(b), sourcePriority(a)));
        }
        active = match(item);
        if (active >= 0) item = choices.get(active);
        else if (!choices.isEmpty()) { active = 0; item = choices.get(0); }
        boolean isPersonalLibrary = item.source.startsWith("emby:") || item.source.startsWith("cloud:");
        item.title = Catalog.seriesTitle(item);
        if (item.seriesId.isEmpty() && !item.vodId.isEmpty()) item.seriesId = item.vodId;
        MediaScraper.applyOverride(store, item);
        if (!isPersonalLibrary) item.url = "";

        // ---- 根节点：全屏铺满高清背景海报 + 电影级渐变遮罩 + 悬浮顶栏 + 内容滚动层 ----
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        if (tv) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } else if (Build.VERSION.SDK_INT >= 21) {
            // 手机/平板全屏沉浸竖版海报，同时状态栏透明、返回按钮自动避让状态栏高度
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(0xFF080A10);
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        // 0. 全屏背景图（TV/平板用 16:9 横幅；手机竖屏锁定优先用高清竖版海报 item.poster）
        backdropView = new ImageView(this);
        backdropView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(backdropView, new FrameLayout.LayoutParams(-1, -1));

        // 1. 电影级柔光暗角遮罩（上半屏保留海报通透明亮，下半屏柔和压暗衬托文字与按钮）
        View vScrim = new View(this);
        vScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                phone
                        ? new int[]{0x44080A10, 0x0A080A10, 0x18080A10, 0x88080A10, 0xEA080A10, 0xFF080A10}
                        : new int[]{0x08080A10, 0x0A080A10, 0x22080A10, 0x88080A10, 0xE6080A10, 0xFF080A10}));
        root.addView(vScrim, new FrameLayout.LayoutParams(-1, -1));

        View lScrim = new View(this);
        lScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xA6080A10, 0x52080A10, 0x10080A10, 0x00080A10}));
        root.addView(lScrim, new FrameLayout.LayoutParams(-1, -1));

        // 2. 主滚动内容层：
        //    - TV 端下沉至 50%
        //    - 手机竖屏端下沉至 45%（使 Logo/简介/操作栏/正片刚好卡在首屏最底端，同类推荐留在首屏下方滑动可见）
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int topPadPx = tv ? Math.round(screenH * 0.50f) : (pad ? Math.round(screenH * 0.40f) : Math.round(screenH * 0.45f));
        body = Ui.column(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(Ui.dp(this, tv ? 52 : (pad ? 36 : 16)), topPadPx, Ui.dp(this, tv ? 52 : (pad ? 36 : 16)), Ui.dp(this, 36));
        scroll = Ui.scroll(this, body);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        // 3. 左上角悬浮玻璃返回圆键（手机/平板自动叠加状态栏高度，绝不与时间状态栏重叠）+ 右上角实时时钟
        final int baseTopPad = Ui.dp(this, tv ? 22 : 12);
        final int statusBarH = tv ? 0 : resolveStatusBarHeight();
        final LinearLayout topOverlay = Ui.row(this);
        topOverlay.setPadding(Ui.dp(this, tv ? 36 : 16), statusBarH + baseTopPad, Ui.dp(this, tv ? 40 : 16), 0);
        if (!tv) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int insetTop = Build.VERSION.SDK_INT >= 30
                        ? insets.getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top
                        : insets.getSystemWindowInsetTop();
                if (insetTop > 0) {
                    topOverlay.setPadding(Ui.dp(this, 16), insetTop + baseTopPad, Ui.dp(this, 16), 0);
                }
                return insets;
            });
        }
        int backSz = tv ? 42 : 40;
        ImageButton backBtn = floatingCircleIcon("back", "返回上一页", this::finish, backSz);
        topOverlay.addView(backBtn, new LinearLayout.LayoutParams(Ui.dp(this, backSz), Ui.dp(this, backSz)));
        topOverlay.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (tv) {
            clockView = Ui.label(this, "", 16, 0xE6FFFFFF);
            clockView.setTypeface(null, Typeface.BOLD);
            clockView.setShadowLayer(4f, 0f, 1f, 0xAA000000);
            topOverlay.addView(clockView);
        }
        root.addView(topOverlay, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        setContentView(root);
        if (tv) clockTick.run();

        buildInfuseHero(tv);
        buildEpisodeSection(tv);
        updateHeroMeta(item);
        load();
    }

    private void buildInfuseHero(boolean tv) {
        // ---- 左下角极简影院英雄区（对标 Infuse / SenPlayer 全屏海报详情页：所有文字与按钮集中在左下，右侧留白展现完整海报） ----
        LinearLayout heroCol = Ui.column(this);
        heroCol.setClipChildren(false);
        heroCol.setClipToPadding(false);
        int maxHeroW = tv ? Ui.dp(this, 540) : -1;

        // 1. TMDB 透明艺术字片名 Logo（加载成功后自动隐藏普通文字标题）
        titleLogoView = new ImageView(this);
        titleLogoView.setAdjustViewBounds(true);
        titleLogoView.setScaleType(ImageView.ScaleType.FIT_START);
        titleLogoView.setMaxHeight(Ui.dp(this, tv ? 76 : 56));
        titleLogoView.setMaxWidth(Ui.dp(this, tv ? 380 : 250));
        titleLogoView.setVisibility(View.GONE);
        heroCol.addView(titleLogoView, new LinearLayout.LayoutParams(-2, -2));

        titleView = Ui.label(this, item.title, tv ? 36 : 26, 0xFFFFFFFF);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setShadowLayer(10f, 0f, 3f, 0xCC000000);
        heroCol.addView(titleView);
        heroCol.addView(Ui.gap(this, 8));

        // 2. 类型/年份/评分/技术徽标紧凑行（纯白圆角类型胶囊 + 年份类型 + TMDB 评分 + 4K/杜比徽标）
        LinearLayout metaWrap = Ui.row(this);
        metaWrap.setGravity(Gravity.CENTER_VERTICAL);
        metaLineView = Ui.label(this, "", 13, 0xE6F5F5F7);
        metaLineView.setTypeface(null, Typeface.BOLD);
        metaLineView.setSingleLine(true);
        metaLineView.setEllipsize(TextUtils.TruncateAt.END);
        metaLineView.setShadowLayer(4f, 0f, 1f, 0xAA000000);
        metaWrap.addView(metaLineView);
        heroCol.addView(metaWrap);
        heroCol.addView(Ui.gap(this, 6));

        ratingRow = Ui.row(this);
        ratingRow.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        heroCol.addView(ratingRow, new LinearLayout.LayoutParams(-2, -2));
        heroCol.addView(Ui.gap(this, 8));

        // 3. 精简 2 行剧情简介
        synopsisView = Ui.label(this, "", 13, 0xD9F5F5F7);
        synopsisView.setMaxLines(2);
        synopsisView.setEllipsize(TextUtils.TruncateAt.END);
        synopsisView.setLineSpacing(Ui.dp(this, 3), 1);
        synopsisView.setShadowLayer(4f, 0f, 1f, 0x99000000);
        heroCol.addView(synopsisView, new LinearLayout.LayoutParams(maxHeroW, -2));
        heroCol.addView(Ui.gap(this, 16));

        // 4. 操作按钮行：
        //    - TV / 平板横屏：单行紧凑排列（播放 + 收藏 + 片源下拉 + [更改元数据] + 更多）
        //    - 手机竖屏：两行精致排列（第一行通栏纯白主播放胶囊，第二行收藏 + 自适应宽度片源下拉 + [更改元数据] + 更多，绝不挤出屏幕！）
        boolean phoneLayout = !tv && !Ui.tablet(this);
        playHeroBtn = buildWidePlayButton();
        favoriteBtn = floatingCircleIcon("star", isFavorited() ? "取消收藏" : "加入收藏", this::toggleFavorite, 44);
        sourceDropBtn = dropdownPill("聚合片源中…", this::openSourceDropdown);
        moreBtn = floatingCircleIcon("more", "更多操作（更改元数据 / 完整简介 / 换源搜索）", this::openMoreMenu, 44);

        if (phoneLayout) {
            playHeroBtn.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 46));
            playLp.setMargins(0, 0, 0, Ui.dp(this, 10));
            heroCol.addView(playHeroBtn, playLp);

            LinearLayout subActions = Ui.row(this);
            subActions.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams favLp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44));
            favLp.setMargins(0, 0, Ui.dp(this, 10), 0);
            subActions.addView(favoriteBtn, favLp);

            LinearLayout.LayoutParams dropLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1);
            dropLp.setMargins(0, 0, Ui.dp(this, 10), 0);
            subActions.addView(sourceDropBtn, dropLp);

            if (item.source.startsWith("emby:") || item.source.startsWith("cloud:")) {
                Button editMetaBtn = dropdownPill("改元数据", this::openEditMetadataDialog);
                LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
                metaLp.setMargins(0, 0, Ui.dp(this, 10), 0);
                subActions.addView(editMetaBtn, metaLp);
            }
            subActions.addView(moreBtn, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
            heroCol.addView(subActions, new LinearLayout.LayoutParams(-1, -2));
        } else {
            LinearLayout actionRow = Ui.row(this);
            actionRow.setGravity(Gravity.CENTER_VERTICAL);
            actionRow.setClipChildren(false);
            actionRow.setClipToPadding(false);

            LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 46));
            playLp.setMargins(0, 0, Ui.dp(this, 12), 0);
            actionRow.addView(playHeroBtn, playLp);

            LinearLayout.LayoutParams favLp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44));
            favLp.setMargins(0, 0, Ui.dp(this, 10), 0);
            actionRow.addView(favoriteBtn, favLp);

            LinearLayout.LayoutParams dropLp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
            dropLp.setMargins(0, 0, Ui.dp(this, 10), 0);
            actionRow.addView(sourceDropBtn, dropLp);

            if (item.source.startsWith("emby:") || item.source.startsWith("cloud:")) {
                Button editMetaBtn = dropdownPill("更改元数据", this::openEditMetadataDialog);
                LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
                metaLp.setMargins(0, 0, Ui.dp(this, 10), 0);
                actionRow.addView(editMetaBtn, metaLp);
            }

            actionRow.addView(moreBtn, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
            heroCol.addView(actionRow, new LinearLayout.LayoutParams(-2, -2));
        }

        body.addView(heroCol, new LinearLayout.LayoutParams(-1, -2));
        // 留出动态垂直间距：TV 端轻露选集顶边；手机竖屏紧贴正片区使正片刚好卡在首屏最下方，同类推荐自然下沉到首屏外！
        int screenH2 = getResources().getDisplayMetrics().heightPixels;
        int bottomGapPx = tv ? Math.round(screenH2 * 0.085f) : (phoneLayout ? Ui.dp(this, 16) : Ui.dp(this, 24));
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(1, bottomGapPx));
        body.addView(spacer);

        if (tv) playHeroBtn.post(() -> { if (!isFinishing() && !isDestroyed()) playHeroBtn.requestFocus(); });
    }

    private LinearLayout buildWidePlayButton() {
        LinearLayout btn = Ui.row(this);
        btn.setGravity(Gravity.CENTER_VERTICAL);
        btn.setMinimumWidth(Ui.dp(this, 168));
        btn.setPadding(Ui.dp(this, 22), Ui.dp(this, 6), Ui.dp(this, 24), Ui.dp(this, 6));
        Ui.focusable(btn, this);
        btn.setClickable(true);
        btn.setContentDescription("立即播放");

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0x99FFFFFF, 2, 999));
        bg.addState(new int[]{android.R.attr.state_pressed}, Ui.rounded(this, 0xFFD8DEE9, 0, 0, 999));
        bg.addState(new int[]{}, Ui.rounded(this, 0xEBFFFFFF, 0, 0, 999));
        btn.setBackground(bg);

        ImageView playIcon = new ImageView(this);
        playIcon.setImageDrawable(new NavIcon("play", Ui.dp(this, 18), Ui.GOOGLE_GREEN));
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        icLp.setMargins(0, 0, Ui.dp(this, 10), 0);
        btn.addView(playIcon, icLp);

        LinearLayout texts = Ui.row(this);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        playPrimaryText = Ui.label(this, "播放", 15, Ui.ON_WHITE);
        playPrimaryText.setTypeface(null, Typeface.BOLD);
        playPrimaryText.setSingleLine(true);
        texts.addView(playPrimaryText);

        playSubText = Ui.label(this, "", 13, 0xB30B0D12);
        playSubText.setTypeface(null, Typeface.BOLD);
        playSubText.setSingleLine(true);
        playSubText.setEllipsize(TextUtils.TruncateAt.END);
        playSubText.setPadding(Ui.dp(this, 8), 0, 0, 0);
        texts.addView(playSubText);
        btn.addView(texts);

        btn.setOnClickListener(v -> {
            if (selected.isEmpty()) Ui.toast(this, "正在准备播放地址，请稍候");
            else play(resumeIndex);
        });
        btn.setOnFocusChangeListener((v, focused) -> {
            if (Ui.tv(this)) Ui.focusLift(v, focused, 1.055f);
        });
        return btn;
    }

    private Button dropdownPill(String text, Runnable action) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(13);
        b.setTypeface(null, Typeface.BOLD);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        b.setGravity(Gravity.CENTER);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0, 0, 999));
        bg.addState(new int[]{android.R.attr.state_pressed}, Ui.rounded(this, 0xFFD8DEE9, 0, 0, 999));
        bg.addState(new int[]{}, Ui.glassRect(this, 0x33FFFFFF, 0x1AFFFFFF, 0x44FFFFFF, 1, 999));
        b.setBackground(bg);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_pressed}, {-android.R.attr.state_focused}},
                new int[]{Ui.ON_WHITE, Ui.ON_WHITE, 0xFFF5F5F7}));
        Ui.focusable(b, this);
        Ui.plain(b);
        b.setOnClickListener(v -> action.run());
        b.setOnFocusChangeListener((v, focused) -> { if (Ui.tv(this)) Ui.scale(v, focused ? 1.04f : 1f); });
        return b;
    }

    private ImageButton floatingCircleIcon(String iconKey, String desc, Runnable action, int sizeDp) {
        ImageButton b = new ImageButton(this);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setPadding(0, 0, 0, 0);
        final NavIcon icon = new NavIcon(iconKey, Ui.dp(this, 20), 0xFFF5F5F7);
        b.setImageDrawable(icon);
        b.setTag(icon);
        b.setContentDescription(desc);

        GradientDrawable focusedCircle = new GradientDrawable();
        focusedCircle.setShape(GradientDrawable.OVAL);
        focusedCircle.setColor(0xFFFFFFFF);
        GradientDrawable pressedCircle = new GradientDrawable();
        pressedCircle.setShape(GradientDrawable.OVAL);
        pressedCircle.setColor(0xFFD8DEE9);
        GradientDrawable restCircle = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x38FFFFFF, 0x1EFFFFFF});
        restCircle.setShape(GradientDrawable.OVAL);
        restCircle.setStroke(Ui.dp(this, 1), 0x4CFFFFFF);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, focusedCircle);
        bg.addState(new int[]{android.R.attr.state_pressed}, pressedCircle);
        bg.addState(new int[]{}, restCircle);
        b.setBackground(bg);
        Ui.focusable(b, this);
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        b.setOnClickListener(v -> action.run());
        b.setOnFocusChangeListener((v, focused) -> {
            Object t = v.getTag();
            if (t instanceof NavIcon) {
                ((NavIcon) t).setColor(focused ? Ui.ON_WHITE : 0xFFF5F5F7);
                v.invalidate();
            }
            if (Ui.tv(this)) Ui.focusLift(v, focused, 1.08f);
        });
        return b;
    }

    private void buildEpisodeSection(boolean tv) {
        LinearLayout headRow = Ui.row(this);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        state = Ui.label(this, "正在加载选集…", 18, 0xFFFFFFFF);
        state.setTypeface(null, Typeface.BOLD);
        headRow.addView(state, new LinearLayout.LayoutParams(0, -2, 1));

        routeDropBtn = dropdownPill("线路 ▾", this::openRouteDropdown);
        routeDropBtn.setVisibility(View.GONE);
        headRow.addView(routeDropBtn, new LinearLayout.LayoutParams(-2, Ui.dp(this, 36)));

        body.addView(headRow);
        body.addView(Ui.gap(this, 12));
        episodeBox = Ui.column(this);
        episodeBox.setClipChildren(false);
        episodeBox.setClipToPadding(false);
        body.addView(episodeBox);

        // 底部「同类推荐」容器（自动填充 10 部 Emby / TMDB 同类作品）
        similarBox = Ui.column(this);
        similarBox.setClipChildren(false);
        similarBox.setClipToPadding(false);
        body.addView(similarBox);
    }

    private void renderSimilarSection(List<Catalog.Item> recs) {
        if (similarBox == null || recs == null || recs.isEmpty()) return;
        similarBox.removeAllViews();
        similarBox.addView(Ui.gap(this, 26));
        TextView head = Ui.label(this, "同类推荐", 18, 0xFFFFFFFF);
        head.setTypeface(null, Typeface.BOLD);
        similarBox.addView(head);
        similarBox.addView(Ui.gap(this, 10));

        LinearLayout row = Ui.row(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 24), Ui.dp(this, 14));
        int w = Ui.tv(this) ? 142 : 108;
        int limit = Math.min(10, recs.size());
        for (int i = 0; i < limit; i++) {
            final Catalog.Item rec = recs.get(i);
            View card = Ui.poster(this, rec, w, () -> {
                Intent next = new Intent(DetailActivity.this, DetailActivity.class);
                next.putExtra("item", rec.json().toString());
                startActivity(next);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, w), -2);
            lp.setMargins(0, 0, Ui.dp(this, 14), 0);
            row.addView(card, lp);
        }
        HorizontalScrollView hScroll = Ui.hScroll(this, row);
        hScroll.setClipChildren(false);
        hScroll.setClipToPadding(false);
        similarBox.addView(hScroll);
    }

    private int match(Catalog.Item target) {
        for (int n = 0; n < choices.size(); n++) {
            Catalog.Item c = choices.get(n);
            if (c.source.equals(target.source) && !target.vodId.isEmpty() && c.vodId.equals(target.vodId)) return n;
        }
        return -1;
    }

    private boolean backdropFetchStarted = false;

    /** 刷新全屏海报、标题、元数据行、简介与右下角评分/技术徽标。 */
    private void updateHeroMeta(Catalog.Item film) {
        final boolean phonePortrait = !Ui.tv(this) && !Ui.tablet(this);
        String bgUrl = phonePortrait
                ? (!film.poster.isEmpty() ? film.poster : film.backdrop)
                : (!film.backdrop.isEmpty() ? film.backdrop : film.poster);
        if (backdropView != null && !bgUrl.isEmpty()) {
            Images.loadHd(this, bgUrl, backdropView, phonePortrait ? 1080 : 1920, phonePortrait ? 1920 : 1080);
        }
        if (titleLogoView != null && !film.logo.isEmpty()) {
            Images.loadLogo(this, film.logo, titleLogoView, () -> {
                if (titleLogoView != null) titleLogoView.setVisibility(View.VISIBLE);
                if (titleView != null) titleView.setVisibility(View.GONE);
            });
        }
        // 后台拉取 TMDB 4K 无字 16:9 横幅（手机竖屏用高清 2:3 竖版海报）+ 透明艺术字片名 Logo + TMDB 评分 + 剧集每集独立剧照简介
        if (!backdropFetchStarted && !film.title.isEmpty()) {
            backdropFetchStarted = true;
            final String qTitle = film.title;
            final String qYear = film.year;
            final boolean isTv = "series".equals(film.group) || film.category.contains("剧")
                    || film.category.contains("综艺") || film.category.contains("动漫");
            final MediaScraper.TmdbArtwork manualOvr = MediaScraper.loadOverride(store, film);
            final boolean hasNativeEmbyBackdrop = film.source.startsWith("emby:") && film.backdrop.contains("/Images/Backdrop");
            worker.execute(() -> {
                MediaScraper.TmdbArtwork art = (manualOvr != null && manualOvr.tmdbId > 0)
                        ? manualOvr
                        : MediaScraper.fetchRichArtwork(store, qTitle, qYear, isTv);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (phonePortrait) {
                        // 手机竖屏：优先升级为 TMDB 高清 2:3 竖版海报（original/w780），绝不用横版横幅拉扁裁切！
                        String hdPoster = !art.poster.isEmpty() ? art.poster.replace("/w500/", "/w780/") : "";
                        if (!hdPoster.isEmpty() && backdropView != null && (manualOvr != null || !film.source.startsWith("emby:") || item.poster.isEmpty())) {
                            item.poster = hdPoster;
                            Images.loadHd(DetailActivity.this, hdPoster, backdropView, 1080, 1920);
                        }
                    } else {
                        // TV / 平板横屏：优先 16:9 横幅；若 Emby 原生带横幅且未手动改元数据则保留原生剧照
                        boolean canReplaceBackdrop = (manualOvr != null) || !hasNativeEmbyBackdrop;
                        if (!art.backdrop.isEmpty() && backdropView != null && canReplaceBackdrop) {
                            item.backdrop = art.backdrop;
                            Images.loadHd(DetailActivity.this, art.backdrop, backdropView, 1920, 1080);
                        }
                    }
                    if (!art.logo.isEmpty() && titleLogoView != null && (manualOvr != null || item.logo.isEmpty())) {
                        Images.loadLogo(DetailActivity.this, art.logo, titleLogoView, () -> {
                            if (titleLogoView != null) titleLogoView.setVisibility(View.VISIBLE);
                            if (titleView != null) titleView.setVisibility(View.GONE);
                        });
                    }
                    if (!art.rating.isEmpty()) {
                        tmdbRating = art.rating;
                        refreshRatingBadges(item);
                    }
                    if (fullSummary.isEmpty() && !art.overview.isEmpty()) {
                        item.summary = art.overview;
                        fullSummary = art.overview;
                        if (synopsisView != null) synopsisView.setText(fullSummary);
                    }
                });
                // 若是剧集且拿到 TMDB ID，再顺手拉取每集独立 16:9 高清剧照、真实分集标题与单集简介
                if (art.tmdbId > 0 && "tv".equals(art.mediaType)) {
                    Map<Integer, MediaScraper.EpisodeMeta> epsMeta = MediaScraper.fetchSeasonEpisodes(store, art.tmdbId, 1);
                    if (!epsMeta.isEmpty()) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            tmdbEpisodes.clear();
                            tmdbEpisodes.putAll(epsMeta);
                            if (!selected.isEmpty()) renderEpisodesStrip();
                        });
                    }
                }
                // 拉取 10 部同类推荐（Emby 影片优先拉 Emby 服务端 /Similar 可直接播放，否则拉 TMDB 10 部同类推荐）
                List<Catalog.Item> simList = Collections.emptyList();
                if (item.source.startsWith("emby:") && !item.vodId.isEmpty()) {
                    simList = MediaLibraryManager.loadEmbySimilar(store, item.source.substring(5), item.vodId);
                }
                if (simList.isEmpty() && art.tmdbId > 0) {
                    simList = MediaScraper.fetchTmdbSimilar(store, art.tmdbId, art.mediaType);
                }
                if (!simList.isEmpty()) {
                    final List<Catalog.Item> finalSim = simList;
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) renderSimilarSection(finalSim);
                    });
                }
            });
        }
        if (titleView != null && !film.title.isEmpty()) titleView.setText(film.title);

        if (metaLineView != null) {
            List<String> parts = new ArrayList<>();
            if (!film.year.isEmpty()) parts.add(film.year);
            if (!film.category.isEmpty()) parts.add(film.category);
            if (!film.remarks.isEmpty()) parts.add(film.remarks);
            else if (!film.sourceName.isEmpty()) parts.add(film.sourceName);
            metaLineView.setText(TextUtils.join("  ·  ", parts));
        }

        fullSummary = film.summary == null ? "" : Html.fromHtml(film.summary).toString().replaceAll("\\s+", " ").trim();
        if (synopsisView != null) {
            synopsisView.setText(fullSummary.isEmpty() ? "正在获取影片简介与高清片源…" : fullSummary);
        }

        updateSourceDropdownLabel();
        updateFavoriteIcon();

        // 评分与 4K / Dolby Vision / HDR 徽标行
        refreshRatingBadges(film);
    }

    private void refreshRatingBadges(Catalog.Item film) {
        if (ratingRow == null) return;
        ratingRow.removeAllViews();
        if (hasValidRating(film.rating)) {
            TextView r = Ui.label(this, "★ " + film.rating, 12, Ui.RATING);
            r.setTypeface(null, Typeface.BOLD);
            r.setBackground(Ui.rounded(this, 0x33FFD60A, 0x55FFD60A, 1, 999));
            r.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, Ui.dp(this, 6), 0);
            ratingRow.addView(r, lp);
        }
        if (hasValidRating(tmdbRating) && !tmdbRating.equals(film.rating)) {
            TextView tr = Ui.label(this, "TMDB " + tmdbRating, 11, 0xFF7CE8A0);
            tr.setTypeface(null, Typeface.BOLD);
            tr.setBackground(Ui.rounded(this, 0x2E30D158, 0x5530D158, 1, 999));
            tr.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, Ui.dp(this, 6), 0);
            ratingRow.addView(tr, lp);
        }
        String low = (film.remarks + " " + film.title).toLowerCase(Locale.ROOT);
        if (low.contains("4k") || low.contains("2160p")) addTechChip(ratingRow, "4K", 0xCC0A84FF);
        if (low.contains("dolby vision") || low.contains("dovi") || low.contains("杜比视界")) addTechChip(ratingRow, "Dolby Vision", 0xCC7B2CBF);
        else if (low.contains("hdr")) addTechChip(ratingRow, "HDR10", 0xCC0A84FF);
        if (low.contains("atmos")) addTechChip(ratingRow, "Atmos", 0x44FFFFFF);
    }

    private void addTechChip(LinearLayout parent, String text, int bgColor) {
        TextView t = Ui.label(this, text, 11, 0xFFFFFFFF);
        t.setTypeface(null, Typeface.BOLD);
        t.setBackground(Ui.rounded(this, bgColor, 0, 0, 999));
        t.setPadding(Ui.dp(this, 9), Ui.dp(this, 3), Ui.dp(this, 9), Ui.dp(this, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, Ui.dp(this, 6), 0);
        parent.addView(t, lp);
    }

    private void updateSourceDropdownLabel() {
        if (sourceDropBtn == null) return;
        if (item.source.startsWith("emby:") || item.source.startsWith("cloud:")) {
            String src = item.sourceName.isEmpty() ? "原画直连" : item.sourceName;
            sourceDropBtn.setText(src + " · 原画 ▾");
            return;
        }
        String name = item.sourceName.isEmpty() ? "选择片源" : item.sourceName;
        if (choices.size() > 1) {
            sourceDropBtn.setText(name + " (" + choices.size() + "源) ▾");
        } else {
            sourceDropBtn.setText(name + " ▾");
        }
    }

    private void openSourceDropdown() {
        if (item.source.startsWith("emby:") || item.source.startsWith("cloud:")) {
            if (currentRoutes.size() > 1) { openRouteDropdown(); return; }
            Ui.toast(this, "当前为个人媒体库原画直连流：" + item.sourceName);
            return;
        }
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < choices.size(); i++) {
            Catalog.Item c = choices.get(i);
            String n = c.sourceName.isEmpty() ? ("片源 " + (i + 1)) : c.sourceName;
            String rm = c.remarks.isEmpty() ? "" : ("  ·  " + c.remarks);
            labels.add(n + rm);
        }
        labels.add("🔍 手动关键词换源搜索…");
        int checked = Math.max(0, active);
        UiDialog.list(this, "切换片源（共 " + choices.size() + " 个）", labels.toArray(new String[0]), checked, idx -> {
            if (idx >= choices.size()) searchOtherSources();
            else { userPickedSource = true; select(idx); }
        });
    }

    private void openRouteDropdown() {
        if (currentRoutes.isEmpty()) return;
        final String[] names = currentRoutes.keySet().toArray(new String[0]);
        String[] labels = new String[names.length];
        int checked = 0;
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(activeRouteName)) checked = i;
            labels[i] = names[i] + (Catalog.directRoute(currentRoutes.get(names[i])) ? "  ·  直连" : "");
        }
        UiDialog.list(this, "切换播放线路", labels, checked, idx -> {
            activeRouteName = names[idx];
            selected = currentRoutes.get(activeRouteName);
            pageStart = 0;
            if (routeDropBtn != null) routeDropBtn.setText("线路：" + activeRouteName + " ▾");
            renderEpisodesStrip();
        });
    }

    private void openMoreMenu() {
        List<String> opts = new ArrayList<>();
        opts.add("更改元数据（重新匹配 TMDB 剧集/电影）");
        if (!fullSummary.isEmpty()) opts.add("查看完整剧情简介");
        if (currentRoutes.size() > 1) opts.add("切换播放线路（当前：" + activeRouteName + "）");
        if (!item.source.startsWith("emby:") && !item.source.startsWith("cloud:")) opts.add("手动换源搜索");
        opts.add("返回首页");
        UiDialog.list(this, item.title, opts.toArray(new String[0]), -1, idx -> {
            String pick = opts.get(idx);
            if (pick.startsWith("更改元数据")) openEditMetadataDialog();
            else if (pick.startsWith("查看完整")) showFullSummary(item.title, fullSummary);
            else if (pick.startsWith("切换播放线路")) openRouteDropdown();
            else if (pick.startsWith("手动换源")) searchOtherSources();
            else goHome();
        });
    }

    /** Infuse / VidHub 风格「更改元数据」弹窗：支持按片名、年份、剧集/电影类型或 TMDB ID 重新精准匹配并同步更新历史记录与媒体库！ */
    private void openEditMetadataDialog() {
        LinearLayout panel = Ui.column(this);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);

        TextView tip = Ui.label(this, "输入片名或 TMDB ID（如 tv/222289），精准指定剧集/电影与年份，立即同步更新详情页、媒体库与历史记录：", 12, Ui.MUTED);
        panel.addView(tip);
        panel.addView(Ui.gap(this, 10));

        LinearLayout inputRow = Ui.row(this);
        EditText queryInput = Ui.input(this, "片名或 TMDB ID（如 哈利波特）");
        queryInput.setText(item.title);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1);
        qLp.setMargins(0, 0, Ui.dp(this, 8), 0);
        inputRow.addView(queryInput, qLp);

        EditText yearInput = Ui.input(this, "年份(可选)");
        yearInput.setText(item.year);
        LinearLayout.LayoutParams yLp = new LinearLayout.LayoutParams(Ui.dp(this, 110), Ui.dp(this, 44));
        inputRow.addView(yearInput, yLp);
        panel.addView(inputRow);
        panel.addView(Ui.gap(this, 10));

        final String[] typeFilter = {("series".equals(item.group) || item.category.contains("剧")) ? "tv" : "all"};
        LinearLayout ctrlRow = Ui.row(this);
        Ui.SlidingPillBar typeBar = new Ui.SlidingPillBar(this, 36, 13, 14, 12);
        final LinearLayout resultsBox = Ui.column(this);
        final TextView searchStatus = Ui.label(this, "正在搜索 TMDB 候选作品…", 12, Ui.MUTED);
        final Dialog[] dlgRef = {null};

        final Runnable doSearch = () -> {
            String q = queryInput.getText().toString().trim();
            String y = yearInput.getText().toString().trim();
            if (q.isEmpty()) {
                searchStatus.setText("请输入片名或 TMDB ID");
                return;
            }
            searchStatus.setText("正在搜索 TMDB「" + q + "」…");
            resultsBox.removeAllViews();
            worker.execute(() -> {
                List<MediaScraper.TmdbCandidate> list = MediaScraper.searchTmdbCandidates(store, q, y, typeFilter[0]);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    resultsBox.removeAllViews();
                    if (list.isEmpty()) {
                        searchStatus.setText("未找到匹配的 TMDB 作品，可尝试简化片名、清空年份或切换「全部/剧集/电影」");
                        return;
                    }
                    searchStatus.setText("找到 " + list.size() + " 条匹配结果，点击即可应用并同步修正历史记录：");
                    for (MediaScraper.TmdbCandidate cand : list) {
                        resultsBox.addView(buildTmdbCandidateRow(cand, () -> {
                            searchStatus.setText("正在拉取 4K 海报与高清元数据…");
                            worker.execute(() -> {
                                MediaScraper.TmdbArtwork art = MediaScraper.fetchTmdbDetailsById(store, cand.tmdbId, cand.mediaType);
                                if (art.title.isEmpty()) art.title = cand.title;
                                if (art.poster.isEmpty()) art.poster = cand.poster;
                                if (art.backdrop.isEmpty()) art.backdrop = cand.backdrop;
                                if (art.year.isEmpty()) art.year = cand.year;
                                if (art.rating.isEmpty()) art.rating = cand.rating;
                                if (art.overview.isEmpty()) art.overview = cand.overview;
                                MediaScraper.saveOverride(store, item, art);
                                runOnUiThread(() -> {
                                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                                    if (isFinishing() || isDestroyed()) return;
                                    // 立即刷新详情页所有视觉与分集/同类推荐
                                    titleLogoView.setVisibility(View.GONE);
                                    titleView.setVisibility(View.VISIBLE);
                                    tmdbEpisodes.clear();
                                    backdropFetchStarted = false;
                                    updateHeroMeta(item);
                                    if (!selected.isEmpty()) renderEpisodesStrip();
                                    Ui.toast(DetailActivity.this, "已更改元数据为：" + art.title
                                            + ("tv".equals(art.mediaType) ? "（剧集" : "（电影")
                                            + (art.year.isEmpty() ? "）" : (" · " + art.year + "）")));
                                });
                            });
                        }));
                    }
                });
            });
        };

        typeBar.addTab("全部", null, "all".equals(typeFilter[0]), () -> { typeFilter[0] = "all"; doSearch.run(); });
        typeBar.addTab("剧集 TV", null, "tv".equals(typeFilter[0]), () -> { typeFilter[0] = "tv"; doSearch.run(); });
        typeBar.addTab("电影", null, "movie".equals(typeFilter[0]), () -> { typeFilter[0] = "movie"; doSearch.run(); });
        ctrlRow.addView(typeBar);
        ctrlRow.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 10), 1));
        Button goBtn = Ui.dialogButton(this, "搜索 TMDB", "search", false, doSearch);
        ctrlRow.addView(goBtn);
        Button resetBtn = Ui.dialogButton(this, "恢复默认", false, () -> {
            MediaScraper.clearOverride(store, item);
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            Ui.toast(this, "已清除手动元数据覆写，下次进入将恢复原始信息");
        });
        ctrlRow.addView(resetBtn);
        panel.addView(ctrlRow);
        panel.addView(Ui.gap(this, 10));
        panel.addView(searchStatus);
        panel.addView(Ui.gap(this, 8));

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(resultsBox);
        panel.addView(sv, new LinearLayout.LayoutParams(-1, Ui.dp(this, Ui.tv(this) ? 280 : 320)));

        dlgRef[0] = UiDialog.custom(this, "更改元数据 · TMDB 精准匹配", panel, null, null);
        doSearch.run();
    }

    private View buildTmdbCandidateRow(MediaScraper.TmdbCandidate cand, Runnable onPick) {
        LinearLayout row = Ui.row(this);
        row.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        row.setBackground(Ui.focus());
        Ui.focusable(row, this);
        row.setClickable(true);
        row.setOnClickListener(v -> onPick.run());

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackgroundColor(0xFF1A2030);
        Ui.clipRound(thumb, 8);
        if (!cand.poster.isEmpty()) Images.load(this, cand.poster, thumb);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 72));
        tLp.setMargins(0, 0, Ui.dp(this, 12), 0);
        row.addView(thumb, tLp);

        LinearLayout info = Ui.column(this);
        LinearLayout top = Ui.row(this);
        boolean isTv = "tv".equals(cand.mediaType);
        TextView typeTag = Ui.label(this, isTv ? "剧集 TV" : "电影", 10, 0xFFFFFFFF);
        typeTag.setTypeface(null, Typeface.BOLD);
        typeTag.setBackground(Ui.rounded(this, isTv ? 0xCC0A84FF : 0xCC7B2CBF, 0, 0, 6));
        typeTag.setPadding(Ui.dp(this, 7), Ui.dp(this, 2), Ui.dp(this, 7), Ui.dp(this, 2));
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
        tagLp.setMargins(0, 0, Ui.dp(this, 8), 0);
        top.addView(typeTag, tagLp);

        TextView nameTv = Ui.label(this, cand.title, 15, 0xFFFFFFFF);
        nameTv.setTypeface(null, Typeface.BOLD);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1));

        String metaRight = (cand.year.isEmpty() ? "" : cand.year)
                + (cand.rating.isEmpty() ? "" : ("  ★ " + cand.rating));
        if (!metaRight.isEmpty()) {
            TextView mr = Ui.label(this, metaRight, 12, Ui.RATING);
            mr.setTypeface(null, Typeface.BOLD);
            top.addView(mr);
        }
        info.addView(top);

        String subLine = (!cand.originalTitle.isEmpty() && !cand.originalTitle.equals(cand.title) ? (cand.originalTitle + " · ") : "")
                + "TMDB #" + cand.tmdbId;
        TextView subTv = Ui.label(this, subLine, 11, Ui.ACCENT_LIGHT);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(subTv);

        if (!cand.overview.isEmpty()) {
            TextView ov = Ui.label(this, cand.overview, 11, Ui.MUTED);
            ov.setMaxLines(2);
            ov.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(ov);
        }
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
        rLp.setMargins(0, 0, 0, Ui.dp(this, 8));
        row.setLayoutParams(rLp);
        return row;
    }

    private void select(int index) {
        if (index < 0 || index >= choices.size() || index == active) return;
        active = index;
        Catalog.Item next = Catalog.Item.from(choices.get(index).json());
        if (next.poster.isEmpty()) next.poster = item.poster;
        if (next.backdrop.isEmpty()) next.backdrop = item.backdrop;
        if (!hasValidRating(next.rating)) next.rating = item.rating;
        item = next;
        item.title = Catalog.seriesTitle(item);
        item.url = "";
        updateHeroMeta(item);
        load();
    }

    private void load() {
        final int token = ++generation;
        final Catalog.Item target = item;
        episodeBox.removeAllViews();
        selected = new ArrayList<>();
        currentRoutes.clear();
        activeRouteName = "";
        resumeIndex = 0;
        pageStart = 0;
        if (routeDropBtn != null) routeDropBtn.setVisibility(View.GONE);
        if (playPrimaryText != null) playPrimaryText.setText("播放");
        if (playSubText != null) playSubText.setText("正在加载剧集…");
        state.setText("正在加载选集…");

        if (target.source.startsWith("emby:") || target.source.startsWith("cloud:")) {
            loadPersonalLibrary(token, target);
            return;
        }
        if (target.source.isEmpty()) {
            aggregateSourcesInPlace(++aggregateGeneration, target);
            return;
        }

        worker.execute(() -> {
            try {
                String id = target.vodId;
                if (id.isEmpty()) {
                    List<Catalog.Item> found = Catalog.search(
                            Net.get(MainActivity.cmsUrl(target.source, "videolist", "wd", target.title)),
                            target.source, target.sourceName);
                    if (found.isEmpty()) throw new IOException("当前片源未找到「" + target.title + "」");
                    Catalog.Item best = found.get(0);
                    for (Catalog.Item cand : found) {
                        if (Catalog.titleKey(cand.title).equals(Catalog.titleKey(target.title))) { best = cand; break; }
                    }
                    id = best.vodId;
                }
                final String resolvedId = id;
                String json = Net.get(MainActivity.cmsUrl(target.source, "videolist", "ids", resolvedId));
                LinkedHashMap<String, List<Catalog.Item>> routes = Catalog.episodes(json, target.source, target.sourceName);
                List<Catalog.Item> metaList = null;
                try { metaList = Catalog.search(json, target.source, target.sourceName); } catch (Exception ignored) {}
                final Catalog.Item hydrated = (metaList != null && !metaList.isEmpty()) ? metaList.get(0) : null;

                runOnUiThread(() -> {
                    if (token != generation || isFinishing() || isDestroyed()) return;
                    if (item.vodId.isEmpty() && !resolvedId.isEmpty()) item.vodId = resolvedId;
                    if (hydrated != null) {
                        if (!hydrated.title.isEmpty()) item.title = hydrated.title;
                        if (item.poster.isEmpty() && !hydrated.poster.isEmpty()) item.poster = hydrated.poster;
                        if (item.summary.isEmpty() && !hydrated.summary.isEmpty()) item.summary = hydrated.summary;
                        if (item.year.isEmpty() && !hydrated.year.isEmpty()) item.year = hydrated.year;
                        if (item.category.isEmpty() && !hydrated.category.isEmpty()) item.category = hydrated.category;
                        if (!hasValidRating(item.rating) && hasValidRating(hydrated.rating)) item.rating = hydrated.rating;
                        if (!hydrated.remarks.isEmpty()) item.remarks = hydrated.remarks;
                        updateHeroMeta(item);
                    } else if (fullSummary.isEmpty() && synopsisView != null) {
                        synopsisView.setText("点击右侧「播放」即可开始观影，超时自动无缝切换流畅线路。");
                    }

                    currentRoutes.clear();
                    currentRoutes.putAll(routes);
                    String[] names = routes.keySet().toArray(new String[0]);
                    if (names.length > 0) {
                        activeRouteName = names[0];
                        selected = routes.get(activeRouteName);
                    }
                    if (routeDropBtn != null) {
                        if (names.length > 1) {
                            routeDropBtn.setText("线路：" + activeRouteName + " (" + names.length + ") ▾");
                            routeDropBtn.setVisibility(View.VISIBLE);
                        } else {
                            routeDropBtn.setVisibility(View.GONE);
                        }
                    }
                    renderEpisodesStrip();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (token != generation || isFinishing() || isDestroyed()) return;
                    state.setText("当前源加载失败：" + e.getMessage());
                    if (playSubText != null) playSubText.setText("可点下方片源下拉切换其他源");
                    LinearLayout retryRow = Ui.row(this);
                    retryRow.addView(Ui.outline(this, "重新加载", this::load));
                    if (choices.size() > 1) retryRow.addView(Ui.outline(this, "切换其他片源", this::openSourceDropdown));
                    episodeBox.addView(retryRow);
                });
            }
        });
    }

    private void loadPersonalLibrary(int token, Catalog.Item target) {
        state.setText(target.source.startsWith("emby:") ? "正在连接 Emby 读取原画流…" : "正在读取个人媒体库…");
        worker.execute(() -> {
            try {
                List<Catalog.Item> eps;
                if (target.source.startsWith("emby:")) {
                    if ("series".equals(target.group) || target.url.isEmpty()) {
                        eps = MediaLibraryManager.loadEmbyEpisodes(store, target.source.substring(5), target);
                    } else {
                        eps = Collections.singletonList(target);
                    }
                } else {
                    eps = MediaLibraryManager.loadCloudEpisodes(store, target);
                }
                if (eps.isEmpty()) throw new IOException("未找到可播放的视频文件");
                runOnUiThread(() -> {
                    if (token != generation || isFinishing() || isDestroyed()) return;
                    selected = new ArrayList<>(eps);
                    activeRouteName = "原画直连";
                    currentRoutes.clear();
                    currentRoutes.put(activeRouteName, selected);
                    renderEpisodesStrip();
                    if (Ui.tv(this) && playHeroBtn != null) playHeroBtn.requestFocus();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (token != generation || isFinishing() || isDestroyed()) return;
                    state.setText("媒体库读取失败：" + e.getMessage());
                    episodeBox.addView(Ui.outline(this, "重新加载", this::load));
                });
            }
        });
    }

    /** 画质与片源优先级打分：存在「魔都4K超清」时永远排第一位，其次「最大1080P」，自动压低抢先版/TC枪版。 */
    private static int sourcePriority(Catalog.Item c) {
        if (c == null) return 0;
        String sn = (c.sourceName == null ? "" : c.sourceName) + " " + (c.source == null ? "" : c.source);
        String rm = (c.remarks == null ? "" : c.remarks).toLowerCase(Locale.ROOT);
        int score = 100;
        if (sn.contains("魔都") || sn.contains("mdzyapi")) score += 1000;
        else if (sn.contains("最大") || sn.contains("zuidapi")) score += 600;
        else if (sn.contains("极速") || sn.contains("豪华") || sn.contains("红牛") || sn.contains("光速") || sn.contains("金鹰") || sn.contains("速播")) score += 300;
        if (rm.contains("4k") || rm.contains("2160")) score += 200;
        else if (rm.contains("1080") || rm.contains("蓝光") || rm.contains("hd") || rm.contains("超清")) score += 80;
        if (rm.contains("抢先") || rm.contains("枪版") || rm.contains("tc") || rm.contains("ts") || rm.contains("cam")) score -= 180;
        return score;
    }

    private int resolveStatusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : Ui.dp(this, 28);
    }

    private void aggregateSourcesInPlace(int token, Catalog.Item target) {
        List<JSONObject> vodSources = new ArrayList<>();
        JSONArray all = store.array("sources");
        for (int i = 0; i < all.length(); i++) {
            JSONObject s = all.optJSONObject(i);
            if (s != null && "vod".equals(s.optString("type")) && s.optBoolean("enabled", true)) vodSources.add(s);
        }
        if (vodSources.isEmpty()) {
            state.setText("当前未启用点播源，请先到「我的 → 源管理」启用片源");
            return;
        }
        state.setText("正在聚合全网片源（0/" + vodSources.size() + "）…");
        final String wantedKey = Catalog.titleKey(target.title);
        final java.util.concurrent.atomic.AtomicInteger finished = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicBoolean firstLoaded = new java.util.concurrent.atomic.AtomicBoolean(false);
        final int totalSources = vodSources.size();

        for (JSONObject src : vodSources) {
            final String srcUrl = src.optString("url");
            final String srcName = src.optString("name", "片源");
            worker.execute(() -> {
                Catalog.Item matched = null;
                try {
                    String json = Net.get(MainActivity.cmsUrl(srcUrl, "videolist", "wd", target.title));
                    List<Catalog.Item> found = Catalog.search(json, srcUrl, srcName);
                    for (Catalog.Item cand : found) {
                        if (Catalog.titleKey(cand.title).equals(wantedKey)) { matched = cand; break; }
                    }
                    if (matched == null) {
                        for (Catalog.Item cand : found) {
                            String ck = Catalog.titleKey(cand.title);
                            if (ck.startsWith(wantedKey) || wantedKey.startsWith(ck)) { matched = cand; break; }
                        }
                    }
                } catch (Exception ignored) {}
                final Catalog.Item foundItem = matched;
                final int doneCount = finished.incrementAndGet();
                runOnUiThread(() -> {
                    if (token != aggregateGeneration || isFinishing() || isDestroyed()) return;
                    if (foundItem != null) {
                        if (foundItem.poster.isEmpty() && !item.poster.isEmpty()) foundItem.poster = item.poster;
                        if (foundItem.backdrop.isEmpty() && !item.backdrop.isEmpty()) foundItem.backdrop = item.backdrop;
                        if (!hasValidRating(foundItem.rating) && hasValidRating(item.rating)) foundItem.rating = item.rating;
                        if (foundItem.year.isEmpty() && !item.year.isEmpty()) foundItem.year = item.year;

                        // 按画质优先级插入排序（魔都4K永远稳居第 1 位！）
                        int newScore = sourcePriority(foundItem);
                        int insertPos = choices.size();
                        for (int k = 0; k < choices.size(); k++) {
                            if (newScore > sourcePriority(choices.get(k))) { insertPos = k; break; }
                        }
                        choices.add(insertPos, foundItem);
                        if (active >= insertPos) active++;
                        updateSourceDropdownLabel();

                        if (firstLoaded.compareAndSet(false, true)) {
                            active = insertPos;
                            item = Catalog.Item.from(foundItem.json());
                            item.title = Catalog.seriesTitle(item);
                            item.url = "";
                            updateHeroMeta(item);
                            load();
                            return;
                        } else if (!userPickedSource && insertPos == 0 && newScore >= 900) {
                            // 魔都 4K 超清稍后返回且用户尚未手动切源：自动切换为首选魔都 4K 源！
                            select(0);
                            return;
                        }
                    }
                    if (!firstLoaded.get()) {
                        if (doneCount < totalSources) {
                            state.setText("正在聚合全网片源（" + doneCount + "/" + totalSources + "）…");
                        } else {
                            state.setText("暂未在已启用的 " + totalSources + " 个片源中找到「" + target.title + "」");
                            LinearLayout retryRow = Ui.row(this);
                            retryRow.addView(Ui.outline(this, "重新聚合", this::load));
                            retryRow.addView(Ui.outline(this, "手动关键词搜索", this::searchOtherSources));
                            episodeBox.addView(retryRow);
                        }
                    }
                });
            });
        }
    }

    /** 横向 16:9 电影感剧集预览条（仿 Infuse 详情页底部的宽幅分集剧照卡片）。 */
    private void renderEpisodesStrip() {
        episodeBox.removeAllViews();
        if (selected.isEmpty()) {
            state.setText("暂无可播放剧集");
            return;
        }

        // 查找历史续播集数与进度
        int resumeAt = -1;
        long savedPos = 0;
        boolean hasHistory = false;
        outer:
        for (Catalog.Item recent : store.items("history")) {
            for (int n = 0; n < selected.size(); n++) {
                if (selected.get(n).url.equals(recent.url)) {
                    resumeAt = n;
                    savedPos = store.position(recent.url);
                    hasHistory = true;
                    break outer;
                }
            }
        }
        if (resumeAt < 0 && !hintEpisodeUrl.isEmpty()) {
            for (int n = 0; n < selected.size(); n++) {
                if (selected.get(n).url.equals(hintEpisodeUrl)) {
                    resumeAt = n;
                    savedPos = store.position(hintEpisodeUrl);
                    hasHistory = true;
                    break;
                }
            }
        }
        if (resumeAt < 0 && !hintEpisodeTitle.isEmpty()) {
            for (int n = 0; n < selected.size(); n++) {
                if (Catalog.episodeTitle(selected.get(n)).equals(hintEpisodeTitle)) {
                    resumeAt = n;
                    savedPos = store.position(selected.get(n).url);
                    hasHistory = true;
                    break;
                }
            }
        }
        if (resumeAt < 0) resumeAt = 0;
        resumeIndex = resumeAt;

        String epLabel = Catalog.episodeTitle(selected.get(resumeAt));
        if (epLabel.isEmpty()) epLabel = selected.size() <= 1 ? "正片" : ("第 " + (resumeAt + 1) + " 集");
        String posLabel = formatPos(savedPos);

        if (playPrimaryText != null && playSubText != null) {
            playPrimaryText.setText(hasHistory ? "继续观看" : "播放");
            String sub = epLabel;
            if (!posLabel.isEmpty()) sub += "  ·  " + posLabel;
            else if (!item.sourceName.isEmpty()) sub += "  ·  " + item.sourceName;
            playSubText.setText(sub);
        }

        state.setText(selected.size() <= 1 ? "正片" : ("选集  ·  共 " + selected.size() + " 集"));

        // 超长剧集（> 30 集）提供分段切换胶囊
        if (selected.size() > PAGE_SIZE) {
            LinearLayout rangeRow = Ui.row(this);
            for (int start = 0; start < selected.size(); start += PAGE_SIZE) {
                final int s = start;
                int end = Math.min(selected.size(), start + PAGE_SIZE);
                boolean activeRange = (pageStart == s);
                rangeRow.addView(Ui.chipOutline(this, (s + 1) + "-" + end + " 集", activeRange, () -> {
                    pageStart = s;
                    renderEpisodesStrip();
                }));
            }
            episodeBox.addView(Ui.hScroll(this, rangeRow));
            episodeBox.addView(Ui.gap(this, 8));
        }

        LinearLayout strip = Ui.row(this);
        strip.setClipChildren(false);
        strip.setClipToPadding(false);
        strip.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 24), Ui.dp(this, 10));
        int cardW = Ui.tv(this) ? 266 : 210;
        int endIdx = Math.min(selected.size(), pageStart + PAGE_SIZE);
        for (int n = pageStart; n < endIdx; n++) {
            final int idx = n;
            View epCard = buildEpisode16x9Card(selected.get(n), n, n == resumeAt, cardW, () -> play(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, cardW), -2);
            lp.setMargins(0, 0, Ui.dp(this, 14), 0);
            strip.addView(epCard, lp);
        }
        HorizontalScrollView hScroll = Ui.hScroll(this, strip);
        hScroll.setClipChildren(false);
        hScroll.setClipToPadding(false);
        episodeBox.addView(hScroll);
    }

    /** 仿 EplayerX / Infuse 16:9 纯净无边框阴影剧集预览卡（去除外层透明框，与外部海报墙完全统一）。 */
    private View buildEpisode16x9Card(Catalog.Item ep, int idx, boolean isCurrent, int widthDp, Runnable onClick) {
        LinearLayout card = Ui.column(this);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setBackground(null);
        card.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 4));
        Ui.focusable(card, this);
        card.setClickable(true);
        card.setOnClickListener(v -> onClick.run());

        int hPx = Ui.dp(this, widthDp * 9 / 16);
        FrameLayout thumbBox = new FrameLayout(this);
        Ui.clipRound(thumbBox, 12);
        if (Build.VERSION.SDK_INT >= 21) thumbBox.setElevation(Ui.dp(this, 10));
        thumbBox.setBackgroundColor(0xFF151924);

        MediaScraper.EpisodeMeta tmdbEp = tmdbEpisodes.get(idx + 1);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String pic = (tmdbEp != null && !tmdbEp.stillUrl.isEmpty()) ? tmdbEp.stillUrl
                : (!ep.poster.isEmpty() && !ep.poster.equals(item.poster) ? ep.poster
                : (!item.backdrop.isEmpty() ? item.backdrop : item.poster));
        if (!pic.isEmpty()) Images.load(this, pic, img);
        thumbBox.addView(img, new FrameLayout.LayoutParams(-1, -1));

        // 底部微暗渐变，保证角标清晰
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xB8090B10, 0x22090B10, 0x00090B10}));
        thumbBox.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        // 左下角集数/正在看标识
        String epTag = Catalog.episodeTitle(ep);
        if (epTag.isEmpty()) epTag = "第 " + (idx + 1) + " 集";
        TextView badge = Ui.label(this, isCurrent ? ("▶ " + epTag) : epTag, 11, isCurrent ? Ui.ON_WHITE : 0xFFF5F5F7);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setBackground(Ui.rounded(this, isCurrent ? 0xF2FFFFFF : 0xB8090B10, 0, 0, 999));
        badge.setPadding(Ui.dp(this, 9), Ui.dp(this, 2), Ui.dp(this, 9), Ui.dp(this, 2));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        blp.setMargins(Ui.dp(this, 8), 0, 0, Ui.dp(this, 8));
        thumbBox.addView(badge, blp);

        // 右下角观看进度或本集时长
        long pos = store.position(ep.url);
        String rightTag = pos > 0 ? formatPos(pos) : (tmdbEp != null && tmdbEp.runtime > 0 ? (tmdbEp.runtime + " 分钟") : "");
        if (!rightTag.isEmpty()) {
            TextView posTag = Ui.label(this, rightTag, 10, 0xE6FFFFFF);
            posTag.setBackground(Ui.rounded(this, 0xB8090B10, 0, 0, 999));
            posTag.setPadding(Ui.dp(this, 7), Ui.dp(this, 2), Ui.dp(this, 7), Ui.dp(this, 2));
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            plp.setMargins(0, 0, Ui.dp(this, 8), Ui.dp(this, 8));
            thumbBox.addView(posTag, plp);
        }

        // 仅聚焦时浮现柔和白光晕，常态零边框
        View rim = new View(this);
        StateListDrawable fg = new StateListDrawable();
        GradientDrawable fRim = new GradientDrawable();
        fRim.setColor(0x00000000);
        fRim.setCornerRadius(Ui.dp(this, 12));
        fRim.setStroke(Ui.dp(this, 2), 0xE6FFFFFF);
        fg.addState(new int[]{android.R.attr.state_focused}, fRim);
        fg.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0x00000000));
        rim.setBackground(fg);
        rim.setDuplicateParentStateEnabled(true);
        thumbBox.setDuplicateParentStateEnabled(true);
        thumbBox.addView(rim, new FrameLayout.LayoutParams(-1, -1));

        card.addView(thumbBox, new LinearLayout.LayoutParams(-1, hPx));

        // 标题（优先 TMDB 真实分集名，如「范闲脱胎换骨」）+ 两行单集简介
        String cardTitle = (tmdbEp != null && !tmdbEp.name.isEmpty()) ? tmdbEp.name : epTag;
        TextView t = Ui.label(this, cardTitle, 14, 0xFFF5F5F7);
        t.setTypeface(null, Typeface.BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), 0);
        card.addView(t);

        String epDesc = (tmdbEp != null && !tmdbEp.overview.isEmpty()) ? tmdbEp.overview
                : (!ep.summary.isEmpty() ? ep.summary
                : (!ep.remarks.isEmpty() ? ep.remarks
                : (item.sourceName.isEmpty() ? "高清直连播放" : (item.sourceName + " · 高清直连"))));
        TextView sub = Ui.label(this, epDesc, 11, Ui.MUTED);
        sub.setMaxLines(2);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(Ui.dp(this, 4), Ui.dp(this, 3), Ui.dp(this, 4), 0);
        card.addView(sub);

        card.setOnFocusChangeListener((v, focused) -> {
            if (Ui.tv(this)) {
                Ui.focusLift(v, focused, 1.06f);
                if (Build.VERSION.SDK_INT >= 21) thumbBox.setElevation(Ui.dp(this, focused ? 22 : 10));
            }
        });
        return card;
    }

    private void play(int at) {
        if (selected.isEmpty()) return;
        int safe = Math.max(0, Math.min(at, selected.size() - 1));
        for (int epIdx = 0; epIdx < selected.size(); epIdx++) {
            Catalog.Item episode = selected.get(epIdx);
            episode.source = item.source;
            episode.sourceName = item.sourceName;
            if (episode.poster.isEmpty()) episode.poster = item.poster;
            if (episode.backdrop.isEmpty()) episode.backdrop = item.backdrop;
            if (episode.logo.isEmpty()) episode.logo = item.logo;
            if (episode.vodId.isEmpty()) episode.vodId = item.vodId;
            if (episode.seriesId.isEmpty()) episode.seriesId = !item.seriesId.isEmpty() ? item.seriesId : item.vodId;
            if (episode.group.isEmpty()) episode.group = item.group;
            if (episode.year.isEmpty()) episode.year = item.year;
            if (episode.category.isEmpty()) episode.category = item.category;
            if (episode.tmdbId.isEmpty()) episode.tmdbId = item.tmdbId;
            episode.backupUrls.clear();
            String epName = Catalog.episodeTitle(episode);
            for (List<Catalog.Item> routeList : currentRoutes.values()) {
                if (routeList == selected || routeList.isEmpty()) continue;
                Catalog.Item alt = null;
                for (Catalog.Item cand : routeList) {
                    if (!epName.isEmpty() && epName.equals(Catalog.episodeTitle(cand))) { alt = cand; break; }
                }
                if (alt == null && epIdx < routeList.size()) alt = routeList.get(epIdx);
                if (alt != null && !alt.url.isEmpty() && !alt.url.equals(episode.url) && !episode.backupUrls.contains(alt.url)) {
                    episode.backupUrls.add(alt.url);
                }
            }
        }
        List<Catalog.Item> fallback = new ArrayList<>();
        for (Catalog.Item c : choices) {
            if (c != null && !c.source.isEmpty() && !c.source.equals(item.source)) fallback.add(c);
        }
        Playback.open(this, selected, safe, fallback);
    }

    private boolean isFavorited() {
        if (store.favorite(item)) return true;
        if (!hintEpisodeUrl.isEmpty()) {
            Catalog.Item probe = Catalog.Item.from(item.json());
            probe.url = hintEpisodeUrl;
            probe.vodId = "";
            return store.favorite(probe);
        }
        return false;
    }

    private void updateFavoriteIcon() {
        if (favoriteBtn == null) return;
        boolean fav = isFavorited();
        favoriteBtn.setContentDescription(fav ? "已收藏（点击取消）" : "加入收藏");
        Object t = favoriteBtn.getTag();
        if (t instanceof NavIcon) {
            ((NavIcon) t).setColor(favoriteBtn.isFocused() ? Ui.ON_WHITE : (fav ? Ui.RATING : 0xFFF5F5F7));
        }
    }

    private void toggleFavorite() {
        if (!hintEpisodeUrl.isEmpty()) {
            Catalog.Item legacy = Catalog.Item.from(item.json());
            legacy.url = hintEpisodeUrl;
            legacy.vodId = "";
            if (store.favorite(legacy) && !store.favorite(item)) {
                store.toggleFavorite(legacy);
                updateFavoriteIcon();
                Ui.toast(this, "已取消收藏");
                return;
            }
        }
        store.toggleFavorite(item);
        boolean fav = store.favorite(item);
        updateFavoriteIcon();
        Ui.toast(this, fav ? "已加入收藏" : "已取消收藏");
    }

    private void showFullSummary(String title, String summary) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        TextView tv = Ui.label(this, summary, 14, Ui.TEXT);
        tv.setLineSpacing(Ui.dp(this, 5), 1);
        sv.addView(tv);
        UiDialog.custom(this, title + " · 完整简介", sv, null, null);
    }

    private static boolean hasValidRating(String r) {
        if (r == null || r.trim().isEmpty()) return false;
        try { return Float.parseFloat(r.trim()) > 0.05f; } catch (Exception e) { return false; }
    }

    private static String formatPos(long ms) {
        if (ms <= 0) return "";
        long sec = ms / 1000;
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private void searchOtherSources() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("searchTitle", item.title);
        startActivity(intent);
        finish();
    }

    private void goHome() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    @Override protected void onPause() {
        if (scroll != null) savedScroll = scroll.getScrollY();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        updateFavoriteIcon();
        if (!selected.isEmpty()) renderEpisodesStrip();
        if (scroll != null && savedScroll > 0) scroll.post(() -> scroll.scrollTo(0, savedScroll));
    }

    @Override protected void onDestroy() {
        clockHandler.removeCallbacks(clockTick);
        worker.shutdownNow();
        super.onDestroy();
    }
}
