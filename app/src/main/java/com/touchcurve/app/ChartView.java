package com.touchcurve.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.LinearInterpolator;

import java.util.Collections;
import java.util.List;

/**
 * Interactive multi-sensory line chart supporting 1-2 series, error bars,
 * range highlighting, trend playback, haptic feature ticks, and TalkBack exploration.
 */
final class ChartView extends View {
    interface Listener {
        void onCursorChanged(boolean discrete);
        void onFeatureDetected(ChartContract.FeatureMarker marker);
        void onPlaybackStateChanged(boolean playing);
        void onTouchExplorationStarted();
    }

    private static final int[] LINE_COLORS = {UiTheme.TEAL, UiTheme.PLUM};
    private static final int[] FILL_TOP_COLORS = {0x38006B5F, 0x336B3282};

    private final TonePlayer tone;
    private final Listener listener;
    private final Vibrator vibrator;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] linePaths = {new Path(), new Path()};
    private final Path[] areaPaths = {new Path(), new Path()};
    private final RectF plot = new RectF();
    private final RectF badgeRect = new RectF();
    private final DashPathEffect seriesDash;
    private final DashPathEffect subtleDash;

    private ChartContract.Chart chart;
    private List<ChartContract.FeatureMarker> features = Collections.emptyList();
    private int activeSeries;
    private double cursor;
    private boolean comparing;
    private int highlightStart = -1;
    private int highlightEnd = -1;
    private String highlightBadge;

    private int pointer = MotionEvent.INVALID_POINTER_ID;
    private ValueAnimator playbackAnimator;
    private boolean playbackToneStarted;
    private int lastHapticMarkerIdx = -1;
    private long lastHapticMs;

    ChartView(Context context, ChartContract.Chart initialChart, TonePlayer tone, Listener listener) {
        super(context);
        this.tone = tone;
        this.listener = listener;
        this.vibrator = context.getSystemService(Vibrator.class);
        this.seriesDash = new DashPathEffect(new float[]{dp(7), dp(5)}, 0);
        this.subtleDash = new DashPathEffect(new float[]{dp(4), dp(4)}, 0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(true);
        setChart(initialChart);
    }

    void setChart(ChartContract.Chart newChart) {
        cancelExploration();
        this.chart = newChart;
        this.activeSeries = 0;
        this.cursor = 0.0;
        this.comparing = false;
        this.highlightStart = -1;
        this.highlightEnd = -1;
        this.highlightBadge = null;
        this.lastHapticMarkerIdx = -1;
        String title = newChart.title != null ? newChart.title : newChart.chartId;
        setContentDescription(getContext().getString(R.string.graph_name, title));
        refreshFeatures();
        rebuildPaths();
        invalidate();
    }

    ChartContract.Chart chart() {
        return chart;
    }

    int series() {
        return activeSeries;
    }

    double cursor() {
        return cursor;
    }

    boolean isComparing() {
        return comparing;
    }

    boolean isPlaying() {
        return playbackAnimator != null;
    }

    int highlightStart() {
        return highlightStart;
    }

    int highlightEnd() {
        return highlightEnd;
    }

    void setSeries(int index) {
        if (index < 0 || index >= chart.seriesCount()) return;
        activeSeries = index;
        refreshFeatures();
        rebuildPaths();
        invalidate();
    }

    void setComparing(boolean comparing) {
        this.comparing = comparing && chart.seriesCount() == 2;
        invalidate();
    }

    void setHighlightRange(int startIndex, int endIndex, String badge) {
        if (startIndex < 0 || endIndex < startIndex || endIndex >= chart.pointCount()) {
            clearHighlightRange();
            return;
        }
        this.highlightStart = startIndex;
        this.highlightEnd = endIndex;
        this.highlightBadge = badge;
        invalidate();
    }

    void clearHighlightRange() {
        this.highlightStart = -1;
        this.highlightEnd = -1;
        this.highlightBadge = null;
        invalidate();
    }

    void setCursor(double position, boolean discrete) {
        this.cursor = Math.max(0.0, Math.min(chart.pointCount() - 1.0, position));
        invalidate();
        listener.onCursorChanged(discrete);
    }

    boolean canStep(int direction) {
        int target = stepTarget(direction);
        return target >= 0 && target < chart.pointCount();
    }

    boolean step(int direction) {
        if (pointer != MotionEvent.INVALID_POINTER_ID || isPlaying() || !canStep(direction)) {
            return false;
        }
        setCursor(stepTarget(direction), true);
        return true;
    }

    void playRange(int startIndex, int endIndex, Runnable onComplete) {
        stopPlayback(false);
        cancelDragOnly();
        int s = Math.max(0, Math.min(chart.pointCount() - 1, startIndex));
        int e = Math.max(s, Math.min(chart.pointCount() - 1, endIndex));
        if (s == e) {
            setCursor(s, true);
            if (onComplete != null) onComplete.run();
            return;
        }
        lastHapticMarkerIdx = -1;
        playbackToneStarted = false;
        long durationMs = Math.max(1400L, (e - s) * 650L);
        ValueAnimator animator = ValueAnimator.ofFloat((float) s, (float) e);
        animator.setDuration(durationMs);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            if (playbackAnimator != anim) return;
            float pos = (Float) anim.getAnimatedValue();
            setCursor(pos, false);
            checkFeatureCross(pos);
            double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, pos);
            double hz = ChartEngine.frequencyForHeightRatio(ratio);
            if (!Double.isNaN(hz)) {
                if (!playbackToneStarted) {
                    tone.startTone(hz);
                    playbackToneStarted = true;
                } else {
                    tone.retune(hz);
                }
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (playbackAnimator == animation) {
                    playbackAnimator = null;
                    playbackToneStarted = false;
                    tone.stopTone();
                    listener.onPlaybackStateChanged(false);
                    if (!cancelled) {
                        setCursor(e, false);
                        if (onComplete != null) onComplete.run();
                    }
                }
            }
        });
        playbackAnimator = animator;
        listener.onPlaybackStateChanged(true);
        animator.start();
    }

    void stopPlayback() {
        stopPlayback(true);
    }

    private void stopPlayback(boolean notify) {
        if (playbackAnimator != null) {
            ValueAnimator anim = playbackAnimator;
            playbackAnimator = null;
            playbackToneStarted = false;
            anim.cancel();
            tone.stopTone();
            if (notify) listener.onPlaybackStateChanged(false);
        }
    }

    void cancelExploration() {
        stopPlayback(true);
        cancelDragOnly();
    }

    private void cancelDragOnly() {
        pointer = MotionEvent.INVALID_POINTER_ID;
        tone.stopTone();
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        float leftInset = Math.min(dp(46), w / 4f);
        plot.set(leftInset, dp(26), Math.max(leftInset + 1, w - dp(22)), Math.max(dp(44), h - dp(34)));
        rebuildPaths();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (chart == null || plot.width() <= 1 || plot.height() <= 1) return;

        // Clean borderless elevated white stage (shadow handled by View elevation)
        paint.setShader(null);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(UiTheme.SURFACE);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(20), dp(20), paint);

        drawGridAndAxes(canvas);
        drawHighlightBand(canvas);

        // Draw inactive series first, then active series on top with gradient fill
        if (chart.seriesCount() == 2) {
            int other = 1 - activeSeries;
            drawSeries(canvas, other, false);
        }
        drawAreaFill(canvas, activeSeries);
        drawSeries(canvas, activeSeries, true);

        drawFeatureHalos(canvas);
        drawCursorAndCompareOverlay(canvas);
    }

    private void drawGridAndAxes(Canvas canvas) {
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(dp(11.5f));
        paint.setTextAlign(Paint.Align.RIGHT);

        for (int tick = 0; tick <= 4; tick++) {
            double frac = tick / 4.0;
            float y = yAtRatio(frac);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(tick == 0 ? UiTheme.DIVIDER : 0xFFEEF3F2);
            paint.setPathEffect(tick == 0 ? null : subtleDash);
            canvas.drawLine(plot.left, y, plot.right, y, paint);
            paint.setPathEffect(null);

            if (chart.yAxis.domain != null) {
                double val = chart.yAxis.domain.min + frac * (chart.yAxis.domain.max - chart.yAxis.domain.min);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(UiTheme.INK_MUTED);
                canvas.drawText(ChartEngine.formatNumber(val), plot.left - dp(8), y + dp(4), paint);
            }
        }

        // Top-left axis unit or relative trend hint
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTextSize(dp(11));
        paint.setColor(UiTheme.INK_MUTED);
        String yCaption = chart.yAxis.domain != null
                ? (chart.yAxis.unit != null && !chart.yAxis.unit.isEmpty() ? chart.yAxis.unit : "")
                : getContext().getString(R.string.relative_trend_axis);
        if (!yCaption.isEmpty()) {
            canvas.drawText(yCaption, dp(14), dp(16), paint);
        }

        // Subtle baseline & left axis
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(UiTheme.DIVIDER);
        canvas.drawLine(plot.left, plot.top, plot.left, plot.bottom, paint);
        canvas.drawLine(plot.left, plot.bottom, plot.right, plot.bottom, paint);

        // X-axis point labels with active capsule highlight
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(12));
        int nearest = (int) Math.round(cursor);
        for (int i = 0; i < chart.pointCount(); i++) {
            float x = xAtPointIndex(i);
            String label = chart.pointLabel(i);
            if (i == nearest) {
                float w = paint.measureText(label) + dp(14);
                badgeRect.set(x - w / 2f, plot.bottom + dp(6), x + w / 2f, plot.bottom + dp(25));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(UiTheme.ACCENT_SOFT);
                canvas.drawRoundRect(badgeRect, dp(10), dp(10), paint);
                paint.setColor(UiTheme.ACCENT);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(UiTheme.INK_SECONDARY);
                paint.setTypeface(Typeface.DEFAULT);
            }
            canvas.drawText(label, x, plot.bottom + dp(20), paint);
        }
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void drawHighlightBand(Canvas canvas) {
        if (highlightStart < 0 || highlightEnd < highlightStart || highlightEnd >= chart.pointCount()) return;
        float x0 = xAtPointIndex(highlightStart);
        float x1 = xAtPointIndex(highlightEnd);
        if (x1 - x0 < dp(8)) {
            x0 -= dp(8);
            x1 += dp(8);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x22B34414);
        canvas.drawRect(x0, plot.top, x1, plot.bottom, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.2f));
        paint.setColor(UiTheme.ACCENT);
        paint.setPathEffect(subtleDash);
        canvas.drawLine(x0, plot.top, x0, plot.bottom, paint);
        canvas.drawLine(x1, plot.top, x1, plot.bottom, paint);
        paint.setPathEffect(null);

        if (highlightBadge != null && !highlightBadge.isEmpty()) {
            paint.setTextSize(dp(11));
            float textW = paint.measureText(highlightBadge);
            float pillW = textW + dp(14);
            float pillH = dp(20);
            float cx = Math.max(plot.left + pillW / 2f, Math.min(plot.right - pillW / 2f, (x0 + x1) / 2f));
            badgeRect.set(cx - pillW / 2f, plot.top + dp(4), cx + pillW / 2f, plot.top + dp(4) + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiTheme.ACCENT);
            canvas.drawRoundRect(badgeRect, dp(10), dp(10), paint);
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(highlightBadge, cx, badgeRect.bottom - dp(5), paint);
        }
    }

    private void drawAreaFill(Canvas canvas, int seriesIdx) {
        if (areaPaths[seriesIdx].isEmpty()) return;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(
                0, plot.top, 0, plot.bottom,
                FILL_TOP_COLORS[seriesIdx], 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawPath(areaPaths[seriesIdx], paint);
        paint.setShader(null);
    }

    private void drawSeries(Canvas canvas, int seriesIdx, boolean active) {
        int color = LINE_COLORS[seriesIdx];
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(active ? 3.5f : 2.3f));
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setPathEffect(seriesIdx == 0 ? null : seriesDash);
        canvas.drawPath(linePaths[seriesIdx], paint);
        paint.setPathEffect(null);

        for (int p = 0; p < chart.pointCount(); p++) {
            double h = chart.heightRatio(seriesIdx, p);
            if (Double.isNaN(h)) continue;
            float x = xAtPointIndex(p);
            float y = yAtRatio(h);
            ChartContract.Reading r = chart.sample(seriesIdx, p).reading;

            // Error bars for estimated readings with known bounds and domain
            if (r.quality == ChartContract.Reading.Quality.ESTIMATED
                    && r.bounds != null && chart.yAxis.domain != null) {
                double span = chart.yAxis.domain.max - chart.yAxis.domain.min;
                float yTop = yAtRatio(ChartContract.clamp01((r.bounds.max - chart.yAxis.domain.min) / span));
                float yBot = yAtRatio(ChartContract.clamp01((r.bounds.min - chart.yAxis.domain.min) / span));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.4f));
                paint.setColor(Color.argb(active ? 160 : 100, Color.red(color), Color.green(color), Color.blue(color)));
                canvas.drawLine(x, yTop, x, yBot, paint);
                canvas.drawLine(x - dp(3.5f), yTop, x + dp(3.5f), yTop, paint);
                canvas.drawLine(x - dp(3.5f), yBot, x + dp(3.5f), yBot, paint);
            }

            float radius = dp(active ? 4.2f : 3.4f);
            if (r.quality == ChartContract.Reading.Quality.MISSING) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                canvas.drawCircle(x, y, radius, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2));
                paint.setColor(color);
                canvas.drawCircle(x, y, radius, paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                if (seriesIdx == 0) {
                    canvas.drawCircle(x, y, radius, paint);
                } else {
                    canvas.drawRoundRect(x - radius, y - radius, x + radius, y + radius,
                            dp(1.5f), dp(1.5f), paint);
                }
            }
        }
    }

    private void drawFeatureHalos(Canvas canvas) {
        if (features.isEmpty()) return;
        for (ChartContract.FeatureMarker m : features) {
            float x = xAtPosition(m.position);
            double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, m.position);
            if (Double.isNaN(ratio)) continue;
            float y = yAtRatio(ratio);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(m.type == ChartContract.FeatureMarker.Type.INTERSECTION
                    ? 0x88B34414 : 0x55006B5F);
            canvas.drawCircle(x, y, dp(8.5f), paint);
        }
    }

    private void drawCursorAndCompareOverlay(Canvas canvas) {
        float x = xAtPosition(cursor);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.6f));
        paint.setColor(UiTheme.ACCENT);
        canvas.drawLine(x, plot.top, x, plot.bottom, paint);

        if (comparing && chart.seriesCount() == 2) {
            int idx = (int) Math.round(cursor);
            float cx = xAtPointIndex(idx);
            double h0 = chart.heightRatio(0, idx);
            double h1 = chart.heightRatio(1, idx);
            if (!Double.isNaN(h0) && !Double.isNaN(h1)) {
                float y0 = yAtRatio(h0);
                float y1 = yAtRatio(h1);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.4f));
                paint.setColor(UiTheme.ACCENT);
                paint.setPathEffect(subtleDash);
                canvas.drawLine(cx, y0, cx, y1, paint);
                paint.setPathEffect(null);

                drawCursorDot(canvas, cx, y0, LINE_COLORS[0]);
                drawCursorDot(canvas, cx, y1, LINE_COLORS[1]);

                ChartContract.Reading r0 = chart.sample(0, idx).reading;
                ChartContract.Reading r1 = chart.sample(1, idx).reading;
                if (r0.hasNumericValue() && r1.hasNumericValue()) {
                    ChartContract.Reading diff = ChartEngine.computeDifference(r0, r1);
                    String label = "Δ " + ChartEngine.formatReading(diff, chart.unitOrEmpty());
                    paint.setTextSize(dp(11.5f));
                    paint.setTypeface(Typeface.DEFAULT_BOLD);
                    float w = paint.measureText(label) + dp(14);
                    float h = dp(22);
                    float midY = Math.max(plot.top + h / 2f + dp(4),
                            Math.min(plot.bottom - h / 2f - dp(4), (y0 + y1) / 2f));
                    float pillLeft = cx + dp(10);
                    if (pillLeft + w > plot.right) {
                        pillLeft = cx - dp(10) - w;
                    }
                    pillLeft = Math.max(plot.left + dp(4), pillLeft);
                    badgeRect.set(pillLeft, midY - h / 2f, pillLeft + w, midY + h / 2f);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(UiTheme.ACCENT);
                    canvas.drawRoundRect(badgeRect, dp(11), dp(11), paint);
                    paint.setColor(Color.WHITE);
                    paint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(label, badgeRect.centerX(), badgeRect.bottom - dp(6), paint);
                    paint.setTypeface(Typeface.DEFAULT);
                }
                return;
            }
        }

        double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, cursor);
        if (!Double.isNaN(ratio)) {
            drawCursorDot(canvas, x, yAtRatio(ratio), UiTheme.ACCENT);
        }
    }

    private void drawCursorDot(Canvas canvas, float x, float y, int innerColor) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(42, Color.red(innerColor), Color.green(innerColor), Color.blue(innerColor)));
        canvas.drawCircle(x, y, dp(13.5f), paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, dp(8.5f), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.2f));
        paint.setColor(UiTheme.BORDER);
        canvas.drawCircle(x, y, dp(8.5f), paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(innerColor);
        canvas.drawCircle(x, y, dp(5.2f), paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (event.getY() < plot.top - dp(16) || event.getY() > plot.bottom + dp(24)) {
                    return false;
                }
                stopPlayback(true);
                pointer = event.getPointerId(0);
                lastHapticMarkerIdx = -1;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                listener.onTouchExplorationStarted();
                drag(event.getX(), true);
                return true;
            case MotionEvent.ACTION_MOVE:
                int index = event.findPointerIndex(pointer);
                if (index >= 0) drag(event.getX(index), false);
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                int lifted = event.getActionIndex();
                if (event.getPointerId(lifted) == pointer) finishDrag(event.getX(lifted));
                return true;
            case MotionEvent.ACTION_UP:
                int finalIdx = event.findPointerIndex(pointer);
                if (finalIdx >= 0) finishDrag(event.getX(finalIdx));
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelDragOnly();
                return true;
            default:
                return true;
        }
    }

    private void finishDrag(float x) {
        drag(x, false);
        cancelDragOnly();
    }

    private void drag(float x, boolean start) {
        double position = ChartEngine.positionForX(chart, x, plot.left, plot.right);
        long nearest = Math.round(position);
        if (Math.abs(x - xAtPointIndex((int) nearest)) <= dp(4f)) {
            position = nearest;
        }
        setCursor(position, false);
        checkFeatureCross(position);
        double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, cursor);
        double hz = ChartEngine.frequencyForHeightRatio(ratio);
        if (!Double.isNaN(hz)) {
            if (start) tone.startTone(hz);
            else tone.retune(hz);
        } else {
            tone.stopTone();
        }
    }

    private void checkFeatureCross(double position) {
        for (int i = 0; i < features.size(); i++) {
            ChartContract.FeatureMarker m = features.get(i);
            if (Math.abs(position - m.position) <= 0.12) {
                long now = SystemClock.uptimeMillis();
                if (lastHapticMarkerIdx != i || now - lastHapticMs > 450L) {
                    lastHapticMarkerIdx = i;
                    lastHapticMs = now;
                    triggerHapticTick();
                    listener.onFeatureDetected(m);
                }
                return;
            }
        }
        if (lastHapticMarkerIdx >= 0 && Math.abs(position - features.get(lastHapticMarkerIdx).position) > 0.25) {
            lastHapticMarkerIdx = -1;
        }
    }

    @SuppressWarnings("deprecation")
    private void triggerHapticTick() {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createOneShot(18, 120));
            } else {
                vibrator.vibrate(18);
            }
        } catch (SecurityException ignored) {
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelExploration();
        super.onDetachedFromWindow();
    }

    private void refreshFeatures() {
        features = chart != null ? ChartEngine.detectFeatures(chart, activeSeries) : Collections.emptyList();
    }

    private void rebuildPaths() {
        if (chart == null || plot.width() <= 1 || plot.height() <= 1) return;
        for (int s = 0; s < 2; s++) {
            linePaths[s].rewind();
            areaPaths[s].rewind();
            if (s >= chart.seriesCount()) continue;
            boolean started = false;
            float firstX = 0;
            float lastX = 0;
            for (int p = 0; p < chart.pointCount(); p++) {
                double h = chart.heightRatio(s, p);
                if (Double.isNaN(h)) continue;
                float x = xAtPointIndex(p);
                float y = yAtRatio(h);
                if (!started) {
                    linePaths[s].moveTo(x, y);
                    areaPaths[s].moveTo(x, plot.bottom);
                    areaPaths[s].lineTo(x, y);
                    firstX = x;
                    started = true;
                } else {
                    linePaths[s].lineTo(x, y);
                    areaPaths[s].lineTo(x, y);
                }
                lastX = x;
            }
            if (started && lastX > firstX) {
                areaPaths[s].lineTo(lastX, plot.bottom);
                areaPaths[s].close();
            } else {
                areaPaths[s].rewind();
            }
        }
    }

    private int stepTarget(int direction) {
        return direction > 0 ? (int) Math.floor(cursor) + 1 : (int) Math.ceil(cursor) - 1;
    }

    private float xAtPointIndex(int index) {
        return plot.left + (float) (chart.xAxis.points.get(index).xRatio * plot.width());
    }

    private float xAtPosition(double position) {
        return plot.left + (float) (ChartEngine.xRatioAtPosition(chart, position) * plot.width());
    }

    private float yAtRatio(double ratio) {
        return plot.bottom - (float) (ChartContract.clamp01(ratio) * plot.height());
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo node) {
        super.onInitializeAccessibilityNodeInfo(node);
        node.setClassName("android.widget.SeekBar");
        node.setScrollable(true);
        if (canStep(1)) node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        if (canStep(-1)) node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        int index = (int) Math.round(cursor);
        node.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 1, chart.pointCount(), index + 1));
        String state = getContext().getString(
                R.string.graph_state, chart.seriesName(activeSeries), chart.pointLabel(index));
        if (Build.VERSION.SDK_INT >= 30) {
            node.setStateDescription(state);
        } else {
            node.setContentDescription(getContentDescription() + "，" + state);
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1);
        return super.performAccessibilityAction(action, args);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT && step(1)) return true;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && step(-1)) return true;
        return super.onKeyDown(code, event);
    }
}
