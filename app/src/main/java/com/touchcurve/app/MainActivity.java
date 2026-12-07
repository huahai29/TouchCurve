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
import android.widget.SeekBar;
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
    private static final String KEY_PLAY_SPEED = "playback_speed_idx";
    private static final String KEY_APP_VOLUME = "app_volume_percent";
    private static final String KEY_TURN_HAPTICS = "turn_haptic_strength";
    private static final int MAX_VOLUME_PERCENT = 100;
    private static final int REQUEST_VOICE_INPUT = 1001;

    private static final int TAB_EXPLORE = 0;
    private static final int TAB_QA = 1;
    private static final int TAB_LIBRARY = 2;

    private static final float[] SPEED_VALUES = {1.0f, 1.5f, 0.75f};
    private static final String[] SPEED_LABELS = {"1.0×", "1.5×", "0.75×"};

    /** Retains Q&A turns per chartId across screen rotations. */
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
    private final UiTheme.Palette p = UiTheme.LIGHT;

    private SharedPreferences prefs;
    private TonePlayer tone;
    private CloudQaClient qaClient;
    private TextToSpeech speech;
    private AccessibilityManager accessibility;

    private boolean speechReady;
    private int activeTab = TAB_EXPLORE;
    private int activeChartIndex;
    private int speedIndex;
    private int volumePercent;
    private ChartView.HapticStrength hapticStrength;
    private boolean comparing;
    private boolean jumpInProgress;
    private boolean cameFromQa;

    // Navigation & pages
    private LinearLayout rootShell;
    private View explorePage;
    private View qaPage;
    private View libraryPage;
    private LinearLayout bottomNav;
    private final LinearLayout[] navTabs = new LinearLayout[3];
    private final LinearLayout[] navBoxes = new LinearLayout[3];
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];

    // Explore page views
    private TextView headerSubtitleView;
    private TextView chartTitleView;
    private ImageButton settingsSquareBtn;
    private LinearLayout readoutCard;
    private View readoutLeftBar;
    private TextView readoutEyebrow;
    private TextView heroValueView;
    private TextView readoutRightPill;
    private ChartView chartView;
    private LinearLayout contextStrip;
    private UiTheme.IconPillButton replayRangeBtn;
    private UiTheme.IconPillButton clearHighlightBtn;
    private UiTheme.IconPillButton backToQaBtn;
    private LinearLayout segmentedCard;
    private final Button[] segmentButtons = new Button[3];
    private View segDivider0;
    private View segDivider1;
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
    private UiTheme.IconPillButton libraryHapticBtn;
    private Button librarySpeedBtn;
    private TextView libraryCloudStatusTitle;
    private TextView libraryCloudStatusSub;
    private UiTheme.IconPillButton libraryCloudClearBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        volumePercent = Math.max(0, Math.min(MAX_VOLUME_PERCENT,
                prefs.getInt(KEY_APP_VOLUME, MAX_VOLUME_PERCENT)));
        String savedHaptics = prefs.getString(KEY_TURN_HAPTICS, ChartView.HapticStrength.STANDARD.name());
        try {
            hapticStrength = ChartView.HapticStrength.valueOf(savedHaptics);
        } catch (IllegalArgumentException e) {
            hapticStrength = ChartView.HapticStrength.STANDARD;
        }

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
        tone.setVolume(appVolume());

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

        UiTheme.setThemedContentView(this, rootShell, p);
        if (Build.VERSION.SDK_INT >= 35) rootShell.requestApplyInsets();
    }

    // =========================================================================
    // TAB 0: EXPLORE (4-Card Warm Linen & Espresso Layout from Reference Design)
    // =========================================================================

    private View buildExplorePage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(16));
        scroll.addView(container);

        // Top Header: Eyebrow + Bold 2-line Title on Left, Rounded-Square Settings Button on Right
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleSelector = new LinearLayout(this);
        titleSelector.setOrientation(LinearLayout.VERTICAL);
        titleSelector.setClickable(true);
        titleSelector.setFocusable(true);
        titleSelector.setMinimumHeight(dp(48));
        titleSelector.setContentDescription(getString(R.string.cd_chart_picker));
        titleSelector.setOnClickListener(v -> showQuickChartPicker());

        headerSubtitleView = makeText(getString(R.string.app_name), 13.5f, p.inkSecondary);
        titleSelector.addView(headerSubtitleView);

        chartTitleView = makeHeading("", 24);
        chartTitleView.setLineSpacing(0f, 1.12f);
        chartTitleView.setMaxLines(2);
        chartTitleView.setEllipsize(TextUtils.TruncateAt.END);
        addWithMargin(titleSelector, chartTitleView, 3);

        topBar.addView(titleSelector, new LinearLayout.LayoutParams(0, -2, 1f));

        settingsSquareBtn = new ImageButton(this);
        settingsSquareBtn.setImageResource(R.drawable.ic_settings);
        settingsSquareBtn.setImageTintList(ColorStateList.valueOf(p.inkPrimary));
        settingsSquareBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        settingsSquareBtn.setBackground(UiTheme.filledButton(
                this, p, p.surface, 0, 14));
        settingsSquareBtn.setElevation(dp(2f));
        settingsSquareBtn.setStateListAnimator(null);
        settingsSquareBtn.setContentDescription(getString(R.string.cd_settings));
        settingsSquareBtn.setPadding(dp(11), dp(11), dp(11), dp(11));
        settingsSquareBtn.setOnClickListener(v -> showQuickSettingsMenu());
        LinearLayout.LayoutParams cfgLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        cfgLp.leftMargin = dp(12);
        topBar.addView(settingsSquareBtn, cfgLp);

        container.addView(topBar);

        // Card 1: Readout Card (Left Espresso Vertical Bar + Eyebrow/Big Value + Right Latte Pill)
        readoutCard = makeCard(18, 2f, 16, 14);
        readoutCard.setOrientation(LinearLayout.HORIZONTAL);
        readoutCard.setGravity(Gravity.CENTER_VERTICAL);
        readoutCard.setFocusable(true);

        readoutLeftBar = new View(this);
        readoutLeftBar.setBackground(UiTheme.surface(this, p.brand, 3));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(4.5f), dp(54));
        barLp.rightMargin = dp(14);
        readoutCard.addView(readoutLeftBar, barLp);

        LinearLayout readoutMid = new LinearLayout(this);
        readoutMid.setOrientation(LinearLayout.VERTICAL);

        readoutEyebrow = makeText("", 14.5f, p.inkSecondary);
        readoutMid.addView(readoutEyebrow);

        heroValueView = makeText("", 32f, p.inkPrimary);
        heroValueView.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(readoutMid, heroValueView, 2);

        readoutCard.addView(readoutMid, new LinearLayout.LayoutParams(0, -2, 1f));

        readoutRightPill = new TextView(this);
        readoutRightPill.setTextSize(13f);
        readoutRightPill.setTextColor(p.brandInk);
        readoutRightPill.setBackground(UiTheme.pill(this, p.lattePill, 0));
        readoutRightPill.setPadding(dp(14), dp(6), dp(14), dp(6));
        readoutRightPill.setSingleLine(true);
        readoutRightPill.setVisibility(View.GONE);
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(-2, -2);
        rpLp.leftMargin = dp(10);
        readoutCard.addView(readoutRightPill, rpLp);

        addWithMargin(container, readoutCard, 14);

        // Card 2: Chart Card
        FrameLayout chartStage = new FrameLayout(this);
        chartStage.setBackground(UiTheme.surface(this, p.surface, 18));
        chartStage.setElevation(dp(2f));
        chartStage.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        chartStage.setClipToOutline(true);

        chartView = new ChartView(this, charts.get(0), p, tone, new ChartView.Listener() {
            @Override
            public void onCursorChanged(boolean discrete) {
                updateReadout(discrete);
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
        chartView.setHapticStrength(hapticStrength);
        chartStage.addView(chartView, new FrameLayout.LayoutParams(-1, dp(264)));
        addWithMargin(container, chartStage, 12);

        // Contextual Range / Return-to-Q&A Strip (only shown when range highlight or cameFromQa active)
        contextStrip = new LinearLayout(this);
        contextStrip.setOrientation(LinearLayout.HORIZONTAL);
        contextStrip.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        contextStrip.setVisibility(View.GONE);

        replayRangeBtn = makeCompactIconPill(
                R.drawable.ic_replay, getString(R.string.replay_range), p.lattePill, p.brandInk, 0);
        replayRangeBtn.setOnClickListener(v -> replayHighlightedRange());
        contextStrip.addView(replayRangeBtn);

        clearHighlightBtn = makeCompactIconPill(
                0, getString(R.string.clear_highlight), p.surface, p.inkSecondary, p.border);
        clearHighlightBtn.setOnClickListener(v -> {
            chartView.clearHighlightRange();
            updateContextStrip();
        });
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(-2, -2);
        clrLp.leftMargin = dp(6);
        contextStrip.addView(clearHighlightBtn, clrLp);

        backToQaBtn = makeCompactIconPill(
                R.drawable.ic_qa, getString(R.string.return_to_qa), p.lattePill, p.brandInk, 0);
        backToQaBtn.setOnClickListener(v -> switchTab(TAB_QA, true));
        LinearLayout.LayoutParams bqLp = new LinearLayout.LayoutParams(-2, -2);
        bqLp.leftMargin = dp(6);
        contextStrip.addView(backToQaBtn, bqLp);

        addWithMargin(container, contextStrip, 8);

        // Card 3: White Segmented Switcher Card with Warm-Latte Selected Pill & Hairline Divider
        segmentedCard = new LinearLayout(this);
        segmentedCard.setOrientation(LinearLayout.HORIZONTAL);
        segmentedCard.setGravity(Gravity.CENTER_VERTICAL);
        segmentedCard.setBackground(UiTheme.segmentedOuterCard(this, p));
        segmentedCard.setElevation(dp(1.8f));
        segmentedCard.setPadding(dp(6), dp(6), dp(6), dp(6));

        for (int i = 0; i < 3; i++) {
            final int segIdx = i;
            Button seg = new Button(this);
            seg.setAllCaps(false);
            seg.setTextSize(14.5f);
            seg.setMinimumHeight(dp(42));
            seg.setMinimumWidth(0);
            seg.setStateListAnimator(null);
            seg.setPadding(dp(8), dp(6), dp(8), dp(6));
            seg.setSingleLine(true);
            seg.setEllipsize(TextUtils.TruncateAt.END);
            seg.setOnClickListener(v -> onSegmentClicked(segIdx));
            segmentButtons[i] = seg;
            segmentedCard.addView(seg, new LinearLayout.LayoutParams(0, -2, 1f));

            if (i == 0) {
                segDivider0 = new View(this);
                segDivider0.setBackgroundColor(p.divider);
                segmentedCard.addView(segDivider0, new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(20)));
            } else if (i == 1) {
                segDivider1 = new View(this);
                segDivider1.setBackgroundColor(p.divider);
                segmentedCard.addView(segDivider1, new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(20)));
            }
        }
        addWithMargin(container, segmentedCard, 12);

        // Card 4: Audio Transport Card (< | Espresso Play Pill | > | Speaker)
        LinearLayout transportCard = makeCard(18, 1.8f, 16, 12);
        transportCard.setOrientation(LinearLayout.HORIZONTAL);
        transportCard.setGravity(Gravity.CENTER);

        prevBtn = makeCircleIconButton(
                R.drawable.ic_prev, p.surfaceAlt, p.brandInk, 46,
                getString(R.string.cd_prev));
        prevBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(-1);
        });
        transportCard.addView(prevBtn, new LinearLayout.LayoutParams(dp(46), dp(46)));

        playBtn = new UiTheme.IconPillButton(this);
        playBtn.setMinimumHeight(dp(50));
        playBtn.setPadding(dp(20), dp(8), dp(22), dp(8));
        playBtn.configure(
                R.drawable.ic_play, getString(R.string.play_full), 15.5f,
                p.ctaFg, 19, UiTheme.filledButton(this, p, p.ctaBg, 0, 25));
        playBtn.setContentDescription(getString(R.string.cd_play));
        playBtn.setOnClickListener(v -> togglePlayFull());
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(0, dp(50), 1f);
        playLp.leftMargin = dp(14);
        playLp.rightMargin = dp(14);
        transportCard.addView(playBtn, playLp);

        nextBtn = makeCircleIconButton(
                R.drawable.ic_next, p.surfaceAlt, p.brandInk, 46,
                getString(R.string.cd_next));
        nextBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(1);
        });
        transportCard.addView(nextBtn, new LinearLayout.LayoutParams(dp(46), dp(46)));

        speakBtn = makeCircleIconButton(
                R.drawable.ic_volume, p.surfaceAlt, p.brand, 46,
                getString(R.string.cd_speak));
        speakBtn.setOnClickListener(v -> {
            updateReadout(true);
            chartView.playDiscreteStepCue((int) Math.round(chartView.cursor()));
        });
        LinearLayout.LayoutParams spkLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        spkLp.leftMargin = dp(12);
        transportCard.addView(speakBtn, spkLp);

        addWithMargin(container, transportCard, 12);

        return scroll;
    }

    // =========================================================================
    // TAB 1: Q&A (Warm Linen Conversation + Latte/Indigo Return Chips)
    // =========================================================================

    private View buildQaPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(18), dp(14), dp(18), dp(10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.addView(makeHeading(getString(R.string.qa_heading), 22));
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
        clearChatBtn.setBackground(UiTheme.filledButton(this, p, p.surface, 0, 19));
        clearChatBtn.setVisibility(View.GONE);
        clearChatBtn.setOnClickListener(v -> clearCurrentChartChat());
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(-2, -2);
        ccLp.rightMargin = dp(8);
        topBar.addView(clearChatBtn, ccLp);

        UiTheme.IconPillButton summaryBtn = makeCompactIconPill(
                R.drawable.ic_sparkle, getString(R.string.summary_button), p.lattePill, p.brandInk, 0);
        summaryBtn.setMinimumHeight(dp(38));
        summaryBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        summaryBtn.setOnClickListener(v -> requestSummary());
        topBar.addView(summaryBtn, new LinearLayout.LayoutParams(-2, -2));

        page.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        qaScroll = new ScrollView(this);
        qaScroll.setFillViewport(true);
        qaScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout streamWrap = new LinearLayout(this);
        streamWrap.setOrientation(LinearLayout.VERTICAL);
        streamWrap.setPadding(dp(16), dp(8), dp(16), dp(16));

        qaEmptyState = new LinearLayout(this);
        qaEmptyState.setOrientation(LinearLayout.VERTICAL);
        qaEmptyState.setPadding(dp(2), dp(10), dp(2), dp(12));

        TextView emptyTitle = makeHeading(getString(R.string.qa_empty_title), 18);
        qaEmptyState.addView(emptyTitle);

        TextView emptyDesc = makeText(getString(R.string.qa_empty_desc), 13.5f, p.inkSecondary);
        emptyDesc.setLineSpacing(0f, 1.35f);
        addWithMargin(qaEmptyState, emptyDesc, 4);

        qaEmptyPrompts = new LinearLayout(this);
        qaEmptyPrompts.setOrientation(LinearLayout.VERTICAL);
        addWithMargin(qaEmptyState, qaEmptyPrompts, 14);

        streamWrap.addView(qaEmptyState);

        qaMessageList = new LinearLayout(this);
        qaMessageList.setOrientation(LinearLayout.VERTICAL);
        streamWrap.addView(qaMessageList);

        qaScroll.addView(streamWrap);
        page.addView(qaScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Docked Composer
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
                R.drawable.ic_mic, p.surfaceAlt, p.brandInk, 44,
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
    // TAB 2: LIBRARY & SETTINGS
    // =========================================================================

    private View buildLibraryPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(24));
        scroll.addView(container);

        container.addView(makeHeading(getString(R.string.library_heading), 22));

        TextView chartsHeading = makeText(getString(R.string.library_section_charts), 13f, p.inkSecondary);
        chartsHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, chartsHeading, 16);

        libraryChartsContainer = new LinearLayout(this);
        libraryChartsContainer.setOrientation(LinearLayout.VERTICAL);
        addWithMargin(container, libraryChartsContainer, 8);

        TextView playbackHeading = makeText(getString(R.string.library_section_playback), 13f, p.inkSecondary);
        playbackHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, playbackHeading, 18);

        LinearLayout playbackCard = makeCard(18, 1.5f, 16, 15);
        UiTheme.IconPillButton volumeBtn = makeCompactIconPill(
                R.drawable.ic_volume, getString(R.string.app_volume), p.lattePill, p.brandInk, 0);
        volumeBtn.setMinimumHeight(dp(48));
        volumeBtn.setOnClickListener(v -> showVolumeDialog());
        addWithMargin(playbackCard, volumeBtn, 0);

        libraryHapticBtn = makeCompactIconPill(0, hapticStatus(), p.surfaceAlt, p.brandInk, 0);
        libraryHapticBtn.setMinimumHeight(dp(48));
        libraryHapticBtn.setOnClickListener(v -> showHapticStrengthDialog());
        addWithMargin(playbackCard, libraryHapticBtn, 8);

        librarySpeedBtn = new Button(this);
        librarySpeedBtn.setAllCaps(false);
        librarySpeedBtn.setTextSize(13f);
        librarySpeedBtn.setTypeface(Typeface.DEFAULT_BOLD);
        librarySpeedBtn.setTextColor(p.brandInk);
        librarySpeedBtn.setMinimumHeight(dp(48));
        librarySpeedBtn.setMinimumWidth(0);
        librarySpeedBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        librarySpeedBtn.setStateListAnimator(null);
        librarySpeedBtn.setBackground(UiTheme.filledButton(this, p, p.surfaceAlt, 0, 21));
        librarySpeedBtn.setOnClickListener(v -> cyclePlaybackSpeed());
        addWithMargin(playbackCard, librarySpeedBtn, 8);
        addWithMargin(container, playbackCard, 8);

        TextView cloudHeading = makeText(getString(R.string.library_section_cloud), 13f, p.inkSecondary);
        cloudHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, cloudHeading, 18);

        LinearLayout cloudCard = makeCard(18, 1.5f, 16, 15);
        libraryCloudStatusTitle = makeHeading("", 16);
        cloudCard.addView(libraryCloudStatusTitle);
        libraryCloudStatusSub = makeText("", 13.5f, p.inkSecondary);
        libraryCloudStatusSub.setLineSpacing(0f, 1.3f);
        addWithMargin(cloudCard, libraryCloudStatusSub, 5);

        LinearLayout cloudActions = new LinearLayout(this);
        cloudActions.setOrientation(LinearLayout.HORIZONTAL);
        UiTheme.IconPillButton configBtn = makeCompactIconPill(
                R.drawable.ic_settings, getString(R.string.cloud_config), p.lattePill, p.brandInk, 0);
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

        TextView guideHeading = makeText(getString(R.string.library_section_guide), 13f, p.inkSecondary);
        guideHeading.setTypeface(Typeface.DEFAULT_BOLD);
        addWithMargin(container, guideHeading, 18);

        LinearLayout guideCard = makeCard(18, 1.5f, 16, 15);
        TextView guideText = makeText(getString(R.string.library_guide_text), 13.5f, p.inkSecondary);
        guideText.setLineSpacing(0f, 1.45f);
        guideCard.addView(guideText);
        addWithMargin(container, guideCard, 8);

        return scroll;
    }

    // =========================================================================
    // BOTTOM NAVIGATION BAR (Full Rounded-Rect Latte Card Enclosing Icon + Label)
    // =========================================================================

    private LinearLayout buildBottomNavigation() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(p.surface);
        bar.setElevation(dp(8));

        View topHairline = new View(this);
        topHairline.setBackgroundColor(p.divider);
        bar.addView(topHairline, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(10), dp(6), dp(10), dp(6));

        int[] icons = {R.drawable.ic_explore, R.drawable.ic_qa, R.drawable.ic_library};
        int[] labels = {R.string.tab_explore, R.string.tab_qa, R.string.tab_library};

        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            LinearLayout slot = new LinearLayout(this);
            slot.setOrientation(LinearLayout.VERTICAL);
            slot.setGravity(Gravity.CENTER);
            slot.setClickable(true);
            slot.setFocusable(true);
            slot.setMinimumHeight(dp(56));
            slot.setContentDescription(getString(labels[i]));
            slot.setOnClickListener(v -> switchTab(tabIdx, true));

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            box.setMinimumWidth(dp(74));
            box.setPadding(dp(16), dp(6), dp(16), dp(6));

            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            box.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView lbl = new TextView(this);
            lbl.setText(labels[i]);
            lbl.setTextSize(12f);
            lbl.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, -2);
            tLp.topMargin = dp(2);
            box.addView(lbl, tLp);

            slot.addView(box, new LinearLayout.LayoutParams(-2, -2));

            navTabs[i] = slot;
            navBoxes[i] = box;
            navIcons[i] = icon;
            navLabels[i] = lbl;
            row.addView(slot, new LinearLayout.LayoutParams(0, -2, 1f));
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
            navBoxes[i].setBackground(active ? UiTheme.navActiveCard(this, p) : null);
            navIcons[i].setImageTintList(ColorStateList.valueOf(active ? p.brandInk : p.inkSecondary));
            navLabels[i].setTextColor(active ? p.brandInk : p.inkSecondary);
            navLabels[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    // =========================================================================
    // CHART SELECTION, QUICK MENU, SEGMENTED BAR & READOUT
    // =========================================================================

    private void showQuickSettingsMenu() {
        String speedText = "播放倍速：" + SPEED_LABELS[speedIndex] + "（点击切换）";
        String volumeText = getString(R.string.app_volume_status, volumePercent);
        boolean online = !getCloudUrl().trim().isEmpty();
        String cloudText = "云端问答服务（" + (online ? "已配置" : "离线本地") + "）";

        String[] options = {
                "切换演示图表…",
                "听取当前图表摘要",
                speedText,
                volumeText,
                hapticStatus(),
                cloudText
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.app_name)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        showQuickChartPicker();
                    } else if (which == 1) {
                        switchTab(TAB_QA, true);
                        requestSummary();
                    } else if (which == 2) {
                        cyclePlaybackSpeed();
                        Toast.makeText(this, "当前播放倍速：" + SPEED_LABELS[speedIndex],
                                Toast.LENGTH_SHORT).show();
                    } else if (which == 3) {
                        showVolumeDialog();
                    } else if (which == 4) {
                        showHapticStrengthDialog();
                    } else if (which == 5) {
                        showCloudConfigDialog();
                    }
                })
                .show();
    }

    private void showVolumeDialog() {
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(24), dp(12), dp(24), 0);

        TextView value = makeText(getString(R.string.volume_percent, volumePercent), 16f, p.inkPrimary);
        value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        controls.addView(value);

        SeekBar slider = new SeekBar(this);
        slider.setContentDescription(getString(R.string.app_volume));
        slider.setMax(MAX_VOLUME_PERCENT);
        slider.setProgress(volumePercent);
        slider.setKeyProgressIncrement(5);
        controls.addView(slider, new LinearLayout.LayoutParams(-1, dp(48)));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                volumePercent = progress;
                prefs.edit().putInt(KEY_APP_VOLUME, progress).apply();
                tone.setVolume(appVolume());
                if (progress == 0 && speechReady) speech.stop();
                value.setText(getString(R.string.volume_percent, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {}
        });

        new AlertDialog.Builder(this)
                .setTitle(R.string.app_volume)
                .setView(controls)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private float appVolume() {
        return volumePercent / (float) MAX_VOLUME_PERCENT;
    }

    private String hapticStatus() {
        return getString(R.string.turn_haptic_status, getString(hapticStrength.label));
    }

    private void showHapticStrengthDialog() {
        ChartView.HapticStrength[] strengths = ChartView.HapticStrength.values();
        String[] labels = new String[strengths.length];
        for (int index = 0; index < strengths.length; index++) {
            labels[index] = getString(strengths[index].label);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.turn_haptic_title)
                .setSingleChoiceItems(labels, hapticStrength.ordinal(), (dialog, selected) -> {
                    hapticStrength = strengths[selected];
                    prefs.edit().putString(KEY_TURN_HAPTICS, hapticStrength.name()).apply();
                    chartView.setHapticStrength(hapticStrength);
                    libraryHapticBtn.updateContent(0, hapticStatus(), p.brandInk,
                            UiTheme.filledButton(this, p, p.surfaceAlt, 0, 18), null);
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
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
        if (librarySpeedBtn != null) {
            librarySpeedBtn.setText("走势倍速 · " + label);
            librarySpeedBtn.setContentDescription(getString(R.string.cd_speed, label));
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

        chartView.setChart(chart);
        chartView.setPlaybackSpeed(SPEED_VALUES[speedIndex]);
        chartView.setComparing(false);
        chartView.clearHighlightRange();

        String qualityLabel = qualityLabelFor(chart.dataQualityTag());
        String title = chart.title != null ? chart.title : chart.chartId;
        headerSubtitleView.setText(getString(R.string.app_name));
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
        badge.setTextColor(p.brandInk);
        badge.setBackground(UiTheme.pill(this, p.lattePill, 0));
    }

    private void updateSegmentedControl() {
        ChartContract.Chart chart = chartView.chart();
        if (chart.seriesCount() < 2) {
            segmentedCard.setVisibility(View.GONE);
            return;
        }
        segmentedCard.setVisibility(View.VISIBLE);
        int activeIdx = comparing ? 2 : chartView.series();

        String[] labels = {
                chart.seriesName(0),
                chart.seriesName(1),
                getString(R.string.seg_compare)
        };

        for (int i = 0; i < 3; i++) {
            Button btn = segmentButtons[i];
            btn.setText(labels[i]);
            boolean selected = i == activeIdx;
            btn.setSelected(selected);
            if (selected) {
                btn.setBackground(UiTheme.segmentedSelectedThumb(this, p));
                btn.setTextColor(p.brandInk);
                btn.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                btn.setBackground(null);
                btn.setTextColor(p.inkSecondary);
                btn.setTypeface(Typeface.DEFAULT);
            }
        }

        // Only show vertical hairline between two adjacent unselected segments (matching reference image)
        segDivider0.setVisibility(activeIdx == 2 ? View.VISIBLE : View.INVISIBLE);
        segDivider1.setVisibility(activeIdx == 0 ? View.VISIBLE : View.INVISIBLE);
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

    private String formatHeroReadingSpaced(ChartContract.Reading reading, String unit) {
        if (!reading.hasNumericValue()) {
            return getString(R.string.hero_missing_title);
        }
        String num = ChartEngine.formatNumber(reading.value);
        String spacedUnit = (unit == null || unit.isEmpty()) ? "" : (" " + unit);
        String prefix = reading.quality == ChartContract.Reading.Quality.ESTIMATED ? "约 " : "";
        return prefix + num + spacedUnit;
    }

    private String detectFeatureBadgeAtCursor(ChartContract.Chart chart, int sIdx, double position) {
        List<ChartContract.FeatureMarker> features = ChartEngine.detectFeatures(chart, sIdx);
        for (ChartContract.FeatureMarker m : features) {
            if (Math.abs(position - m.position) <= 0.12) {
                return m.type.label;
            }
        }
        return null;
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
        String rightBadge = null;

        if (comparing && chart.seriesCount() == 2) {
            eyebrow = chart.pointLabel(index) + " · " + getString(R.string.readout_tag_compare);
            ChartContract.Reading r0 = chart.sample(0, index).reading;
            ChartContract.Reading r1 = chart.sample(1, index).reading;
            if (!r0.hasNumericValue() || !r1.hasNumericValue()) {
                String reason = !r0.hasNumericValue() ? r0.reason : r1.reason;
                heroValue = getString(R.string.hero_missing_title);
                rightBadge = getString(R.string.readout_tag_missing);
                fullSentence = getString(R.string.comparison_missing_readout, chart.pointLabel(index), reason);
            } else {
                ChartContract.Reading diff = ChartEngine.computeDifference(r0, r1);
                heroValue = "相差 " + formatHeroReadingSpaced(diff, unit);
                rightBadge = chart.seriesName(0) + " " + ChartEngine.formatNumber(r0.value)
                        + " / " + chart.seriesName(1) + " " + ChartEngine.formatNumber(r1.value);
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
                rightBadge = getString(R.string.readout_tag_missing);
                fullSentence = getString(R.string.point_missing_readout, chart.pointLabel(index),
                        chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
            } else {
                heroValue = formatHeroReadingSpaced(r, unit);
                rightBadge = detectFeatureBadgeAtCursor(chart, sIdx, position);
                if (rightBadge == null && r.quality == ChartContract.Reading.Quality.ESTIMATED) {
                    rightBadge = getString(R.string.readout_tag_estimated);
                }
                fullSentence = getString(R.string.point_readout, chart.pointLabel(index),
                        chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
            }
        } else {
            int left = Math.max(0, Math.min(chart.pointCount() - 2, (int) Math.floor(position)));
            eyebrow = chart.pointLabel(left) + "至" + chart.pointLabel(left + 1) + " · " + chart.seriesName(sIdx);
            rightBadge = detectFeatureBadgeAtCursor(chart, sIdx, position);
            if (rightBadge == null) {
                rightBadge = getString(R.string.readout_tag_interpolated);
            }
            double val = ChartEngine.interpolatedValue(chart, sIdx, position);
            if (!Double.isNaN(val)) {
                String spUnit = unit.isEmpty() ? "" : (" " + unit);
                heroValue = "约 " + ChartEngine.formatNumber(val) + spUnit;
                fullSentence = getString(R.string.interpolated_readout, chart.pointLabel(left),
                        chart.pointLabel(left + 1), chart.seriesName(sIdx),
                        ChartEngine.formatNumber(val) + unit);
            } else {
                double ratio = ChartEngine.interpolatedHeightRatio(chart, sIdx, position);
                int pct = (int) Math.round((Double.isNaN(ratio) ? 0.0 : ratio) * 100.0);
                heroValue = pct + " %";
                fullSentence = getString(R.string.interpolated_trend_readout, chart.pointLabel(left),
                        chart.pointLabel(left + 1), chart.seriesName(sIdx), Integer.toString(pct));
            }
        }

        readoutLeftBar.setBackground(UiTheme.surface(this, p.brand, 3));
        readoutEyebrow.setText(eyebrow);
        heroValueView.setText(heroValue);
        heroValueView.setTextColor(p.inkPrimary);

        if (rightBadge != null && !rightBadge.isEmpty()) {
            readoutRightPill.setText(rightBadge);
            readoutRightPill.setVisibility(View.VISIBLE);
        } else {
            readoutRightPill.setVisibility(View.GONE);
        }

        readoutCard.setAccessibilityLiveRegion(discrete && !jumpInProgress
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE
                : View.ACCESSIBILITY_LIVE_REGION_NONE);
        readoutCard.setContentDescription(fullSentence);

        prevBtn.setEnabled(chartView.canStep(-1));
        nextBtn.setEnabled(chartView.canStep(1));
        prevBtn.setImageTintList(ColorStateList.valueOf(prevBtn.isEnabled() ? p.brandInk : p.disabledFg));
        nextBtn.setImageTintList(ColorStateList.valueOf(nextBtn.isEnabled() ? p.brandInk : p.disabledFg));

        if (discrete) speak(fullSentence);
    }

    private void updateContextStrip() {
        boolean hasRange = chartView.highlightStart() >= 0;
        if (!hasRange && !cameFromQa) {
            contextStrip.setVisibility(View.GONE);
            return;
        }
        contextStrip.setVisibility(View.VISIBLE);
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
                    p.series2OnFilled, UiTheme.filledButton(this, p, p.series2, 0, 25),
                    getString(R.string.cd_stop));
        } else {
            playBtn.updateContent(
                    R.drawable.ic_play, getString(R.string.play_full),
                    p.ctaFg, UiTheme.filledButton(this, p, p.ctaBg, 0, 25),
                    getString(R.string.cd_play));
        }
    }

    // =========================================================================
    // Q&A FLOW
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
            chip.setTextColor(p.brandInk);
            chip.setMinimumHeight(dp(34));
            chip.setMinimumWidth(0);
            chip.setStateListAnimator(null);
            chip.setBackground(UiTheme.filledButton(this, p, p.surfaceAlt, 0, 17));
            chip.setPadding(dp(12), dp(5), dp(12), dp(5));
            chip.setOnClickListener(v -> submitQuestion(q));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) cLp.leftMargin = dp(8);
            qaQuickRow.addView(chip, cLp);

            LinearLayout card = makeCard(18, 1.2f, 16, 13);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setClickable(true);
            card.setFocusable(true);
            TextView tv = makeText(q, 14.5f, p.inkPrimary);
            card.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
            ImageView arrow = new ImageView(this);
            arrow.setImageResource(R.drawable.ic_next);
            arrow.setImageTintList(ColorStateList.valueOf(p.brand));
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
        tv.setElevation(dp(1.2f));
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
        card.setElevation(dp(1.8f));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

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

            if (multiSegment && i > 0) {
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
                addWithMargin(segBlock, inlineAnchors, 9);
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

    private UiTheme.IconPillButton makeReturnAnchorButton(String label) {
        UiTheme.IconPillButton btn = new UiTheme.IconPillButton(this);
        btn.setMinimumHeight(dp(40));
        btn.setPadding(dp(14), dp(8), dp(16), dp(8));
        btn.configure(
                R.drawable.ic_target, label, 13.5f,
                p.brandInk, 16, UiTheme.filledButton(this, p, p.lattePill, 0, 20));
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
        readoutCard.post(() -> {
            readoutCard.requestRectangleOnScreen(
                    new Rect(0, 0, readoutCard.getWidth(), readoutCard.getHeight()));
            if (touchExploration()) {
                readoutCard.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } else {
                readoutCard.requestFocus();
            }
        });
    }

    // =========================================================================
    // LIBRARY SPARKLINE CARDS & CLOUD SETTINGS
    // =========================================================================

    private void rebuildLibraryCards() {
        libraryChartsContainer.removeAllViews();
        String[] descriptions = {
                "甲、乙两组一至五月精确成绩对比，支持走势触听、转折振动与双线比较。",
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
                    this, p.surface, active ? p.brand : 0, 18));
            card.setElevation(dp(active ? 2.5f : 1.5f));
            card.setPadding(dp(16), dp(15), dp(16), dp(15));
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
                        11f, p.ctaFg, 12, UiTheme.pill(this, p.brand, 0));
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
        if (settingsSquareBtn != null) {
            settingsSquareBtn.setBackground(UiTheme.filledButton(
                    this, p, online ? p.lattePill : p.surface, 0, 14));
            settingsSquareBtn.setImageTintList(ColorStateList.valueOf(
                    online ? p.brand : p.inkPrimary));
        }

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
        if (speechReady && !touchExploration() && volumePercent > 0) {
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, appVolume());
            speech.speak(message, TextToSpeech.QUEUE_FLUSH, params, "chart");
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

    private LinearLayout makeCard(float radiusDp, float elevationDp, int padH, int padV) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.card(this, p.surface, 0, radiusDp));
        if (elevationDp > 0) card.setElevation(dp(elevationDp));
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
        tv.setTextSize(11.5f);
        tv.setTextColor(fgColor);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setBackground(UiTheme.pill(this, bgColor, strokeColor));
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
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
