package com.touchcurve.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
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
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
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

    private final List<ChartContract.Chart> charts = ChartContract.DemoCharts.all();

    private SharedPreferences prefs;
    private TonePlayer tone;
    private CloudQaClient qaClient;
    private TextToSpeech speech;
    private AccessibilityManager accessibility;

    private boolean speechReady;
    private int activeChartIndex;
    private boolean comparing;
    private boolean jumpInProgress;
    private String lastFeatureText;
    private String lastSubmittedQuestion;

    private Button cloudConfigBtn;
    private LinearLayout chartTabsRow;
    private TextView chartTitleView;
    private TextView chartQualityPill;
    private LinearLayout legendRow;
    private ChartView chartView;
    private LinearLayout contextStrip;
    private TextView featurePill;
    private Button replayRangeBtn;
    private Button clearHighlightBtn;

    private View readoutAccentBar;
    private LinearLayout readoutTagsRow;
    private TextView readoutView;

    private Button playBtn;
    private Button speakCurrentBtn;
    private Button prevBtn;
    private Button nextBtn;
    private LinearLayout seriesActionsRow;
    private Button switchSeriesBtn;
    private Button compareBtn;

    private LinearLayout quickQuestionsRow;
    private EditText questionInput;
    private Button askBtn;
    private LinearLayout answerCard;
    private TextView answerStatusPill;
    private TextView answerSourcePill;
    private TextView answerTextView;
    private TextView answerNoteView;
    private LinearLayout returnActionsContainer;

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

        buildUi();

        if (savedInstanceState != null) {
            activeChartIndex = Math.max(0, Math.min(charts.size() - 1, savedInstanceState.getInt("chartIndex", 0)));
            selectChart(activeChartIndex, false);
            comparing = savedInstanceState.getBoolean("comparing", false);
            int savedSeries = savedInstanceState.getInt("series", 0);
            chartView.setSeries(savedSeries);
            chartView.setComparing(comparing);
            int hlStart = savedInstanceState.getInt("hlStart", -1);
            int hlEnd = savedInstanceState.getInt("hlEnd", -1);
            if (hlStart >= 0 && hlEnd >= hlStart) {
                chartView.setHighlightRange(hlStart, hlEnd, getString(R.string.range_badge_decline));
            }
            chartView.setCursor(savedInstanceState.getDouble("cursor", 0.0), false);
            String savedQ = savedInstanceState.getString("lastQuestion");
            if (savedQ != null && !savedQ.isEmpty()) {
                questionInput.setText(savedQ);
            }
            updateContextStrip();
            updateReadout(false);
        } else {
            selectChart(0, false);
        }
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiTheme.BG_CANVAS);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, dp(24));

        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                scroll.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        scroll.addView(root);

        // 1. Header Bar
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleGroup = new LinearLayout(this);
        titleGroup.setOrientation(LinearLayout.HORIZONTAL);
        titleGroup.setGravity(Gravity.CENTER_VERTICAL);
        TextView appTitle = makeHeading(getString(R.string.app_name), 24);
        titleGroup.addView(appTitle);

        TextView versionBadge = makePillText(getString(R.string.version_badge), UiTheme.TEAL_SOFT, UiTheme.TEAL, 0);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(-2, -2);
        vLp.leftMargin = dp(8);
        titleGroup.addView(versionBadge, vLp);

        headerRow.addView(titleGroup, new LinearLayout.LayoutParams(0, -2, 1f));

        cloudConfigBtn = makeOutlinedButton(getString(R.string.cloud_mode_offline), UiTheme.SURFACE, UiTheme.BORDER,
                UiTheme.INK_PRIMARY, 13, 36);
        cloudConfigBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        cloudConfigBtn.setOnClickListener(v -> showCloudConfigDialog());
        headerRow.addView(cloudConfigBtn, new LinearLayout.LayoutParams(-2, -2));
        updateCloudButtonLabel();
        root.addView(headerRow);

        TextView subtitle = makeText(getString(R.string.subtitle), 14, UiTheme.INK_SECONDARY);
        subtitle.setLineSpacing(0f, 1.25f);
        addWithMargin(root, subtitle, 6);

        // 2. Chart Switcher Tabs
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setContentDescription(getString(R.string.chart_switcher_label));
        chartTabsRow = new LinearLayout(this);
        chartTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(chartTabsRow);
        addWithMargin(root, tabScroll, 12);

        // 3. Chart Card
        LinearLayout chartCard = makeCard();
        LinearLayout chartHeader = new LinearLayout(this);
        chartHeader.setOrientation(LinearLayout.HORIZONTAL);
        chartHeader.setGravity(Gravity.CENTER_VERTICAL);

        chartTitleView = makeHeading("", 17);
        chartHeader.addView(chartTitleView, new LinearLayout.LayoutParams(0, -2, 1f));

        chartQualityPill = makePillText("", UiTheme.TEAL_SOFT, UiTheme.TEAL, 0);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(-2, -2);
        qLp.leftMargin = dp(8);
        chartHeader.addView(chartQualityPill, qLp);
        chartCard.addView(chartHeader);

        legendRow = new LinearLayout(this);
        legendRow.setOrientation(LinearLayout.HORIZONTAL);
        legendRow.setGravity(Gravity.CENTER_VERTICAL);
        addWithMargin(chartCard, legendRow, 8);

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
                if (speechReady) speech.stop();
            }
        });
        LinearLayout.LayoutParams graphLp = new LinearLayout.LayoutParams(-1, dp(246));
        graphLp.topMargin = dp(10);
        chartCard.addView(chartView, graphLp);

        contextStrip = new LinearLayout(this);
        contextStrip.setOrientation(LinearLayout.HORIZONTAL);
        contextStrip.setGravity(Gravity.CENTER_VERTICAL);
        contextStrip.setVisibility(View.GONE);
        featurePill = makePillText("", UiTheme.ACCENT_SOFT, UiTheme.ACCENT, 0);
        contextStrip.addView(featurePill);

        View spacer = new View(this);
        contextStrip.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        replayRangeBtn = makeOutlinedButton(getString(R.string.replay_range), UiTheme.TEAL_SOFT, UiTheme.TEAL,
                UiTheme.TEAL, 13, 36);
        replayRangeBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        replayRangeBtn.setOnClickListener(v -> replayHighlightedRange());
        contextStrip.addView(replayRangeBtn);

        clearHighlightBtn = makeOutlinedButton(getString(R.string.clear_highlight), UiTheme.SURFACE, UiTheme.BORDER,
                UiTheme.INK_SECONDARY, 13, 36);
        clearHighlightBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(-2, -2);
        clrLp.leftMargin = dp(6);
        clearHighlightBtn.setOnClickListener(v -> {
            chartView.clearHighlightRange();
            updateContextStrip();
        });
        contextStrip.addView(clearHighlightBtn, clrLp);

        addWithMargin(chartCard, contextStrip, 10);
        addWithMargin(root, chartCard, 12);

        // 4. Readout Card
        LinearLayout readoutCard = makeCard();
        readoutCard.setOrientation(LinearLayout.HORIZONTAL);
        readoutCard.setGravity(Gravity.CENTER_VERTICAL);

        readoutAccentBar = new View(this);
        readoutAccentBar.setBackground(UiTheme.accentBar(this, UiTheme.TEAL));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(4), -1);
        barLp.rightMargin = dp(12);
        readoutCard.addView(readoutAccentBar, barLp);

        LinearLayout readoutBody = new LinearLayout(this);
        readoutBody.setOrientation(LinearLayout.VERTICAL);

        readoutTagsRow = new LinearLayout(this);
        readoutTagsRow.setOrientation(LinearLayout.HORIZONTAL);
        readoutBody.addView(readoutTagsRow);

        readoutView = makeText("", 19, UiTheme.INK_PRIMARY);
        readoutView.setTypeface(Typeface.DEFAULT_BOLD);
        readoutView.setLineSpacing(0f, 1.25f);
        readoutView.setFocusable(true);
        addWithMargin(readoutBody, readoutView, 6);

        readoutCard.addView(readoutBody, new LinearLayout.LayoutParams(0, -2, 1f));
        addWithMargin(root, readoutCard, 12);

        // 5. Control Deck Card
        LinearLayout controlCard = makeCard();
        LinearLayout rowPlay = new LinearLayout(this);
        rowPlay.setOrientation(LinearLayout.HORIZONTAL);
        playBtn = makeFilledButton(getString(R.string.play_full), UiTheme.TEAL, Color.WHITE, 15, 48);
        playBtn.setOnClickListener(v -> togglePlayFull());
        speakCurrentBtn = makeOutlinedButton(getString(R.string.speak_current), UiTheme.TEAL_SOFT,
                UiTheme.TEAL, UiTheme.TEAL, 15, 48);
        speakCurrentBtn.setOnClickListener(v -> updateReadout(true));
        addRowPair(rowPlay, playBtn, speakCurrentBtn);
        controlCard.addView(rowPlay);

        LinearLayout rowStep = new LinearLayout(this);
        rowStep.setOrientation(LinearLayout.HORIZONTAL);
        prevBtn = makeOutlinedButton(getString(R.string.previous), UiTheme.SURFACE, UiTheme.BORDER,
                UiTheme.INK_PRIMARY, 15, 48);
        prevBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(-1);
        });
        nextBtn = makeOutlinedButton(getString(R.string.next), UiTheme.SURFACE, UiTheme.BORDER,
                UiTheme.INK_PRIMARY, 15, 48);
        nextBtn.setOnClickListener(v -> {
            chartView.stopPlayback();
            chartView.step(1);
        });
        addRowPair(rowStep, prevBtn, nextBtn);
        addWithMargin(controlCard, rowStep, 8);

        seriesActionsRow = new LinearLayout(this);
        seriesActionsRow.setOrientation(LinearLayout.HORIZONTAL);
        switchSeriesBtn = makeOutlinedButton("", UiTheme.PLUM_SOFT, UiTheme.PLUM, UiTheme.PLUM, 15, 48);
        switchSeriesBtn.setOnClickListener(v -> switchSeries());
        compareBtn = makeOutlinedButton(getString(R.string.compare), UiTheme.SURFACE, UiTheme.ACCENT,
                UiTheme.ACCENT, 15, 48);
        compareBtn.setOnClickListener(v -> compareAt((int) Math.round(chartView.cursor())));
        addRowPair(seriesActionsRow, switchSeriesBtn, compareBtn);
        addWithMargin(controlCard, seriesActionsRow, 8);

        addWithMargin(root, controlCard, 12);

        // 6. Q&A & Chart Summary Card
        LinearLayout qaCard = makeCard();
        LinearLayout qaHeader = new LinearLayout(this);
        qaHeader.setOrientation(LinearLayout.HORIZONTAL);
        qaHeader.setGravity(Gravity.CENTER_VERTICAL);
        qaHeader.addView(makeHeading(getString(R.string.qa_heading), 18),
                new LinearLayout.LayoutParams(0, -2, 1f));

        Button summaryBtn = makeOutlinedButton(getString(R.string.summary_button), UiTheme.TEAL_SOFT,
                UiTheme.TEAL, UiTheme.TEAL, 14, 40);
        summaryBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        summaryBtn.setOnClickListener(v -> requestSummary());
        qaHeader.addView(summaryBtn, new LinearLayout.LayoutParams(-2, -2));
        qaCard.addView(qaHeader);

        HorizontalScrollView quickScroll = new HorizontalScrollView(this);
        quickScroll.setHorizontalScrollBarEnabled(false);
        quickQuestionsRow = new LinearLayout(this);
        quickQuestionsRow.setOrientation(LinearLayout.HORIZONTAL);
        quickScroll.addView(quickQuestionsRow);
        addWithMargin(qaCard, quickScroll, 10);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        questionInput = new EditText(this);
        questionInput.setHint(R.string.question_hint);
        questionInput.setTextSize(15);
        questionInput.setTextColor(UiTheme.INK_PRIMARY);
        questionInput.setHintTextColor(UiTheme.INK_MUTED);
        questionInput.setBackground(UiTheme.card(this, UiTheme.SURFACE_ALT, UiTheme.BORDER, 12));
        questionInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        questionInput.setMinimumHeight(dp(48));
        questionInput.setSingleLine(true);
        questionInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        questionInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                submitQuestion(questionInput.getText().toString());
                return true;
            }
            return false;
        });
        inputRow.addView(questionInput, new LinearLayout.LayoutParams(0, -2, 1f));

        askBtn = makeFilledButton(getString(R.string.ask_button), UiTheme.TEAL, Color.WHITE, 15, 48);
        askBtn.setPadding(dp(18), dp(8), dp(18), dp(8));
        LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(-2, -2);
        askLp.leftMargin = dp(8);
        askBtn.setOnClickListener(v -> submitQuestion(questionInput.getText().toString()));
        inputRow.addView(askBtn, askLp);
        addWithMargin(qaCard, inputRow, 10);

        answerCard = new LinearLayout(this);
        answerCard.setOrientation(LinearLayout.VERTICAL);
        answerCard.setBackground(UiTheme.card(this, UiTheme.SURFACE_ALT, UiTheme.BORDER, 12));
        answerCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        answerCard.setVisibility(View.GONE);

        LinearLayout answerBadges = new LinearLayout(this);
        answerBadges.setOrientation(LinearLayout.HORIZONTAL);
        answerBadges.setGravity(Gravity.CENTER_VERTICAL);
        answerStatusPill = makePillText("", UiTheme.OK_BG, UiTheme.OK_FG, 0);
        answerSourcePill = makePillText("", UiTheme.SURFACE, UiTheme.INK_SECONDARY, UiTheme.BORDER);
        answerBadges.addView(answerStatusPill);
        LinearLayout.LayoutParams srcLp = new LinearLayout.LayoutParams(-2, -2);
        srcLp.leftMargin = dp(6);
        answerBadges.addView(answerSourcePill, srcLp);
        answerCard.addView(answerBadges);

        answerTextView = makeText("", 16, UiTheme.INK_PRIMARY);
        answerTextView.setLineSpacing(0f, 1.3f);
        answerTextView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addWithMargin(answerCard, answerTextView, 8);

        answerNoteView = makeText("", 13, UiTheme.INK_SECONDARY);
        answerNoteView.setVisibility(View.GONE);
        addWithMargin(answerCard, answerNoteView, 4);

        returnActionsContainer = new LinearLayout(this);
        returnActionsContainer.setOrientation(LinearLayout.VERTICAL);
        addWithMargin(answerCard, returnActionsContainer, 8);

        addWithMargin(qaCard, answerCard, 12);
        addWithMargin(root, qaCard, 12);

        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 35) scroll.requestApplyInsets();
    }

    private void selectChart(int index, boolean announce) {
        activeChartIndex = index;
        ChartContract.Chart chart = charts.get(index);
        comparing = false;
        lastFeatureText = null;
        chartView.setChart(chart);
        chartView.setComparing(false);
        chartView.clearHighlightRange();

        chartTitleView.setText(chart.title != null ? chart.title : chart.chartId);
        applyQualityBadge(chart.dataQualityTag());
        rebuildChartTabs();
        rebuildLegend(chart);
        rebuildQuickQuestions(chart);

        answerCard.setVisibility(View.GONE);
        returnActionsContainer.removeAllViews();
        updateContextStrip();
        updatePlayButton(false);
        updateReadout(announce);
    }

    private void applyQualityBadge(ChartContract.DataQualityTag tag) {
        if (tag == ChartContract.DataQualityTag.EXACT) {
            chartQualityPill.setText(R.string.quality_exact);
            chartQualityPill.setTextColor(UiTheme.OK_FG);
            chartQualityPill.setBackground(UiTheme.pill(this, UiTheme.OK_BG, 0));
        } else if (tag == ChartContract.DataQualityTag.ESTIMATED) {
            chartQualityPill.setText(R.string.quality_estimated);
            chartQualityPill.setTextColor(UiTheme.WARN_FG);
            chartQualityPill.setBackground(UiTheme.pill(this, UiTheme.WARN_BG, 0));
        } else {
            chartQualityPill.setText(R.string.quality_trend_only);
            chartQualityPill.setTextColor(UiTheme.PLUM);
            chartQualityPill.setBackground(UiTheme.pill(this, UiTheme.PLUM_SOFT, 0));
        }
    }

    private void rebuildChartTabs() {
        chartTabsRow.removeAllViews();
        String[] shortNames = {"月度成绩（精确）", "早晚气温（估读）", "实验波动（缺刻度）"};
        for (int i = 0; i < charts.size(); i++) {
            final int idx = i;
            boolean selected = i == activeChartIndex;
            String label = i < shortNames.length ? shortNames[i] : charts.get(i).title;
            Button tab = selected
                    ? makeFilledButton(label, UiTheme.TEAL, Color.WHITE, 14, 40)
                    : makeOutlinedButton(label, UiTheme.SURFACE, UiTheme.BORDER, UiTheme.INK_PRIMARY, 14, 40);
            tab.setPadding(dp(14), dp(6), dp(14), dp(6));
            tab.setSelected(selected);
            tab.setOnClickListener(v -> selectChart(idx, true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.leftMargin = dp(8);
            chartTabsRow.addView(tab, lp);
        }
    }

    private void rebuildLegend(ChartContract.Chart chart) {
        legendRow.removeAllViews();
        for (int i = 0; i < chart.seriesCount(); i++) {
            final int sIdx = i;
            boolean active = i == chartView.series();
            int color = i == 0 ? UiTheme.TEAL : UiTheme.PLUM;
            int softBg = i == 0 ? UiTheme.TEAL_SOFT : UiTheme.PLUM_SOFT;
            String marker = i == 0 ? "● 实线 " : "■ 虚线 ";
            Button chip = makeOutlinedButton(
                    marker + chart.seriesName(i),
                    active ? softBg : UiTheme.SURFACE,
                    active ? color : UiTheme.BORDER,
                    active ? color : UiTheme.INK_SECONDARY,
                    13, 36);
            chip.setPadding(dp(12), dp(4), dp(12), dp(4));
            chip.setOnClickListener(v -> {
                if (chart.seriesCount() > 1 && chartView.series() != sIdx) {
                    chartView.stopPlayback();
                    comparing = false;
                    chartView.setComparing(false);
                    chartView.setSeries(sIdx);
                    rebuildLegend(chart);
                    updateReadout(true);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.leftMargin = dp(8);
            legendRow.addView(chip, lp);
        }
    }

    private void rebuildQuickQuestions(ChartContract.Chart chart) {
        quickQuestionsRow.removeAllViews();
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
            Button btn = makeOutlinedButton(q, UiTheme.SURFACE, UiTheme.BORDER, UiTheme.INK_PRIMARY, 13, 38);
            btn.setPadding(dp(12), dp(6), dp(12), dp(6));
            btn.setOnClickListener(v -> {
                questionInput.setText(q);
                submitQuestion(q);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.leftMargin = dp(8);
            quickQuestionsRow.addView(btn, lp);
        }
    }

    private void togglePlayFull() {
        if (chartView.isPlaying()) {
            chartView.stopPlayback();
            return;
        }
        if (speechReady) speech.stop();
        comparing = false;
        chartView.setComparing(false);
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
        chartView.playRange(s, e, () -> updateReadout(false));
    }

    private void updatePlayButton(boolean playing) {
        if (playing) {
            playBtn.setText(R.string.stop_play);
            playBtn.setBackground(UiTheme.filledButton(this, UiTheme.ACCENT, 12));
        } else {
            playBtn.setText(R.string.play_full);
            playBtn.setBackground(UiTheme.filledButton(this, UiTheme.TEAL, 12));
        }
    }

    private void switchSeries() {
        ChartContract.Chart chart = chartView.chart();
        if (chart.seriesCount() < 2) return;
        chartView.stopPlayback();
        comparing = false;
        chartView.setComparing(false);
        chartView.setSeries(1 - chartView.series());
        rebuildLegend(chart);
        updateReadout(true);
    }

    private void compareAt(int index) {
        ChartContract.Chart chart = chartView.chart();
        if (chart.seriesCount() < 2) return;
        chartView.stopPlayback();
        comparing = true;
        chartView.setComparing(true);
        chartView.setCursor(index, true);
    }

    private void updateReadout(boolean discrete) {
        ChartContract.Chart chart = chartView.chart();
        double position = chartView.cursor();
        int index = (int) Math.round(position);
        int sIdx = chartView.series();
        String unit = chart.unitOrEmpty();

        String message;
        if (comparing && chart.seriesCount() == 2) {
            ChartContract.Reading r0 = chart.sample(0, index).reading;
            ChartContract.Reading r1 = chart.sample(1, index).reading;
            if (!r0.hasNumericValue() || !r1.hasNumericValue()) {
                String reason = !r0.hasNumericValue() ? r0.reason : r1.reason;
                message = getString(R.string.comparison_missing_readout, chart.pointLabel(index), reason);
            } else {
                ChartContract.Reading diff = ChartEngine.computeDifference(r0, r1);
                message = getString(
                        R.string.comparison_readout,
                        chart.pointLabel(index),
                        chart.seriesName(0),
                        ChartEngine.formatReading(r0, unit),
                        chart.seriesName(1),
                        ChartEngine.formatReading(r1, unit),
                        ChartEngine.formatReading(diff, unit)
                );
            }
        } else if (Math.abs(position - index) < 1e-4) {
            ChartContract.Reading r = chart.sample(sIdx, index).reading;
            if (!r.hasNumericValue()) {
                message = getString(R.string.point_missing_readout, chart.pointLabel(index),
                        chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
            } else {
                message = getString(R.string.point_readout, chart.pointLabel(index),
                        chart.seriesName(sIdx), ChartEngine.formatReading(r, unit));
            }
        } else {
            int left = Math.max(0, Math.min(chart.pointCount() - 2, (int) Math.floor(position)));
            double val = ChartEngine.interpolatedValue(chart, sIdx, position);
            if (!Double.isNaN(val)) {
                message = getString(R.string.interpolated_readout, chart.pointLabel(left),
                        chart.pointLabel(left + 1), chart.seriesName(sIdx),
                        ChartEngine.formatNumber(val) + unit);
            } else {
                double ratio = ChartEngine.interpolatedHeightRatio(chart, sIdx, position);
                int pct = (int) Math.round((Double.isNaN(ratio) ? 0.0 : ratio) * 100.0);
                message = getString(R.string.interpolated_trend_readout, chart.pointLabel(left),
                        chart.pointLabel(left + 1), chart.seriesName(sIdx), Integer.toString(pct));
            }
        }

        readoutView.setAccessibilityLiveRegion(discrete && !jumpInProgress
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE
                : View.ACCESSIBILITY_LIVE_REGION_NONE);
        if (!message.contentEquals(readoutView.getText())) {
            readoutView.setText(message);
        }

        prevBtn.setEnabled(chartView.canStep(-1));
        nextBtn.setEnabled(chartView.canStep(1));

        if (chart.seriesCount() == 2) {
            seriesActionsRow.setVisibility(View.VISIBLE);
            String switchLabel = getString(R.string.switch_series, chart.seriesName(1 - sIdx));
            if (!switchLabel.contentEquals(switchSeriesBtn.getText())) {
                switchSeriesBtn.setText(switchLabel);
            }
            if (comparing) {
                compareBtn.setText(R.string.compare_active);
                compareBtn.setBackground(UiTheme.filledButton(this, UiTheme.ACCENT, 12));
                compareBtn.setTextColor(Color.WHITE);
            } else {
                compareBtn.setText(R.string.compare);
                compareBtn.setBackground(UiTheme.outlinedButton(this, UiTheme.SURFACE, UiTheme.ACCENT, 12));
                compareBtn.setTextColor(UiTheme.ACCENT);
            }
        } else {
            seriesActionsRow.setVisibility(View.GONE);
        }

        updateReadoutTags();
        if (discrete) speak(message);
    }

    private void updateReadoutTags() {
        ChartContract.Chart chart = chartView.chart();
        double position = chartView.cursor();
        int index = (int) Math.round(position);
        int sIdx = chartView.series();

        readoutTagsRow.removeAllViews();
        if (comparing && chart.seriesCount() == 2) {
            readoutAccentBar.setBackground(UiTheme.accentBar(this, UiTheme.ACCENT));
            addReadoutTag(getString(R.string.readout_tag_compare), UiTheme.ACCENT_SOFT, UiTheme.ACCENT);
        } else if (Math.abs(position - index) >= 1e-4) {
            readoutAccentBar.setBackground(UiTheme.accentBar(this, UiTheme.WARN_FG));
            addReadoutTag(getString(R.string.readout_tag_interpolated), UiTheme.WARN_BG, UiTheme.WARN_FG);
        } else {
            int barColor = sIdx == 0 ? UiTheme.TEAL : UiTheme.PLUM;
            readoutAccentBar.setBackground(UiTheme.accentBar(this, barColor));
            addReadoutTag(getString(R.string.readout_tag_single),
                    sIdx == 0 ? UiTheme.TEAL_SOFT : UiTheme.PLUM_SOFT, barColor);
        }

        ChartContract.Reading r = chart.sample(sIdx, index).reading;
        if (r.quality == ChartContract.Reading.Quality.ESTIMATED) {
            addReadoutTag(getString(R.string.readout_tag_estimated), UiTheme.WARN_BG, UiTheme.WARN_FG);
        } else if (r.quality == ChartContract.Reading.Quality.MISSING) {
            addReadoutTag(getString(R.string.readout_tag_missing), UiTheme.ERR_BG, UiTheme.ERR_FG);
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
        if (!hasRange && !hasFeature) {
            contextStrip.setVisibility(View.GONE);
            return;
        }
        contextStrip.setVisibility(View.VISIBLE);
        if (hasFeature) {
            featurePill.setVisibility(View.VISIBLE);
            featurePill.setText("触听特征 · " + lastFeatureText);
        } else {
            featurePill.setVisibility(View.GONE);
        }
        replayRangeBtn.setVisibility(hasRange ? View.VISIBLE : View.GONE);
        clearHighlightBtn.setVisibility(hasRange ? View.VISIBLE : View.GONE);
    }

    private void submitQuestion(String rawQuestion) {
        hideKeyboard();
        String q = rawQuestion == null ? "" : rawQuestion.trim();
        if (q.isEmpty()) {
            Toast.makeText(this, R.string.empty_question_tip, Toast.LENGTH_SHORT).show();
            return;
        }
        lastSubmittedQuestion = q;
        ChartContract.Chart chart = chartView.chart();
        String activeSeriesId = chart.series.get(chartView.series()).seriesId;
        int idx = (int) Math.round(chartView.cursor());
        String currentPointId = chart.xAxis.points.get(idx).pointId;

        showLoadingAnswer();
        qaClient.ask(getCloudUrl(), chart, activeSeriesId, currentPointId, q, this::renderQaResult);
    }

    private void requestSummary() {
        hideKeyboard();
        ChartContract.Chart chart = chartView.chart();
        showLoadingAnswer();
        qaClient.summarize(getCloudUrl(), chart, this::renderQaResult);
    }

    private void showLoadingAnswer() {
        answerCard.setVisibility(View.VISIBLE);
        answerStatusPill.setText(R.string.asking_progress);
        answerStatusPill.setTextColor(UiTheme.TEAL);
        answerStatusPill.setBackground(UiTheme.pill(this, UiTheme.TEAL_SOFT, 0));
        answerSourcePill.setVisibility(View.GONE);
        answerTextView.setText(R.string.asking_progress);
        answerNoteView.setVisibility(View.GONE);
        returnActionsContainer.removeAllViews();
    }

    private void renderQaResult(CloudQaClient.QaResult result) {
        ChartContract.Chart current = chartView.chart();
        if (!current.chartId.equals(result.chartId) || current.revision != result.revision) {
            return;
        }
        answerCard.setVisibility(View.VISIBLE);
        answerSourcePill.setVisibility(View.VISIBLE);
        answerSourcePill.setText(result.source.label);

        applyAnswerStatusBadge(result);

        String combined = result.combinedText();
        boolean repeated = combined.contentEquals(answerTextView.getText());
        answerTextView.setText(combined);

        if (result.note != null && !result.note.isEmpty()) {
            answerNoteView.setVisibility(View.VISIBLE);
            answerNoteView.setText(result.note);
        } else {
            answerNoteView.setVisibility(View.GONE);
        }

        buildReturnActions(current, result);

        if (touchExploration() && repeated) {
            answerTextView.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        } else {
            speak(combined);
        }
    }

    private void applyAnswerStatusBadge(CloudQaClient.QaResult result) {
        if (result.replyKind == CloudQaClient.ReplyKind.CLARIFY) {
            answerStatusPill.setText(R.string.status_clarify);
            answerStatusPill.setTextColor(UiTheme.WARN_FG);
            answerStatusPill.setBackground(UiTheme.pill(this, UiTheme.WARN_BG, 0));
            return;
        }
        if (result.replyKind == CloudQaClient.ReplyKind.UNSUPPORTED) {
            answerStatusPill.setText(R.string.status_unsupported);
            answerStatusPill.setTextColor(UiTheme.INK_SECONDARY);
            answerStatusPill.setBackground(UiTheme.pill(this, UiTheme.DISABLED_BG, 0));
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
            answerStatusPill.setText(R.string.status_insufficient);
            answerStatusPill.setTextColor(UiTheme.ERR_FG);
            answerStatusPill.setBackground(UiTheme.pill(this, UiTheme.ERR_BG, 0));
        } else if (worst == ChartContract.Finding.Status.UNCERTAIN) {
            answerStatusPill.setText(R.string.status_uncertain);
            answerStatusPill.setTextColor(UiTheme.WARN_FG);
            answerStatusPill.setBackground(UiTheme.pill(this, UiTheme.WARN_BG, 0));
        } else {
            answerStatusPill.setText(R.string.status_ok);
            answerStatusPill.setTextColor(UiTheme.OK_FG);
            answerStatusPill.setBackground(UiTheme.pill(this, UiTheme.OK_BG, 0));
        }
    }

    private void buildReturnActions(ChartContract.Chart chart, CloudQaClient.QaResult result) {
        returnActionsContainer.removeAllViews();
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
                    Button jumpBtn = makeFilledButton(btnLabel, UiTheme.ACCENT, Color.WHITE, 14, 46);
                    jumpBtn.setOnClickListener(v -> jumpToPointAnchor(chart, anchor));
                    addWithMargin(returnActionsContainer, jumpBtn, returnActionsContainer.getChildCount() == 0 ? 0 : 8);
                } else {
                    String key = "R:" + anchor.startPointId + ":" + anchor.endPointId;
                    if (!seenKeys.add(key)) continue;
                    int sIdx = chart.indexOfPoint(anchor.startPointId);
                    int eIdx = chart.indexOfPoint(anchor.endPointId);
                    if (sIdx < 0 || eIdx < sIdx) continue;
                    String btnLabel = getString(R.string.return_to_range,
                            chart.pointLabel(sIdx), chart.pointLabel(eIdx));
                    Button jumpBtn = makeFilledButton(btnLabel, UiTheme.ACCENT, Color.WHITE, 14, 46);
                    jumpBtn.setOnClickListener(v -> jumpToRangeAnchor(chart, anchor));
                    addWithMargin(returnActionsContainer, jumpBtn, returnActionsContainer.getChildCount() == 0 ? 0 : 8);
                }
            }
        }
    }

    private void jumpToPointAnchor(ChartContract.Chart chart, ChartContract.Anchor anchor) {
        chartView.cancelExploration();
        chartView.clearHighlightRange();
        updateContextStrip();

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
                    rebuildLegend(chart);
                }
            }
            chartView.setCursor(pIdx, true);
        }
        jumpInProgress = false;
        focusReadoutAfterJump();
    }

    private void jumpToRangeAnchor(ChartContract.Chart chart, ChartContract.Anchor anchor) {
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
                rebuildLegend(chart);
            }
        }
        chartView.setHighlightRange(sIdx, eIdx, getString(R.string.range_badge_decline));
        chartView.setCursor(sIdx, true);
        jumpInProgress = false;
        updateContextStrip();
        focusReadoutAfterJump();
    }

    private void focusReadoutAfterJump() {
        readoutView.post(() -> {
            readoutView.requestRectangleOnScreen(
                    new Rect(0, 0, readoutView.getWidth(), readoutView.getHeight()));
            if (touchExploration()) {
                readoutView.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } else {
                readoutView.requestFocus();
            }
        });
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
                    updateCloudButtonLabel();
                    Toast.makeText(this, val.isEmpty() ? R.string.cloud_cleared : R.string.cloud_saved,
                            Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(R.string.cloud_dialog_clear, (d, which) -> {
                    prefs.edit().remove(KEY_CLOUD_URL).apply();
                    updateCloudButtonLabel();
                    Toast.makeText(this, R.string.cloud_cleared, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cloud_dialog_cancel, null)
                .show();
    }

    private String getCloudUrl() {
        return prefs.getString(KEY_CLOUD_URL, "");
    }

    private void updateCloudButtonLabel() {
        boolean online = !getCloudUrl().trim().isEmpty();
        cloudConfigBtn.setText(online ? R.string.cloud_mode_online : R.string.cloud_mode_offline);
        cloudConfigBtn.setBackground(UiTheme.outlinedButton(
                this,
                online ? UiTheme.TEAL_SOFT : UiTheme.SURFACE,
                online ? UiTheme.TEAL : UiTheme.BORDER,
                18));
        cloudConfigBtn.setTextColor(online ? UiTheme.TEAL : UiTheme.INK_PRIMARY);
    }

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
        state.putInt("chartIndex", activeChartIndex);
        state.putDouble("cursor", chartView.cursor());
        state.putInt("series", chartView.series());
        state.putBoolean("comparing", comparing);
        state.putInt("hlStart", chartView.highlightStart());
        state.putInt("hlEnd", chartView.highlightEnd());
        if (lastSubmittedQuestion != null) {
            state.putString("lastQuestion", lastSubmittedQuestion);
        }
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

    // ---- View Factory Helpers ----

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.card(this, UiTheme.SURFACE, UiTheme.BORDER, 16));
        int p = dp(14);
        card.setPadding(p, p, p, p);
        return card;
    }

    private TextView makeHeading(String text, int sp) {
        TextView tv = makeText(text, sp, UiTheme.INK_PRIMARY);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) tv.setAccessibilityHeading(true);
        return tv;
    }

    private TextView makeText(String text, int sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        return tv;
    }

    private TextView makePillText(String text, int bgColor, int fgColor, int strokeColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(fgColor);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setBackground(UiTheme.pill(this, bgColor, strokeColor));
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    private Button makeFilledButton(String text, int bg, int fg, int sp, int minHeightDp) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(sp);
        b.setTextColor(fg);
        b.setAllCaps(false);
        b.setMinimumHeight(dp(minHeightDp));
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setBackground(UiTheme.filledButton(this, bg, 12));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        return b;
    }

    private Button makeOutlinedButton(String text, int bg, int stroke, int fg, int sp, int minHeightDp) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(sp);
        b.setTextColor(fg);
        b.setAllCaps(false);
        b.setMinimumHeight(dp(minHeightDp));
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setBackground(UiTheme.outlinedButton(this, bg, stroke, 12));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        return b;
    }

    private void addRowPair(LinearLayout row, Button left, Button right) {
        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, -2, 1f);
        lpLeft.rightMargin = dp(4);
        LinearLayout.LayoutParams lpRight = new LinearLayout.LayoutParams(0, -2, 1f);
        lpRight.leftMargin = dp(4);
        row.addView(left, lpLeft);
        row.addView(right, lpRight);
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
