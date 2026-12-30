package com.wangshaojie.libretv;

import android.app.*;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultAllocator;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;
import org.json.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/**
 * BestBox 影院级沉浸播放器 —— Google TV / Material Design 3 风格。
 *
 * 核心能力与修复：
 *   1. 修复返回键后台残留问题：按返回键立即同步停止并释放 ExoPlayer，绝不留在后台继续播放，
 *      也无需反复按返回键才能退出。
 *   2. 播放源超时/错误自动切源：内置连接与缓冲超时看门狗（直播 9s / 点播 13s），
 *      自动依次切换当前条目备用线路 → 跨片源（点播）或下一可用频道（直播）。
 *   3. Google TV Material 3 影院控制浮层：四色缓冲环、实时分辨率徽标（4K/1080P）、
 *      IPv6 徽标、全圆角胶囊操作条与线路一键切换。
 */
@androidx.media3.common.util.UnstableApi
public final class PlayerActivity extends Activity {
    private ExoPlayer player;
    private PlayerView video;
    private Store store;
    private final List<Catalog.Item> items = new ArrayList<>();
    private final List<Catalog.Item> fallbackChoices = new ArrayList<>();
    private int index;

    // 当前条目的多线路备援状态
    private List<String> currentRoutes = new ArrayList<>();
    private int currentRouteIndex = 0;
    private int fallbackSourceCursor = 0;
    private int liveChannelRetryPass = 0;
    private static final int MAX_LIVE_RETRY_PASSES = 1;
    private int consecutiveLiveAutoSkips = 0;
    private static final int MAX_LIVE_AUTO_SKIPS = 5;

    // 超时看门狗
    private static final long LIVE_CONNECT_TIMEOUT_MS = 9000L;
    private static final long VOD_CONNECT_TIMEOUT_MS = 13000L;
    private static final long LIVE_STALL_TIMEOUT_MS = 11000L;
    private static final long VOD_STALL_TIMEOUT_MS = 16000L;
    private long loadStartedAt = 0L;
    private long stallStartedAt = 0L;
    private int loadGeneration = 0;
    private volatile boolean exiting = false;

    private final ExecutorService failoverPool = Executors.newSingleThreadExecutor();
    private Future<?> failoverFuture;

    private FrameLayout root, popoverOverlay;
    private LinearLayout titleBar, panel, metaPillRow, popoverCard;
    private View popoverAnchor;
    private long pendingSeekTargetMs = -1L, pendingSeekAtMs = 0L;
    private TextView title, wallClock, status, osd, clock, failoverBanner, focusCaption;
    private TextView livePill, ipv6Pill, routePill, qualityPill, hdrPill, codecPill, audioPill;
    private SeekBar seek;
    private View playButton, prevButton, nextButton, rewindBtn, forwardBtn, listButton, audioButton, subtitleButton, routeButton, settingsButton;
    private Button speedButton, favButton;
    private View retryButton, lineButton, titleBack, fullscreenButton;
    private LinearLayout tvProgRow, tvButtonRow, liveBadgeRow;
    private TextView liveBadgeText, tvTip, remainClock;
    private final List<View> tvButtons = new ArrayList<>();
    private String detectedTechInfo = "";
    private float detectedFps = 0f;

    private long durationMs;
    private long resume;
    private boolean autoplay = true;
    private boolean panelOn, titleOn, osdOn, locked, dragging, fullscreen;
    private float playbackSpeed = 1f;
    private boolean connecting, buffering;
    private long lastPosition = -1L;

    private View bufferView;
    private TextView bufferLabel;
    private static final long BUFFER_HINT_DELAY = 750L;
    private final BufferHint bufferHint = new BufferHint(BUFFER_HINT_DELAY);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private static final long PANEL_IDLE_MS = 4200L, TV_PANEL_IDLE_MS = 7500L;
    private final Runnable hideTitleTask = () -> { if (!panelOn) hideTitle(); };
    private final Runnable hidePanelTask = () -> hidePanel(320);
    private final Runnable hideOsdTask = () -> {
        osdOn = false;
        Ui.fade(osd, 0f, 240, () -> { if (!osdOn) osd.setVisibility(View.GONE); });
    };
    private final Runnable hideFailoverBannerTask = () -> {
        if (failoverBanner != null) {
            Ui.fade(failoverBanner, 0f, 260, () -> failoverBanner.setVisibility(View.GONE));
        }
    };
    private final Runnable tickTask = new Runnable() {
        @Override public void run() {
            if (exiting) return;
            refreshProgress();
            ui.postDelayed(this, 400);
        }
    };

    // 手机/平板触控手势（横向快进快退 + 左侧上下滑动亮度 + 右侧上下滑动音量）
    private static final int GESTURE_NONE = 0, GESTURE_SEEK = 1, GESTURE_BRIGHTNESS = 2, GESTURE_VOLUME = 3;
    private float touchDownX, touchDownY;
    private long touchDownAt, lastTapAt;
    private int touchGesture = GESTURE_NONE;
    private long scrubBase;
    private float brightnessStart = 0.5f;
    private int volumeStart = 0, volumeMax = 15;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        // TV 与手机默认全屏横屏播放（TV 绝不启用手机态 fullscreen 竖屏切换标记）
        if (Ui.tv(this)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            fullscreen = false;
        } else if (!Ui.tablet(this)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            fullscreen = true;
        }
        try {
            String file = getIntent().getStringExtra("playlistFile");
            JSONArray a = new JSONArray(file == null ? getIntent().getStringExtra("items") : Playback.read(this, file));
            for (int n = 0; n < a.length(); n++) items.add(Catalog.Item.from(a.getJSONObject(n)));
            index = Math.max(0, Math.min(items.size() - 1, getIntent().getIntExtra("index", 0)));
            if (items.isEmpty()) throw new Exception("empty");
        } catch (Exception e) {
            finish();
            return;
        }
        // 读取点播跨源备援列表
        try {
            String fbFile = getIntent().getStringExtra("fallbackFile");
            if (fbFile != null && !fbFile.isEmpty()) {
                JSONArray fb = new JSONArray(Playback.read(this, fbFile));
                for (int n = 0; n < fb.length(); n++) {
                    if (fb.optJSONObject(n) != null) fallbackChoices.add(Catalog.Item.from(fb.optJSONObject(n)));
                }
            }
        } catch (Exception ignored) {}

        resume = Math.max(store.position(items.get(index).url), items.get(index).resumeMs);
        build();
        setContentView(root);
        immersive();
        ui.postDelayed(bufferWatch, 400);
    }

    private void build() {
        root = new FrameLayout(this);
        root.setFocusableInTouchMode(true);
        Ui.insetDark(this, root);
        root.setPadding(0, 0, 0, 0);
        root.setOnApplyWindowInsetsListener((v, insets) -> { v.setPadding(0, 0, 0, 0); return insets; });
        root.setBackground(new ColorDrawable(0xFF080A0F));

        video = new PlayerView(this);
        video.setUseController(false);
        video.setBackgroundColor(Color.BLACK);
        video.setFocusable(false);
        video.setOnTouchListener(this::onVideoTouch);
        // 应用持久化的 Infuse 字幕样式（大小 / 颜色 / 阴影）
        applySubtitleStyle();
        root.addView(video, new FrameLayout.LayoutParams(-1, -1));

        // 中央 OSD 胶囊（快进快退 / 音量 / 播放位置预览）
        osd = Ui.text(this, "", 16);
        osd.setTypeface(null, Typeface.BOLD);
        osd.setGravity(Gravity.CENTER);
        osd.setBackground(Ui.glassRect(this, 0xD8141822, 0xCC0C0F18, 0x3CFFFFFF, 1, 999));
        osd.setPadding(Ui.dp(this, 24), Ui.dp(this, 10), Ui.dp(this, 24), Ui.dp(this, 10));
        osd.setTextColor(0xFFF8FAFC);
        osd.setVisibility(View.GONE);
        root.addView(osd, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // 顶部居中自动切源通知胶囊
        failoverBanner = Ui.label(this, "", 13, 0xFFF1F3F4);
        failoverBanner.setTypeface(null, Typeface.BOLD);
        failoverBanner.setBackground(Ui.glassRect(this, 0xD8182235, 0xCC101624, Ui.ACCENT_LIGHT, 1, 999));
        failoverBanner.setPadding(Ui.dp(this, 20), Ui.dp(this, 9), Ui.dp(this, 20), Ui.dp(this, 9));
        failoverBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        fbLp.topMargin = Ui.dp(this, Ui.tv(this) ? 24 : 16);
        root.addView(failoverBanner, fbLp);

        // 中央极简纯白缓冲浮层
        bufferView = buildBufferView();
        root.addView(bufferView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        bufferView.setVisibility(View.GONE);

        // 顶栏：Infuse 极简影院渐变顶栏（无厚重外框，全屏呼吸感）
        titleBar = buildTitleBar();
        root.addView(titleBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        titleBar.setVisibility(View.GONE);

        // 底栏：Infuse 极简影院时间轴 + 圆形磨砂玻璃图标栏
        panel = buildPanel();
        root.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        panel.setVisibility(View.GONE);

        // 锚定在右下角图标正上方的 Infuse 磨砂玻璃气泡弹窗层
        popoverOverlay = new FrameLayout(this);
        popoverOverlay.setVisibility(View.GONE);
        popoverOverlay.setOnClickListener(v -> dismissPopover());
        root.addView(popoverOverlay, new FrameLayout.LayoutParams(-1, -1));
    }

    private View buildBufferView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(Ui.glassRect(this, 0xD81B2130, 0xCC111520, 0x3CFFFFFF, 1, 24));
        box.setPadding(Ui.dp(this, 28), Ui.dp(this, 20), Ui.dp(this, 28), Ui.dp(this, 18));

        View ring = new View(this);
        ring.setBackground(new Ui.RingDrawable(Ui.ACCENT_LIGHT, Ui.dp(this, 4)));
        int size = Ui.dp(this, 44);
        box.addView(ring, new LinearLayout.LayoutParams(size, size));

        bufferLabel = Ui.text(this, "正在连接…", 13);
        bufferLabel.setTextColor(0xFFE8EAED);
        bufferLabel.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(-2, -2);
        labelLp.topMargin = Ui.dp(this, 10);
        box.addView(bufferLabel, labelLp);

        android.animation.ObjectAnimator spin = android.animation.ObjectAnimator.ofFloat(ring, "rotation", 0f, 360f);
        spin.setDuration(950);
        spin.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
        spin.setRepeatMode(android.animation.ObjectAnimator.RESTART);
        spin.start();
        return box;
    }

    // ================= Infuse 极简影院顶栏（无厚重圆角盒，柔光渐变直浮画面上方） =================

    private LinearLayout buildTitleBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xCC000000, 0x66000000, 0x00000000});
        bar.setBackground(grad);
        if (Ui.tv(this)) {
            bar.setPadding(Ui.dp(this, 44), Ui.dp(this, 26), Ui.dp(this, 44), Ui.dp(this, 38));
        } else {
            bar.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 22));
        }

        titleBack = infuseCircle("back", "退出播放", this::exitPlayback, Ui.tv(this) ? 42 : 38, false);
        bar.addView(titleBack);

        LinearLayout info = Ui.column(this);
        title = Ui.label(this, "", Ui.tv(this) ? 23 : 17, 0xFFFFFFFF);
        title.setTypeface(null, Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setShadowLayer(6f, 0f, 2f, 0x99000000);
        info.addView(title);

        metaPillRow = Ui.row(this);
        metaPillRow.setPadding(0, Ui.dp(this, 6), 0, 0);

        livePill = makeMetaChip("● LIVE", 0xFFFFFFFF, Ui.GOOGLE_RED);
        ipv6Pill = makeMetaChip("IPv4 HD", 0xFF7CE8A0, 0x4030D158);
        qualityPill = makeMetaChip("", 0xFFFFFFFF, 0x44FFFFFF);
        hdrPill = makeMetaChip("", 0xFFFFFFFF, 0xCC7B2CBF); // Dolby Vision / HDR10 标志色
        codecPill = makeMetaChip("", 0xE6F5F5F7, 0x2EFFFFFF);
        audioPill = makeMetaChip("", 0xE6F5F5F7, 0x2EFFFFFF);
        routePill = makeMetaChip("", 0xD9F5F5F7, 0x28FFFFFF);
        metaPillRow.addView(livePill);
        metaPillRow.addView(ipv6Pill);
        metaPillRow.addView(qualityPill);
        metaPillRow.addView(hdrPill);
        metaPillRow.addView(codecPill);
        metaPillRow.addView(audioPill);
        metaPillRow.addView(routePill);
        info.addView(metaPillRow);

        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1);
        infoLp.setMargins(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        bar.addView(info, infoLp);

        if (Ui.tv(this)) {
            wallClock = Ui.label(this, nowTime(), 16, 0xE6FFFFFF);
            wallClock.setTypeface(null, Typeface.BOLD);
            wallClock.setShadowLayer(4f, 0f, 1f, 0x99000000);
            bar.addView(wallClock);
        }
        return bar;
    }

    private TextView makeMetaChip(String text, int textColor, int bgColor) {
        TextView t = Ui.label(this, text, 11, textColor);
        t.setTypeface(null, Typeface.BOLD);
        t.setBackground(Ui.rounded(this, bgColor, 0, 0, 999));
        t.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 10), Ui.dp(this, 2));
        t.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, Ui.dp(this, 8), 0);
        t.setLayoutParams(lp);
        t.setVisibility(View.GONE);
        return t;
    }

    private static String nowTime() {
        return new java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
    }

    // ================= Infuse 极简影院底栏（柔光渐变 + 纤细纯白时间轴 + 轻盈圆形玻璃按钮） =================

    private LinearLayout buildPanel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xDB000000, 0x8A000000, 0x00000000});
        box.setBackground(grad);
        if (Ui.tv(this)) {
            box.setPadding(Ui.dp(this, 48), Ui.dp(this, 42), Ui.dp(this, 48), Ui.dp(this, 24));
        } else {
            box.setPadding(Ui.dp(this, 14), Ui.dp(this, 22), Ui.dp(this, 14), Ui.dp(this, 14));
        }

        status = Ui.label(this, "", 13, 0xFFF5F5F7);
        status.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 8));
        status.setVisibility(View.GONE);
        box.addView(status);

        if (Ui.tv(this)) buildTvPanel(box);
        else buildPhonePanel(box);
        return box;
    }

    private void buildPhonePanel(LinearLayout box) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        clock = Ui.text(this, "00:00", 12);
        clock.setTextColor(0xD9F1F3F4);
        bar.addView(clock);

        seek = new SeekBar(this);
        seek.setMax(10000);
        seek.setProgressDrawable(progressDrawable());
        seek.setThumb(thumbDrawable(false));
        seek.setKeyProgressIncrement(100);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int value, boolean fromUser) { if (fromUser) clock.setText(fmt(toMs(value))); }
            @Override public void onStartTrackingTouch(SeekBar sb) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { dragging = false; if (player != null && durationMs > 0) player.seekTo(toMs(sb.getProgress())); }
        });
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 34), 1);
        seekLp.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        bar.addView(seek, seekLp);

        TextView total = Ui.text(this, "00:00", 12);
        total.setTextColor(0x99F1F3F4);
        total.setTag("total");
        bar.addView(total);
        box.addView(bar);

        LinearLayout icons = new LinearLayout(this);
        icons.setOrientation(LinearLayout.HORIZONTAL);
        icons.setGravity(Gravity.CENTER_VERTICAL);
        playButton = circleIcon("play", "播放", this::togglePlay, 42);
        icons.addView(playButton);
        icons.addView(circleIcon("list", "选集", this::pickEpisode, 42));
        icons.addView(circleIcon("route", "换线路", this::pickRoute, 42));
        icons.addView(circleIcon("speed", "倍速", this::pickSpeed, 42));
        icons.addView(circleIcon("aspect", "画面比例", this::pickRatio, 42));
        icons.addView(circleIcon("star", "收藏", this::toggleFavorite, 42));
        addErrorActions(icons);
        icons.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        fullscreenButton = circleIcon("fullscreen", "全屏", this::toggleFullscreen, 42);
        icons.addView(fullscreenButton);
        box.addView(icons);
    }

    private void addErrorActions(LinearLayout row) {
        retryButton = Ui.tv(this) ? googlePill("retry", "重试", false, this::manualRetry) : circleIcon("retry", "重试", this::manualRetry, 42);
        retryButton.setVisibility(View.GONE);
        row.addView(retryButton);
        lineButton = Ui.tv(this) ? googlePill("swap", "切换源", false, this::pickRoute) : circleIcon("swap", "切换源", this::pickRoute, 42);
        lineButton.setVisibility(View.GONE);
        row.addView(lineButton);
    }

    private void showErrorActions() {
        if (retryButton != null) retryButton.setVisibility(View.VISIBLE);
        if (lineButton != null) lineButton.setVisibility(View.VISIBLE);
    }

    private void hideErrorActions() {
        if (retryButton != null) retryButton.setVisibility(View.GONE);
        if (lineButton != null) lineButton.setVisibility(View.GONE);
    }

    private void buildTvPanel(LinearLayout box) {
        // 直播状态细条（Infuse 风格红点 + 频道信息）
        liveBadgeRow = new LinearLayout(this);
        liveBadgeRow.setOrientation(LinearLayout.HORIZONTAL);
        liveBadgeRow.setGravity(Gravity.CENTER_VERTICAL);
        liveBadgeRow.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 14));

        TextView dot = Ui.label(this, "● LIVE", 11, 0xFFFFFFFF);
        dot.setTypeface(null, Typeface.BOLD);
        dot.setBackground(Ui.rounded(this, Ui.GOOGLE_RED, 0, 0, 999));
        dot.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
        liveBadgeRow.addView(dot);

        liveBadgeText = Ui.label(this, "", 14, 0xE6FFFFFF);
        liveBadgeText.setPadding(Ui.dp(this, 12), 0, 0, 0);
        liveBadgeText.setShadowLayer(4f, 0f, 1f, 0x88000000);
        liveBadgeRow.addView(liveBadgeText);
        liveBadgeRow.setVisibility(View.GONE);
        box.addView(liveBadgeRow);

        // Infuse 标志性全宽纤细纯白进度条 + 下方左右时间戳（左侧已播 / 右侧剩余）
        LinearLayout progWrap = Ui.column(this);
        tvProgRow = progWrap;

        seek = new SeekBar(this);
        seek.setMax(10000);
        seek.setProgressDrawable(progressDrawable());
        seek.setThumb(thumbDrawable(false));
        seek.setKeyProgressIncrement(100);
        seek.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int value, boolean fromUser) {
                if (fromUser) {
                    long p = toMs(value);
                    clock.setText(fmt(p));
                    if (remainClock != null && durationMs > 0) remainClock.setText("-" + fmt(Math.max(0, durationMs - p)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { dragging = false; if (player != null && durationMs > 0) player.seekTo(toMs(sb.getProgress())); }
        });
        Ui.focusable(seek, this);
        seek.setOnKeyListener((v, keyCode, ev) -> keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT);
        seek.setOnFocusChangeListener((v, focused) -> {
            try { ((SeekBar) v).setThumb(thumbDrawable(focused)); } catch (Throwable ignore) {}
            if (focused && focusCaption != null) focusCaption.setText("左右键快进 / 快退（长按加速）");
        });
        progWrap.addView(seek, new LinearLayout.LayoutParams(-1, Ui.dp(this, 26)));

        focusCaption = Ui.label(this, "", 12, 0xCCFFFFFF);
        focusCaption.setTypeface(null, Typeface.BOLD);
        focusCaption.setGravity(Gravity.CENTER);
        focusCaption.setSingleLine(true);
        focusCaption.setEllipsize(TextUtils.TruncateAt.END);
        focusCaption.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);

        LinearLayout timeRow = Ui.row(this);
        timeRow.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), 0);
        clock = Ui.label(this, "00:00", 13, 0xE6FFFFFF);
        clock.setTypeface(null, Typeface.BOLD);
        timeRow.addView(clock);
        timeRow.addView(focusCaption, new LinearLayout.LayoutParams(0, -2, 1));
        remainClock = Ui.label(this, "00:00", 13, 0xB3FFFFFF);
        remainClock.setTag("total");
        timeRow.addView(remainClock);
        progWrap.addView(timeRow);
        box.addView(progWrap);
        box.addView(Ui.gap(this, 14));

        // Infuse 轻盈圆形图标控制栏：左侧传输控制 + 弹性留白 + 右侧抽屉快捷圆键
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        tvButtonRow = bar;

        prevButton = infuseCircle("prev", "上一集", () -> change(-1), 44, false);
        bar.addView(prevButton);
        rewindBtn = infuseCircle("rewind10", "快退 10 秒", () -> seekBy(-10000), 44, false);
        bar.addView(rewindBtn);
        playButton = infuseCircle("play", "暂停 / 播放", this::togglePlay, 54, true);
        bar.addView(playButton);
        forwardBtn = infuseCircle("forward10", "快进 10 秒", () -> seekBy(10000), 44, false);
        bar.addView(forwardBtn);
        nextButton = infuseCircle("next", "下一集", () -> change(1), 44, false);
        bar.addView(nextButton);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        listButton = infuseCircle("list", "选集", this::pickEpisode, 44, false);
        bar.addView(listButton);
        audioButton = infuseCircle("audio", "音轨选择", this::pickAudioTrack, 44, false);
        bar.addView(audioButton);
        subtitleButton = infuseCircle("subtitle", "字幕设置", this::pickSubtitleTrack, 44, false);
        bar.addView(subtitleButton);
        routeButton = infuseCircle("route", "切换线路 / 片源", this::pickRoute, 44, false);
        bar.addView(routeButton);
        settingsButton = infuseCircle("settings", "播放设置（倍速 / 画面 / 收藏）", this::openInfuseSettings, 44, false);
        bar.addView(settingsButton);
        addErrorActions(bar);
        box.addView(bar);

        tvTip = Ui.label(this, "", 11, 0x80FFFFFF);
        tvTip.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), 0, 0);
        box.addView(tvTip);

        tvButtons.clear();
        for (int n = 0; n < bar.getChildCount(); n++) {
            View child = bar.getChildAt(n);
            if (child instanceof Button || child instanceof ImageButton) tvButtons.add(child);
        }
    }

    /** Infuse 风格极简圆形玻璃图标按钮：改用原生 ImageButton + ScaleType.CENTER + OVAL 背景，图标 100% 像素级居中、聚焦永不消失！ */
    private ImageButton infuseCircle(String key, String tipLabel, Runnable run, int sizeDp, boolean hero) {
        ImageButton b = new ImageButton(this);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setPadding(0, 0, 0, 0);
        int sizePx = Ui.dp(this, sizeDp);
        int iconDp = hero ? 24 : 20;
        int iconPx = Ui.dp(this, iconDp);
        final NavIcon icon = new NavIcon(key, iconPx, 0xFFF5F5F7);
        b.setImageDrawable(icon);
        b.setTag(icon);

        GradientDrawable focusedCircle = new GradientDrawable();
        focusedCircle.setShape(GradientDrawable.OVAL);
        focusedCircle.setColor(0xFFFFFFFF);
        GradientDrawable pressedCircle = new GradientDrawable();
        pressedCircle.setShape(GradientDrawable.OVAL);
        pressedCircle.setColor(0xFFD8DEE9);
        GradientDrawable restCircle = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{hero ? 0x44FFFFFF : 0x26FFFFFF, hero ? 0x28FFFFFF : 0x14FFFFFF});
        restCircle.setShape(GradientDrawable.OVAL);
        restCircle.setStroke(Ui.dp(this, 1), hero ? 0x60FFFFFF : 0x34FFFFFF);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, focusedCircle);
        bg.addState(new int[]{android.R.attr.state_pressed}, pressedCircle);
        bg.addState(new int[]{}, restCircle);
        b.setBackground(bg);
        b.setContentDescription(tipLabel);
        Ui.focusable(b, this);
        b.setOnClickListener(v -> run.run());
        b.setOnFocusChangeListener((v, focused) -> {
            Object tag = v.getTag();
            if (tag instanceof NavIcon) {
                ((NavIcon) tag).setColor(focused ? 0xFF0A0C12 : 0xFFF5F5F7);
                v.invalidate();
            }
            if (focused && focusCaption != null && v.getContentDescription() != null) {
                focusCaption.setText(v.getContentDescription().toString());
            }
            if (Ui.tv(this)) Ui.scale(v, focused ? 1.08f : 1f);
        });
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sizePx, sizePx);
        lp.setMargins(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        b.setLayoutParams(lp);
        return b;
    }

    /** Apple TV+ 液态玻璃胶囊按钮：常态磨砂玻璃半透 + 1dp 高光边，聚焦统一反转为纯净亮白配深炭黑字。 */
    private Button googlePill(String key, String label, boolean primaryHero, Runnable run) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(13);
        b.setSingleLine(true);
        b.setTypeface(null, Typeface.BOLD);
        b.setMinHeight(Ui.dp(this, 44));
        b.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 18), 0);

        int restText = 0xFFF5F5F7;
        int focusText = 0xFF0A0C12;
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_pressed}, {-android.R.attr.state_focused}},
                new int[]{focusText, focusText, restText}));

        final NavIcon icon = new NavIcon(key, Ui.dp(this, 18), restText);
        icon.setBounds(0, 0, Ui.dp(this, 18), Ui.dp(this, 18));
        b.setCompoundDrawables(icon, null, null, null);
        b.setCompoundDrawablePadding(Ui.dp(this, 7));
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setTag(icon);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0, 0, 999));
        bg.addState(new int[]{android.R.attr.state_pressed}, Ui.rounded(this, 0xFFD8DEE9, 0, 0, 999));
        bg.addState(new int[]{}, Ui.glassRect(this, primaryHero ? 0x3CFFFFFF : 0x26FFFFFF, primaryHero ? 0x24FFFFFF : 0x14FFFFFF, 0x40FFFFFF, 1, 999));
        b.setBackground(bg);
        b.setContentDescription(label);
        Ui.focusable(b, this);
        b.setOnClickListener(v -> run.run());
        b.setOnFocusChangeListener((v, focused) -> {
            Object tag = v.getTag();
            if (tag instanceof NavIcon) ((NavIcon) tag).setColor(focused ? focusText : restText);
            if (Ui.tv(this)) Ui.scale(v, focused ? 1.055f : 1f);
        });
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
        lp.setMargins(Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2));
        b.setLayoutParams(lp);
        return b;
    }

    private ImageButton circleIcon(String key, String label, Runnable run, int sizeDp) {
        ImageButton b = new ImageButton(this);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setPadding(0, 0, 0, 0);
        final NavIcon icon = new NavIcon(key, Ui.dp(this, 20), 0xFFF5F5F7);
        b.setImageDrawable(icon);
        b.setTag(icon);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0, 0, 999));
        bg.addState(new int[]{android.R.attr.state_pressed}, Ui.rounded(this, 0xFFD8DEE9, 0, 0, 999));
        bg.addState(new int[]{}, Ui.glassRect(this, 0x2AFFFFFF, 0x14FFFFFF, 0x3CFFFFFF, 1, 999));
        b.setBackground(bg);
        b.setContentDescription(label);
        Ui.focusable(b, this);
        b.setOnClickListener(v -> run.run());
        b.setOnFocusChangeListener((v, focused) -> {
            Object tag = v.getTag();
            if (tag instanceof NavIcon) {
                ((NavIcon) tag).setColor(focused ? 0xFF0A0C12 : 0xFFF5F5F7);
                v.invalidate();
            }
            if (Ui.tv(this)) Ui.scale(v, focused ? 1.06f : 1f);
        });
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, sizeDp), Ui.dp(this, sizeDp));
        lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
        b.setLayoutParams(lp);
        return b;
    }

    private Drawable progressDrawable() {
        ClipDrawable clip = new ClipDrawable(
                new Ui.BarDrawable(0xFFFFFFFF, 0xFFE2E8F0, Ui.dp(this, 5)),
                Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable l = new LayerDrawable(new Drawable[]{new Ui.TrackDrawable(0x36FFFFFF, Ui.dp(this, 5)), clip});
        l.setId(0, android.R.id.background);
        l.setId(1, android.R.id.progress);
        return l;
    }

    private Drawable thumbDrawable(boolean focused) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0xFFFFFFFF);
        int size = Ui.dp(this, focused ? 18 : 12);
        d.setSize(size, size);
        if (focused) d.setStroke(Ui.dp(this, 3), 0x80FFFFFF);
        return d;
    }

    // ================= 播放器核心 & 生命周期（杜绝后台残留） =================

    /** 严格硬件解码优先选择器：将芯片硬件解码器（如 MTK / MediaCodec HW）排到最前，仅在硬解不支持时自动降级软解。 */
    private static final MediaCodecSelector HW_FIRST_CODEC_SELECTOR = (mimeType, requiresSecureDecoder, requiresTunnelingDecoder) -> {
        List<MediaCodecInfo> list = new ArrayList<>(
                MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder));
        Collections.sort(list, (a, b) -> {
            boolean aHw = isHardwareCodec(a);
            boolean bHw = isHardwareCodec(b);
            if (aHw != bHw) return aHw ? -1 : 1;
            return 0;
        });
        return list;
    };

    private static boolean isHardwareCodec(MediaCodecInfo info) {
        if (info == null) return false;
        if (info.hardwareAccelerated) return true;
        String n = info.name == null ? "" : info.name.toLowerCase(Locale.ROOT);
        if (n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.") || n.contains("ffmpeg")) {
            return false;
        }
        return !info.softwareOnly;
    }

    private ExoPlayer ensurePlayer() {
        if (player != null) return player;
        // 严格硬件解码优先（TCL MT9653 原生硬解 4K@60fps / 杜比视界 / HEVC / AV1）+ 开启异步入队突破 4K60 帧率瓶颈
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true)
                .forceEnableMediaCodecAsynchronousQueueing()
                .setMediaCodecSelector(HW_FIRST_CODEC_SELECTOR);
        DefaultTrackSelector trackSelector = new DefaultTrackSelector(this);
        String prefSubLang = preferredSubtitleLangCode();
        // 解除 Android TV 1080p UI 分辨率视口限制与帧率/码率上限，完整放行 4K@60fps / 4K@120fps / 高码率原盘流！
        DefaultTrackSelector.Parameters.Builder tb = trackSelector.buildUponParameters()
                .clearViewportSizeConstraints()
                .setMaxVideoSize(Integer.MAX_VALUE, Integer.MAX_VALUE)
                .setMaxVideoFrameRate(Integer.MAX_VALUE)
                .setMaxVideoBitrate(Integer.MAX_VALUE)
                .setExceedVideoConstraintsIfNecessary(true)
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
                .setForceHighestSupportedBitrate(true)
                .setPreferredAudioLanguages("zh", "zho", "chi", "en")
                // 关闭 MTK Android 11 上易导致非直通音轨/4K 掉帧卡顿的强制 TV Tunneling，改用原生硬解 SurfaceView 60fps 渲染
                .setTunnelingEnabled(false);
        if ("off".equals(prefSubLang)) {
            tb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else {
            tb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
              .setPreferredTextLanguages(expandLangPreferences(prefSubLang));
        }
        trackSelector.setParameters(tb.build());

        // EplayerX / Infuse 级 4K 高码率安全大缓存：
        //   严格以 48MB 为硬上限（prioritizeTimeOverSizeThresholds=false，配合 4 线程并发预读引擎绝不卡顿，且在 32 位电视上永不 OOM！）
        Images.trimMemory();
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setAllocator(new DefaultAllocator(true, 64 * 1024))
                .setBufferDurationsMs(15000, 35000, 1500, 2500)
                .setBackBuffer(3000, false)
                .setTargetBufferBytes(48 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();
        player = new ExoPlayer.Builder(this, renderers)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .build();
        // 关闭 ExoPlayer 内部 Surface.setFrameRate 抢占，交由 matchTvRefreshRate 精准锁定电视 120Hz/100Hz 零抖动高刷模式
        player.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF);
        // 关键帧就近定位：快进到任意位置立即从最近 I 帧直达播放，不回溯解码前段数据
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
        player.setAudioAttributes(
                new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true);
        player.setHandleAudioBecomingNoisy(true);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (exiting) return;
                if (state == Player.STATE_READY) {
                    connecting = false;
                    locked = false;
                    loadStartedAt = 0L;
                    stallStartedAt = 0L;
                    pendingSeekTargetMs = -1L;
                    consecutiveLiveAutoSkips = 0;
                    hideErrorActions();
                    endBuffering();
                    if (Ui.tv(PlayerActivity.this)) setStatus("");
                    scheduleHidePanel();
                } else if (state == Player.STATE_ENDED && !live() && index + 1 < items.size()) {
                    change(1);
                }
            }

            @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (!exiting) syncPlayIcon(playWhenReady);
            }

            @Override public void onIsPlayingChanged(boolean playing) {
                if (!exiting && player != null) syncPlayIcon(player.getPlayWhenReady());
            }

            @Override public void onTracksChanged(Tracks tracks) {
                if (!exiting) inspectMediaTracks(tracks);
            }

            @Override public void onVideoSizeChanged(VideoSize size) {
                if (exiting || qualityPill == null) return;
                int h = size.height;
                if (h <= 0) return;
                String tag;
                if (h >= 2000) tag = "4K";
                else if (h >= 1000) tag = "1080P";
                else if (h >= 700) tag = "720P";
                else tag = h + "P";
                if (detectedFps >= 48f) tag += " " + Math.round(detectedFps) + "fps";
                qualityPill.setText(tag);
                qualityPill.setVisibility(View.VISIBLE);
            }

            @Override public void onPlayerError(PlaybackException e) {
                if (exiting) return;
                // 直播因短暂卡顿落后于 HLS 滑动窗口时，直接无缝追帧重连本台，绝不报错切台！
                if (live() && e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && player != null) {
                    stallStartedAt = 0L;
                    showFailoverBanner("直播缓冲追帧重连中…");
                    player.seekToDefaultPosition();
                    player.prepare();
                    return;
                }
                handleError(e);
            }
        });
        video.setPlayer(player);
        return player;
    }

    /** 立即同步停止并销毁播放器与音频焦点，彻底防止返回后仍在后台播放。 */
    private void stopAndReleasePlayer() {
        endHoldSeek();
        endBuffering();
        if (failoverFuture != null) {
            failoverFuture.cancel(true);
            failoverFuture = null;
        }
        ExoPlayer p = player;
        player = null;
        if (p != null) {
            try { p.setPlayWhenReady(false); } catch (Throwable ignored) {}
            try { p.stop(); } catch (Throwable ignored) {}
            try { p.clearMediaItems(); } catch (Throwable ignored) {}
            try { if (video != null) video.setPlayer(null); } catch (Throwable ignored) {}
            try { p.release(); } catch (Throwable ignored) {}
        }
        if (video != null) video.setKeepScreenOn(false);
    }

    /** 一键退出播放页：立即静默停播并释放解码器，绝不残留后台声音或画面。 */
    private void exitPlayback() {
        if (exiting) return;
        exiting = true;
        loadGeneration++;
        ui.removeCallbacksAndMessages(null);
        save();
        stopAndReleasePlayer();
        finish();
    }

    private void syncPlayIcon(boolean playing) {
        if (playButton == null) return;
        int sz = Ui.dp(this, Ui.tv(this) ? 24 : 20);
        int col = (Ui.tv(this) && playButton.isFocused()) ? 0xFF0A0C12 : 0xFFF5F5F7;
        NavIcon icon = new NavIcon(playing ? "pause" : "play", sz, col);
        playButton.setTag(icon);
        if (playButton instanceof ImageButton) {
            ((ImageButton) playButton).setImageDrawable(icon);
        }
        playButton.setContentDescription(playing ? "暂停播放" : "继续播放");
        playButton.invalidate();
        if (Ui.tv(this) && playButton.isFocused() && focusCaption != null) {
            focusCaption.setText(playing ? "暂停播放" : "继续播放");
        }
    }

    private void manualRetry() {
        consecutiveLiveAutoSkips = 0;
        liveChannelRetryPass = 0;
        prepareCurrentRoute(false);
    }

    private void prepare() {
        if (items.isEmpty() || exiting) return;
        Catalog.Item item = items.get(index);
        currentRoutes = item.allUrls();
        currentRouteIndex = 0;
        liveChannelRetryPass = 0;
        prepareCurrentRoute(false);
    }

    private void prepareCurrentRoute(boolean isFailover) {
        if (items.isEmpty() || exiting) return;
        if (currentRoutes.isEmpty()) currentRoutes = items.get(index).allUrls();
        if (currentRoutes.isEmpty()) return;
        currentRouteIndex = Math.max(0, Math.min(currentRouteIndex, currentRoutes.size() - 1));

        endHoldSeek();
        lastPosition = -1L;
        stallStartedAt = 0L;
        loadStartedAt = SystemClock.uptimeMillis();
        loadGeneration++;
        hideErrorActions();

        Catalog.Item item = items.get(index);
        String activeUrl = currentRoutes.get(currentRouteIndex);

        title.setText(item.title);
        if (livePill != null) livePill.setVisibility(item.live ? View.VISIBLE : View.GONE);
        if (ipv6Pill != null) ipv6Pill.setVisibility(item.live ? View.VISIBLE : View.GONE);
        if (qualityPill != null) qualityPill.setVisibility(View.GONE);
        if (hdrPill != null) hdrPill.setVisibility(View.GONE);
        if (codecPill != null) codecPill.setVisibility(View.GONE);
        if (audioPill != null) audioPill.setVisibility(View.GONE);
        detectedTechInfo = "";
        detectedFps = 0f;
        if (routePill != null) {
            String rText;
            if (currentRoutes.size() > 1) {
                rText = "线路 " + (currentRouteIndex + 1) + "/" + currentRoutes.size();
            } else if (!item.sourceName.isEmpty()) {
                rText = item.sourceName;
            } else {
                rText = item.live ? "高清直播" : ("第 " + (index + 1) + "/" + items.size() + " 集");
            }
            routePill.setText(rText);
            routePill.setVisibility(View.VISIBLE);
        }
        if (wallClock != null) wallClock.setText(nowTime());

        if (Ui.tv(this)) {
            if (prevButton != null) {
                prevButton.setVisibility(item.live ? View.GONE : View.VISIBLE);
                prevButton.setContentDescription("上一集");
            }
            if (nextButton != null) {
                nextButton.setVisibility(item.live ? View.GONE : View.VISIBLE);
                nextButton.setContentDescription("下一集");
            }
            if (playButton != null) {
                playButton.setVisibility(item.live ? View.GONE : View.VISIBLE);
            }
            if (rewindBtn != null) rewindBtn.setVisibility(item.live ? View.GONE : View.VISIBLE);
            if (forwardBtn != null) forwardBtn.setVisibility(item.live ? View.GONE : View.VISIBLE);
            if (audioButton != null) audioButton.setVisibility(item.live ? View.GONE : View.VISIBLE);
            if (subtitleButton != null) subtitleButton.setVisibility(item.live ? View.GONE : View.VISIBLE);
            if (listButton != null) listButton.setContentDescription(item.live ? "频道列表" : "选集列表");
            if (routeButton != null) {
                routeButton.setContentDescription(currentRoutes.size() > 1
                        ? ("切换线路 (" + (currentRouteIndex + 1) + "/" + currentRoutes.size() + ")")
                        : (item.live ? "切换线路" : "切换片源"));
            }
            if (tvProgRow != null) tvProgRow.setVisibility(item.live ? View.GONE : View.VISIBLE);
            if (liveBadgeRow != null) {
                liveBadgeRow.setVisibility(item.live ? View.VISIBLE : View.GONE);
                if (liveBadgeText != null) {
                    String g = item.group.isEmpty() ? "" : (item.group + "  ·  ");
                    String s = item.sourceName.isEmpty() ? "高清直播" : item.sourceName;
                    liveBadgeText.setText(g + s + "  ·  " + (index + 1) + "/" + items.size());
                }
            }
            if (tvTip != null) {
                tvTip.setText(item.live
                        ? "↑ ↓ 直接切换上下频道  ·  确定 呼出控制  ·  菜单 频道列表  ·  返回 直接退出"
                        : "← → 快进快退  ·  确定 暂停/播放  ·  菜单 选集  ·  返回 直接退出");
            }
            syncFavButton();
        }
        if (prevButton != null) prevButton.setContentDescription(item.live ? "上一台" : "上一集");
        if (nextButton != null) nextButton.setContentDescription(item.live ? "下一台" : "下一集");

        setStatus(isFailover ? "正在连接新线路…" : (item.live ? "正在连接 IPv4 高清流…" : "正在连接…"));

        Map<String, String> headers = new LinkedHashMap<>(item.headers);
        String ua = headers.remove("User-Agent");
        int connMs = item.live ? 7000 : 10000;
        int readMs = item.live ? 9000 : 15000;
        MediaItem.Builder media = new MediaItem.Builder().setUri(activeUrl);
        String path = activeUrl.toLowerCase(Locale.ROOT).split("\\?")[0];
        boolean isHlsOrDash = path.endsWith(".m3u8") || path.endsWith(".mpd");
        if (path.endsWith(".m3u8")) media.setMimeType(MimeTypes.APPLICATION_M3U8);
        // 点播 / Emby / 网盘大码率直连流启用 4 线程并发 HTTP Range 预读加速（突破海外/高 RTT 单连接 22Mbps 上限）；
        // 在线点播 .m3u8 流自动挂载实时异源插播广告净化层，零误删正片、自动去除插播赌博/切片广告！
        androidx.media3.datasource.DataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(ua == null ? Net.BROWSER_UA : ua)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(connMs)
                .setReadTimeoutMs(readMs)
                .setDefaultRequestProperties(headers);
        androidx.media3.datasource.DataSource.Factory netFactory;
        if (!item.live && !isHlsOrDash) {
            netFactory = new ParallelRangeDataSource.Factory(ua == null ? Net.BROWSER_UA : ua, headers, connMs, readMs);
        } else if (!item.live && path.endsWith(".m3u8")) {
            netFactory = new HlsAdFilter.AdFreeDataSource.Factory(httpFactory, (blocks, segs) ->
                    runOnUiThread(() -> showFailoverBanner("已自动净化 " + blocks + " 段插播广告（" + segs + " 个广告切片）")));
        } else {
            netFactory = httpFactory;
        }
        // 仅挂载真正的外挂侧车字幕（内封 MKV/MP4 多国字幕由 ExoPlayer 原生零开销解复用，绝不并发拉取数十条 Emby 服务端转码 VTT 阻塞 4K 视频流！）
        if (!item.live && item.subtitles != null && !item.subtitles.isEmpty()) {
            List<MediaItem.SubtitleConfiguration> subConfigs = new ArrayList<>();
            int maxExt = Math.min(4, item.subtitles.size());
            for (int si = 0; si < maxExt; si++) {
                Catalog.SubtitleTrack st = item.subtitles.get(si);
                if (st == null || st.url == null || st.url.isEmpty()) continue;
                String mime = (st.mime == null || st.mime.isEmpty()) ? MimeTypes.TEXT_VTT : st.mime;
                MediaItem.SubtitleConfiguration.Builder sc = new MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(st.url))
                        .setMimeType(mime)
                        .setLanguage(st.lang == null || st.lang.isEmpty() ? "und" : st.lang)
                        .setLabel(st.label == null || st.label.isEmpty() ? friendlyLangName(st.lang, "") : st.label)
                        .setSelectionFlags(0);
                subConfigs.add(sc.build());
            }
            if (!subConfigs.isEmpty()) media.setSubtitleConfigurations(subConfigs);
        }
        DefaultExtractorsFactory extractors = new DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true);
        MediaSource source = new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, netFactory), extractors)
                .createMediaSource(media.build());

        ExoPlayer p = ensurePlayer();
        p.setMediaSource(source);
        p.prepare();
        if (!item.live && resume > 0) p.seekTo(resume);
        if (!item.live && Math.abs(playbackSpeed - 1f) > 0.01f) p.setPlaybackSpeed(playbackSpeed);
        p.setPlayWhenReady(autoplay);
        syncPlayIcon(autoplay);
        video.setKeepScreenOn(true);
        store.remember(item, resume);

        if (!Ui.tv(this)) root.requestFocus();
        // 立即为电视窗口切换最佳高刷模式（MKV 常不带帧率头，点播默认锁 120Hz 实现 24fps 5:5 零 3:2 抖动；直播默认 100Hz/50Hz）
        matchTvRefreshRate(item.live ? 50f : 24f);
        connecting = true;
        if (!isFailover) showPanel(false);
        showBufferHint();
    }

    // ================= 超时与错误自动跳转下一播放源 =================

    private void showFailoverBanner(String msg) {
        if (failoverBanner == null || exiting) return;
        failoverBanner.setText(msg);
        failoverBanner.setAlpha(1f);
        failoverBanner.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideFailoverBannerTask);
        ui.postDelayed(hideFailoverBannerTask, 3200);
    }

    private void handleError(PlaybackException e) {
        if (exiting) return;
        android.util.Log.w("BestBox-Player", "Playback error " + e.getErrorCodeName() + " (" + e.errorCode + ") live=" + live());
        triggerAutoFailover("当前源异常（" + shortError(e) + "）");
    }

    private static String shortError(PlaybackException e) {
        int c = e.errorCode;
        if (c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) return "连接超时";
        if (c == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) return "源不可用";
        if (c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) return "无法连接";
        if (c == PlaybackException.ERROR_CODE_DECODING_FAILED || c == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return "解码失败";
        return "播放中断";
    }

    /**
     * 自动切源总控：
     *   1. 优先切换到当前条目的下一条备用线路（item.backupUrls）；
     *   2. 直播且本台线路用尽 → 自动跳到下一个频道（最多连续跳过 5 个防死循环）；
     *   3. 点播且本源线路用尽 → 自动切换到下一个点播片源（fallbackChoices）并续播当前进度；
     *   4. 所有线路与备源全部失败时，展示错误提示与重试/换源操作。
     */
    private void triggerAutoFailover(String reason) {
        if (exiting || items.isEmpty()) return;
        loadStartedAt = 0L;
        stallStartedAt = 0L;

        // 1) 同条目备用线路切换
        if (currentRouteIndex + 1 < currentRoutes.size()) {
            currentRouteIndex++;
            String msg = reason + " · 自动切换线路 " + (currentRouteIndex + 1) + "/" + currentRoutes.size();
            showFailoverBanner(msg);
            prepareCurrentRoute(true);
            return;
        }

        // 2) 直播：绝不擅自跳去别的频道（如把 CCTV5 跳去 CCTV5+），改为重连本台首选线路或提示重试/手动上下换台
        if (live()) {
            if (liveChannelRetryPass < MAX_LIVE_RETRY_PASSES && !currentRoutes.isEmpty()) {
                liveChannelRetryPass++;
                currentRouteIndex = 0;
                showFailoverBanner(reason + " · 正在自动重连当前频道…");
                prepareCurrentRoute(true);
                return;
            }
            showTerminalError(reason + "，当前频道所有备用线路均拥堵或不可用。可按「重试」重连，或按上下键切换其他频道。");
            return;
        }

        // 3) 点播：自动跨源切换到下一个点播源
        if (fallbackSourceCursor < fallbackChoices.size()) {
            final Catalog.Item nextSource = fallbackChoices.get(fallbackSourceCursor++);
            final int gen = ++loadGeneration;
            final String epName = Catalog.episodeTitle(items.get(index));
            final int epIdx = index;
            final long savedPos = player != null ? Math.max(resume, player.getCurrentPosition()) : resume;
            showFailoverBanner(reason + " · 自动切换片源至「" + nextSource.sourceName + "」…");
            connecting = true;
            showBufferHint();
            if (failoverFuture != null) failoverFuture.cancel(true);
            failoverFuture = failoverPool.submit(() -> {
                try {
                    String id = nextSource.vodId;
                    String seriesName = Catalog.seriesTitle(nextSource);
                    if (id.isEmpty()) {
                        List<Catalog.Item> found = Catalog.search(
                                Net.get(MainActivity.cmsUrl(nextSource.source, "videolist", "wd", seriesName)),
                                nextSource.source, nextSource.sourceName);
                        if (found.isEmpty()) throw new Exception("未找到影片");
                        id = found.get(0).vodId;
                    }
                    String json = Net.get(MainActivity.cmsUrl(nextSource.source, "videolist", "ids", id));
                    LinkedHashMap<String, List<Catalog.Item>> routes = Catalog.episodes(json, nextSource.source, nextSource.sourceName);
                    if (routes.isEmpty()) throw new Exception("无直连线路");
                    List<Catalog.Item> primaryList = routes.values().iterator().next();
                    // 附带新源下的多线路
                    for (int i = 0; i < primaryList.size(); i++) {
                        Catalog.Item ep = primaryList.get(i);
                        ep.source = nextSource.source;
                        ep.sourceName = nextSource.sourceName;
                        if (ep.poster.isEmpty()) ep.poster = nextSource.poster;
                        String en = Catalog.episodeTitle(ep);
                        for (List<Catalog.Item> rl : routes.values()) {
                            if (rl == primaryList || rl.isEmpty()) continue;
                            Catalog.Item alt = i < rl.size() ? rl.get(i) : null;
                            for (Catalog.Item cand : rl) {
                                if (!en.isEmpty() && en.equals(Catalog.episodeTitle(cand))) { alt = cand; break; }
                            }
                            if (alt != null && !alt.url.isEmpty() && !alt.url.equals(ep.url) && !ep.backupUrls.contains(alt.url)) {
                                ep.backupUrls.add(alt.url);
                            }
                        }
                    }
                    int matchedIdx = Math.min(epIdx, primaryList.size() - 1);
                    for (int i = 0; i < primaryList.size(); i++) {
                        if (!epName.isEmpty() && epName.equals(Catalog.episodeTitle(primaryList.get(i)))) {
                            matchedIdx = i;
                            break;
                        }
                    }
                    final List<Catalog.Item> resolved = primaryList;
                    final int targetIdx = Math.max(0, matchedIdx);
                    ui.post(() -> {
                        if (exiting || gen != loadGeneration) return;
                        items.clear();
                        items.addAll(resolved);
                        index = targetIdx;
                        resume = savedPos;
                        showFailoverBanner("已自动切换至「" + nextSource.sourceName + "」");
                        prepare();
                    });
                } catch (Exception ex) {
                    ui.post(() -> {
                        if (exiting || gen != loadGeneration) return;
                        triggerAutoFailover("片源「" + nextSource.sourceName + "」不可用");
                    });
                }
            });
            return;
        }

        showTerminalError(reason + "，全部可用源与线路均已尝试。可按「重试」或返回换其他片源。");
    }

    private void showTerminalError(String message) {
        connecting = false;
        loadStartedAt = 0L;
        stallStartedAt = 0L;
        endBuffering();
        setStatus(message);
        showErrorActions();
        showPanel(true);
        if (Ui.tv(this) && retryButton != null) retryButton.requestFocus();
    }

    private boolean live() { return !items.isEmpty() && items.get(index).live; }
    private void setStatus(String text) { status.setText(text); status.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE); }

    private final Runnable bufferWatch = new Runnable() {
        @Override public void run() {
            if (exiting) return;
            long now = SystemClock.uptimeMillis();
            if (player != null && !locked) {
                int state = Player.STATE_IDLE;
                boolean shouldAdvance = false;
                boolean advancing = true;
                try {
                    state = player.getPlaybackState();
                    long position = player.getCurrentPosition();
                    advancing = lastPosition < 0L || position != lastPosition;
                    lastPosition = position;
                    shouldAdvance = player.getPlayWhenReady()
                            && player.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE;
                } catch (Throwable ignore) {}

                int action = bufferHint.update(state, shouldAdvance, advancing, now);
                if (action == BufferHint.SHOW) showBufferHint();
                else if (action == BufferHint.HIDE) hideBufferHint();

                // 超时看门狗：连接阶段超时 OR 播放中持续卡顿超时 → 自动跳转下一源
                if (connecting && loadStartedAt > 0L) {
                    long limit = live() ? LIVE_CONNECT_TIMEOUT_MS : VOD_CONNECT_TIMEOUT_MS;
                    if (now - loadStartedAt >= limit) {
                        triggerAutoFailover("连接超时");
                    }
                } else if (!connecting && shouldAdvance && bufferHint.isStalled()) {
                    if (stallStartedAt == 0L) stallStartedAt = now;
                    long stallLimit = live() ? LIVE_STALL_TIMEOUT_MS : VOD_STALL_TIMEOUT_MS;
                    if (now - stallStartedAt >= stallLimit) {
                        triggerAutoFailover("缓冲超时");
                    }
                } else {
                    stallStartedAt = 0L;
                }
            }
            ui.postDelayed(this, 400);
        }
    };

    private void showBufferHint() {
        buffering = true;
        if (bufferLabel != null) bufferLabel.setText(connecting ? "正在连接…" : "缓冲中…");
        if (bufferView != null) bufferView.setVisibility(View.VISIBLE);
        if (!connecting) setStatus("缓冲中…");
        scheduleHidePanel();
    }

    private void hideBufferHint() {
        buffering = false;
        if (bufferView != null) bufferView.setVisibility(View.GONE);
        if (!locked && !connecting) setStatus("");
    }

    private void endBuffering() {
        buffering = false;
        bufferHint.reset();
        if (bufferView != null) bufferView.setVisibility(View.GONE);
        if (!locked && !connecting) setStatus("");
    }

    private void toggleFavorite() {
        if (items.isEmpty()) return;
        store.toggleFavorite(items.get(index));
        boolean faved = store.favorite(items.get(index));
        syncFavButton();
        Ui.toast(this, faved ? "已加入收藏" : "已取消收藏");
    }

    private void syncFavButton() {
        if (favButton == null || items.isEmpty()) return;
        favButton.setText(store.favorite(items.get(index)) ? "已收藏" : "收藏");
    }

    // ================= 面板显隐与焦点 =================

    private void showTitle() {
        if (wallClock != null) wallClock.setText(nowTime());
        if (titleOn && titleVisible()) return;
        titleOn = true;
        titleBar.setAlpha(0f);
        titleBar.setVisibility(View.VISIBLE);
        Ui.fade(titleBar, 1f, 200, null);
        ui.removeCallbacks(hideTitleTask);
        ui.postDelayed(hideTitleTask, 2800);
    }

    private void hideTitle() {
        if (titleBack != null && titleBack.hasFocus()) {
            ui.removeCallbacks(hideTitleTask);
            ui.postDelayed(hideTitleTask, 1200);
            return;
        }
        if (!titleOn) return;
        titleOn = false;
        ui.removeCallbacks(hideTitleTask);
        Ui.fade(titleBar, 0f, 200, () -> {
            if (titleOn) return;
            titleBar.setVisibility(View.GONE);
            titleBar.setAlpha(1f);
        });
    }

    private void showPanel(boolean lock) {
        if (panelOn && panel.getVisibility() == View.VISIBLE && panel.getAlpha() > 0f) {
            if (lock) { locked = true; ui.removeCallbacks(hidePanelTask); }
            focusTvSeek();
            scheduleHidePanel();
            return;
        }
        panelOn = true;
        locked = lock;
        panel.setAlpha(0f);
        panel.setVisibility(View.VISIBLE);
        Ui.fade(panel, 1f, 200, null);
        showTitle();
        ui.removeCallbacks(tickTask);
        ui.postDelayed(tickTask, 300);
        refreshProgress();
        scheduleHidePanel();
        focusTvSeek();
    }

    private void scheduleHidePanel() {
        ui.removeCallbacks(hidePanelTask);
        if (locked || connecting || buffering || isPopoverVisible()) return;
        ui.postDelayed(hidePanelTask, Ui.tv(this) ? tvPanelIdleMs() : PANEL_IDLE_MS);
    }

    private long tvPanelIdleMs() {
        View f = focused();
        if (f != null && tvButtonRow != null && isDescendantOf(f, tvButtonRow)) return TV_PANEL_IDLE_MS * 2;
        return TV_PANEL_IDLE_MS;
    }

    private void focusTvSeek() {
        if (!Ui.tv(this)) return;
        boolean canSeek = seek != null && tvProgRow != null && tvProgRow.getVisibility() == View.VISIBLE;
        if (canSeek && requestTvFocus(seek)) return;
        View primaryBtn = (playButton != null && playButton.getVisibility() == View.VISIBLE) ? playButton : listButton;
        if (requestTvFocus(primaryBtn)) return;
        ui.post(() -> { if (!(canSeek && requestTvFocus(seek))) requestTvFocus(primaryBtn); });
    }

    private boolean requestTvFocus(View v) {
        if (v == null) return false;
        try { return v.requestFocus(); } catch (Throwable ignore) { return false; }
    }

    private void hidePanel() { hidePanel(220); }
    private void hidePanel(int duration) {
        if (!panelOn) return;
        panelOn = false;
        locked = false;
        ui.removeCallbacks(hidePanelTask);
        ui.removeCallbacks(tickTask);
        View f = focused();
        if (f != null && panel != null && isDescendantOf(f, panel)) {
            try { root.requestFocus(); } catch (Throwable ignore) {}
        }
        Ui.fade(panel, 0f, duration, () -> {
            if (panelOn) return;
            panel.setVisibility(View.GONE);
            panel.setAlpha(1f);
            if (root.isShown()) root.requestFocus();
        });
        hideTitle();
    }

    private void togglePanel() { if (panelVisible()) hidePanel(); else showPanel(false); }
    private boolean panelVisible() { return panel != null && panel.getVisibility() == View.VISIBLE && panelOn; }
    private boolean titleVisible() { return titleBar != null && titleBar.getVisibility() == View.VISIBLE && titleBar.getAlpha() > 0f; }

    private void showOsd(String text) {
        osdOn = true;
        osd.setText(text);
        osd.setVisibility(View.VISIBLE);
        osd.setAlpha(1f);
        ui.removeCallbacks(hideOsdTask);
        ui.postDelayed(hideOsdTask, 1500);
    }

    private long effectiveCurrentPos() {
        if (pendingSeekTargetMs >= 0L && SystemClock.uptimeMillis() - pendingSeekAtMs < 3000L) {
            return pendingSeekTargetMs;
        }
        return player == null ? 0L : Math.max(0L, player.getCurrentPosition());
    }

    private void refreshProgress() {
        if (player == null) {
            if (wallClock != null) wallClock.setText(nowTime());
            return;
        }
        long d = player.getDuration();
        long p = (pendingSeekTargetMs >= 0L && SystemClock.uptimeMillis() - pendingSeekAtMs < 2500L)
                ? pendingSeekTargetMs
                : Math.max(0L, player.getCurrentPosition());
        durationMs = d > 0 ? d : durationMs;
        if (wallClock != null) {
            if (!live() && durationMs > 0 && durationMs > p) {
                long endMs = System.currentTimeMillis() + (durationMs - p);
                String endStr = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(endMs));
                wallClock.setText(nowTime() + "  ·  " + endStr + " 结束");
            } else {
                wallClock.setText(nowTime());
            }
        }
        if (!dragging && holdDir == 0 && seek != null && clock != null) {
            seek.setProgress(durationMs > 0 ? (int) Math.max(0, Math.min(10000L, p * 10000L / durationMs)) : 0);
            clock.setText(fmt(p));
            if (remainClock != null && Ui.tv(this)) {
                remainClock.setText(durationMs > 0 ? ("-" + fmt(Math.max(0, durationMs - p))) : "00:00");
            } else {
                setTotal(durationMs);
            }
        }
    }

    private long toMs(int value) { return durationMs > 0 ? Math.max(0, Math.min(durationMs, value * durationMs / 10000L)) : 0L; }
    private void setTotal(long d) { TextView total = findTotal(); if (total != null) total.setText(fmt(d)); }
    private TextView findTotal() {
        if (panel == null) return null;
        for (int n = 0; n < panel.getChildCount(); n++) {
            View child = panel.getChildAt(n);
            if (child instanceof LinearLayout) {
                for (int k = 0; k < ((LinearLayout) child).getChildCount(); k++) {
                    View v = ((LinearLayout) child).getChildAt(k);
                    if ("total".equals(v.getTag())) return (TextView) v;
                }
            }
        }
        return null;
    }

    private void togglePlay() {
        endHoldSeek();
        if (player != null) player.setPlayWhenReady(!player.getPlayWhenReady());
    }

    // ================= 手机/平板触控手势（左滑亮度 / 右滑音量 / 横滑进度 / 双击快进快退） =================

    private boolean onVideoTouch(View v, MotionEvent e) {
        if (Ui.tv(this)) { if (e.getAction() == MotionEvent.ACTION_UP) togglePanel(); return true; }
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = e.getX();
                touchDownY = e.getY();
                touchDownAt = SystemClock.uptimeMillis();
                touchGesture = GESTURE_NONE;
                WindowManager.LayoutParams wlp = getWindow().getAttributes();
                if (wlp.screenBrightness >= 0f) {
                    brightnessStart = wlp.screenBrightness;
                } else {
                    try {
                        int sysB = android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS, 128);
                        brightnessStart = Math.max(0.05f, Math.min(1f, sysB / 255f));
                    } catch (Exception ex) {
                        brightnessStart = 0.5f;
                    }
                }
                android.media.AudioManager amDown = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                if (amDown != null) {
                    volumeMax = Math.max(1, amDown.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
                    volumeStart = amDown.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - touchDownX, dy = e.getY() - touchDownY;
                float threshold = Ui.dp(this, 20);
                if (touchGesture == GESTURE_NONE) {
                    // 避开屏幕最顶/最底 24dp 系统边缘手势区
                    int edge = Ui.dp(this, 24);
                    int rootH = Math.max(root.getHeight(), Ui.dp(this, 240));
                    boolean inEdge = touchDownY < edge || touchDownY > rootH - edge;
                    if (Math.abs(dx) > threshold && Math.abs(dx) > Math.abs(dy) * 1.3f) {
                        touchGesture = GESTURE_SEEK;
                        scrubBase = player == null ? 0 : player.getCurrentPosition();
                        showPanel(false);
                    } else if (!inEdge && Math.abs(dy) > threshold && Math.abs(dy) > Math.abs(dx) * 1.3f) {
                        int rootW = Math.max(root.getWidth(), Ui.dp(this, 300));
                        touchGesture = (touchDownX < rootW * 0.5f) ? GESTURE_BRIGHTNESS : GESTURE_VOLUME;
                        showPanel(false);
                    }
                }
                if (touchGesture == GESTURE_SEEK) {
                    long d = player == null ? 0 : player.getDuration();
                    if (d > 0) {
                        long delta = phoneSwipeDeltaMs(dx, Ui.dp(this, 20), Math.max(root.getWidth(), Ui.dp(this, 300)), d);
                        long target = Math.max(0, Math.min(d, scrubBase + delta));
                        if (clock != null) clock.setText(fmt(target));
                        String sign = delta >= 0 ? "+" : "-";
                        showOsd(fmt(target) + " / " + fmt(d) + "  (" + sign + fmt(Math.abs(delta)) + ")");
                    }
                } else if (touchGesture == GESTURE_BRIGHTNESS) {
                    float span = Math.max(Ui.dp(this, 180), root.getHeight() * 0.65f);
                    float nextB = Math.max(0.02f, Math.min(1.0f, brightnessStart + (-dy / span)));
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = nextB;
                    getWindow().setAttributes(lp);
                    showOsd("☀  亮度  " + Math.round(nextB * 100f) + "%");
                } else if (touchGesture == GESTURE_VOLUME) {
                    android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                    if (am != null) {
                        float span = Math.max(Ui.dp(this, 180), root.getHeight() * 0.65f);
                        int nextV = Math.max(0, Math.min(volumeMax, Math.round(volumeStart + (-dy / span) * volumeMax)));
                        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, nextV, 0);
                        int pct = Math.round(nextV * 100f / volumeMax);
                        showOsd(pct == 0 ? "🔇  静音" : ("🔊  音量  " + pct + "%"));
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                long now = SystemClock.uptimeMillis();
                if (touchGesture == GESTURE_SEEK) {
                    touchGesture = GESTURE_NONE;
                    long d = player == null ? 0 : player.getDuration();
                    if (d > 0) {
                        long delta = phoneSwipeDeltaMs(e.getX() - touchDownX, Ui.dp(this, 20), Math.max(root.getWidth(), Ui.dp(this, 300)), d);
                        long target = Math.max(0, Math.min(d, scrubBase + delta));
                        if (player != null) player.seekTo(target);
                        String sign = delta >= 0 ? "+" : "-";
                        showOsd(fmt(target) + " / " + fmt(d) + "  (" + sign + fmt(Math.abs(delta)) + ")");
                    }
                    return true;
                }
                if (touchGesture == GESTURE_BRIGHTNESS || touchGesture == GESTURE_VOLUME) {
                    touchGesture = GESTURE_NONE;
                    return true;
                }
                if (now - touchDownAt < 260 && Math.abs(e.getY() - touchDownY) < Ui.dp(this, 30)) {
                    if (lastTapAt > 0 && now - lastTapAt < 320) {
                        lastTapAt = 0;
                        seekBy(e.getX() > root.getWidth() / 2f ? 10000 : -10000);
                        return true;
                    }
                    lastTapAt = now;
                    ui.postDelayed(() -> { if (lastTapAt == now) { lastTapAt = 0; togglePanel(); } }, 320);
                    return true;
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: touchGesture = GESTURE_NONE; return true;
        }
        return true;
    }

    static long phoneSwipeDeltaMs(float dxPx, float deadZonePx, float widthPx, long durationMs) {
        if (durationMs <= 0) return 0L;
        float absDx = Math.abs(dxPx);
        if (absDx <= deadZonePx) return 0L;
        float effective = (absDx - deadZonePx) * (dxPx < 0 ? -1f : 1f);
        float span = Math.max(200f, widthPx);
        long maxWindow = Math.min(durationMs, 90_000L);
        return (long) (effective / span * maxWindow);
    }

    private void toggleFullscreen() {
        if (Ui.tv(this)) return;
        if (fullscreen) { exitFullscreen(); return; }
        fullscreen = true;
        updateFullscreenButton();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        collapseChrome();
        showOsd("全屏播放 · 点击画面呼出控制条");
    }

    private void exitFullscreen() {
        if (Ui.tv(this) || !fullscreen) return;
        fullscreen = false;
        updateFullscreenButton();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        collapseChrome();
    }

    private void updateFullscreenButton() {
        if (fullscreenButton == null) return;
        NavIcon icon = new NavIcon(fullscreen ? "exitfullscreen" : "fullscreen", Ui.dp(this, 20), 0xFFF1F3F4);
        fullscreenButton.setTag(icon);
        if (fullscreenButton instanceof ImageButton) {
            ((ImageButton) fullscreenButton).setImageDrawable(icon);
        }
        fullscreenButton.setContentDescription(fullscreen ? "退出全屏" : "全屏");
    }

    private void collapseChrome() {
        ui.removeCallbacks(hidePanelTask);
        ui.removeCallbacks(hideTitleTask);
        panelOn = false; locked = false;
        panel.setVisibility(View.GONE); panel.setAlpha(1f);
        titleOn = false;
        titleBar.setVisibility(View.GONE); titleBar.setAlpha(1f);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if (Ui.tv(this)) return;
        boolean landscape = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        if (landscape && !fullscreen) { fullscreen = true; collapseChrome(); }
        else if (!landscape && fullscreen) { fullscreen = false; collapseChrome(); }
    }

    // ================= 5 档非线性长按快进快退 =================

    private void seekBy(long ms) {
        if (player == null || live()) return;
        long d = player.getDuration();
        if (d > 0) durationMs = d;
        long p = effectiveCurrentPos();
        long t = Math.max(0L, p + ms);
        if (durationMs > 0) t = Math.min(t, Math.max(0L, durationMs - 500L));
        pendingSeekTargetMs = t;
        pendingSeekAtMs = SystemClock.uptimeMillis();
        player.seekTo(t);
        if (clock != null) clock.setText(fmt(t));
        if (remainClock != null && durationMs > 0) remainClock.setText("-" + fmt(Math.max(0, durationMs - t)));
        if (seek != null && durationMs > 0) seek.setProgress((int) Math.max(0, Math.min(10000L, t * 10000L / durationMs)));
        showOsd((ms > 0 ? "快进 " : "快退 ") + (Math.abs(ms) / 1000) + " 秒 · " + fmt(t));
    }

    private int holdDir;
    private long holdSince, holdStartMs, holdTargetMs;
    private final Runnable holdTask = new Runnable() {
        @Override public void run() {
            if (holdDir == 0 || player == null || exiting) return;
            long held = SystemClock.uptimeMillis() - holdSince;
            long d = player.getDuration();
            if (d > 0) durationMs = d;
            int step = holdStep(held, durationMs);
            int tier = holdTierOf(held);
            scheduleHidePanel();
            if (panel == null || panel.getVisibility() != View.VISIBLE) showPanel(false);
            advancePreview(holdDir * (long) step, durationMs, tier);
            if (holdDir != 0 && !holdReachedBoundary(holdTargetMs, durationMs, holdDir)) {
                ui.postDelayed(this, holdInterval(held));
            }
        }
    };

    private void beginHoldSeek(int dir) {
        if (player == null || live()) return;
        if (holdDir == dir) return;
        long d = player.getDuration();
        if (d > 0) durationMs = d;
        holdDir = dir;
        holdSince = SystemClock.uptimeMillis();
        holdStartMs = effectiveCurrentPos();
        holdTargetMs = holdStartMs;
        advancePreview(dir * 10000L, durationMs, 1);
        ui.removeCallbacks(holdTask);
        ui.postDelayed(holdTask, 260);
    }

    private void advancePreview(long deltaMs, long d, int tier) {
        long next = Math.max(0, holdTargetMs + deltaMs);
        if (d > 0) next = Math.min(next, Math.max(0, d - 500));
        holdTargetMs = next;
        if (clock != null) clock.setText(fmt(holdTargetMs));
        if (remainClock != null && d > 0) remainClock.setText("-" + fmt(Math.max(0, d - holdTargetMs)));
        if (seek != null && d > 0) seek.setProgress((int) Math.max(0, Math.min(10000L, holdTargetMs * 10000L / d)));
        long diff = holdTargetMs - holdStartMs;
        String sign = diff >= 0 ? "+" : "-";
        String arrow = holdDir > 0 ? "⏩ " : "⏪ ";
        String tierTag = tier > 1 ? " · ×" + tier : "";
        showOsd(arrow + fmt(holdTargetMs) + (d > 0 ? " / " + fmt(d) : "") + "  (" + sign + fmt(Math.abs(diff)) + tierTag + ")");
    }

    static int holdStep(long held) { return holdStep(held, 0); }
    static int holdStep(long held, long durationMs) {
        int step;
        if (held < 1200) step = 5000;
        else if (held < 2500) step = 15000;
        else if (held < 4000) step = 40000;
        else if (held < 6000) step = 90000;
        else step = 180000;
        if (durationMs > 0) {
            long cap = Math.max(5000L, durationMs / 20L);
            if (step > cap) step = (int) cap;
        }
        return step;
    }
    static int holdTierOf(long held) {
        if (held < 1200) return 1;
        if (held < 2500) return 2;
        if (held < 4000) return 3;
        if (held < 6000) return 4;
        return 5;
    }
    static long holdInterval(long held) { return held < 4000 ? 120L : 100L; }
    static boolean holdReachedEnd(long position, long duration) { return duration > 0 && position >= duration - 500; }
    static boolean holdReachedBoundary(long position, long duration, int dir) {
        return dir > 0 ? holdReachedEnd(position, duration) : position <= 0;
    }

    private void endHoldSeek() {
        if (holdDir == 0) return;
        long target = holdTargetMs;
        holdDir = 0;
        ui.removeCallbacks(holdTask);
        scheduleHidePanel();
        if (player != null) {
            pendingSeekTargetMs = target;
            pendingSeekAtMs = SystemClock.uptimeMillis();
            player.seekTo(target);
            long d = player.getDuration();
            if (d > 0) durationMs = d;
            if (clock != null) clock.setText(fmt(target));
            if (remainClock != null && durationMs > 0) remainClock.setText("-" + fmt(Math.max(0, durationMs - target)));
            if (seek != null && durationMs > 0) seek.setProgress((int) Math.max(0, Math.min(10000L, target * 10000L / durationMs)));
            showOsd(fmt(target) + (durationMs > 0 ? " / " + fmt(durationMs) : ""));
        }
    }

    private static String fmt(long ms) {
        if (ms < 0) return "--:--";
        long s = ms / 1000;
        long h = s / 3600, m = (s / 60) % 60, x = s % 60;
        return h > 0 ? String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, x)
                : String.format(Locale.getDefault(), "%02d:%02d", m, x);
    }

    // ================= Infuse 图标正上方锚定毛玻璃气泡弹窗（不再遮挡屏幕中央） =================

    private interface PopoverPick { void pick(int index); }

    private boolean isPopoverVisible() {
        return popoverOverlay != null && popoverOverlay.getVisibility() == View.VISIBLE;
    }

    private void dismissPopover() {
        if (popoverOverlay == null || popoverOverlay.getVisibility() != View.VISIBLE) return;
        popoverOverlay.setVisibility(View.GONE);
        popoverOverlay.removeAllViews();
        popoverCard = null;
        View restore = popoverAnchor;
        popoverAnchor = null;
        if (restore != null && restore.isShown()) restore.requestFocus();
        scheduleHidePanel();
    }

    /** 在被点击的右下角圆图标正上方弹出 Infuse 磨砂玻璃气泡菜单，带柔和上浮动画与遥控器聚焦支持。 */
    private void showPopover(View anchor, String heading, String[] labels, int checkedIndex, boolean keepOpenOnPick, PopoverPick onPick) {
        if (popoverOverlay == null || labels == null || labels.length == 0) return;
        if (!Ui.tv(this)) {
            UiDialog.list(this, heading, labels, checkedIndex, onPick::pick);
            return;
        }
        ui.removeCallbacks(hidePanelTask);
        popoverAnchor = anchor;
        popoverOverlay.removeAllViews();

        int cardW = Ui.dp(this, 316);
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.glassRect(this, 0xF2181E2E, 0xEB101420, 0x4CFFFFFF, 1, 18));
        card.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        card.setClickable(true);
        popoverCard = card;

        TextView head = Ui.label(this, heading, 13, 0xCCFFFFFF);
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 10), Ui.dp(this, 8));
        card.addView(head);

        LinearLayout listBox = Ui.column(this);
        View focusTarget = null;
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean sel = (i == checkedIndex);
            Button itemBtn = new Button(this);
            itemBtn.setAllCaps(false);
            itemBtn.setText((sel ? "●  " : "    ") + labels[i]);
            itemBtn.setTextSize(13);
            itemBtn.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            itemBtn.setSingleLine(true);
            itemBtn.setEllipsize(TextUtils.TruncateAt.END);
            itemBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            itemBtn.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
            itemBtn.setMinHeight(Ui.dp(this, 40));

            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_focused}, Ui.rounded(this, 0xFFFFFFFF, 0, 0, 11));
            bg.addState(new int[]{android.R.attr.state_pressed}, Ui.rounded(this, 0xFFD8DEE9, 0, 0, 11));
            bg.addState(new int[]{}, sel ? Ui.rounded(this, 0x2E0A84FF, 0x5564B5FF, 1, 11) : new ColorDrawable(0x00000000));
            itemBtn.setBackground(bg);
            itemBtn.setTextColor(new ColorStateList(
                    new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_pressed}, {-android.R.attr.state_focused}},
                    new int[]{Ui.ON_WHITE, Ui.ON_WHITE, sel ? 0xFFFFFFFF : 0xE6F5F5F7}));
            Ui.focusable(itemBtn, this);
            Ui.plain(itemBtn);
            itemBtn.setOnClickListener(v -> {
                if (!keepOpenOnPick) dismissPopover();
                onPick.pick(idx);
            });
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 40));
            ilp.setMargins(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
            listBox.addView(itemBtn, ilp);
            if (sel || focusTarget == null) focusTarget = itemBtn;
        }

        int maxListH = Ui.dp(this, Math.min(310, labels.length * 44 + 8));
        ScrollView sv = Ui.scroll(this, listBox);
        card.addView(sv, new LinearLayout.LayoutParams(-1, maxListH));

        // 精准锚定到点击图标正上方
        int rootW = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int rootH = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
        int leftMargin = rootW - cardW - Ui.dp(this, 44);
        int bottomMargin = Ui.dp(this, 108);
        if (anchor != null && anchor.isShown()) {
            int[] loc = new int[2];
            int[] rootLoc = new int[2];
            anchor.getLocationInWindow(loc);
            root.getLocationInWindow(rootLoc);
            int anchorCenterX = (loc[0] - rootLoc[0]) + anchor.getWidth() / 2;
            int anchorTopY = loc[1] - rootLoc[1];
            leftMargin = Math.max(Ui.dp(this, 24), Math.min(rootW - cardW - Ui.dp(this, 28), anchorCenterX - cardW / 2));
            bottomMargin = Math.max(Ui.dp(this, 92), (rootH - anchorTopY) + Ui.dp(this, 12));
        }
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(cardW, -2, Gravity.BOTTOM | Gravity.START);
        clp.leftMargin = leftMargin;
        clp.bottomMargin = bottomMargin;
        popoverOverlay.addView(card, clp);
        popoverOverlay.setVisibility(View.VISIBLE);

        // 从图标正上方柔和弹起动效
        card.setAlpha(0f);
        card.setTranslationY(Ui.dp(this, 14));
        card.setScaleX(0.95f);
        card.setScaleY(0.95f);
        card.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(150).start();

        final View toFocus = focusTarget;
        if (toFocus != null) card.post(toFocus::requestFocus);
    }

    // ================= 弹框选择器（锚定于各右下角圆形图标正上方） =================

    private void pickEpisode() {
        String[] labels = new String[items.size()];
        for (int n = 0; n < labels.length; n++) labels[n] = items.get(n).title;
        showPopover(listButton, live() ? "频道列表" : "选集列表", labels, index, false, n -> {
            save();
            index = n;
            consecutiveLiveAutoSkips = 0;
            resume = store.position(items.get(index).url);
            prepare();
        });
    }

    private void pickRoute() {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < currentRoutes.size(); i++) {
            String u = currentRoutes.get(i);
            String host = Net.hostOf(u);
            labels.add("线路 " + (i + 1) + (host == null ? "" : (" · " + host)));
        }
        final int routeCount = currentRoutes.size();
        if (!live()) {
            for (Catalog.Item fb : fallbackChoices) {
                labels.add("切换片源：" + (fb.sourceName.isEmpty() ? "备选源" : fb.sourceName));
            }
        }
        if (labels.size() <= 1) {
            Ui.toast(this, "当前暂无其他备用线路");
            return;
        }
        showPopover(routeButton, "切换线路 / 片源", labels.toArray(new String[0]), currentRouteIndex, false, n -> {
            if (n < routeCount) {
                if (n != currentRouteIndex) {
                    save();
                    currentRouteIndex = n;
                    showFailoverBanner("已切换至线路 " + (n + 1) + "/" + routeCount);
                    prepareCurrentRoute(true);
                }
            } else {
                int fbIdx = n - routeCount;
                if (fbIdx >= 0 && fbIdx < fallbackChoices.size()) {
                    fallbackSourceCursor = fbIdx;
                    currentRouteIndex = currentRoutes.size();
                    triggerAutoFailover("手动切源");
                }
            }
        });
    }

    /** 实时识别正在播放的 4K / 60fps / Dolby Vision / HDR10 / HLG / HEVC / Atmos 参数，并自动匹配电视 60Hz / 120Hz / 50Hz 刷新率。 */
    private void inspectMediaTracks(Tracks tracks) {
        if (tracks == null) return;
        String hdr = "", codec = "", audio = "";
        int width = 0, height = 0;
        float fps = 0f;
        for (Tracks.Group g : tracks.getGroups()) {
            if (!g.isSelected()) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSelected(i)) continue;
                Format f = g.getTrackFormat(i);
                if (g.getType() == C.TRACK_TYPE_VIDEO) {
                    width = f.width;
                    height = f.height;
                    if (f.frameRate > 1f && f.frameRate < 241f) fps = f.frameRate;
                    String mime = f.sampleMimeType == null ? "" : f.sampleMimeType.toLowerCase(Locale.ROOT);
                    String codecs = f.codecs == null ? "" : f.codecs.toLowerCase(Locale.ROOT);
                    if (MimeTypes.VIDEO_DOLBY_VISION.equals(mime) || codecs.startsWith("dvhe") || codecs.startsWith("dvh1")) {
                        hdr = "Dolby Vision";
                    } else if (f.colorInfo != null) {
                        if (f.colorInfo.colorTransfer == C.COLOR_TRANSFER_ST2084) hdr = "HDR10";
                        else if (f.colorInfo.colorTransfer == C.COLOR_TRANSFER_HLG) hdr = "HLG";
                    }
                    if (MimeTypes.VIDEO_H265.equals(mime) || codecs.startsWith("hev") || codecs.startsWith("hvc")) codec = "HEVC";
                    else if (MimeTypes.VIDEO_AV1.equals(mime)) codec = "AV1";
                    else if (MimeTypes.VIDEO_H264.equals(mime)) codec = "H.264";
                } else if (g.getType() == C.TRACK_TYPE_AUDIO) {
                    String mime = f.sampleMimeType == null ? "" : f.sampleMimeType.toLowerCase(Locale.ROOT);
                    if (MimeTypes.AUDIO_E_AC3_JOC.equals(mime)) audio = "Dolby Atmos";
                    else if (MimeTypes.AUDIO_TRUEHD.equals(mime)) audio = "TrueHD";
                    else if (MimeTypes.AUDIO_E_AC3.equals(mime) || MimeTypes.AUDIO_AC3.equals(mime)) audio = "Dolby Digital";
                    else if (f.channelCount >= 6) audio = "5.1";
                }
            }
        }
        detectedFps = fps;
        if (fps > 1f) matchTvRefreshRate(fps);
        if (qualityPill != null && height > 0) {
            String res = height >= 2000 ? "4K" : (height >= 1000 ? "1080P" : (height >= 700 ? "720P" : (height + "P")));
            if (fps >= 48f) res += " " + Math.round(fps) + "fps";
            qualityPill.setText(res);
            qualityPill.setVisibility(View.VISIBLE);
        }
        if (hdrPill != null) {
            if (!hdr.isEmpty()) {
                hdrPill.setText(hdr);
                hdrPill.setBackground(Ui.rounded(this, "Dolby Vision".equals(hdr) ? 0xCC7B2CBF : 0xCC0A84FF, 0, 0, 999));
                hdrPill.setVisibility(View.VISIBLE);
            } else {
                hdrPill.setVisibility(View.GONE);
            }
        }
        if (codecPill != null) {
            codecPill.setText(codec);
            codecPill.setVisibility(codec.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (audioPill != null) {
            audioPill.setText(audio);
            audioPill.setVisibility(audio.isEmpty() ? View.GONE : View.VISIBLE);
        }
        StringBuilder sb = new StringBuilder();
        if (width > 0 && height > 0) sb.append(width).append("×").append(height);
        if (fps > 1f) sb.append(" @ ").append(Math.round(fps)).append("fps");
        if (!hdr.isEmpty()) sb.append(" · ").append(hdr);
        if (!codec.isEmpty()) sb.append(" · ").append(codec);
        if (!audio.isEmpty()) sb.append(" · ").append(audio);
        detectedTechInfo = sb.toString();
    }

    /**
     * 自动为电视窗口匹配高刷防抖显示模式（对标 Apple TV / EplayerX）：
     *   - 24fps 电影 / 30fps / 60fps / 120fps → 优先锁定 120Hz（24×5=120、30×4=120、60×2=120，彻底消灭 60Hz 下的 3:2 Pulldown 画面抖动！）
     *   - 25fps / 50fps（国内直播/PAL）→ 优先锁定 100Hz 或 50Hz（精确整数倍，杜绝掉帧感）
     */
    private void matchTvRefreshRate(float videoFps) {
        if (!Ui.tv(this) || Build.VERSION.SDK_INT < 23 || videoFps < 10f) return;
        try {
            Display display = getWindowManager().getDefaultDisplay();
            if (display == null) return;
            Display.Mode[] modes = display.getSupportedModes();
            if (modes == null || modes.length <= 1) return;
            Display.Mode current = display.getMode();
            int curW = current != null ? current.getPhysicalWidth() : 0;
            int curH = current != null ? current.getPhysicalHeight() : 0;

            boolean want50Family = (Math.abs(videoFps - 25f) < 0.8f || Math.abs(videoFps - 50f) < 1.2f);
            float preferredHz = want50Family ? 100f : 120f;

            Display.Mode best = null;
            float bestScore = Float.MAX_VALUE;
            for (Display.Mode m : modes) {
                if (curW > 0 && (m.getPhysicalWidth() != curW || m.getPhysicalHeight() != curH)) continue;
                float hz = m.getRefreshRate();
                float ratio = hz / videoFps;
                float distToInt = Math.abs(ratio - Math.round(ratio));
                // 1. 强优先选择精确整数倍刷新率（如 24fps→120Hz 零抖动，绝不选 60Hz 的 2.5 倍 3:2 抖动！）
                // 2. 同为整数倍时优先更高刷新率（120Hz > 60Hz，100Hz > 50Hz）
                float score = distToInt * 200f + Math.abs(hz - preferredHz) * 0.15f;
                if (videoFps >= 55f && hz < 58f) score += 1000f;
                if (score < bestScore) {
                    bestScore = score;
                    best = m;
                }
            }
            if (best != null && (current == null || best.getModeId() != current.getModeId())) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = best.getModeId();
                getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) {}
    }

    private String currentRefreshLabel() {
        if (Build.VERSION.SDK_INT < 23) return "";
        try {
            Display d = getWindowManager().getDefaultDisplay();
            if (d != null && d.getMode() != null) {
                return Math.round(d.getMode().getRefreshRate()) + "Hz";
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private void pickRefreshMode() {
        if (Build.VERSION.SDK_INT < 23) return;
        try {
            Display d = getWindowManager().getDefaultDisplay();
            if (d == null) return;
            Display.Mode[] modes = d.getSupportedModes();
            if (modes == null || modes.length <= 1) { Ui.toast(this, "当前显示设备仅支持单一刷新率"); return; }
            Display.Mode cur = d.getMode();
            String[] labels = new String[modes.length];
            int checked = 0;
            for (int i = 0; i < modes.length; i++) {
                int hz = Math.round(modes[i].getRefreshRate());
                String hint = hz >= 115 ? "（电影 24/60fps 零抖动推荐）" : (hz >= 95 ? "（直播 25/50fps 推荐）" : "");
                labels[i] = hz + "Hz" + hint;
                if (cur != null && modes[i].getModeId() == cur.getModeId()) checked = i;
            }
            showPopover(settingsButton, "屏幕刷新率模式", labels, checked, false, n -> {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = modes[n].getModeId();
                getWindow().setAttributes(lp);
                Ui.toast(this, "已切换刷新率：" + Math.round(modes[n].getRefreshRate()) + "Hz");
            });
        } catch (Throwable ignored) {}
    }

    /** Infuse 音轨切换器（自动映射多国语言中文名称并支持即时切换）。 */
    private void pickAudioTrack() {
        if (player == null) return;
        List<String> labels = new ArrayList<>();
        final List<TrackGroup> groups = new ArrayList<>();
        final List<Integer> indices = new ArrayList<>();
        int checked = 0;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) {
                Format f = g.getTrackFormat(i);
                String lbl = friendlyLangName(f.language, f.label);
                if (lbl.isEmpty()) lbl = "音轨 " + (labels.size() + 1);
                String codecTag = "";
                String mime = f.sampleMimeType == null ? "" : f.sampleMimeType.toLowerCase(Locale.ROOT);
                if (MimeTypes.AUDIO_E_AC3_JOC.equals(mime)) codecTag = " · Atmos";
                else if (MimeTypes.AUDIO_TRUEHD.equals(mime)) codecTag = " · TrueHD";
                else if (MimeTypes.AUDIO_E_AC3.equals(mime) || MimeTypes.AUDIO_AC3.equals(mime)) codecTag = " · Dolby";
                if (f.channelCount >= 6) codecTag += " 5.1";
                lbl += codecTag;
                if (g.isTrackSelected(i)) checked = labels.size();
                labels.add(lbl);
                groups.add(g.getMediaTrackGroup());
                indices.add(i);
            }
        }
        if (labels.isEmpty()) { Ui.toast(this, "当前影片只有默认音轨"); return; }
        showPopover(audioButton, "选择音轨", labels.toArray(new String[0]), checked, false, n -> {
            TrackSelectionParameters params = player.getTrackSelectionParameters().buildUpon()
                    .setOverrideForType(new TrackSelectionOverride(groups.get(n), indices.get(n)))
                    .build();
            player.setTrackSelectionParameters(params);
            Ui.toast(this, "已切换音轨：" + labels.get(n));
        });
    }

    // ================= Infuse 级多国语言统一字幕引擎（多语言轨道 / 首选语言 / 统一排版 / 大小 / 颜色 / 阴影 / 位置） =================

    private static final String[] SUB_SIZE_NAMES = {"小 (0.8×)", "标准 (1.0×)", "大 (1.25×)", "特大 (1.55×)"};
    private static final float[] SUB_SIZE_SCALES = {0.80f, 1.00f, 1.25f, 1.55f};
    private static final String[] SUB_COLOR_NAMES = {"纯白", "暖黄", "冰蓝", "浅灰"};
    private static final int[] SUB_COLOR_VALUES = {0xFFFFFFFF, 0xFFFFE066, 0xFF8BE9FD, 0xFFD0D6E0};
    private static final String[] SUB_SHADOW_NAMES = {"柔和阴影（推荐）", "黑色粗描边", "半透黑底", "无阴影"};
    private static final String[] SUB_POS_NAMES = {"底部偏下", "标准位置（推荐）", "偏高位置"};
    private static final float[] SUB_POS_FRACTIONS = {0.032f, 0.068f, 0.115f};
    private static final String[] SUB_PREF_LANG_NAMES = {
            "简体中文（优先）", "繁体中文", "英语 (English)", "日语 (日本語)", "韩语 (한국어)", "法语 / 西语 / 德语", "默认关闭字幕"
    };
    private static final String[] SUB_PREF_LANG_CODES = {"zh", "zh-TW", "en", "ja", "ko", "fr", "off"};

    private String preferredSubtitleLangCode() {
        JSONObject p = store != null ? store.object("preferences") : new JSONObject();
        int idx = Math.max(0, Math.min(SUB_PREF_LANG_CODES.length - 1, p.optInt("sub_lang", 0)));
        return SUB_PREF_LANG_CODES[idx];
    }

    private static String[] expandLangPreferences(String code) {
        if ("zh-TW".equals(code)) return new String[]{"zh-Hant", "zh-TW", "zh-HK", "cht", "zh", "zho", "chi"};
        if ("en".equals(code)) return new String[]{"en", "eng", "en-US", "en-GB"};
        if ("ja".equals(code)) return new String[]{"ja", "jpn"};
        if ("ko".equals(code)) return new String[]{"ko", "kor"};
        if ("fr".equals(code)) return new String[]{"fr", "fra", "fre", "es", "spa", "de", "deu", "ger"};
        return new String[]{"zh-Hans", "zh-CN", "chs", "zh", "zho", "chi", "zh-TW", "zh-Hant"};
    }

    /** Infuse 级多国语言规范化显示名（自动识别简中/繁中/双语/英/日/韩/法/西/德/俄/泰/越/阿/葡/意等）。 */
    static String friendlyLangName(String code, String rawLabel) {
        String raw = rawLabel == null ? "" : rawLabel.trim();
        String c = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        String lowRaw = raw.toLowerCase(Locale.ROOT);
        String mapped = "";
        if (lowRaw.contains("简") || lowRaw.contains("chs") || lowRaw.contains("sc") || lowRaw.contains("simplified")
                || c.equals("zh-cn") || c.equals("zh-hans") || c.equals("chs") || c.equals("zh-sg")) {
            mapped = "简体中文";
        } else if (lowRaw.contains("繁") || lowRaw.contains("cht") || lowRaw.contains("tc") || lowRaw.contains("traditional")
                || c.equals("zh-tw") || c.equals("zh-hk") || c.equals("zh-hant") || c.equals("cht")) {
            mapped = "繁体中文";
        } else if (c.startsWith("zh") || c.equals("zho") || c.equals("chi") || lowRaw.contains("chinese") || lowRaw.contains("中文")) {
            mapped = "中文";
        } else if (c.startsWith("en") || c.equals("eng") || lowRaw.contains("english")) {
            mapped = "英语 (English)";
        } else if (c.startsWith("ja") || c.equals("jpn") || lowRaw.contains("japanese")) {
            mapped = "日语 (日本語)";
        } else if (c.startsWith("ko") || c.equals("kor") || lowRaw.contains("korean")) {
            mapped = "韩语 (한국어)";
        } else if (c.startsWith("fr") || c.equals("fra") || c.equals("fre") || lowRaw.contains("french")) {
            mapped = "法语 (Français)";
        } else if (c.startsWith("es") || c.equals("spa") || lowRaw.contains("spanish")) {
            mapped = "西班牙语 (Español)";
        } else if (c.startsWith("de") || c.equals("deu") || c.equals("ger") || lowRaw.contains("german")) {
            mapped = "德语 (Deutsch)";
        } else if (c.startsWith("ru") || c.equals("rus") || lowRaw.contains("russian")) {
            mapped = "俄语 (Русский)";
        } else if (c.startsWith("pt") || c.equals("por") || lowRaw.contains("portuguese")) {
            mapped = "葡萄牙语 (Português)";
        } else if (c.startsWith("it") || c.equals("ita") || lowRaw.contains("italian")) {
            mapped = "意大利语 (Italiano)";
        } else if (c.startsWith("th") || c.equals("tha") || lowRaw.contains("thai")) {
            mapped = "泰语 (ไทย)";
        } else if (c.startsWith("vi") || c.equals("vie") || lowRaw.contains("vietnamese")) {
            mapped = "越南语 (Tiếng Việt)";
        } else if (c.startsWith("ar") || c.equals("ara") || lowRaw.contains("arabic")) {
            mapped = "阿拉伯语 (العربية)";
        } else if (c.startsWith("id") || c.equals("ind")) {
            mapped = "印尼语 (Bahasa)";
        } else if (c.startsWith("ms") || c.equals("msa") || c.equals("may")) {
            mapped = "马来语 (Melayu)";
        }
        if (!mapped.isEmpty()) {
            if (!raw.isEmpty() && !raw.equalsIgnoreCase(c) && !raw.contains(mapped) && raw.length() <= 24) {
                return mapped + " · " + raw;
            }
            return mapped;
        }
        if (!raw.isEmpty()) return raw;
        if (!c.isEmpty() && !"und".equals(c)) return c.toUpperCase(Locale.ROOT);
        return "";
    }

    private void applySubtitleStyle() {
        if (video == null) return;
        SubtitleView subView = video.getSubtitleView();
        if (subView == null) return;
        JSONObject p = store != null ? store.object("preferences") : new JSONObject();
        int sizeIdx = Math.max(0, Math.min(SUB_SIZE_SCALES.length - 1, p.optInt("sub_size", 1)));
        int colorIdx = Math.max(0, Math.min(SUB_COLOR_VALUES.length - 1, p.optInt("sub_color", 0)));
        int shadowIdx = Math.max(0, Math.min(SUB_SHADOW_NAMES.length - 1, p.optInt("sub_shadow", 0)));
        int posIdx = Math.max(0, Math.min(SUB_POS_FRACTIONS.length - 1, p.optInt("sub_pos", 1)));
        boolean uniformStyle = p.optInt("sub_override", 1) == 1;

        int fg = SUB_COLOR_VALUES[colorIdx];
        int bg = (shadowIdx == 2) ? 0x99000000 : Color.TRANSPARENT;
        int edgeType = shadowIdx == 0 ? CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
                : (shadowIdx == 1 ? CaptionStyleCompat.EDGE_TYPE_OUTLINE : CaptionStyleCompat.EDGE_TYPE_NONE);
        int edgeColor = (shadowIdx == 0 || shadowIdx == 1) ? 0xE6000000 : Color.TRANSPARENT;

        // 默认覆盖 ASS/SSA/VTT 参差不齐的内嵌字体与样式，呈现 Infuse 般整齐划一的影院级字幕排版
        subView.setApplyEmbeddedStyles(!uniformStyle);
        subView.setApplyEmbeddedFontSizes(!uniformStyle);
        subView.setBottomPaddingFraction(SUB_POS_FRACTIONS[posIdx]);
        subView.setStyle(new CaptionStyleCompat(fg, bg, Color.TRANSPARENT, edgeType, edgeColor, Typeface.SANS_SERIF));
        subView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * SUB_SIZE_SCALES[sizeIdx]);
    }

    private void saveSubPref(String key, int value) {
        try {
            JSONObject p = store.object("preferences");
            p.put(key, value);
            store.putObject("preferences", p);
        } catch (Exception ignored) {}
        applySubtitleStyle();
    }

    /** 点击 CC 图标：在正上方弹出 Infuse 完整多语言字幕气泡（轨道 / 首选语言 / 大小 / 颜色 / 阴影 / 位置 / 统一排版）。 */
    private void pickSubtitleTrack() {
        JSONObject p = store.object("preferences");
        int sizeIdx = Math.max(0, Math.min(SUB_SIZE_NAMES.length - 1, p.optInt("sub_size", 1)));
        int colorIdx = Math.max(0, Math.min(SUB_COLOR_NAMES.length - 1, p.optInt("sub_color", 0)));
        int shadowIdx = Math.max(0, Math.min(SUB_SHADOW_NAMES.length - 1, p.optInt("sub_shadow", 0)));
        int posIdx = Math.max(0, Math.min(SUB_POS_NAMES.length - 1, p.optInt("sub_pos", 1)));
        int langIdx = Math.max(0, Math.min(SUB_PREF_LANG_NAMES.length - 1, p.optInt("sub_lang", 0)));
        boolean uniformStyle = p.optInt("sub_override", 1) == 1;

        String[] menu = {
                "字幕轨道选择（多国语言）  ▸",
                "首选字幕语言：" + SUB_PREF_LANG_NAMES[langIdx] + "  ▸",
                "字幕大小：" + SUB_SIZE_NAMES[sizeIdx] + "  ▸",
                "字幕颜色：" + SUB_COLOR_NAMES[colorIdx] + "  ▸",
                "字幕阴影：" + SUB_SHADOW_NAMES[shadowIdx] + "  ▸",
                "字幕位置：" + SUB_POS_NAMES[posIdx] + "  ▸",
                "统一影院排版（消除参差）：" + (uniformStyle ? "已开启" : "使用原片样式")
        };
        showPopover(subtitleButton, "Infuse 字幕设置", menu, -1, true, idx -> {
            if (idx == 0) pickSubtitleTrackList();
            else if (idx == 1) showPopover(subtitleButton, "首选字幕语言", SUB_PREF_LANG_NAMES, langIdx, false, n -> {
                saveSubPref("sub_lang", n);
                applyPreferredSubLangToPlayer(SUB_PREF_LANG_CODES[n]);
                Ui.toast(this, "首选字幕语言：" + SUB_PREF_LANG_NAMES[n]);
            });
            else if (idx == 2) showPopover(subtitleButton, "字幕大小", SUB_SIZE_NAMES, sizeIdx, false, n -> {
                saveSubPref("sub_size", n);
                Ui.toast(this, "字幕大小：" + SUB_SIZE_NAMES[n]);
            });
            else if (idx == 3) showPopover(subtitleButton, "字幕颜色", SUB_COLOR_NAMES, colorIdx, false, n -> {
                saveSubPref("sub_color", n);
                Ui.toast(this, "字幕颜色：" + SUB_COLOR_NAMES[n]);
            });
            else if (idx == 4) showPopover(subtitleButton, "字幕阴影 / 描边", SUB_SHADOW_NAMES, shadowIdx, false, n -> {
                saveSubPref("sub_shadow", n);
                Ui.toast(this, "字幕样式：" + SUB_SHADOW_NAMES[n]);
            });
            else if (idx == 5) showPopover(subtitleButton, "字幕高度位置", SUB_POS_NAMES, posIdx, false, n -> {
                saveSubPref("sub_pos", n);
                Ui.toast(this, "字幕位置：" + SUB_POS_NAMES[n]);
            });
            else {
                saveSubPref("sub_override", uniformStyle ? 0 : 1);
                dismissPopover();
                Ui.toast(this, uniformStyle ? "已切换为原片内嵌字幕样式" : "已开启统一影院字幕排版");
            }
        });
    }

    private void applyPreferredSubLangToPlayer(String code) {
        if (player == null) return;
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT);
        if ("off".equals(code)) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
             .setPreferredTextLanguages(expandLangPreferences(code));
        }
        player.setTrackSelectionParameters(b.build());
    }

    private void pickSubtitleTrackList() {
        if (player == null) return;
        List<String> labels = new ArrayList<>();
        final List<TrackGroup> groups = new ArrayList<>();
        final List<Integer> indices = new ArrayList<>();
        labels.add("关闭字幕");
        groups.add(null);
        indices.add(-1);
        int checked = 0;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < g.length; i++) {
                Format f = g.getTrackFormat(i);
                String lbl = friendlyLangName(f.language, f.label);
                if (lbl.isEmpty()) lbl = "字幕轨 " + labels.size();
                if (g.isTrackSelected(i)) checked = labels.size();
                labels.add(lbl);
                groups.add(g.getMediaTrackGroup());
                indices.add(i);
            }
        }
        if (labels.size() == 1) { dismissPopover(); Ui.toast(this, "当前片源未包含内封或外挂字幕"); return; }
        showPopover(subtitleButton, "选择多国语言字幕轨", labels.toArray(new String[0]), checked, false, n -> {
            TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
            if (n == 0) {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
            } else {
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                 .setOverrideForType(new TrackSelectionOverride(groups.get(n), indices.get(n)));
            }
            player.setTrackSelectionParameters(b.build());
            Ui.toast(this, "字幕：" + labels.get(n));
        });
    }

    /** Infuse 快捷设置气泡（锚定在齿轮图标正上方：倍速 / 画面比例 / 屏幕刷新率 / 收藏 / 实时媒体解码参数）。 */
    private void openInfuseSettings() {
        boolean faved = !items.isEmpty() && store.favorite(items.get(index));
        List<String> opts = new ArrayList<>();
        if (!live()) opts.add("播放速度  (" + playbackSpeed + "×)  ▸");
        opts.add("画面比例（适应 / 填满 / 裁切）  ▸");
        String hzLabel = currentRefreshLabel();
        if (Ui.tv(this) && !hzLabel.isEmpty()) opts.add("屏幕刷新率  (" + hzLabel + ")  ▸");
        opts.add(faved ? "取消收藏" : "加入我的收藏");
        if (!detectedTechInfo.isEmpty()) opts.add("流信息：" + detectedTechInfo);
        showPopover(settingsButton, "播放设置", opts.toArray(new String[0]), -1, true, n -> {
            int cur = n;
            if (!live()) {
                if (cur == 0) { pickSpeed(); return; }
                cur--;
            }
            if (cur == 0) { pickRatio(); return; }
            cur--;
            if (Ui.tv(this) && !hzLabel.isEmpty()) {
                if (cur == 0) { pickRefreshMode(); return; }
                cur--;
            }
            if (cur == 0) { dismissPopover(); toggleFavorite(); }
            else { dismissPopover(); if (!detectedTechInfo.isEmpty()) Ui.toast(this, detectedTechInfo); }
        });
    }

    private void pickSpeed() {
        final float[] speeds = {.75f, 1f, 1.25f, 1.5f, 2f};
        String[] labels = {"0.75×", "1.0×", "1.25×", "1.5×", "2.0×"};
        int checked = 1;
        for (int n = 0; n < speeds.length; n++) if (Math.abs(playbackSpeed - speeds[n]) < 0.01f) checked = n;
        showPopover(settingsButton, "播放速度", labels, checked, false, n -> {
            playbackSpeed = speeds[n];
            if (player != null) player.setPlaybackSpeed(playbackSpeed);
            if (speedButton != null) speedButton.setText(labels[n]);
            Ui.toast(this, "倍速：" + labels[n]);
        });
    }

    private void pickRatio() {
        String[] labels = {"适应屏幕（推荐）", "填满屏幕", "裁切放大"};
        showPopover(settingsButton, "画面比例", labels, -1, false, n -> {
            video.setResizeMode(new int[]{
                    AspectRatioFrameLayout.RESIZE_MODE_FIT,
                    AspectRatioFrameLayout.RESIZE_MODE_FILL,
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }[n]);
            Ui.toast(this, "画面：" + labels[n]);
        });
    }

    private void save() {
        if (player != null && !items.isEmpty()) {
            try {
                resume = player.getCurrentPosition();
                autoplay = player.getPlayWhenReady();
                store.remember(items.get(index), resume);
            } catch (Throwable ignored) {}
        }
    }

    private void change(int delta) {
        int next = index + delta;
        if (live() && !items.isEmpty()) {
            next = (next + items.size()) % items.size();
        } else if (next < 0 || next >= items.size()) {
            Ui.toast(this, "没有更多剧集");
            return;
        }
        save();
        index = next;
        consecutiveLiveAutoSkips = 0;
        resume = store.position(items.get(index).url);
        autoplay = true;
        prepare();
    }

    private void immersive() {
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean has) { super.onWindowFocusChanged(has); if (has) immersive(); }
    @Override protected void onStart() { super.onStart(); if (!exiting && !items.isEmpty()) prepare(); }
    @Override protected void onResume() { super.onResume(); immersive(); }

    @Override protected void onPause() {
        endHoldSeek();
        if (player != null) {
            try { player.setPlayWhenReady(false); } catch (Throwable ignored) {}
        }
        if (isFinishing()) {
            exiting = true;
            ui.removeCallbacksAndMessages(null);
            save();
            stopAndReleasePlayer();
        }
        super.onPause();
    }

    @Override protected void onStop() {
        ui.removeCallbacks(bufferWatch);
        ui.removeCallbacks(tickTask);
        save();
        stopAndReleasePlayer();
        super.onStop();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (mediaKey(event)) return true;
        int eventAction = event.getAction(), eventCode = event.getKeyCode();

        // 气泡弹窗开启时：按返回键仅收起气泡并把焦点还回原图标；上下确定键交由弹窗自身处理
        if (isPopoverVisible()) {
            if (eventCode == KeyEvent.KEYCODE_BACK || eventCode == KeyEvent.KEYCODE_ESCAPE) {
                if (eventAction == KeyEvent.ACTION_UP) dismissPopover();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        // 返回键统一处理：控件显示时先关闭控件（直播与点播/媒体库均适用）；控件已隐藏时立即停止播放并退出，绝不缩屏也不后台残留
        if (eventCode == KeyEvent.KEYCODE_BACK || eventCode == KeyEvent.KEYCODE_ESCAPE) {
            if (eventAction == KeyEvent.ACTION_DOWN) return true;
            if (eventAction == KeyEvent.ACTION_UP) {
                if (panelVisible() && !locked) { hidePanel(); return true; }
                exitPlayback();
                return true;
            }
            return true;
        }

        if (eventAction != KeyEvent.ACTION_DOWN
                && (eventCode == KeyEvent.KEYCODE_DPAD_LEFT || eventCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                && holdDir != 0) {
            endHoldSeek();
            return true;
        }

        boolean shown = panelVisible();
        if (!shown && eventAction == KeyEvent.ACTION_DOWN) {
            switch (eventCode) {
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_SPACE:
                    if (live()) showPanel(false);
                    else { togglePlay(); showPanel(false); }
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT: {
                    if (live()) { showPanel(false); return true; }
                    int dir = eventCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                    if (Ui.tv(this)) {
                        showPanel(false);
                        if (event.getRepeatCount() == 0) beginHoldSeek(dir);
                        return true;
                    }
                    seekBy(dir * 10000);
                    return true;
                }
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (live()) {
                        change(eventCode == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                    } else {
                        showPanel(false);
                    }
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    pickEpisode();
                    return true;
            }
        }

        if (Ui.tv(this) && shown) {
            if (focused() == null) focusTvSeek();
            boolean down = eventAction == KeyEvent.ACTION_DOWN;
            if (down) scheduleHidePanel();

            if (eventCode == KeyEvent.KEYCODE_DPAD_CENTER || eventCode == KeyEvent.KEYCODE_ENTER) {
                if (focused() == seek) {
                    if (!down && player != null) {
                        long d = player.getDuration();
                        showOsd(fmt(player.getCurrentPosition()) + (d > 0 ? " / " + fmt(d) : ""));
                    }
                    return true;
                }
            }
            if (eventCode == KeyEvent.KEYCODE_DPAD_LEFT || eventCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (focused() == seek) {
                    int dir = eventCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                    if (down) { if (event.getRepeatCount() == 0) beginHoldSeek(dir); }
                    else endHoldSeek();
                    return true;
                }
                if (down && moveButtonFocus(eventCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1)) {
                    scheduleHidePanel();
                    return true;
                }
                if (down) return true;
            }
            if (down) {
                if (eventCode == KeyEvent.KEYCODE_DPAD_UP) {
                    if (live()) { change(-1); return true; }
                    if (moveFocusUp()) { scheduleHidePanel(); return true; }
                } else if (eventCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (live()) { change(1); return true; }
                    if (moveFocusDown()) { scheduleHidePanel(); return true; }
                }
            }
            if (eventCode == KeyEvent.KEYCODE_DPAD_LEFT || eventCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    || eventCode == KeyEvent.KEYCODE_DPAD_UP || eventCode == KeyEvent.KEYCODE_DPAD_DOWN) return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private View focused() { return getCurrentFocus(); }

    private boolean moveButtonFocus(int dir) {
        if (tvButtons.isEmpty()) return false;
        View f = focused();
        int idx = -1;
        for (int n = 0; n < tvButtons.size(); n++) if (tvButtons.get(n) == f) { idx = n; break; }
        if (idx < 0) return false;
        for (int step = 1; step <= tvButtons.size(); step++) {
            int next = idx + dir * step;
            if (next < 0 || next >= tvButtons.size()) break;
            View target = tvButtons.get(next);
            if (target.getVisibility() != View.VISIBLE) continue;
            target.requestFocus();
            return true;
        }
        return true;
    }

    private boolean moveFocusUp() {
        View f = focused();
        if (f == null) return false;
        if (f == seek) {
            if (titleBack != null && titleVisible() && titleBack.requestFocus()) return true;
            return false;
        }
        if (tvButtonRow != null && isDescendantOf(f, tvButtonRow)) {
            if (seek != null && tvProgRow != null && tvProgRow.getVisibility() == View.VISIBLE && seek.requestFocus()) return true;
            if (titleBack != null && titleVisible() && titleBack.requestFocus()) return true;
        }
        return false;
    }

    private boolean moveFocusDown() {
        View f = focused();
        if (f == null) return false;
        View primaryBtn = (playButton != null && playButton.getVisibility() == View.VISIBLE) ? playButton : listButton;
        if (f == titleBack) {
            if (seek != null && tvProgRow != null && tvProgRow.getVisibility() == View.VISIBLE && seek.requestFocus()) return true;
            if (primaryBtn != null && primaryBtn.requestFocus()) return true;
            return false;
        }
        if (f == seek) {
            if (primaryBtn != null && primaryBtn.requestFocus()) return true;
        }
        return false;
    }

    private static boolean isDescendantOf(View v, ViewGroup ancestor) {
        View p = v;
        while (p != null) {
            if (p == ancestor) return true;
            p = (p.getParent() instanceof View) ? (View) p.getParent() : null;
        }
        return false;
    }

    private boolean mediaKey(KeyEvent event) {
        if (player == null) return false;
        int code = event.getKeyCode();
        if (event.getAction() != KeyEvent.ACTION_DOWN) return isMediaKey(code);
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) { player.seekForward(); return true; }
        if (code == KeyEvent.KEYCODE_MEDIA_REWIND) { player.seekBack(); return true; }
        if (event.getRepeatCount() != 0) return true;
        switch (code) {
            case KeyEvent.KEYCODE_MUSIC:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: togglePlay(); return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: player.play(); return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: player.pause(); return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT: if (player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)) player.seekToNext(); return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: if (player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)) player.seekToPrevious(); return true;
        }
        return false;
    }

    private static boolean isMediaKey(int code) {
        return code == KeyEvent.KEYCODE_MUSIC || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PAUSE
                || code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS
                || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND;
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (!items.isEmpty() && items.get(index).live
                && (key == KeyEvent.KEYCODE_CHANNEL_UP || key == KeyEvent.KEYCODE_CHANNEL_DOWN)) {
            change(key == KeyEvent.KEYCODE_CHANNEL_UP ? 1 : -1);
            return true;
        }
        return super.onKeyDown(key, event);
    }

    @Override public void onBackPressed() {
        if (isPopoverVisible()) { dismissPopover(); return; }
        if (fullscreen) { exitFullscreen(); return; }
        if (panelVisible() && !locked) { hidePanel(); return; }
        exitPlayback();
    }

    @Override protected void onDestroy() {
        exiting = true;
        ui.removeCallbacksAndMessages(null);
        stopAndReleasePlayer();
        failoverPool.shutdownNow();
        String file = getIntent().getStringExtra("playlistFile");
        if (isFinishing() && file != null && file.startsWith("play-") && !file.contains("/")) {
            new File(getCacheDir(), file).delete();
        }
        String fbFile = getIntent().getStringExtra("fallbackFile");
        if (isFinishing() && fbFile != null && fbFile.startsWith("play-fb-") && !fbFile.contains("/")) {
            new File(getCacheDir(), fbFile).delete();
        }
        super.onDestroy();
    }
}
