package com.touchcurve.app;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.view.View;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;
import java.util.Set;

public final class MainActivity extends Activity {
    static final int INK = 0xff101e25;
    private static final int BACKGROUND = 0xfff2f6f5;
    private final ChartData data = ChartData.DEMO;

    private TonePlayer tone;
    private TextToSpeech speech;
    private AccessibilityManager accessibility;
    private boolean speechReady;
    private boolean comparing;
    private boolean jumpInProgress;
    private ChartView chart;
    private TextView readout;
    private TextView answer;
    private Button previous;
    private Button next;
    private Button switchSeries;
    private LinearLayout returnActions;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        accessibility = getSystemService(AccessibilityManager.class);
        Handler main = new Handler(Looper.getMainLooper());
        speech = new TextToSpeech(this, status -> main.post(() -> initializeVoice(status)));
        tone = new TonePlayer(() -> runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                Toast.makeText(this, R.string.audio_unavailable, Toast.LENGTH_LONG).show();
            }
        }));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFillViewport(true);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int margin = dp(16);
        content.setPadding(margin, margin, margin, margin);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                scroll.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        scroll.addView(content);

        add(content, heading(R.string.app_name, 28), 0);
        add(content, text(R.string.instructions, 16), 4);
        add(content, text(R.string.chart_key, 16), 8);
        chart = new ChartView(this, data, tone, this::updateReadout, this::startDrag);
        LinearLayout.LayoutParams graph = new LinearLayout.LayoutParams(-1, dp(220));
        graph.topMargin = dp(8);
        content.addView(chart, graph);

        readout = text(0, 20);
        readout.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        readout.setFocusable(true);
        add(content, readout, 8);

        LinearLayout navigation = new LinearLayout(this);
        previous = button(R.string.previous, () -> chart.step(-1));
        next = button(R.string.next, () -> chart.step(1));
        navigation.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
        navigation.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
        add(content, navigation, 4);
        switchSeries = button(0, this::switchSeries);
        add(content, switchSeries, 0);
        add(content, button(R.string.compare, () -> compareAt((int) Math.round(chart.cursor()))), 0);

        add(content, heading(R.string.question_heading, 20), 12);
        add(content, button(R.string.question, () -> showAnswer(true)), 4);
        answer = text(0, 18);
        answer.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        answer.setVisibility(View.GONE);
        add(content, answer, 6);
        returnActions = new LinearLayout(this);
        returnActions.setOrientation(LinearLayout.VERTICAL);
        add(content, returnActions, 4);

        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 35) scroll.requestApplyInsets();
        if (state != null) {
            comparing = state.getBoolean("comparing");
            chart.setSeries(state.getInt("series"));
            chart.setCursor(state.getDouble("cursor"), false);
            if (state.getBoolean("answer")) showAnswer(false);
        } else {
            updateReadout(false);
        }
    }

    private void startDrag() {
        comparing = false;
        if (speechReady) speech.stop();
    }

    private void switchSeries() {
        comparing = false;
        chart.setSeries(1 - chart.series());
        updateReadout(true);
    }

    private void compareAt(int index) {
        comparing = true;
        chart.setCursor(index, true);
    }

    private void showAnswer(boolean speak) {
        int[] points = data.largestGapPoints();
        StringBuilder labels = new StringBuilder();
        for (int index : points) {
            if (labels.length() > 0) labels.append(getString(R.string.list_separator));
            labels.append(data.label(index));
        }
        String message = getString(points.length == 1 ? R.string.single_answer : R.string.tied_answer,
                labels, number(data.gap(points[0])), data.unit);
        answer.setVisibility(View.VISIBLE);
        boolean repeated = message.contentEquals(answer.getText());
        answer.setText(message);
        if (returnActions.getChildCount() == 0) {
            for (int index : points) {
                Button jump = button(0, () -> jumpToPoint(index));
                jump.setText(getString(R.string.return_to_point, data.label(index)));
                add(returnActions, jump, 0);
            }
        }
        if (speak) {
            if (touchExploration() && repeated) {
                answer.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } else {
                speak(message);
            }
        }
    }

    private void jumpToPoint(int index) {
        chart.cancelExploration();
        jumpInProgress = true;
        compareAt(index);
        jumpInProgress = false;
        readout.post(() -> {
            readout.requestRectangleOnScreen(new Rect(0, 0, readout.getWidth(), readout.getHeight()));
            if (touchExploration()) {
                readout.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } else {
                readout.requestFocus();
            }
        });
    }

    private void updateReadout(boolean discrete) {
        double position = chart.cursor();
        int index = (int) Math.round(position);
        Curve curve = data.series(chart.series());
        String message;
        if (comparing) {
            Curve first = data.series(0), second = data.series(1);
            message = getString(R.string.comparison, data.label(index), first.name,
                    number(first.point(index)), second.name, number(second.point(index)),
                    number(data.gap(index)), data.unit);
        } else if (position == index) {
            message = getString(R.string.point, data.label(index), curve.name,
                    number(curve.point(index)), data.unit);
        } else {
            int left = (int) position;
            message = getString(R.string.interpolated, data.label(left), data.label(left + 1),
                    curve.name, number(curve.value(position)), data.unit);
        }
        readout.setAccessibilityLiveRegion(discrete && !jumpInProgress
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
        if (!message.contentEquals(readout.getText())) readout.setText(message);
        previous.setEnabled(chart.canStep(-1));
        next.setEnabled(chart.canStep(1));
        String switchLabel = getString(R.string.switch_series, data.series(1 - chart.series()).name);
        if (!switchLabel.contentEquals(switchSeries.getText())) switchSeries.setText(switchLabel);
        if (discrete) speak(message);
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

    private String number(double value) {
        return value == Math.rint(value) ? Long.toString((long) value)
                : String.format(Locale.ROOT, "%.1f", value);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putDouble("cursor", chart.cursor());
        state.putInt("series", chart.series());
        state.putBoolean("comparing", comparing);
        state.putBoolean("answer", answer.getVisibility() == View.VISIBLE);
        super.onSaveInstanceState(state);
    }

    @Override protected void onPause() {
        if (chart != null) chart.cancelExploration();
        if (speech != null) speech.stop();
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus && chart != null) chart.cancelExploration();
    }

    @Override protected void onDestroy() {
        if (tone != null) tone.close();
        if (speech != null) {
            speech.shutdown();
            speech = null;
        }
        super.onDestroy();
    }

    private TextView heading(int id, int sp) {
        TextView heading = text(id, sp);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        return heading;
    }

    private TextView text(int id, int sp) {
        TextView view = new TextView(this);
        view.setTextSize(sp);
        view.setTextColor(INK);
        if (id != 0) view.setText(id);
        return view;
    }

    private Button button(int id, Runnable action) {
        Button button = new Button(this);
        button.setTextSize(16);
        button.setAllCaps(false);
        if (id != 0) button.setText(id);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMargin);
        parent.addView(child, params);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
