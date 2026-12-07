package com.touchcurve.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final String PREFS_NAME = "touchcurve_prefs";
    private static final String KEY_CLOUD_URL = "cloud_base_url";

    private static final int TAB_EXPLORE = 0;
    private static final int TAB_QA = 1;
    private static final int TAB_LIBRARY = 2;

    private final List<ChartContract.Chart> charts = ChartContract.DemoCharts.all();

    private SharedPreferences prefs;
    private TonePlayer tone;
    private CloudQaClient qaClient;
    private TextToSpeech speech;
    private AccessibilityManager accessibility;

    private boolean speechReady;
    private int activeTab = TAB_EXPLORE;
    private int activeChartIndex;
    private boolean comparing;
    private boolean jumpInProgress;
    private boolean cameFromQa;
    private String lastFeatureText;

    // Navigation & pages
    private LinearLayout rootShell;
    private FrameLayout contentFrame;
    private View explorePage;
    private View qaPage;
    private View libraryPage;
    private LinearLayout bottomNav;
    private final LinearLayout[] navTabs = new LinearLayout[3];
    private final FrameLayout[] navIconPills = new FrameLayout[3];
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];

    // Explore page views
    private TextView chartTitleView;
    private TextView chartQualityPill;
    private ImageButton cloudBadgeBtn;
    private TextView readoutEyebrow;
    private LinearLayout readoutTagsRow;
    private TextView heroValueView;
    private TextView readoutDetailView;
    private ChartView chartView;
    private LinearLayout contextStrip;
    private TextView featurePill;
    private Button replayRangeBtn;
    private Button clearHighlightBtn;
    private Button backToQaBtn;
    private LinearLayout segmentedTrack;
    private final Button[] segmentButtons = new Button[3];
    private ImageButton prevBtn;
    private Button playBtn;
    private ImageButton nextBtn;
    private ImageButton speakBtn;
    private LinearLayout quickAskBanner;
    private TextView quickAskBannerText;
    private String featuredQuestion = "";

    // Q&A page views
    private TextView qaChartPill;
    private ScrollView qaScroll;
    private LinearLayout qaEmptyState;
    private LinearLayout qaEmptyPrompts;
    private LinearLayout qaMessageList;
    private LinearLayout qaQuickRow;
    private EditText questionInput;
    private ImageButton sendBtn;
    private LinearLayout loadingBubble;

    // Library & Settings page views
    private LinearLayout libraryChartsContainer;
    private TextView libraryCloudStatusTitle;
    private TextView libraryCloudStatusSub;
    private Button libraryCloudClearBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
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

        if (savedInstanceState != null) {
            activeChartIndex = Math.max(0, Math.min(charts.size() - 1, savedInstanceState.getInt("chartIndex", 0)));
            selectChart(activeChartIndex, false);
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
            switchTab(activeTab);
        } else {
            selectChart(0, false);
            switchTab(TAB_EXPLORE);
        }
    }

    private void buildRootShell() {
        rootShell = new LinearLayout(this);
        rootShell.setOrientation(LinearLayout.VERTICAL);
        rootShell.setBackgroundColor(UiTheme.BG_CANVAS);

        contentFrame = new FrameLayout(this);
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
        if (Build.VERSION.SDK_INT >= 35) rootShell.requestApplyInsets();
    }

    // =========================================================================
    // TAB 0: EXPLORE (Flagship Touch-Audio Chart Instrument)
    // =========================================================================

    private View buildExplorePage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(12), dp(16), dp(16));
        scroll.addView(container);

        // Top App Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleLine = new LinearLayout(this);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        chartTitleView = makeHeading("", 19);
        chartTitleView.setSingleLine(true);
        chartTitleView.setEllipsize(TextUtils.TruncateAt.END);
        titleLine.addView(chartTitleView, new LinearLayout.LayoutParams(0, -2, 1f));
        titleCol.addView(titleLine);

        LinearLayout metaLine = new LinearLayout(this);
        metaLine.setOrientation(LinearLayout.HORIZONTAL);
        metaLine.setGravity(Gravity.CENTER_VERTICAL);
        chartQualityPill = makePillText("", UiTheme.OK_BG, UiTheme.OK_FG, 0);
        metaLine.addView(chartQualityPill);
        addWithMargin(titleCol, metaLine, 4);

        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageButton summaryShortcutBtn = makeCircleIconButton(
                R.drawable.ic_sparkle, UiTheme.TEAL_SOFT, UiTheme.TEAL, 44,
                getString(R.string.cd_summary));
        summaryShortcutBtn.setOnClickListener(v -> {
            switchTab(TAB_QA);
            requestSummary();
        });
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        sumLp.leftMargin = dp(8);
        topBar.addView(summaryShortcutBtn, sumLp);

        cloudBadgeBtn = makeCircleIconButton(
                R.drawable.ic_settings, UiTheme.SURFACE, UiTheme.INK_PRIMARY, 44,
                getString(R.string.cd_settings));
        cloudBadgeBtn.setElevation(dp(2));
        cloudBadgeBtn.setOnClickListener(v -> showCloudConfigDialog());
        LinearLayout.LayoutParams cfgLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        cfgLp.leftMargin = dp(8);
        topBar.addView(cloudBadgeBtn, cfgLp);
        updateCloudIndicator();

        container.addView(topBar);

        // Hero Readout Card (Apple Stocks / Health style)
        LinearLayout readoutCard = makeElevatedCard(20, 2, 16, 14);
        LinearLayout eyebrowRow = new LinearLayout(this);
        eyebrowRow.setOrientation(LinearLayout.HORIZONTAL);
        eyebrowRow.setGravity(Gravity.CENTER_VERTICAL);

        readoutEyebrow = makeText("", 13, UiTheme.INK_SECONDARY);
        readoutEyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        eyebrowRow.addView(readoutEyebrow, new LinearLayout.LayoutParams(0, -2, 1f));

        readoutTagsRow = new LinearLayout(this);
        readoutTagsRow.setOrientation(LinearLayout.HORIZONTAL);
        eyebrowRow.addView(readoutTagsRow);
        readoutCard.addView(eyebrowRow);

        heroValueView = makeText("", 29, UiTheme.TEAL);
        heroValueView.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(readoutCard, heroValueView, 4);

        readoutDetailView = makeText("", 14, UiTheme.INK_SECONDARY);
        readoutDetailView.setLineSpacing(0f, 1.25f);
        readoutDetailView.setFocusable(true);
        addWithMargin(readoutCard, readoutDetailView, 2);

        addWithMargin(container, readoutCard, 12);

        // Elevated Borderless Chart Stage
        FrameLayout chartStage = new FrameLayout(this);
        chartStage.setBackground(UiTheme.surface(this, UiTheme.SURFACE, 20));
        chartStage.setElevation(dp(3));
        chartStage.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        chartStage.setClipToOutline(true);

        chartView = new ChartView(this, charts.get(0), tone, new ChartView.Listener() {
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
        chartStage.addView(chartView, new FrameLayout.LayoutParams(-1, dp(256)));
        addWithMargin(container, chartStage, 12);

        // Contextual strip (Feature / Replay Range / Return to Q&A)
        contextStrip = new LinearLayout(this);
        contextStrip.setOrientation(LinearLayout.HORIZONTAL);
        contextStrip.setGravity(Gravity.CENTER_VERTICAL);
        contextStrip.setVisibility(View.GONE);

        featurePill = makePillText("", UiTheme.ACCENT_SOFT, UiTheme.ACCENT, 0);
        contextStrip.addView(featurePill);

        contextStrip.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        replayRangeBtn = makeCompactTonalButton(
                getString(R.string.replay_range), R.drawable.ic_replay, UiTheme.TEAL_SOFT, UiTheme.TEAL);
        replayRangeBtn.setOnClickListener(v -> replayHighlightedRange());
        contextStrip.addView(replayRangeBtn);

        clearHighlightBtn = makeCompactTonalButton(
                getString(R.string.clear_highlight), 0, UiTheme.SURFACE, UiTheme.INK_SECONDARY);
        clearHighlightBtn.setElevation(dp(1));
        clearHighlightBtn.setOnClickListener(v -> {
            chartView.clearHighlightRange();
            updateContextStrip();
        });
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(-2, -2);
        clrLp.leftMargin = dp(6);
        contextStrip.addView(clearHighlightBtn, clrLp);

        backToQaBtn = makeCompactTonalButton(
                getString(R.string.return_to_qa), R.drawable.ic_qa, UiTheme.ACCENT_SOFT, UiTheme.ACCENT);
        backToQaBtn.setOnClickListener(v -> switchTab(TAB_QA));
        LinearLayout.LayoutParams bqLp = new LinearLayout.LayoutParams(-2, -2);
        bqLp.leftMargin = dp(6);
        contextStrip.addView(backToQaBtn, bqLp);

        addWithMargin(container, contextStrip, 8);

        // Native Segmented Control (Series 1 | Series 2 | Dual Compare)
        segmentedTrack = new LinearLayout(this);
        segmentedTrack.setOrientation(LinearLayout.HORIZONTAL);
        segmentedTrack.setBackground(UiTheme.segmentedTrack(this));
        segmentedTrack.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (int i = 0; i < 3; i++) {
            final int segIdx = i;
            Button seg = new Button(this);
            seg.setAllCaps(false);
            seg.setTextSize(13.5f);
            seg.setMinimumHeight(dp(40));
            seg.setMinimumWidth(0);
            seg.setStateListAnimator(null);
            seg.setPadding(dp(6), dp(6), dp(6), dp(6));
            seg.setSingleLine(true);
            seg.setEllipsize(TextUtils.TruncateAt.END);
            seg.setOnClickListener(v -> onSegmentClicked(segIdx));
            segmentButtons[i] = seg;
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) sLp.leftMargin = dp(4);
            segmentedTrack.addView(seg, sLp);
        }
        addWithMargin(container, segmentedTrack, 12);

        // Media-Player Transport Dock
        LinearLayout transportDock = makeElevatedCard(24, 2, 12, 10);
        transportDock.setOrientation(LinearLayout.HORIZONTAL);
        transportDock.setGravity(Gravity.CENTER_VERTICAL);

        prevBtn = makeCircleIconButton(
                R.drawable.ic_prev, UiTheme.SURFACE_ALT, UiTheme.INK_PRIMARY, 48,
                getString(R.string.cd_prev));
        prevBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(-1);
        });
        transportDock.addView(prevBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        playBtn = makeHeroPlayButton();
        playBtn.setOnClickListener(v -> togglePlayFull());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        playLp.leftMargin = dp(10);
        playLp.rightMargin = dp(10);
        transportDock.addView(playBtn, playLp);

        nextBtn = makeCircleIconButton(
                R.drawable.ic_next, UiTheme.SURFACE_ALT, UiTheme.INK_PRIMARY, 48,
                getString(R.string.cd_next));
        nextBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(1);
        });
        transportDock.addView(nextBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        speakBtn = makeCircleIconButton(
                R.drawable.ic_volume, UiTheme.TEAL_SOFT, UiTheme.TEAL, 48,
                getString(R.string.cd_speak));
        speakBtn.setOnClickListener(v -> updateReadout(true));
        LinearLayout.LayoutParams spkLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        spkLp.leftMargin = dp(8);
        transportDock.addView(speakBtn, spkLp);

        addWithMargin(container, transportDock, 12);

        // Compact Quick-Ask Teaser Pill (jumps directly to Q&A tab)
        quickAskBanner = new LinearLayout(this);
        quickAskBanner.setOrientation(LinearLayout.HORIZONTAL);
        quickAskBanner.setGravity(Gravity.CENTER_VERTICAL);
        quickAskBanner.setBackground(UiTheme.surface(this, UiTheme.SURFACE, 16));
        quickAskBanner.setElevation(dp(1));
        quickAskBanner.setPadding(dp(14), dp(12), dp(14), dp(12));
        quickAskBanner.setMinimumHeight(dp(48));
        quickAskBanner.setClickable(true);
        quickAskBanner.setFocusable(true);

        ImageView qIcon = new ImageView(this);
        qIcon.setImageResource(R.drawable.ic_qa);
        qIcon.setImageTintList(ColorStateList.valueOf(UiTheme.TEAL));
        quickAskBanner.addView(qIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));

        quickAskBannerText = makeText("", 14, UiTheme.INK_PRIMARY);
        quickAskBannerText.setSingleLine(true);
        quickAskBannerText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams qtLp = new LinearLayout.LayoutParams(0, -2, 1f);
        qtLp.leftMargin = dp(10);
        quickAskBanner.addView(quickAskBannerText, qtLp);

        ImageView arrowIcon = new ImageView(this);
        arrowIcon.setImageResource(R.drawable.ic_next);
        arrowIcon.setImageTintList(ColorStateList.valueOf(UiTheme.TEAL));
        quickAskBanner.addView(arrowIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        quickAskBanner.setOnClickListener(v -> {
            switchTab(TAB_QA);
            if (!featuredQuestion.isEmpty()) {
                submitQuestion(featuredQuestion);
            }
        });
        addWithMargin(container, quickAskBanner, 12);

        return scroll;
    }

    // =========================================================================
    // TAB 1: Q&A (Native Conversational Assistant + Return-to-Chart Cards)
    // =========================================================================

    private View buildQaPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        // Top App Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(UiTheme.SURFACE);
        topBar.setElevation(dp(2));
        topBar.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.addView(makeHeading(getString(R.string.qa_heading), 20));
        qaChartPill = makeText("", 12.5f, UiTheme.TEAL);
        qaChartPill.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(titleCol, qaChartPill, 2);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        Button summaryBtn = makeCompactTonalButton(
                getString(R.string.summary_button), R.drawable.ic_sparkle, UiTheme.TEAL_SOFT, UiTheme.TEAL);
        summaryBtn.setMinimumHeight(dp(42));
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
        streamWrap.setPadding(dp(16), dp(16), dp(16), dp(16));

        qaEmptyState = new LinearLayout(this);
        qaEmptyState.setOrientation(LinearLayout.VERTICAL);
        qaEmptyState.setGravity(Gravity.CENTER_HORIZONTAL);
        qaEmptyState.setPadding(dp(8), dp(20), dp(8), dp(12));

        FrameLayout sparkCircle = new FrameLayout(this);
        sparkCircle.setBackground(UiTheme.circleButton(this, UiTheme.TEAL_SOFT, 0));
        ImageView sparkImg = new ImageView(this);
        sparkImg.setImageResource(R.drawable.ic_sparkle);
        sparkImg.setImageTintList(ColorStateList.valueOf(UiTheme.TEAL));
        FrameLayout.LayoutParams siLp = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER);
        sparkCircle.addView(sparkImg, siLp);
        qaEmptyState.addView(sparkCircle, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView emptyTitle = makeHeading(getString(R.string.qa_empty_title), 18);
        emptyTitle.setGravity(Gravity.CENTER);
        addWithMargin(qaEmptyState, emptyTitle, 14);

        TextView emptyDesc = makeText(getString(R.string.qa_empty_desc), 14, UiTheme.INK_SECONDARY);
        emptyDesc.setGravity(Gravity.CENTER);
        emptyDesc.setLineSpacing(0f, 1.3f);
        addWithMargin(qaEmptyState, emptyDesc, 6);

        qaEmptyPrompts = new LinearLayout(this);
        qaEmptyPrompts.setOrientation(LinearLayout.VERTICAL);
        addWithMargin(qaEmptyState, qaEmptyPrompts, 16);

        streamWrap.addView(qaEmptyState);

        qaMessageList = new LinearLayout(this);
        qaMessageList.setOrientation(LinearLayout.VERTICAL);
        streamWrap.addView(qaMessageList);

        qaScroll.addView(streamWrap);
        page.addView(qaScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Docked Bottom Composer Bar
        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.VERTICAL);
        composer.setBackgroundColor(UiTheme.SURFACE);
        composer.setElevation(dp(6));

        View topDivider = new View(this);
        topDivider.setBackgroundColor(UiTheme.DIVIDER);
        composer.addView(topDivider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setPadding(dp(12), dp(8), dp(12), dp(4));
        qaQuickRow = new LinearLayout(this);
        qaQuickRow.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(qaQuickRow);
        composer.addView(chipScroll);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(12), dp(4), dp(12), dp(10));

        questionInput = new EditText(this);
        questionInput.setHint(R.string.question_hint);
        questionInput.setTextSize(15);
        questionInput.setTextColor(UiTheme.INK_PRIMARY);
        questionInput.setHintTextColor(UiTheme.INK_MUTED);
        questionInput.setBackground(UiTheme.surface(this, UiTheme.BG_CANVAS, 24));
        questionInput.setPadding(dp(16), dp(10), dp(16), dp(10));
        questionInput.setMinimumHeight(dp(46));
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

        sendBtn = makeCircleIconButton(
                R.drawable.ic_send, UiTheme.TEAL, Color.WHITE, 46,
                getString(R.string.cd_send));
        sendBtn.setOnClickListener(v -> submitQuestion(questionInput.getText().toString()));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        sendLp.leftMargin = dp(8);
        inputRow.addView(sendBtn, sendLp);

        composer.addView(inputRow);
        page.addView(composer, new LinearLayout.LayoutParams(-1, -2));

        return page;
    }

    // =========================================================================
    // TAB 2: LIBRARY & SETTINGS (Native Chart Cards + Cloud & Accessibility Info)
    // =========================================================================

    private View buildLibraryPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(20));
        scroll.addView(container);

        container.addView(makeHeading(getString(R.string.library_heading), 22));

        TextView chartsHeading = makeText(getString(R.string.library_section_charts), 14, UiTheme.INK_SECONDARY);
        chartsHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, chartsHeading, 16);

        libraryChartsContainer = new LinearLayout(this);
        libraryChartsContainer.setOrientation(LinearLayout.VERTICAL);
        addWithMargin(container, libraryChartsContainer, 8);

        TextView cloudHeading = makeText(getString(R.string.library_section_cloud), 14, UiTheme.INK_SECONDARY);
        cloudHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, cloudHeading, 18);

        LinearLayout cloudCard = makeElevatedCard(18, 2, 16, 14);
        libraryCloudStatusTitle = makeHeading("", 16);
        cloudCard.addView(libraryCloudStatusTitle);
        libraryCloudStatusSub = makeText("", 13.5f, UiTheme.INK_SECONDARY);
        libraryCloudStatusSub.setLineSpacing(0f, 1.25f);
        addWithMargin(cloudCard, libraryCloudStatusSub, 4);

        LinearLayout cloudActions = new LinearLayout(this);
        cloudActions.setOrientation(LinearLayout.HORIZONTAL);
        Button configBtn = makeCompactTonalButton(
                getString(R.string.cloud_config), R.drawable.ic_settings, UiTheme.TEAL_SOFT, UiTheme.TEAL);
        configBtn.setMinimumHeight(dp(44));
        configBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        configBtn.setOnClickListener(v -> showCloudConfigDialog());
        cloudActions.addView(configBtn);

        libraryCloudClearBtn = makeCompactTonalButton(
                getString(R.string.cloud_dialog_clear), 0, UiTheme.BG_CANVAS, UiTheme.INK_SECONDARY);
        libraryCloudClearBtn.setMinimumHeight(dp(44));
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

        TextView guideHeading = makeText(getString(R.string.library_section_guide), 14, UiTheme.INK_SECONDARY);
        guideHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, guideHeading, 18);

        LinearLayout guideCard = makeElevatedCard(18, 2, 16, 14);
        TextView guideText = makeText(getString(R.string.library_guide_text), 14, UiTheme.INK_SECONDARY);
        guideText.setLineSpacing(0f, 1.4f);
        guideCard.addView(guideText);
        addWithMargin(container, guideCard, 8);

        return scroll;
    }

    // =========================================================================
    // BOTTOM NAVIGATION BAR
    // =========================================================================

    private LinearLayout buildBottomNavigation() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(UiTheme.SURFACE);
        bar.setElevation(dp(8));

        View topHairline = new View(this);
        topHairline.setBackgroundColor(UiTheme.DIVIDER);
        bar.addView(topHairline, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(6), dp(8), dp(6));

        int[] icons = {R.drawable.ic_explore, R.drawable.ic_qa, R.drawable.ic_library};
        int[] labels = {R.string.tab_explore, R.string.tab_qa, R.string.tab_library};

        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setMinimumHeight(dp(52));
            item.setContentDescription(getString(labels[i]));
            item.setOnClickListener(v -> switchTab(tabIdx));

            FrameLayout pill = new FrameLayout(this);
            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            pill.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            item.addView(pill, new LinearLayout.LayoutParams(dp(56), dp(30)));

            TextView lbl = new TextView(this);
            lbl.setText(labels[i]);
            lbl.setTextSize(12);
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

    private void switchTab(int tab) {
        if (tab < 0 || tab > 2) tab = TAB_EXPLORE;
        activeTab = tab;
        if (tab != TAB_QA) {
            hideKeyboard();
        }
        if (tab != TAB_EXPLORE && chartView != null) {
            chartView.stopPlayback();
        }

        explorePage.setVisibility(tab == TAB_EXPLORE ? View.VISIBLE : View.GONE);
        qaPage.setVisibility(tab == TAB_QA ? View.VISIBLE : View.GONE);
        libraryPage.setVisibility(tab == TAB_LIBRARY ? View.VISIBLE : View.GONE);

        for (int i = 0; i < 3; i++) {
            boolean active = i == tab;
            navTabs[i].setSelected(active);
            navIconPills[i].setBackground(active ? UiTheme.navPill(this, UiTheme.TEAL_SOFT) : null);
            navIcons[i].setImageTintList(ColorStateList.valueOf(active ? UiTheme.TEAL : UiTheme.INK_SECONDARY));
            navLabels[i].setTextColor(active ? UiTheme.TEAL : UiTheme.INK_SECONDARY);
            navLabels[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    // =========================================================================
    // CHART SELECTION & STATE UPDATES
    // =========================================================================

    private void selectChart(int index, boolean announce) {
        activeChartIndex = index;
        ChartContract.Chart chart = charts.get(index);
        comparing = false;
        cameFromQa = false;
        lastFeatureText = null;

        chartView.setChart(chart);
        chartView.setComparing(false);
        chartView.clearHighlightRange();

        chartTitleView.setText(chart.title != null ? chart.title : chart.chartId);
        applyQualityBadge(chartQualityPill, chart.dataQualityTag());
        qaChartPill.setText((chart.title != null ? chart.title : chart.chartId)
                + " · " + chartQualityPill.getText());

        // Reset Q&A conversation for newly selected chart
        qaMessageList.removeAllViews();
        loadingBubble = null;
        qaEmptyState.setVisibility(View.VISIBLE);

        rebuildQuickQuestions(chart);
        rebuildLibraryCards();
        updateSegmentedControl();
        updateContextStrip();
        updatePlayButton(false);
        updateReadout(announce);
    }

    private void applyQualityBadge(TextView badge, ChartContract.DataQualityTag tag) {
        if (tag == ChartContract.DataQualityTag.EXACT) {
            badge.setText(R.string.quality_exact);
            badge.setTextColor(UiTheme.OK_FG);
            badge.setBackground(UiTheme.pill(this, UiTheme.OK_BG, 0));
        } else if (tag == ChartContract.DataQualityTag.ESTIMATED) {
            badge.setText(R.string.quality_estimated);
            badge.setTextColor(UiTheme.WARN_FG);
            badge.setBackground(UiTheme.pill(this, UiTheme.WARN_BG, 0));
        } else {
            badge.setText(R.string.quality_trend_only);
            badge.setTextColor(UiTheme.PLUM);
            badge.setBackground(UiTheme.pill(this, UiTheme.PLUM_SOFT, 0));
        }
    }

    private void updateSegmentedControl() {
        ChartContract.Chart chart = chartView.chart();
        if (chart.seriesCount() < 2) {
            segmentedTrack.setVisibility(View.GONE);
            return;
        }
        segmentedTrack.setVisibility(View.VISIBLE);
        int activeIdx = comparing ? 2 : chartView.series();
        String[] labels = {
                "● " + chart.seriesName(0),
                "■ " + chart.seriesName(1),
                getString(R.string.seg_compare)
        };
        int[] activeColors = {UiTheme.TEAL, UiTheme.PLUM, UiTheme.ACCENT};

        for (int i = 0; i < 3; i++) {
            Button btn = segmentButtons[i];
            btn.setText(labels[i]);
            boolean selected = i == activeIdx;
            btn.setSelected(selected);
            if (selected) {
                btn.setBackground(UiTheme.segmentedThumb(this, UiTheme.SURFACE));
                btn.setElevation(dp(2));
                btn.setTextColor(activeColors[i]);
                btn.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                btn.setBackground(null);
                btn.setElevation(0);
                btn.setTextColor(UiTheme.INK_SECONDARY);
                btn.setTypeface(Typeface.DEFAULT);
            }
        }
    }

    private void onSegmentClicked(int segIdx) {
        ChartContract.Chart chart = chartView.chart();
        if (chart.seriesCount() < 2) return;
        chartView.stopPlayback();
        if (segIdx == 2) {
            comparing = true;
            chartView.setComparing(true);
            updateSegmentedControl();
            chartView.setCursor((int) Math.round(chartView.cursor()), true);
        } else {
            comparing = false;
            chartView.setComparing(false);
            chartView.setSeries(segIdx);
            updateSegmentedControl();
            updateReadout(true);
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
        int heroColor;
        String fullSentence;

        if (comparing && chart.seriesCount() == 2) {
            eyebrow = chart.pointLabel(index) + " · " + getString(R.string.readout_tag_compare);
            ChartContract.Reading r0 = chart.sample(0, index).reading;
            ChartContract.Reading r1 = chart.sample(1, index).reading;
            if (!r0.hasNumericValue() || !r1.hasNumericValue()) {
                String reason = !r0.hasNumericValue() ? r0.reason : r1.reason;
                heroValue = getString(R.string.hero_missing_title);
                heroColor = UiTheme.ERR_FG;
                fullSentence = getString(R.string.comparison_missing_readout, chart.pointLabel(index), reason);
            } else {
                ChartContract.Reading diff = ChartEngine.computeDifference(r0, r1);
                heroValue = "相差 " + ChartEngine.formatReading(diff, unit);
                heroColor = UiTheme.ACCENT;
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
        } else if (!isInterpolated) {
            eyebrow = chart.pointLabel(index) + " · " + chart.seriesName(sIdx);
            ChartContract.Reading r = chart.sample(sIdx, index).reading;
            if (!r.hasNumericValue()) {
                heroValue = getString(R.string.hero_missing_title);
                heroColor = UiTheme.PLUM;
                fullSentence = getString(R.string.point_missing_readout, chart.pointLabel(index),
                        chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
            } else {
                heroValue = ChartEngine.formatReading(r, unit);
                heroColor = sIdx == 0 ? UiTheme.TEAL : UiTheme.PLUM;
                fullSentence = getString(R.string.point_readout, chart.pointLabel(index),
                        chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
            }
        } else {
            int left = Math.max(0, Math.min(chart.pointCount() - 2, (int) Math.floor(position)));
            eyebrow = chart.pointLabel(left) + " → " + chart.pointLabel(left + 1) + " · " + chart.seriesName(sIdx);
            double val = ChartEngine.interpolatedValue(chart, sIdx, position);
            heroColor = UiTheme.WARN_FG;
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

        readoutEyebrow.setText(eyebrow);
        heroValueView.setText(heroValue);
        heroValueView.setTextColor(heroColor);

        readoutDetailView.setAccessibilityLiveRegion(discrete && !jumpInProgress
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE
                : View.ACCESSIBILITY_LIVE_REGION_NONE);
        if (!fullSentence.contentEquals(readoutDetailView.getText())) {
            readoutDetailView.setText(fullSentence);
        }

        prevBtn.setEnabled(chartView.canStep(-1));
        nextBtn.setEnabled(chartView.canStep(1));
        prevBtn.setImageTintList(ColorStateList.valueOf(prevBtn.isEnabled() ? UiTheme.INK_PRIMARY : UiTheme.DISABLED_FG));
        nextBtn.setImageTintList(ColorStateList.valueOf(nextBtn.isEnabled() ? UiTheme.INK_PRIMARY : UiTheme.DISABLED_FG));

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
            addReadoutTag(getString(R.string.readout_tag_interpolated), UiTheme.WARN_BG, UiTheme.WARN_FG);
        } else {
            ChartContract.Reading r = chart.sample(sIdx, index).reading;
            if (r.quality == ChartContract.Reading.Quality.ESTIMATED) {
                addReadoutTag(getString(R.string.readout_tag_estimated), UiTheme.WARN_BG, UiTheme.WARN_FG);
            } else if (r.quality == ChartContract.Reading.Quality.MISSING) {
                addReadoutTag(getString(R.string.readout_tag_missing), UiTheme.ERR_BG, UiTheme.ERR_FG);
            }
        }
        if (lastFeatureText != null && !lastFeatureText.isEmpty()) {
            addReadoutTag(lastFeatureText, UiTheme.ACCENT_SOFT, UiTheme.ACCENT);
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
        if (hasFeature) {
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
            playBtn.setText(R.string.stop_play);
            playBtn.setContentDescription(getString(R.string.cd_stop));
            playBtn.setBackground(UiTheme.filledButton(this, UiTheme.ACCENT, 24));
            playBtn.setCompoundDrawablesRelative(
                    UiTheme.tintedIcon(this, R.drawable.ic_stop, Color.WHITE, 18), null, null, null);
        } else {
            playBtn.setText(R.string.play_full);
            playBtn.setContentDescription(getString(R.string.cd_play));
            playBtn.setBackground(UiTheme.filledButton(this, UiTheme.TEAL, 24));
            playBtn.setCompoundDrawablesRelative(
                    UiTheme.tintedIcon(this, R.drawable.ic_play, Color.WHITE, 18), null, null, null);
        }
    }

    // =========================================================================
    // Q&A FLOW (Multi-Turn Chat Stream + Return-to-Chart)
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

        featuredQuestion = presets.isEmpty() ? "" : presets.get(0);
        quickAskBannerText.setText(getString(R.string.quick_ask_prefix, featuredQuestion));

        for (int i = 0; i < presets.size(); i++) {
            final String q = presets.get(i);

            // Composer horizontal chip
            Button chip = makeCompactTonalButton(q, 0, UiTheme.BG_CANVAS, UiTheme.INK_PRIMARY);
            chip.setOnClickListener(v -> submitQuestion(q));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) cLp.leftMargin = dp(8);
            qaQuickRow.addView(chip, cLp);

            // Empty state vertical prompt cards
            LinearLayout card = makeElevatedCard(16, 1, 14, 12);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setClickable(true);
            card.setFocusable(true);
            TextView tv = makeText(q, 15, UiTheme.INK_PRIMARY);
            card.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
            ImageView arrow = new ImageView(this);
            arrow.setImageResource(R.drawable.ic_next);
            arrow.setImageTintList(ColorStateList.valueOf(UiTheme.TEAL));
            card.addView(arrow, new LinearLayout.LayoutParams(dp(18), dp(18)));
            card.setOnClickListener(v -> submitQuestion(q));
            addWithMargin(qaEmptyPrompts, card, i == 0 ? 0 : 8);
        }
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

        appendUserBubble(q);
        appendLoadingBubble();
        qaClient.ask(getCloudUrl(), chart, activeSeriesId, currentPointId, q, this::renderQaResult);
    }

    private void requestSummary() {
        hideKeyboard();
        ChartContract.Chart chart = chartView.chart();
        appendUserBubble("请帮我生成当前图表的语音摘要");
        appendLoadingBubble();
        qaClient.summarize(getCloudUrl(), chart, this::renderQaResult);
    }

    private void appendUserBubble(String text) {
        qaEmptyState.setVisibility(View.GONE);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);

        TextView bubble = makeText(text, 15, Color.WHITE);
        bubble.setBackground(UiTheme.chatBubbleUser(this));
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubble.setLineSpacing(0f, 1.25f);
        bubble.setMaxWidth(dp(280));
        row.addView(bubble, new LinearLayout.LayoutParams(-2, -2));

        addWithMargin(qaMessageList, row, qaMessageList.getChildCount() == 0 ? 0 : 12);
        scrollQaToBottom();
    }

    private void appendLoadingBubble() {
        removeLoadingBubble();
        loadingBubble = new LinearLayout(this);
        loadingBubble.setOrientation(LinearLayout.HORIZONTAL);
        loadingBubble.setGravity(Gravity.START);

        TextView tv = makeText(getString(R.string.asking_progress), 14, UiTheme.INK_SECONDARY);
        tv.setBackground(UiTheme.chatBubbleAssistant(this));
        tv.setElevation(dp(1));
        tv.setPadding(dp(14), dp(10), dp(14), dp(10));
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

    private void renderQaResult(CloudQaClient.QaResult result) {
        ChartContract.Chart current = chartView.chart();
        if (!current.chartId.equals(result.chartId) || current.revision != result.revision) {
            removeLoadingBubble();
            return;
        }
        removeLoadingBubble();
        qaEmptyState.setVisibility(View.GONE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.chatBubbleAssistant(this));
        card.setElevation(dp(2));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setGravity(Gravity.CENTER_VERTICAL);
        TextView statusPill = makePillText("", UiTheme.OK_BG, UiTheme.OK_FG, 0);
        applyAnswerStatusBadge(statusPill, result);
        badges.addView(statusPill);

        TextView sourcePill = makePillText(result.source.label, UiTheme.BG_CANVAS, UiTheme.INK_SECONDARY, 0);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, -2);
        spLp.leftMargin = dp(6);
        badges.addView(sourcePill, spLp);
        card.addView(badges);

        String combined = result.combinedText();
        TextView bodyTv = makeText(combined, 15.5f, UiTheme.INK_PRIMARY);
        bodyTv.setLineSpacing(0f, 1.32f);
        bodyTv.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addWithMargin(card, bodyTv, 8);

        if (result.note != null && !result.note.isEmpty()) {
            TextView noteTv = makeText(result.note, 12.5f, UiTheme.INK_MUTED);
            addWithMargin(card, noteTv, 4);
        }

        LinearLayout anchorsBox = new LinearLayout(this);
        anchorsBox.setOrientation(LinearLayout.VERTICAL);
        buildReturnActions(anchorsBox, current, result);
        if (anchorsBox.getChildCount() > 0) {
            addWithMargin(card, anchorsBox, 10);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.START);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.rightMargin = dp(24);
        row.addView(card, cardLp);

        addWithMargin(qaMessageList, row, 10);
        scrollQaToBottom();

        if (touchExploration()) {
            bodyTv.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        } else {
            speak(combined);
        }
    }

    private void scrollQaToBottom() {
        qaScroll.post(() -> qaScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void applyAnswerStatusBadge(TextView pill, CloudQaClient.QaResult result) {
        if (result.replyKind == CloudQaClient.ReplyKind.CLARIFY) {
            pill.setText(R.string.status_clarify);
            pill.setTextColor(UiTheme.WARN_FG);
            pill.setBackground(UiTheme.pill(this, UiTheme.WARN_BG, 0));
            return;
        }
        if (result.replyKind == CloudQaClient.ReplyKind.UNSUPPORTED) {
            pill.setText(R.string.status_unsupported);
            pill.setTextColor(UiTheme.INK_SECONDARY);
            pill.setBackground(UiTheme.pill(this, UiTheme.DISABLED_BG, 0));
            return;
        }

        ChartContract.Finding.Status worst = ChartContract.Finding.Status.OK;
        for (ChartContract.Finding f : result.findings) {
            if (f.status == ChartContract.Finding.Status.INSUFFICIENT) {
                worst = ChartContract.Finding.Status.INSUFFICIENT;
                break;
            }
            if (f.status == ChartContract.Finding.Status.UNCERTAIN) {
                worst = ChartContract.Finding.Status.UNCERTAIN;
            }
        }
        if (worst == ChartContract.Finding.Status.INSUFFICIENT) {
            pill.setText(R.string.status_insufficient);
            pill.setTextColor(UiTheme.ERR_FG);
            pill.setBackground(UiTheme.pill(this, UiTheme.ERR_BG, 0));
        } else if (worst == ChartContract.Finding.Status.UNCERTAIN) {
            pill.setText(R.string.status_uncertain);
            pill.setTextColor(UiTheme.WARN_FG);
            pill.setBackground(UiTheme.pill(this, UiTheme.WARN_BG, 0));
        } else {
            pill.setText(R.string.status_ok);
            pill.setTextColor(UiTheme.OK_FG);
            pill.setBackground(UiTheme.pill(this, UiTheme.OK_BG, 0));
        }
    }

    private void buildReturnActions(
            LinearLayout container, ChartContract.Chart chart, CloudQaClient.QaResult result) {
        Set<String> seenKeys = new HashSet<>();
        for (ChartContract.Finding finding : result.findings) {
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
                    Button jumpBtn = makeReturnAnchorButton(btnLabel);
                    jumpBtn.setOnClickListener(v -> jumpToPointAnchor(chart, anchor));
                    addWithMargin(container, jumpBtn, container.getChildCount() == 0 ? 0 : 8);
                } else {
                    String key = "R:" + anchor.startPointId + ":" + anchor.endPointId;
                    if (!seenKeys.add(key)) continue;
                    int sIdx = chart.indexOfPoint(anchor.startPointId);
                    int eIdx = chart.indexOfPoint(anchor.endPointId);
                    if (sIdx < 0 || eIdx < sIdx) continue;
                    String btnLabel = getString(R.string.return_to_range,
                            chart.pointLabel(sIdx), chart.pointLabel(eIdx));
                    Button jumpBtn = makeReturnAnchorButton(btnLabel);
                    jumpBtn.setOnClickListener(v -> jumpToRangeAnchor(chart, anchor));
                    addWithMargin(container, jumpBtn, container.getChildCount() == 0 ? 0 : 8);
                }
            }
        }
    }

    private Button makeReturnAnchorButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setMinimumHeight(dp(44));
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setGravity(Gravity.CENTER);
        b.setBackground(UiTheme.filledButton(this, UiTheme.ACCENT, 14));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setCompoundDrawablesRelative(
                UiTheme.tintedIcon(this, R.drawable.ic_target, Color.WHITE, 18), null, null, null);
        b.setCompoundDrawablePadding(dp(8));
        return b;
    }

    private void jumpToPointAnchor(ChartContract.Chart chart, ChartContract.Anchor anchor) {
        cameFromQa = true;
        switchTab(TAB_EXPLORE);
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
        switchTab(TAB_EXPLORE);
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
    // LIBRARY CARDS & CLOUD SETTINGS
    // =========================================================================

    private void rebuildLibraryCards() {
        libraryChartsContainer.removeAllViews();
        String[] descriptions = {
                "甲、乙两组一至五月精确成绩对比，适合体验连续触听、交点轻振与双线比较。",
                "本周早晚气温图像估读，带误差区间棒，用于演示“约”字播报与误差重叠难以区分。",
                "纵轴部分刻度模糊的实验波动图，中段缺值但保留走势高度，可完整听出起伏。"
        };

        for (int i = 0; i < charts.size(); i++) {
            final int idx = i;
            ChartContract.Chart c = charts.get(i);
            boolean active = i == activeChartIndex;

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(active
                    ? UiTheme.card(this, UiTheme.SURFACE, UiTheme.TEAL, 18)
                    : UiTheme.surface(this, UiTheme.SURFACE, 18));
            card.setElevation(dp(active ? 3 : 2));
            card.setPadding(dp(16), dp(14), dp(16), dp(14));
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> {
                selectChart(idx, true);
                switchTab(TAB_EXPLORE);
            });

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView titleTv = makeHeading(c.title != null ? c.title : c.chartId, 16);
            top.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1f));

            if (active) {
                TextView activePill = makePillText(
                        getString(R.string.library_active_badge), UiTheme.TEAL_SOFT, UiTheme.TEAL, 0);
                activePill.setCompoundDrawablesRelative(
                        UiTheme.tintedIcon(this, R.drawable.ic_check, UiTheme.TEAL, 14), null, null, null);
                activePill.setCompoundDrawablePadding(dp(4));
                top.addView(activePill);
            }
            card.addView(top);

            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView qPill = makePillText("", UiTheme.OK_BG, UiTheme.OK_FG, 0);
            applyQualityBadge(qPill, c.dataQualityTag());
            metaRow.addView(qPill);

            String stat = c.seriesCount() + " 条曲线 · " + c.pointCount() + " 个采样点";
            TextView statTv = makeText(stat, 12.5f, UiTheme.INK_MUTED);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, -2);
            stLp.leftMargin = dp(8);
            metaRow.addView(statTv, stLp);
            addWithMargin(card, metaRow, 8);

            if (i < descriptions.length) {
                TextView descTv = makeText(descriptions[i], 13.5f, UiTheme.INK_SECONDARY);
                descTv.setLineSpacing(0f, 1.3f);
                addWithMargin(card, descTv, 8);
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
        int pad = dp(16);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, dp(8), pad, dp(4));
        box.addView(urlInput);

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
                this, online ? UiTheme.TEAL_SOFT : UiTheme.SURFACE, 0));
        cloudBadgeBtn.setImageTintList(ColorStateList.valueOf(
                online ? UiTheme.TEAL : UiTheme.INK_PRIMARY));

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

    private LinearLayout makeElevatedCard(float radiusDp, float elevationDp, int padH, int padV) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.surface(this, UiTheme.SURFACE, radiusDp));
        card.setElevation(dp(elevationDp));
        card.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        return card;
    }

    private TextView makeHeading(String text, int sp) {
        TextView tv = makeText(text, sp, UiTheme.INK_PRIMARY);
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
        tv.setTextSize(11.5f);
        tv.setTextColor(fgColor);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setBackground(UiTheme.pill(this, bgColor, strokeColor));
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    private Button makeHeroPlayButton() {
        Button b = new Button(this);
        b.setText(R.string.play_full);
        b.setContentDescription(getString(R.string.cd_play));
        b.setTextSize(15);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setMinimumHeight(dp(48));
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setGravity(Gravity.CENTER);
        b.setBackground(UiTheme.filledButton(this, UiTheme.TEAL, 24));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setCompoundDrawablesRelative(
                UiTheme.tintedIcon(this, R.drawable.ic_play, Color.WHITE, 18), null, null, null);
        b.setCompoundDrawablePadding(dp(6));
        return b;
    }

    private Button makeCompactTonalButton(String text, int iconRes, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setMinimumHeight(dp(36));
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setGravity(Gravity.CENTER);
        b.setBackground(UiTheme.filledButton(this, bg, 18));
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        if (iconRes != 0) {
            b.setCompoundDrawablesRelative(
                    UiTheme.tintedIcon(this, iconRes, fg, 15), null, null, null);
            b.setCompoundDrawablePadding(dp(5));
        }
        return b;
    }

    private ImageButton makeCircleIconButton(
            int iconRes, int bg, int tint, int sizeDp, String contentDesc) {
        ImageButton btn = new ImageButton(this);
        btn.setImageResource(iconRes);
        btn.setImageTintList(ColorStateList.valueOf(tint));
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setBackground(UiTheme.circleButton(this, bg, 0));
        btn.setStateListAnimator(null);
        btn.setContentDescription(contentDesc);
        int pad = dp(Math.max(8, (sizeDp - 22) / 2));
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
