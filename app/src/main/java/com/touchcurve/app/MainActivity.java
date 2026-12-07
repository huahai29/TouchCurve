package com.touchcurve.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final String PREFS_NAME = "touchcurve_prefs";
    private static final String KEY_CLOUD_URL = "cloud_base_url";
    private static final String KEY_DARK_MODE = "high_contrast_dark";
    private static final String KEY_PLAY_SPEED = "playback_speed_idx";
    private static final int REQUEST_VOICE_INPUT = 1001;

    private static final int TAB_EXPLORE = 0;
    private static final int TAB_QA = 1;
    private static final int TAB_LIBRARY = 2;

    private static final float[] SPEED_VALUES = {1.0f, 1.5f, 0.75f};
    private static final String[] SPEED_LABELS = {"1.0×", "1.5×", "0.75×"};

    /** Retains Q&A turns per chartId across theme switches and screen rotations. */
    private static final Map<String, List<ChatTurn>> CHAT_HISTORY = new HashMap<>();

    private static final class ChatTurn {
        final String userText;
        final CloudQaClient.QaResult assistantResult;

        private ChatTurn(String userText, CloudQaClient.QaResult assistantResult) {
            this.userText = userText;
            this.assistantResult = assistantResult;
        }

        static ChatTurn user(String text) {
            return new ChatTurn(text, null);
        }

        static ChatTurn assistant(CloudQaClient.QaResult result) {
            return new ChatTurn(null, result);
        }
    }

    private final List<ChartContract.Chart> charts = ChartContract.DemoCharts.all();

    private SharedPreferences prefs;
    private UiTheme.Palette p;
    private TonePlayer tone;
    private CloudQaClient qaClient;
    private TextToSpeech speech;
    private AccessibilityManager accessibility;

    private boolean speechReady;
    private int activeTab = TAB_EXPLORE;
    private int activeChartIndex;
    private int speedIndex;
    private boolean comparing;
    private boolean jumpInProgress;
    private boolean cameFromQa;
    private String lastFeatureText;

    // Navigation & pages
    private LinearLayout rootShell;
    private View explorePage;
    private View qaPage;
    private View libraryPage;
    private LinearLayout bottomNav;
    private final LinearLayout[] navTabs = new LinearLayout[3];
    private final FrameLayout[] navIconPills = new FrameLayout[3];
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];

    // Explore page views
    private TextView headerSubtitleView;
    private TextView chartTitleView;
    private ImageButton cloudBadgeBtn;
    private ImageView readoutSwatchView;
    private TextView readoutEyebrow;
    private LinearLayout readoutTagsRow;
    private TextView heroValueView;
    private TextView readoutDetailView;
    private ChartView chartView;
    private LinearLayout contextStrip;
    private TextView featurePill;
    private UiTheme.IconPillButton replayRangeBtn;
    private UiTheme.IconPillButton clearHighlightBtn;
    private UiTheme.IconPillButton backToQaBtn;
    private LinearLayout segmentedTrack;
    private final LinearLayout[] segmentItems = new LinearLayout[3];
    private final ImageView[] segmentSwatches = new ImageView[3];
    private final TextView[] segmentLabels = new TextView[3];
    private Button speedBtn;
    private ImageButton prevBtn;
    private UiTheme.IconPillButton playBtn;
    private ImageButton nextBtn;
    private ImageButton speakBtn;

    // Q&A page views
    private TextView qaChartSubtitle;
    private Button clearChatBtn;
    private ScrollView qaScroll;
    private LinearLayout qaEmptyState;
    private LinearLayout qaEmptyPrompts;
    private LinearLayout qaMessageList;
    private LinearLayout qaQuickRow;
    private EditText questionInput;
    private LinearLayout loadingBubble;

    // Library & Settings page views
    private LinearLayout libraryChartsContainer;
    private TextView libraryCloudStatusTitle;
    private TextView libraryCloudStatusSub;
    private UiTheme.IconPillButton libraryCloudClearBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean darkMode = prefs.getBoolean(KEY_DARK_MODE, false);
        p = UiTheme.palette(darkMode);

        speedIndex = Math.max(0, Math.min(SPEED_VALUES.length - 1, prefs.getInt(KEY_PLAY_SPEED, 0)));
        accessibility = getSystemService(AccessibilityManager.class);
        qaClient = new CloudQaClient();

        Handler main = new Handler(Looper.getMainLooper());
        speech = new TextToSpeech(this, status -> main.post(() -> initializeVoice(status)));
        tone = new TonePlayer(() -> runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                Toast.makeText(this, R.string.audio_unavailable, Toast.LENGTH_LONG).show();
            }
        }));

        buildRootShell();
        applyPlaybackSpeed();

        if (savedInstanceState != null) {
            activeChartIndex = Math.max(0, Math.min(charts.size() - 1, savedInstanceState.getInt("chartIndex", 0)));
            selectChart(activeChartIndex, false, true);
            comparing = savedInstanceState.getBoolean("comparing", false);
            chartView.setSeries(savedInstanceState.getInt("series", 0));
            chartView.setComparing(comparing);
            int hlStart = savedInstanceState.getInt("hlStart", -1);
            int hlEnd = savedInstanceState.getInt("hlEnd", -1);
            if (hlStart >= 0 && hlEnd >= hlStart) {
                chartView.setHighlightRange(hlStart, hlEnd, getString(R.string.range_badge_decline));
            }
            chartView.setCursor(savedInstanceState.getDouble("cursor", 0.0), false);
            cameFromQa = savedInstanceState.getBoolean("cameFromQa", false);
            activeTab = savedInstanceState.getInt("activeTab", TAB_EXPLORE);
            updateContextStrip();
            updateSegmentedControl();
            updateReadout(false);
            switchTab(activeTab, false);
        } else {
            selectChart(0, false, true);
            switchTab(TAB_EXPLORE, false);
        }
    }

    private void buildRootShell() {
        rootShell = new LinearLayout(this);
        rootShell.setOrientation(LinearLayout.VERTICAL);
        rootShell.setBackgroundColor(p.bgCanvas);

        FrameLayout contentFrame = new FrameLayout(this);
        explorePage = buildExplorePage();
        qaPage = buildQaPage();
        libraryPage = buildLibraryPage();

        contentFrame.addView(explorePage, new FrameLayout.LayoutParams(-1, -1));
        contentFrame.addView(qaPage, new FrameLayout.LayoutParams(-1, -1));
        contentFrame.addView(libraryPage, new FrameLayout.LayoutParams(-1, -1));

        rootShell.addView(contentFrame, new LinearLayout.LayoutParams(-1, 0, 1f));

        bottomNav = buildBottomNavigation();
        rootShell.addView(bottomNav, new LinearLayout.LayoutParams(-1, -2));
        updateCloudIndicator();

        if (Build.VERSION.SDK_INT >= 35) {
            rootShell.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                boolean imeVisible = ime.bottom > sys.bottom;
                bottomNav.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
                int bottomPad = Math.max(sys.bottom, ime.bottom);
                rootShell.setPadding(sys.left, sys.top, sys.right, bottomPad);
                return insets;
            });
        }

        setContentView(rootShell);
        UiTheme.applyWindowChrome(this, p);
        if (Build.VERSION.SDK_INT >= 35) rootShell.requestApplyInsets();
    }

    // =========================================================================
    // TAB 0: EXPLORE (Editorial Header + Unified Studio Card + Tactile Console)
    // =========================================================================

    private View buildExplorePage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(14), dp(18), dp(18));
        scroll.addView(container);

        // 1. Minimalist Editorial Header
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleSelector = new LinearLayout(this);
        titleSelector.setOrientation(LinearLayout.VERTICAL);
        titleSelector.setClickable(true);
        titleSelector.setFocusable(true);
        titleSelector.setMinimumHeight(dp(48));
        titleSelector.setGravity(Gravity.CENTER_VERTICAL);
        titleSelector.setContentDescription(getString(R.string.cd_chart_picker));
        titleSelector.setOnClickListener(v -> showQuickChartPicker());

        headerSubtitleView = makeText("", 12f, p.inkMuted);
        headerSubtitleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleSelector.addView(headerSubtitleView);

        LinearLayout titleLine = new LinearLayout(this);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        chartTitleView = makeHeading("", 20);
        chartTitleView.setLetterSpacing(-0.01f);
        chartTitleView.setSingleLine(true);
        chartTitleView.setEllipsize(TextUtils.TruncateAt.END);
        titleLine.addView(chartTitleView, new LinearLayout.LayoutParams(-2, -2));

        ImageView chev = new ImageView(this);
        chev.setImageResource(R.drawable.ic_chevron_down);
        chev.setImageTintList(ColorStateList.valueOf(p.inkSecondary));
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        chLp.leftMargin = dp(3);
        titleLine.addView(chev, chLp);
        addWithMargin(titleSelector, titleLine, 2);

        topBar.addView(titleSelector, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageButton themeBtn = makeCircleIconButton(
                R.drawable.ic_contrast, p.surfaceAlt, p.inkPrimary, 40,
                getString(R.string.cd_theme_toggle));
        themeBtn.setOnClickListener(v -> toggleTheme());
        LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        thLp.leftMargin = dp(6);
        topBar.addView(themeBtn, thLp);

        ImageButton summaryShortcutBtn = makeCircleIconButton(
                R.drawable.ic_sparkle, p.surfaceAlt, p.inkPrimary, 40,
                getString(R.string.cd_summary));
        summaryShortcutBtn.setOnClickListener(v -> {
            switchTab(TAB_QA, true);
            requestSummary();
        });
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        sumLp.leftMargin = dp(6);
        topBar.addView(summaryShortcutBtn, sumLp);

        cloudBadgeBtn = makeCircleIconButton(
                R.drawable.ic_settings, p.surfaceAlt, p.inkPrimary, 40,
                getString(R.string.cd_settings));
        cloudBadgeBtn.setOnClickListener(v -> showCloudConfigDialog());
        LinearLayout.LayoutParams cfgLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        cfgLp.leftMargin = dp(6);
        topBar.addView(cloudBadgeBtn, cfgLp);

        container.addView(topBar);

        // 2. Unified Hero Chart Studio Card (Readout + Seamless Chart + Segmented Switcher)
        LinearLayout studioCard = makeStudioCard(26, 2.5f, 18, 18);

        // Top Eyebrow & Quiet Status Tags
        LinearLayout eyebrowRow = new LinearLayout(this);
        eyebrowRow.setOrientation(LinearLayout.HORIZONTAL);
        eyebrowRow.setGravity(Gravity.CENTER_VERTICAL);

        readoutSwatchView = new ImageView(this);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        swLp.rightMargin = dp(7);
        eyebrowRow.addView(readoutSwatchView, swLp);

        readoutEyebrow = makeText("", 13f, p.inkSecondary);
        readoutEyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        eyebrowRow.addView(readoutEyebrow, new LinearLayout.LayoutParams(0, -2, 1f));

        readoutTagsRow = new LinearLayout(this);
        readoutTagsRow.setOrientation(LinearLayout.HORIZONTAL);
        eyebrowRow.addView(readoutTagsRow);
        studioCard.addView(eyebrowRow);

        // Editorial Hero Number (Deep Ink, large & clean)
        heroValueView = makeText("", 34f, p.inkPrimary);
        heroValueView.setTypeface(Typeface.DEFAULT_BOLD);
        heroValueView.setLetterSpacing(-0.02f);
        addWithMargin(studioCard, heroValueView, 4);

        // Full Spoken / Detail Caption (TalkBack Focus & Polite Live Region)
        readoutDetailView = makeText("", 13.5f, p.inkSecondary);
        readoutDetailView.setLineSpacing(0f, 1.25f);
        readoutDetailView.setFocusable(true);
        addWithMargin(studioCard, readoutDetailView, 2);

        // Subtle hairline separating readout header from chart stage
        View innerHairline = new View(this);
        innerHairline.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams hlLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        hlLp.topMargin = dp(12);
        studioCard.addView(innerHairline, hlLp);

        // Seamless Embedded ChartView
        chartView = new ChartView(this, charts.get(0), p, tone, new ChartView.Listener() {
            @Override
            public void onCursorChanged(boolean discrete) {
                updateReadout(discrete);
            }

            @Override
            public void onFeatureDetected(ChartContract.FeatureMarker marker) {
                lastFeatureText = marker.label;
                updateContextStrip();
                updateReadoutTags();
            }

            @Override
            public void onPlaybackStateChanged(boolean playing) {
                updatePlayButton(playing);
            }

            @Override
            public void onTouchExplorationStarted() {
                comparing = false;
                chartView.setComparing(false);
                updateSegmentedControl();
                if (speechReady) speech.stop();
            }
        });
        LinearLayout.LayoutParams chartLp = new LinearLayout.LayoutParams(-1, dp(248));
        chartLp.topMargin = dp(6);
        studioCard.addView(chartView, chartLp);

        // Contextual Range / Return-to-Q&A Action Strip (inside card when active)
        contextStrip = new LinearLayout(this);
        contextStrip.setOrientation(LinearLayout.HORIZONTAL);
        contextStrip.setGravity(Gravity.CENTER_VERTICAL);
        contextStrip.setVisibility(View.GONE);

        featurePill = makePillText("", p.surfaceAlt, p.inkSecondary, 0);
        contextStrip.addView(featurePill);

        contextStrip.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        replayRangeBtn = makeCompactIconPill(
                R.drawable.ic_replay, getString(R.string.replay_range), p.series1Soft, p.series1, 0);
        replayRangeBtn.setOnClickListener(v -> replayHighlightedRange());
        contextStrip.addView(replayRangeBtn);

        clearHighlightBtn = makeCompactIconPill(
                0, getString(R.string.clear_highlight), p.surfaceAlt, p.inkSecondary, 0);
        clearHighlightBtn.setOnClickListener(v -> {
            chartView.clearHighlightRange();
            updateContextStrip();
        });
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(-2, -2);
        clrLp.leftMargin = dp(6);
        contextStrip.addView(clearHighlightBtn, clrLp);

        backToQaBtn = makeCompactIconPill(
                R.drawable.ic_qa, getString(R.string.return_to_qa), p.surfaceAlt, p.inkPrimary, 0);
        backToQaBtn.setOnClickListener(v -> switchTab(TAB_QA, true));
        LinearLayout.LayoutParams bqLp = new LinearLayout.LayoutParams(-2, -2);
        bqLp.leftMargin = dp(6);
        contextStrip.addView(backToQaBtn, bqLp);

        addWithMargin(studioCard, contextStrip, 8);

        // Integrated Low-Profile Segmented Switcher (with geometric swatches, zero ASCII dots)
        segmentedTrack = new LinearLayout(this);
        segmentedTrack.setOrientation(LinearLayout.HORIZONTAL);
        segmentedTrack.setBackground(UiTheme.segmentedTrack(this, p));
        segmentedTrack.setPadding(dp(3.5f), dp(3.5f), dp(3.5f), dp(3.5f));

        for (int i = 0; i < 3; i++) {
            final int segIdx = i;
            LinearLayout seg = new LinearLayout(this) {
                @Override
                public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(info);
                    info.setClassName("android.widget.Button");
                }
            };
            seg.setOrientation(LinearLayout.HORIZONTAL);
            seg.setGravity(Gravity.CENTER);
            seg.setMinimumHeight(dp(38));
            seg.setPadding(dp(8), dp(6), dp(8), dp(6));
            seg.setClickable(true);
            seg.setFocusable(true);
            seg.setOnClickListener(v -> onSegmentClicked(segIdx));

            ImageView swatch = new ImageView(this);
            swatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams sIconLp = new LinearLayout.LayoutParams(dp(8), dp(8));
            sIconLp.rightMargin = dp(6);
            seg.addView(swatch, sIconLp);
            if (i == 2) swatch.setVisibility(View.GONE);

            TextView lbl = new TextView(this);
            lbl.setTextSize(13f);
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            lbl.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            seg.addView(lbl);

            segmentItems[i] = seg;
            segmentSwatches[i] = swatch;
            segmentLabels[i] = lbl;

            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) sLp.leftMargin = dp(3);
            segmentedTrack.addView(seg, sLp);
        }
        addWithMargin(studioCard, segmentedTrack, 12);

        addWithMargin(container, studioCard, 14);

        // 3. Sculpted Hardware-Inspired Tactile Audio Console
        LinearLayout console = makeStudioCard(28, 2f, 12, 10);
        console.setOrientation(LinearLayout.HORIZONTAL);
        console.setGravity(Gravity.CENTER_VERTICAL);

        speedBtn = new Button(this);
        speedBtn.setAllCaps(false);
        speedBtn.setTextSize(12.5f);
        speedBtn.setTypeface(Typeface.DEFAULT_BOLD);
        speedBtn.setTextColor(p.inkSecondary);
        speedBtn.setMinimumWidth(dp(48));
        speedBtn.setMinimumHeight(dp(44));
        speedBtn.setPadding(dp(10), 0, dp(10), 0);
        speedBtn.setStateListAnimator(null);
        speedBtn.setBackground(UiTheme.filledButton(this, p, p.surfaceAlt, 0, 22));
        speedBtn.setOnClickListener(v -> cyclePlaybackSpeed());
        console.addView(speedBtn, new LinearLayout.LayoutParams(-2, dp(44)));

        prevBtn = makeCircleIconButton(
                R.drawable.ic_prev, p.surfaceAlt, p.inkPrimary, 44,
                getString(R.string.cd_prev));
        prevBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(-1);
        });
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        pvLp.leftMargin = dp(8);
        console.addView(prevBtn, pvLp);

        playBtn = new UiTheme.IconPillButton(this);
        playBtn.setMinimumHeight(dp(48));
        playBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        playBtn.configure(
                R.drawable.ic_play, getString(R.string.play_full), 15f,
                p.ctaFg, 18, UiTheme.filledButton(this, p, p.ctaBg, 0, 24));
        playBtn.setContentDescription(getString(R.string.cd_play));
        playBtn.setOnClickListener(v -> togglePlayFull());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        playLp.leftMargin = dp(8);
        playLp.rightMargin = dp(8);
        console.addView(playBtn, playLp);

        nextBtn = makeCircleIconButton(
                R.drawable.ic_next, p.surfaceAlt, p.inkPrimary, 44,
                getString(R.string.cd_next));
        nextBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(1);
        });
        console.addView(nextBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        speakBtn = makeCircleIconButton(
                R.drawable.ic_volume, p.series1Soft, p.series1, 44,
                getString(R.string.cd_speak));
        speakBtn.setOnClickListener(v -> {
            updateReadout(true);
            chartView.playDiscreteStepCue((int) Math.round(chartView.cursor()));
        });
        LinearLayout.LayoutParams spkLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        spkLp.leftMargin = dp(8);
        console.addView(speakBtn, spkLp);

        addWithMargin(container, console, 14);

        return scroll;
    }

    // =========================================================================
    // TAB 1: Q&A (Quiet Editorial Conversation + Tonal Return-to-Chart Chips)
    // =========================================================================

    private View buildQaPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        // Seamless Editorial Header on Warm Canvas
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(18), dp(14), dp(18), dp(10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView qaTitle = makeHeading(getString(R.string.qa_heading), 22);
        qaTitle.setLetterSpacing(-0.01f);
        titleCol.addView(qaTitle);
        qaChartSubtitle = makeText("", 12.5f, p.inkMuted);
        qaChartSubtitle.setSingleLine(true);
        qaChartSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        addWithMargin(titleCol, qaChartSubtitle, 2);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        clearChatBtn = new Button(this);
        clearChatBtn.setText(R.string.clear_chat);
        clearChatBtn.setTextSize(12.5f);
        clearChatBtn.setAllCaps(false);
        clearChatBtn.setTextColor(p.inkSecondary);
        clearChatBtn.setMinimumWidth(0);
        clearChatBtn.setMinimumHeight(dp(38));
        clearChatBtn.setPadding(dp(12), dp(4), dp(12), dp(4));
        clearChatBtn.setStateListAnimator(null);
        clearChatBtn.setBackground(UiTheme.filledButton(this, p, p.surfaceAlt, 0, 19));
        clearChatBtn.setVisibility(View.GONE);
        clearChatBtn.setOnClickListener(v -> clearCurrentChartChat());
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(-2, -2);
        ccLp.rightMargin = dp(8);
        topBar.addView(clearChatBtn, ccLp);

        UiTheme.IconPillButton summaryBtn = makeCompactIconPill(
                R.drawable.ic_sparkle, getString(R.string.summary_button), p.series1Soft, p.series1, 0);
        summaryBtn.setMinimumHeight(dp(38));
        summaryBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        summaryBtn.setOnClickListener(v -> requestSummary());
        topBar.addView(summaryBtn, new LinearLayout.LayoutParams(-2, -2));

        page.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        // Scrollable Chat Stream
        qaScroll = new ScrollView(this);
        qaScroll.setFillViewport(true);
        qaScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout streamWrap = new LinearLayout(this);
        streamWrap.setOrientation(LinearLayout.VERTICAL);
        streamWrap.setPadding(dp(18), dp(8), dp(18), dp(16));

        qaEmptyState = new LinearLayout(this);
        qaEmptyState.setOrientation(LinearLayout.VERTICAL);
        qaEmptyState.setPadding(dp(2), dp(12), dp(2), dp(12));

        TextView emptyTitle = makeHeading(getString(R.string.qa_empty_title), 18);
        qaEmptyState.addView(emptyTitle);

        TextView emptyDesc = makeText(getString(R.string.qa_empty_desc), 13.5f, p.inkSecondary);
        emptyDesc.setLineSpacing(0f, 1.35f);
        addWithMargin(qaEmptyState, emptyDesc, 4);

        qaEmptyPrompts = new LinearLayout(this);
        qaEmptyPrompts.setOrientation(LinearLayout.VERTICAL);
        addWithMargin(qaEmptyState, qaEmptyPrompts, 16);

        streamWrap.addView(qaEmptyState);

        qaMessageList = new LinearLayout(this);
        qaMessageList.setOrientation(LinearLayout.VERTICAL);
        streamWrap.addView(qaMessageList);

        qaScroll.addView(streamWrap);
        page.addView(qaScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Clean Docked Composer Bar
        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.VERTICAL);
        composer.setBackgroundColor(p.surface);

        View topDivider = new View(this);
        topDivider.setBackgroundColor(p.divider);
        composer.addView(topDivider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setPadding(dp(14), dp(9), dp(14), dp(4));
        qaQuickRow = new LinearLayout(this);
        qaQuickRow.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(qaQuickRow);
        composer.addView(chipScroll);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(14), dp(4), dp(14), dp(10));

        questionInput = new EditText(this);
        questionInput.setHint(R.string.question_hint);
        questionInput.setTextSize(15);
        questionInput.setTextColor(p.inkPrimary);
        questionInput.setHintTextColor(p.inkMuted);
        questionInput.setBackground(UiTheme.surface(this, p.surfaceAlt, 24));
        questionInput.setPadding(dp(16), dp(10), dp(16), dp(10));
        questionInput.setMinimumHeight(dp(44));
        questionInput.setSingleLine(true);
        questionInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        questionInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE) {
                submitQuestion(questionInput.getText().toString());
                return true;
            }
            return false;
        });
        inputRow.addView(questionInput, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageButton voiceBtn = makeCircleIconButton(
                R.drawable.ic_mic, p.surfaceAlt, p.inkPrimary, 44,
                getString(R.string.cd_voice_input));
        voiceBtn.setOnClickListener(v -> startVoiceQuestion());
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        micLp.leftMargin = dp(8);
        inputRow.addView(voiceBtn, micLp);

        ImageButton sendBtn = makeCircleIconButton(
                R.drawable.ic_send, p.ctaBg, p.ctaFg, 44,
                getString(R.string.cd_send));
        sendBtn.setOnClickListener(v -> submitQuestion(questionInput.getText().toString()));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        sendLp.leftMargin = dp(6);
        inputRow.addView(sendBtn, sendLp);

        composer.addView(inputRow);
        page.addView(composer, new LinearLayout.LayoutParams(-1, -2));

        return page;
    }

    // =========================================================================
    // TAB 2: LIBRARY & SETTINGS (Gallery Sparkline Cards & Preferences)
    // =========================================================================

    private View buildLibraryPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(14), dp(18), dp(24));
        scroll.addView(container);

        TextView pageTitle = makeHeading(getString(R.string.library_heading), 22);
        pageTitle.setLetterSpacing(-0.01f);
        container.addView(pageTitle);

        TextView chartsHeading = makeText(getString(R.string.library_section_charts), 13f, p.inkMuted);
        chartsHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, chartsHeading, 18);

        libraryChartsContainer = new LinearLayout(this);
        libraryChartsContainer.setOrientation(LinearLayout.VERTICAL);
        addWithMargin(container, libraryChartsContainer, 8);

        TextView appHeading = makeText(getString(R.string.library_section_appearance), 13f, p.inkMuted);
        appHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, appHeading, 20);

        LinearLayout appearanceCard = makeStudioCard(22, 1.5f, 18, 16);
        appearanceCard.addView(makeHeading(
                getString(p.dark ? R.string.theme_label_dark : R.string.theme_label_light), 16));
        TextView appDesc = makeText(getString(R.string.library_appearance_desc), 13.5f, p.inkSecondary);
        appDesc.setLineSpacing(0f, 1.35f);
        addWithMargin(appearanceCard, appDesc, 5);

        UiTheme.IconPillButton themeSwitchBtn = makeCompactIconPill(
                R.drawable.ic_contrast, getString(R.string.theme_switch_btn), p.surfaceAlt, p.inkPrimary, 0);
        themeSwitchBtn.setMinimumHeight(dp(42));
        themeSwitchBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        themeSwitchBtn.setOnClickListener(v -> toggleTheme());
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(-2, -2);
        tsLp.topMargin = dp(12);
        appearanceCard.addView(themeSwitchBtn, tsLp);
        addWithMargin(container, appearanceCard, 8);

        TextView cloudHeading = makeText(getString(R.string.library_section_cloud), 13f, p.inkMuted);
        cloudHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, cloudHeading, 20);

        LinearLayout cloudCard = makeStudioCard(22, 1.5f, 18, 16);
        libraryCloudStatusTitle = makeHeading("", 16);
        cloudCard.addView(libraryCloudStatusTitle);
        libraryCloudStatusSub = makeText("", 13.5f, p.inkSecondary);
        libraryCloudStatusSub.setLineSpacing(0f, 1.3f);
        addWithMargin(cloudCard, libraryCloudStatusSub, 5);

        LinearLayout cloudActions = new LinearLayout(this);
        cloudActions.setOrientation(LinearLayout.HORIZONTAL);
        UiTheme.IconPillButton configBtn = makeCompactIconPill(
                R.drawable.ic_settings, getString(R.string.cloud_config), p.surfaceAlt, p.inkPrimary, 0);
        configBtn.setMinimumHeight(dp(42));
        configBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        configBtn.setOnClickListener(v -> showCloudConfigDialog());
        cloudActions.addView(configBtn);

        libraryCloudClearBtn = makeCompactIconPill(
                0, getString(R.string.cloud_dialog_clear), p.surfaceAlt, p.inkSecondary, 0);
        libraryCloudClearBtn.setMinimumHeight(dp(42));
        libraryCloudClearBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        libraryCloudClearBtn.setOnClickListener(v -> {
            prefs.edit().remove(KEY_CLOUD_URL).apply();
            updateCloudIndicator();
            Toast.makeText(this, R.string.cloud_cleared, Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(-2, -2);
        clLp.leftMargin = dp(8);
        cloudActions.addView(libraryCloudClearBtn, clLp);

        addWithMargin(cloudCard, cloudActions, 12);
        addWithMargin(container, cloudCard, 8);

        TextView guideHeading = makeText(getString(R.string.library_section_guide), 13f, p.inkMuted);
        guideHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, guideHeading, 20);

        LinearLayout guideCard = makeStudioCard(22, 1.5f, 18, 16);
        TextView guideText = makeText(getString(R.string.library_guide_text), 13.5f, p.inkSecondary);
        guideText.setLineSpacing(0f, 1.45f);
        guideCard.addView(guideText);
        addWithMargin(container, guideCard, 8);

        return scroll;
    }

    // =========================================================================
    // MINIMALIST BOTTOM NAVIGATION BAR
    // =========================================================================

    private LinearLayout buildBottomNavigation() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(p.surface);

        View topHairline = new View(this);
        topHairline.setBackgroundColor(p.divider);
        bar.addView(topHairline, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(12), dp(6), dp(12), dp(6));

        int[] icons = {R.drawable.ic_explore, R.drawable.ic_qa, R.drawable.ic_library};
        int[] labels = {R.string.tab_explore, R.string.tab_qa, R.string.tab_library};

        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setMinimumHeight(dp(50));
            item.setContentDescription(getString(labels[i]));
            item.setOnClickListener(v -> switchTab(tabIdx, true));

            FrameLayout pill = new FrameLayout(this);
            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            pill.addView(icon, new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER));
            item.addView(pill, new LinearLayout.LayoutParams(dp(52), dp(28)));

            TextView lbl = new TextView(this);
            lbl.setText(labels[i]);
            lbl.setTextSize(11.5f);
            lbl.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, -2);
            tLp.topMargin = dp(2);
            item.addView(lbl, tLp);

            navTabs[i] = item;
            navIconPills[i] = pill;
            navIcons[i] = icon;
            navLabels[i] = lbl;
            row.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
        }

        bar.addView(row);
        return bar;
    }

    private void switchTab(int tab, boolean animate) {
        if (tab < 0 || tab > 2) tab = TAB_EXPLORE;
        activeTab = tab;
        if (tab != TAB_QA) {
            hideKeyboard();
        }
        if (tab != TAB_EXPLORE && chartView != null) {
            chartView.stopPlayback();
        }

        View target = tab == TAB_EXPLORE ? explorePage : (tab == TAB_QA ? qaPage : libraryPage);
        explorePage.setVisibility(tab == TAB_EXPLORE ? View.VISIBLE : View.GONE);
        qaPage.setVisibility(tab == TAB_QA ? View.VISIBLE : View.GONE);
        libraryPage.setVisibility(tab == TAB_LIBRARY ? View.VISIBLE : View.GONE);

        if (animate) {
            target.setAlpha(0.92f);
            target.animate().alpha(1f).setDuration(130L).start();
        }

        for (int i = 0; i < 3; i++) {
            boolean active = i == tab;
            navTabs[i].setSelected(active);
            navIconPills[i].setBackground(active ? UiTheme.navPill(this, p.surfaceAlt) : null);
            navIcons[i].setImageTintList(ColorStateList.valueOf(active ? p.inkPrimary : p.inkMuted));
            navLabels[i].setTextColor(active ? p.inkPrimary : p.inkMuted);
            navLabels[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    // =========================================================================
    // CHART SELECTION, THEME, SPEED & READOUT
    // =========================================================================

    private void toggleTheme() {
        boolean nextDark = !p.dark;
        prefs.edit().putBoolean(KEY_DARK_MODE, nextDark).apply();
        Toast.makeText(this, nextDark ? R.string.theme_switched_dark : R.string.theme_switched_light,
                Toast.LENGTH_SHORT).show();
        recreate();
    }

    private void cyclePlaybackSpeed() {
        speedIndex = (speedIndex + 1) % SPEED_VALUES.length;
        prefs.edit().putInt(KEY_PLAY_SPEED, speedIndex).apply();
        applyPlaybackSpeed();
    }

    private void applyPlaybackSpeed() {
        float speed = SPEED_VALUES[speedIndex];
        String label = SPEED_LABELS[speedIndex];
        if (chartView != null) chartView.setPlaybackSpeed(speed);
        if (speedBtn != null) {
            speedBtn.setText(label);
            speedBtn.setContentDescription(getString(R.string.cd_speed, label));
        }
    }

    private void showQuickChartPicker() {
        String[] items = new String[charts.size()];
        for (int i = 0; i < charts.size(); i++) {
            ChartContract.Chart c = charts.get(i);
            items[i] = (c.title != null ? c.title : c.chartId);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.chart_picker_title)
                .setSingleChoiceItems(items, activeChartIndex, (dialog, which) -> {
                    dialog.dismiss();
                    if (which != activeChartIndex) {
                        selectChart(which, true, true);
                    }
                })
                .setNegativeButton(R.string.cloud_dialog_cancel, null)
                .show();
    }

    private void selectChart(int index, boolean announce, boolean restoreSavedChat) {
        activeChartIndex = index;
        ChartContract.Chart chart = charts.get(index);
        comparing = false;
        cameFromQa = false;
        lastFeatureText = null;

        chartView.setChart(chart);
        chartView.setPlaybackSpeed(SPEED_VALUES[speedIndex]);
        chartView.setComparing(false);
        chartView.clearHighlightRange();

        String qualityLabel = qualityLabelFor(chart.dataQualityTag());
        String title = chart.title != null ? chart.title : chart.chartId;
        headerSubtitleView.setText(getString(R.string.app_name) + "  ·  " + qualityLabel);
        chartTitleView.setText(title);
        qaChartSubtitle.setText(title + "  ·  " + qualityLabel);

        rebuildQuickQuestions(chart);
        rebuildLibraryCards();
        if (restoreSavedChat) {
            restoreChatHistory(chart);
        } else {
            clearCurrentChartChat();
        }
        updateSegmentedControl();
        updateContextStrip();
        updatePlayButton(false);
        updateReadout(announce);
    }

    private String qualityLabelFor(ChartContract.DataQualityTag tag) {
        if (tag == ChartContract.DataQualityTag.EXACT) return getString(R.string.quality_exact);
        if (tag == ChartContract.DataQualityTag.ESTIMATED) return getString(R.string.quality_estimated);
        return getString(R.string.quality_trend_only);
    }

    private void applyQualityBadge(TextView badge, ChartContract.DataQualityTag tag) {
        badge.setText(qualityLabelFor(tag));
        badge.setTextColor(p.inkSecondary);
        badge.setBackground(UiTheme.pill(this, p.surfaceAlt, 0));
    }

    private void updateSegmentedControl() {
        ChartContract.Chart chart = chartView.chart();
        if (chart.seriesCount() < 2) {
            segmentedTrack.setVisibility(View.GONE);
            return;
        }
        segmentedTrack.setVisibility(View.VISIBLE);
        int activeIdx = comparing ? 2 : chartView.series();

        segmentSwatches[0].setImageDrawable(UiTheme.seriesSwatch(this, p.series1, true));
        segmentSwatches[1].setImageDrawable(UiTheme.seriesSwatch(this, p.series2, false));

        String[] labels = {
                chart.seriesName(0),
                chart.seriesName(1),
                getString(R.string.seg_compare)
        };

        for (int i = 0; i < 3; i++) {
            LinearLayout seg = segmentItems[i];
            TextView lbl = segmentLabels[i];
            lbl.setText(labels[i]);
            seg.setContentDescription(labels[i]);
            boolean selected = i == activeIdx;
            seg.setSelected(selected);
            if (selected) {
                seg.setBackground(UiTheme.segmentedThumb(this, p));
                if (!p.dark) seg.setElevation(dp(1.5f));
                lbl.setTextColor(p.inkPrimary);
                lbl.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                seg.setBackground(null);
                seg.setElevation(0);
                lbl.setTextColor(p.inkSecondary);
                lbl.setTypeface(Typeface.DEFAULT);
            }
        }
    }

    private void onSegmentClicked(int segIdx) {
        ChartContract.Chart chart = chartView.chart();
        if (chart.seriesCount() < 2) return;
        chartView.stopPlayback();
        int idx = (int) Math.round(chartView.cursor());
        if (segIdx == 2) {
            comparing = true;
            chartView.setComparing(true);
            updateSegmentedControl();
            chartView.setCursor(idx, true);
        } else {
            comparing = false;
            chartView.setComparing(false);
            chartView.setSeries(segIdx);
            updateSegmentedControl();
            updateReadout(true);
            chartView.playDiscreteStepCue(idx);
        }
    }

    private void updateReadout(boolean discrete) {
        ChartContract.Chart chart = chartView.chart();
        double position = chartView.cursor();
        int index = (int) Math.round(position);
        int sIdx = chartView.series();
        String unit = chart.unitOrEmpty();
        boolean isInterpolated = Math.abs(position - index) >= 1e-4;

        String eyebrow;
        String heroValue;
        String fullSentence;

        if (comparing && chart.seriesCount() == 2) {
            readoutSwatchView.setVisibility(View.GONE);
            eyebrow = chart.pointLabel(index) + "  ·  " + getString(R.string.readout_tag_compare);
            ChartContract.Reading r0 = chart.sample(0, index).reading;
            ChartContract.Reading r1 = chart.sample(1, index).reading;
            if (!r0.hasNumericValue() || !r1.hasNumericValue()) {
                String reason = !r0.hasNumericValue() ? r0.reason : r1.reason;
                heroValue = getString(R.string.hero_missing_title);
                fullSentence = getString(R.string.comparison_missing_readout, chart.pointLabel(index), reason);
            } else {
                ChartContract.Reading diff = ChartEngine.computeDifference(r0, r1);
                heroValue = "相差 " + ChartEngine.formatReading(diff, unit);
                fullSentence = getString(
                        R.string.comparison_readout,
                        chart.pointLabel(index),
                        chart.seriesName(0),
                        ChartEngine.formatReading(r0, unit),
                        chart.seriesName(1),
                        ChartEngine.formatReading(r1, unit),
                        ChartEngine.formatReading(diff, unit)
                );
            }
        } else {
            readoutSwatchView.setVisibility(View.VISIBLE);
            readoutSwatchView.setImageDrawable(UiTheme.seriesSwatch(
                    this, sIdx == 0 ? p.series1 : p.series2, sIdx == 0));

            if (!isInterpolated) {
                eyebrow = chart.pointLabel(index) + "  ·  " + chart.seriesName(sIdx);
                ChartContract.Reading r = chart.sample(sIdx, index).reading;
                if (!r.hasNumericValue()) {
                    heroValue = getString(R.string.hero_missing_title);
                    fullSentence = getString(R.string.point_missing_readout, chart.pointLabel(index),
                            chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
                } else {
                    heroValue = ChartEngine.formatReading(r, unit);
                    fullSentence = getString(R.string.point_readout, chart.pointLabel(index),
                            chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
                }
            } else {
                int left = Math.max(0, Math.min(chart.pointCount() - 2, (int) Math.floor(position)));
                eyebrow = chart.pointLabel(left) + " → " + chart.pointLabel(left + 1) + "  ·  " + chart.seriesName(sIdx);
                double val = ChartEngine.interpolatedValue(chart, sIdx, position);
                if (!Double.isNaN(val)) {
                    heroValue = "约 " + ChartEngine.formatNumber(val) + unit;
                    fullSentence = getString(R.string.interpolated_readout, chart.pointLabel(left),
                            chart.pointLabel(left + 1), chart.seriesName(sIdx),
                            ChartEngine.formatNumber(val) + unit);
                } else {
                    double ratio = ChartEngine.interpolatedHeightRatio(chart, sIdx, position);
                    int pct = (int) Math.round((Double.isNaN(ratio) ? 0.0 : ratio) * 100.0);
                    heroValue = "相对 " + pct + "%";
                    fullSentence = getString(R.string.interpolated_trend_readout, chart.pointLabel(left),
                            chart.pointLabel(left + 1), chart.seriesName(sIdx), Integer.toString(pct));
                }
            }
        }

        ChartContract.FeatureMarker turningPoint = comparing ? null : chartView.currentTurningPoint();
        if (turningPoint != null) fullSentence += turningPoint.type.label + "。";
        readoutEyebrow.setText(eyebrow);
        heroValueView.setText(heroValue);
        heroValueView.setTextColor(p.inkPrimary);

        readoutDetailView.setAccessibilityLiveRegion(discrete && !jumpInProgress
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE
                : View.ACCESSIBILITY_LIVE_REGION_NONE);
        if (!fullSentence.contentEquals(readoutDetailView.getText())) {
            readoutDetailView.setText(fullSentence);
        }

        prevBtn.setEnabled(chartView.canStep(-1));
        nextBtn.setEnabled(chartView.canStep(1));
        prevBtn.setImageTintList(ColorStateList.valueOf(prevBtn.isEnabled() ? p.inkPrimary : p.disabledFg));
        nextBtn.setImageTintList(ColorStateList.valueOf(nextBtn.isEnabled() ? p.inkPrimary : p.disabledFg));

        updateReadoutTags();
        if (discrete) speak(fullSentence);
    }

    private void updateReadoutTags() {
        ChartContract.Chart chart = chartView.chart();
        double position = chartView.cursor();
        int index = (int) Math.round(position);
        int sIdx = chartView.series();

        readoutTagsRow.removeAllViews();
        if (Math.abs(position - index) >= 1e-4) {
            addReadoutTag(getString(R.string.readout_tag_interpolated), p.surfaceAlt, p.inkSecondary);
        } else {
            ChartContract.Reading r = chart.sample(sIdx, index).reading;
            if (r.quality == ChartContract.Reading.Quality.ESTIMATED) {
                addReadoutTag(getString(R.string.readout_tag_estimated), p.warnBg, p.warnFg);
            } else if (r.quality == ChartContract.Reading.Quality.MISSING) {
                addReadoutTag(getString(R.string.readout_tag_missing), p.errBg, p.errFg);
            }
        }
        if (lastFeatureText != null && !lastFeatureText.isEmpty()) {
            addReadoutTag(lastFeatureText, p.series1Soft, p.series1);
        }
    }

    private void addReadoutTag(String label, int bg, int fg) {
        TextView tag = makePillText(label, bg, fg, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        if (readoutTagsRow.getChildCount() > 0) lp.leftMargin = dp(6);
        readoutTagsRow.addView(tag, lp);
    }

    private void updateContextStrip() {
        boolean hasRange = chartView.highlightStart() >= 0;
        boolean hasFeature = lastFeatureText != null && !lastFeatureText.isEmpty();
        if (!hasRange && !hasFeature && !cameFromQa) {
            contextStrip.setVisibility(View.GONE);
            return;
        }
        contextStrip.setVisibility(View.VISIBLE);
        if (hasFeature && !hasRange) {
            featurePill.setVisibility(View.VISIBLE);
            featurePill.setText(lastFeatureText);
        } else {
            featurePill.setVisibility(View.GONE);
        }
        replayRangeBtn.setVisibility(hasRange ? View.VISIBLE : View.GONE);
        clearHighlightBtn.setVisibility(hasRange ? View.VISIBLE : View.GONE);
        backToQaBtn.setVisibility(cameFromQa ? View.VISIBLE : View.GONE);
    }

    private void togglePlayFull() {
        if (chartView.isPlaying()) {
            chartView.stopPlayback();
            return;
        }
        if (speechReady) speech.stop();
        comparing = false;
        chartView.setComparing(false);
        updateSegmentedControl();
        ChartContract.Chart chart = chartView.chart();
        chartView.playRange(0, chart.pointCount() - 1, () -> updateReadout(false));
    }

    private void replayHighlightedRange() {
        int s = chartView.highlightStart();
        int e = chartView.highlightEnd();
        if (s < 0 || e <= s) return;
        if (speechReady) speech.stop();
        comparing = false;
        chartView.setComparing(false);
        updateSegmentedControl();
        chartView.playRange(s, e, () -> updateReadout(false));
    }

    private void updatePlayButton(boolean playing) {
        if (playing) {
            playBtn.updateContent(
                    R.drawable.ic_stop, getString(R.string.stop_play),
                    p.series2OnFilled, UiTheme.filledButton(this, p, p.series2, 0, 24),
                    getString(R.string.cd_stop));
        } else {
            playBtn.updateContent(
                    R.drawable.ic_play, getString(R.string.play_full),
                    p.ctaFg, UiTheme.filledButton(this, p, p.ctaBg, 0, 24),
                    getString(R.string.cd_play));
        }
    }

    // =========================================================================
    // Q&A FLOW (Quiet Editorial Cards + Tonal Return Chips + Voice Input)
    // =========================================================================

    private void rebuildQuickQuestions(ChartContract.Chart chart) {
        qaQuickRow.removeAllViews();
        qaEmptyPrompts.removeAllViews();

        List<String> presets = new ArrayList<>();
        String id = chart.chartId;
        if ("demo-scores".equals(id)) {
            presets.add("哪个月两组相差最多？");
            presets.add("甲组哪段下降过？");
            presets.add("甲组哪个月最高？");
            presets.add("比较三月两组数值");
        } else if ("demo-estimated-temp".equals(id)) {
            presets.add("哪天两组相差最多？");
            presets.add("午后气温哪段下降过？");
            presets.add("周三午后气温是多少？");
            presets.add("比较周三两组数值");
        } else {
            presets.add("实验组哪次最高？");
            presets.add("实验组哪段下降过？");
            presets.add("第3次数值是多少？");
        }

        for (int i = 0; i < presets.size(); i++) {
            final String q = presets.get(i);

            Button chip = new Button(this);
            chip.setText(q);
            chip.setTextSize(12.5f);
            chip.setAllCaps(false);
            chip.setTextColor(p.inkSecondary);
            chip.setMinimumHeight(dp(34));
            chip.setMinimumWidth(0);
            chip.setStateListAnimator(null);
            chip.setBackground(UiTheme.filledButton(this, p, p.surfaceAlt, 0, 17));
            chip.setPadding(dp(12), dp(5), dp(12), dp(5));
            chip.setOnClickListener(v -> submitQuestion(q));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) cLp.leftMargin = dp(8);
            qaQuickRow.addView(chip, cLp);

            LinearLayout card = makeStudioCard(18, 1f, 16, 13);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setClickable(true);
            card.setFocusable(true);
            TextView tv = makeText(q, 14.5f, p.inkPrimary);
            card.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
            ImageView arrow = new ImageView(this);
            arrow.setImageResource(R.drawable.ic_next);
            arrow.setImageTintList(ColorStateList.valueOf(p.inkMuted));
            card.addView(arrow, new LinearLayout.LayoutParams(dp(17), dp(17)));
            card.setOnClickListener(v -> submitQuestion(q));
            addWithMargin(qaEmptyPrompts, card, i == 0 ? 0 : 8);
        }
    }

    private void startVoiceQuestion() {
        hideKeyboard();
        if (chartView != null) chartView.stopPlayback();
        if (speech != null) speech.stop();

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.SIMPLIFIED_CHINESE.toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt));
        try {
            startActivityForResult(intent, REQUEST_VOICE_INPUT);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VOICE_INPUT && resultCode == RESULT_OK && data != null) {
            ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results != null && !results.isEmpty()) {
                String spoken = results.get(0);
                if (spoken != null && !spoken.trim().isEmpty()) {
                    submitQuestion(spoken.trim());
                }
            }
        }
    }

    private List<ChatTurn> historyFor(String chartId) {
        List<ChatTurn> list = CHAT_HISTORY.get(chartId);
        if (list == null) {
            list = new ArrayList<>();
            CHAT_HISTORY.put(chartId, list);
        }
        return list;
    }

    private void restoreChatHistory(ChartContract.Chart chart) {
        qaMessageList.removeAllViews();
        loadingBubble = null;
        List<ChatTurn> history = historyFor(chart.chartId);
        if (history.isEmpty()) {
            qaEmptyState.setVisibility(View.VISIBLE);
            clearChatBtn.setVisibility(View.GONE);
            return;
        }
        qaEmptyState.setVisibility(View.GONE);
        clearChatBtn.setVisibility(View.VISIBLE);
        for (ChatTurn turn : history) {
            if (turn.userText != null) {
                addUserBubbleView(turn.userText, false);
            } else if (turn.assistantResult != null) {
                addAssistantCardView(chart, turn.assistantResult, false, false);
            }
        }
        scrollQaToBottom();
    }

    private void clearCurrentChartChat() {
        ChartContract.Chart chart = chartView.chart();
        CHAT_HISTORY.remove(chart.chartId);
        qaMessageList.removeAllViews();
        loadingBubble = null;
        qaEmptyState.setVisibility(View.VISIBLE);
        clearChatBtn.setVisibility(View.GONE);
    }

    private void submitQuestion(String rawQuestion) {
        hideKeyboard();
        String q = rawQuestion == null ? "" : rawQuestion.trim();
        if (q.isEmpty()) {
            Toast.makeText(this, R.string.empty_question_tip, Toast.LENGTH_SHORT).show();
            return;
        }
        questionInput.setText("");
        ChartContract.Chart chart = chartView.chart();
        String activeSeriesId = chart.series.get(chartView.series()).seriesId;
        int idx = (int) Math.round(chartView.cursor());
        String currentPointId = chart.xAxis.points.get(idx).pointId;

        historyFor(chart.chartId).add(ChatTurn.user(q));
        addUserBubbleView(q, true);
        appendLoadingBubble();
        qaClient.ask(getCloudUrl(), chart, activeSeriesId, currentPointId, q, this::onQaResultArrived);
    }

    private void requestSummary() {
        hideKeyboard();
        ChartContract.Chart chart = chartView.chart();
        String prompt = "请生成当前图表的结构化摘要";
        historyFor(chart.chartId).add(ChatTurn.user(prompt));
        addUserBubbleView(prompt, true);
        appendLoadingBubble();
        qaClient.summarize(getCloudUrl(), chart, this::onQaResultArrived);
    }

    private void addUserBubbleView(String text, boolean animate) {
        qaEmptyState.setVisibility(View.GONE);
        clearChatBtn.setVisibility(View.VISIBLE);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);

        TextView bubble = makeText(text, 15, p.userBubbleFg);
        bubble.setBackground(UiTheme.chatBubbleUser(this, p));
        bubble.setPadding(dp(15), dp(10), dp(15), dp(10));
        bubble.setLineSpacing(0f, 1.28f);
        bubble.setMaxWidth(dp(280));
        row.addView(bubble, new LinearLayout.LayoutParams(-2, -2));

        addWithMargin(qaMessageList, row, qaMessageList.getChildCount() == 0 ? 0 : 12);
        if (animate) animateBubbleEntrance(row);
        scrollQaToBottom();
    }

    private void appendLoadingBubble() {
        removeLoadingBubble();
        loadingBubble = new LinearLayout(this);
        loadingBubble.setOrientation(LinearLayout.HORIZONTAL);
        loadingBubble.setGravity(Gravity.START);

        TextView tv = makeText(getString(R.string.asking_progress), 14, p.inkSecondary);
        tv.setBackground(UiTheme.chatBubbleAssistant(this, p));
        tv.setPadding(dp(15), dp(11), dp(15), dp(11));
        loadingBubble.addView(tv, new LinearLayout.LayoutParams(-2, -2));

        addWithMargin(qaMessageList, loadingBubble, 10);
        scrollQaToBottom();
    }

    private void removeLoadingBubble() {
        if (loadingBubble != null) {
            qaMessageList.removeView(loadingBubble);
            loadingBubble = null;
        }
    }

    private void onQaResultArrived(CloudQaClient.QaResult result) {
        ChartContract.Chart current = chartView.chart();
        if (!current.chartId.equals(result.chartId) || current.revision != result.revision) {
            removeLoadingBubble();
            return;
        }
        removeLoadingBubble();
        historyFor(current.chartId).add(ChatTurn.assistant(result));
        addAssistantCardView(current, result, true, true);
    }

    private void addAssistantCardView(
            ChartContract.Chart chart, CloudQaClient.QaResult result,
            boolean animate, boolean announceSpeech) {
        qaEmptyState.setVisibility(View.GONE);
        clearChatBtn.setVisibility(View.VISIBLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.chatBubbleAssistant(this, p));
        if (!p.dark) card.setElevation(dp(1.5f));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        // Quiet single-line status dot + metadata caption (no noisy dual-badge clutter)
        LinearLayout metaHeader = new LinearLayout(this);
        metaHeader.setOrientation(LinearLayout.HORIZONTAL);
        metaHeader.setGravity(Gravity.CENTER_VERTICAL);

        int dotColor = answerStatusDotColor(result);
        ImageView dot = new ImageView(this);
        dot.setImageDrawable(UiTheme.seriesSwatch(this, dotColor, true));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dLp.rightMargin = dp(7);
        metaHeader.addView(dot, dLp);

        TextView metaText = makeText(
                answerStatusText(result) + "  ·  " + result.source.label, 12f, p.inkMuted);
        metaText.setTypeface(Typeface.DEFAULT_BOLD);
        metaHeader.addView(metaText);
        card.addView(metaHeader);

        Set<String> renderedAnchorKeys = new HashSet<>();
        boolean multiSegment = result.segments.size() > 1;
        TextView firstBodyTv = null;

        for (int i = 0; i < result.segments.size(); i++) {
            ChartContract.ExplainSegment seg = result.segments.get(i);
            LinearLayout segBlock = new LinearLayout(this);
            segBlock.setOrientation(LinearLayout.VERTICAL);

            if (multiSegment) {
                if (i > 0) {
                    View segDiv = new View(this);
                    segDiv.setBackgroundColor(p.divider);
                    LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
                    divLp.bottomMargin = dp(10);
                    segBlock.addView(segDiv, divLp);
                }
                TextView tv = makeText(seg.text, 15f, p.inkPrimary);
                tv.setLineSpacing(0f, 1.38f);
                if (firstBodyTv == null) firstBodyTv = tv;
                segBlock.addView(tv);

                LinearLayout inlineAnchors = new LinearLayout(this);
                inlineAnchors.setOrientation(LinearLayout.VERTICAL);
                for (String fid : seg.factIds) {
                    ChartContract.Finding f = result.findById(fid);
                    if (f != null) {
                        addFindingAnchors(inlineAnchors, chart, f, renderedAnchorKeys);
                    }
                }
                if (inlineAnchors.getChildCount() > 0) {
                    addWithMargin(segBlock, inlineAnchors, 8);
                }
            } else {
                TextView tv = makeText(seg.text, 15.5f, p.inkPrimary);
                tv.setLineSpacing(0f, 1.38f);
                firstBodyTv = tv;
                segBlock.addView(tv);

                LinearLayout inlineAnchors = new LinearLayout(this);
                inlineAnchors.setOrientation(LinearLayout.VERTICAL);
                for (String fid : seg.factIds) {
                    ChartContract.Finding f = result.findById(fid);
                    if (f != null) {
                        addFindingAnchors(inlineAnchors, chart, f, renderedAnchorKeys);
                    }
                }
                if (inlineAnchors.getChildCount() > 0) {
                    addWithMargin(segBlock, inlineAnchors, 10);
                }
            }
            addWithMargin(card, segBlock, 10);
        }

        LinearLayout extraAnchors = new LinearLayout(this);
        extraAnchors.setOrientation(LinearLayout.VERTICAL);
        for (ChartContract.Finding f : result.findings) {
            addFindingAnchors(extraAnchors, chart, f, renderedAnchorKeys);
        }
        if (extraAnchors.getChildCount() > 0) {
            addWithMargin(card, extraAnchors, 10);
        }

        if (result.note != null && !result.note.isEmpty()) {
            TextView noteTv = makeText(result.note, 12.5f, p.inkMuted);
            addWithMargin(card, noteTv, 6);
        }

        String combined = result.combinedText();
        card.setContentDescription(combined);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.START);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.rightMargin = dp(14);
        row.addView(card, cardLp);

        addWithMargin(qaMessageList, row, 10);
        if (animate) animateBubbleEntrance(row);
        scrollQaToBottom();

        if (announceSpeech) {
            if (touchExploration() && firstBodyTv != null) {
                firstBodyTv.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } else {
                speak(combined);
            }
        }
    }

    private int answerStatusDotColor(CloudQaClient.QaResult result) {
        if (result.replyKind == CloudQaClient.ReplyKind.CLARIFY) return p.warnFg;
        if (result.replyKind == CloudQaClient.ReplyKind.UNSUPPORTED) return p.inkMuted;
        ChartContract.Finding.Status worst = worstStatus(result);
        if (worst == ChartContract.Finding.Status.INSUFFICIENT) return p.errFg;
        if (worst == ChartContract.Finding.Status.UNCERTAIN) return p.warnFg;
        return p.okFg;
    }

    private String answerStatusText(CloudQaClient.QaResult result) {
        if (result.replyKind == CloudQaClient.ReplyKind.CLARIFY) return getString(R.string.status_clarify);
        if (result.replyKind == CloudQaClient.ReplyKind.UNSUPPORTED) return getString(R.string.status_unsupported);
        ChartContract.Finding.Status worst = worstStatus(result);
        if (worst == ChartContract.Finding.Status.INSUFFICIENT) return getString(R.string.status_insufficient);
        if (worst == ChartContract.Finding.Status.UNCERTAIN) return getString(R.string.status_uncertain);
        return getString(R.string.status_ok);
    }

    private ChartContract.Finding.Status worstStatus(CloudQaClient.QaResult result) {
        ChartContract.Finding.Status worst = ChartContract.Finding.Status.OK;
        for (ChartContract.Finding f : result.findings) {
            if (f.status == ChartContract.Finding.Status.INSUFFICIENT) {
                return ChartContract.Finding.Status.INSUFFICIENT;
            }
            if (f.status == ChartContract.Finding.Status.UNCERTAIN) {
                worst = ChartContract.Finding.Status.UNCERTAIN;
            }
        }
        return worst;
    }

    private void addFindingAnchors(
            LinearLayout container, ChartContract.Chart chart,
            ChartContract.Finding finding, Set<String> seenKeys) {
        for (ChartContract.Anchor anchor : finding.anchors) {
            if (anchor.kind == ChartContract.Anchor.Kind.POINT) {
                String key = "P:" + anchor.pointId + ":" + anchor.seriesIds.size();
                if (!seenKeys.add(key)) continue;
                int pIdx = chart.indexOfPoint(anchor.pointId);
                if (pIdx < 0) continue;
                boolean isCompare = anchor.seriesIds.size() >= 2 && chart.seriesCount() == 2;
                String btnLabel = isCompare
                        ? getString(R.string.return_to_compare, chart.pointLabel(pIdx))
                        : getString(R.string.return_to_point, chart.pointLabel(pIdx));
                UiTheme.IconPillButton jumpBtn = makeReturnAnchorButton(btnLabel);
                jumpBtn.setOnClickListener(v -> jumpToPointAnchor(chart, anchor));
                addInlineAnchorButton(container, jumpBtn);
            } else {
                String key = "R:" + anchor.startPointId + ":" + anchor.endPointId;
                if (!seenKeys.add(key)) continue;
                int sIdx = chart.indexOfPoint(anchor.startPointId);
                int eIdx = chart.indexOfPoint(anchor.endPointId);
                if (sIdx < 0 || eIdx < sIdx) continue;
                String btnLabel = getString(R.string.return_to_range,
                        chart.pointLabel(sIdx), chart.pointLabel(eIdx));
                UiTheme.IconPillButton jumpBtn = makeReturnAnchorButton(btnLabel);
                jumpBtn.setOnClickListener(v -> jumpToRangeAnchor(chart, anchor));
                addInlineAnchorButton(container, jumpBtn);
            }
        }
    }

    /** Refined soft-cobalt tonal pill button instead of heavy full-width orange bars. */
    private UiTheme.IconPillButton makeReturnAnchorButton(String label) {
        UiTheme.IconPillButton btn = new UiTheme.IconPillButton(this);
        btn.setMinimumHeight(dp(40));
        btn.setPadding(dp(14), dp(8), dp(16), dp(8));
        btn.configure(
                R.drawable.ic_target, label, 13.5f,
                p.series1, 16, UiTheme.filledButton(this, p, p.series1Soft, 0, 20));
        return btn;
    }

    private void addInlineAnchorButton(LinearLayout container, View child) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        if (container.getChildCount() > 0) lp.topMargin = dp(7);
        container.addView(child, lp);
    }

    private void animateBubbleEntrance(View view) {
        view.setAlpha(0f);
        view.setTranslationY(dp(6));
        view.animate().alpha(1f).translationY(0f).setDuration(150L).start();
    }

    private void scrollQaToBottom() {
        qaScroll.post(() -> qaScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void jumpToPointAnchor(ChartContract.Chart chart, ChartContract.Anchor anchor) {
        cameFromQa = true;
        switchTab(TAB_EXPLORE, true);
        chartView.cancelExploration();
        chartView.clearHighlightRange();

        int pIdx = chart.indexOfPoint(anchor.pointId);
        if (pIdx < 0) return;

        jumpInProgress = true;
        if (anchor.seriesIds.size() >= 2 && chart.seriesCount() == 2) {
            comparing = true;
            chartView.setComparing(true);
            chartView.setCursor(pIdx, true);
        } else {
            comparing = false;
            chartView.setComparing(false);
            if (!anchor.seriesIds.isEmpty()) {
                int targetSeries = chart.indexOfSeries(anchor.seriesIds.get(0));
                if (targetSeries >= 0 && targetSeries != chartView.series()) {
                    chartView.setSeries(targetSeries);
                }
            }
            chartView.setCursor(pIdx, true);
        }
        jumpInProgress = false;
        updateSegmentedControl();
        updateContextStrip();
        focusReadoutAfterJump();
    }

    private void jumpToRangeAnchor(ChartContract.Chart chart, ChartContract.Anchor anchor) {
        cameFromQa = true;
        switchTab(TAB_EXPLORE, true);
        chartView.cancelExploration();

        int sIdx = chart.indexOfPoint(anchor.startPointId);
        int eIdx = chart.indexOfPoint(anchor.endPointId);
        if (sIdx < 0 || eIdx < sIdx) return;

        jumpInProgress = true;
        comparing = false;
        chartView.setComparing(false);
        if (!anchor.seriesIds.isEmpty()) {
            int targetSeries = chart.indexOfSeries(anchor.seriesIds.get(0));
            if (targetSeries >= 0 && targetSeries != chartView.series()) {
                chartView.setSeries(targetSeries);
            }
        }
        chartView.setHighlightRange(sIdx, eIdx, getString(R.string.range_badge_decline));
        chartView.setCursor(sIdx, true);
        jumpInProgress = false;
        updateSegmentedControl();
        updateContextStrip();
        focusReadoutAfterJump();
    }

    private void focusReadoutAfterJump() {
        readoutDetailView.post(() -> {
            readoutDetailView.requestRectangleOnScreen(
                    new Rect(0, 0, readoutDetailView.getWidth(), readoutDetailView.getHeight()));
            if (touchExploration()) {
                readoutDetailView.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } else {
                readoutDetailView.requestFocus();
            }
        });
    }

    // =========================================================================
    // LIBRARY SPARKLINE CARDS & CLOUD SETTINGS
    // =========================================================================

    private void rebuildLibraryCards() {
        libraryChartsContainer.removeAllViews();
        String[] descriptions = {
                "甲、乙两组一至五月精确成绩对比，支持双音色触听、交点轻振与双线比较。",
                "本周早晚气温图像估读，带误差区间棒，演示“约”字播报与误差重叠难以区分。",
                "纵轴部分刻度模糊的实验波动图，中段缺值但保留走势高度，可完整听出起伏。"
        };

        for (int i = 0; i < charts.size(); i++) {
            final int idx = i;
            ChartContract.Chart c = charts.get(i);
            boolean active = i == activeChartIndex;

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(UiTheme.card(
                    this, p.surface, active ? p.series1 : (p.dark ? p.border : p.divider), 22));
            if (!p.dark) card.setElevation(dp(active ? 2.5f : 1f));
            card.setPadding(dp(18), dp(16), dp(18), dp(16));
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> {
                selectChart(idx, true, true);
                switchTab(TAB_EXPLORE, true);
            });

            LinearLayout mainRow = new LinearLayout(this);
            mainRow.setOrientation(LinearLayout.HORIZONTAL);
            mainRow.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);

            TextView titleTv = makeHeading(c.title != null ? c.title : c.chartId, 16);
            infoCol.addView(titleTv);

            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView qPill = makePillText("", p.surfaceAlt, p.inkSecondary, 0);
            applyQualityBadge(qPill, c.dataQualityTag());
            metaRow.addView(qPill);

            if (active) {
                UiTheme.IconPillButton activeBadge = new UiTheme.IconPillButton(this);
                activeBadge.setClickable(false);
                activeBadge.setFocusable(false);
                activeBadge.setPadding(dp(9), dp(3), dp(10), dp(3));
                activeBadge.configure(
                        R.drawable.ic_check, getString(R.string.library_active_badge),
                        11f, p.series1, 12, UiTheme.pill(this, p.series1Soft, 0));
                LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(-2, -2);
                apLp.leftMargin = dp(6);
                metaRow.addView(activeBadge, apLp);
            }
            addWithMargin(infoCol, metaRow, 6);

            String stat = c.seriesCount() + " 条曲线  ·  " + c.pointCount() + " 个采样点";
            TextView statTv = makeText(stat, 12f, p.inkMuted);
            addWithMargin(infoCol, statTv, 5);

            mainRow.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1f));

            MiniChartView sparkline = new MiniChartView(this, c, p);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(88), dp(58));
            spLp.leftMargin = dp(12);
            mainRow.addView(sparkline, spLp);

            card.addView(mainRow);

            if (i < descriptions.length) {
                TextView descTv = makeText(descriptions[i], 13.5f, p.inkSecondary);
                descTv.setLineSpacing(0f, 1.35f);
                addWithMargin(card, descTv, 10);
            }

            addWithMargin(libraryChartsContainer, card, i == 0 ? 0 : 10);
        }
    }

    private void showCloudConfigDialog() {
        EditText urlInput = new EditText(this);
        urlInput.setHint(R.string.cloud_dialog_hint);
        urlInput.setText(getCloudUrl());
        urlInput.setSingleLine(true);
        urlInput.setTextSize(15);
        urlInput.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView helper = new TextView(this);
        helper.setText("联调接口：POST /api/v1/chart/intent 与 /api/v1/chart/explain\n原图与采样表均保留在手机本地。");
        helper.setTextSize(12.5f);
        helper.setLineSpacing(0f, 1.25f);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
        hLp.topMargin = dp(8);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        box.addView(urlInput);
        box.addView(helper, hLp);

        new AlertDialog.Builder(this)
                .setTitle(R.string.cloud_dialog_title)
                .setView(box)
                .setPositiveButton(R.string.cloud_dialog_save, (d, which) -> {
                    String val = urlInput.getText().toString().trim();
                    prefs.edit().putString(KEY_CLOUD_URL, val).apply();
                    updateCloudIndicator();
                    Toast.makeText(this, val.isEmpty() ? R.string.cloud_cleared : R.string.cloud_saved,
                            Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(R.string.cloud_dialog_clear, (d, which) -> {
                    prefs.edit().remove(KEY_CLOUD_URL).apply();
                    updateCloudIndicator();
                    Toast.makeText(this, R.string.cloud_cleared, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cloud_dialog_cancel, null)
                .show();
    }

    private String getCloudUrl() {
        return prefs.getString(KEY_CLOUD_URL, "");
    }

    private void updateCloudIndicator() {
        String url = getCloudUrl().trim();
        boolean online = !url.isEmpty();
        cloudBadgeBtn.setBackground(UiTheme.circleButton(
                this, p, online ? p.series1Soft : p.surfaceAlt, 0));
        cloudBadgeBtn.setImageTintList(ColorStateList.valueOf(
                online ? p.series1 : p.inkPrimary));

        if (libraryCloudStatusTitle != null) {
            libraryCloudStatusTitle.setText(online ? R.string.cloud_mode_online : R.string.cloud_mode_offline);
            libraryCloudStatusSub.setText(online
                    ? "当前服务地址：" + url + "\n不可达时自动降级为离线本地解析。"
                    : "当前完全在本地完成问题意图解析与数值计算，无需联网即可核对所有结论。");
            libraryCloudClearBtn.setVisibility(online ? View.VISIBLE : View.GONE);
        }
    }

    // =========================================================================
    // TTS & LIFECYCLE
    // =========================================================================

    private void initializeVoice(int status) {
        if (status != TextToSpeech.SUCCESS || speech == null || isDestroyed()) return;
        Set<Voice> voices = speech.getVoices();
        if (voices == null) return;
        Voice preferred = null;
        for (Voice voice : voices) {
            if (!voice.isNetworkConnectionRequired()
                    && Locale.CHINESE.getLanguage().equals(voice.getLocale().getLanguage())
                    && !voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
                preferred = voice;
                if (Locale.SIMPLIFIED_CHINESE.equals(voice.getLocale())) break;
            }
        }
        if (preferred != null) speechReady = speech.setVoice(preferred) == TextToSpeech.SUCCESS;
    }

    private boolean touchExploration() {
        return accessibility != null && accessibility.isTouchExplorationEnabled();
    }

    private void speak(String message) {
        if (speechReady && !touchExploration()) {
            speech.speak(message, TextToSpeech.QUEUE_FLUSH, null, "chart");
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null && questionInput != null) {
            imm.hideSoftInputFromWindow(questionInput.getWindowToken(), 0);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt("activeTab", activeTab);
        state.putInt("chartIndex", activeChartIndex);
        state.putDouble("cursor", chartView.cursor());
        state.putInt("series", chartView.series());
        state.putBoolean("comparing", comparing);
        state.putBoolean("cameFromQa", cameFromQa);
        state.putInt("hlStart", chartView.highlightStart());
        state.putInt("hlEnd", chartView.highlightEnd());
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onPause() {
        if (chartView != null) chartView.cancelExploration();
        if (speech != null) speech.stop();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus && chartView != null) chartView.cancelExploration();
    }

    @Override
    protected void onDestroy() {
        if (qaClient != null) qaClient.shutdown();
        if (tone != null) tone.close();
        if (speech != null) {
            speech.shutdown();
            speech = null;
        }
        super.onDestroy();
    }

    // =========================================================================
    // NATIVE VIEW FACTORY HELPERS
    // =========================================================================

    private LinearLayout makeStudioCard(float radiusDp, float elevationDp, int padH, int padV) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.card(this, p.surface, p.dark ? p.border : p.divider, radiusDp));
        if (!p.dark && elevationDp > 0) card.setElevation(dp(elevationDp));
        card.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        return card;
    }

    private TextView makeHeading(String text, int sp) {
        TextView tv = makeText(text, sp, p.inkPrimary);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) tv.setAccessibilityHeading(true);
        return tv;
    }

    private TextView makeText(String text, float sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        return tv;
    }

    private TextView makePillText(String text, int bgColor, int fgColor, int strokeColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11f);
        tv.setTextColor(fgColor);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setBackground(UiTheme.pill(this, bgColor, strokeColor));
        tv.setPadding(dp(9), dp(3.5f), dp(9), dp(3.5f));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    private UiTheme.IconPillButton makeCompactIconPill(
            int iconRes, String text, int bg, int fg, int strokeColor) {
        UiTheme.IconPillButton btn = new UiTheme.IconPillButton(this);
        btn.setMinimumHeight(dp(36));
        btn.setPadding(dp(12), dp(6), dp(12), dp(6));
        btn.configure(iconRes, text, 12.5f, fg, 15,
                UiTheme.filledButton(this, p, bg, strokeColor, 18));
        return btn;
    }

    private ImageButton makeCircleIconButton(
            int iconRes, int bg, int tint, int sizeDp, String contentDesc) {
        ImageButton btn = new ImageButton(this);
        btn.setImageResource(iconRes);
        btn.setImageTintList(ColorStateList.valueOf(tint));
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setBackground(UiTheme.circleButton(this, p, bg, 0));
        btn.setStateListAnimator(null);
        btn.setContentDescription(contentDesc);
        int pad = dp(Math.max(8, (sizeDp - 20) / 2));
        btn.setPadding(pad, pad, pad, pad);
        return btn;
    }

    private void addWithMargin(LinearLayout parent, View child, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        parent.addView(child, lp);
    }

    private int dp(float value) {
        return UiTheme.dp(this, value);
    }
}
