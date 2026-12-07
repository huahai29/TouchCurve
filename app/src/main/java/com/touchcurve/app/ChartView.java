package com.touchcurve.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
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
 * Interactive multi-sensory line chart matching the warm linen & espresso visual design,
 * with Indigo (#3451D1) and Amber (#E07A1F) curves, bullseye cursor node, and TalkBack SeekBar support.
 */
final class ChartView extends View {
    interface Listener {
        void onCursorChanged(boolean discrete);
        void onFeatureDetected(ChartContract.FeatureMarker marker);
        void onPlaybackStateChanged(boolean playing);
        void onTouchExplorationStarted();
    }

    private final TonePlayer tone;
    private final Listener listener;
    private final Vibrator vibrator;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] linePaths = {new Path(), new Path()};
    private final RectF plot = new RectF();
    private final RectF badgeRect = new RectF();
    private final DashPathEffect seriesDash;
    private final DashPathEffect gridDash;
    private final DashPathEffect legendDash;

    private UiTheme.Palette palette;
    private ChartContract.Chart chart;
    private List<ChartContract.FeatureMarker> features = Collections.emptyList();
    private int activeSeries;
    private double cursor;
    private boolean comparing;
    private int highlightStart = -1;
    private int highlightEnd = -1;
    private String highlightBadge;
    private float playbackSpeed = 1.0f;

    private int pointer = MotionEvent.INVALID_POINTER_ID;
    private ValueAnimator playbackAnimator;
    private boolean playbackToneStarted;
    private double livePitchHz = Double.NaN;
    private int lastHapticMarkerIdx = -1;
    private long lastHapticMs;

    ChartView(Context context, ChartContract.Chart initialChart, UiTheme.Palette palette,
              TonePlayer tone, Listener listener) {
        super(context);
        this.palette = palette;
        this.tone = tone;
        this.listener = listener;
        this.vibrator = context.getSystemService(Vibrator.class);
        this.seriesDash = new DashPathEffect(new float[]{dp(6f), dp(4.5f)}, 0);
        this.gridDash = new DashPathEffect(new float[]{dp(3.5f), dp(3.5f)}, 0);
        this.legendDash = new DashPathEffect(new float[]{dp(3f), dp(2.5f)}, 0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(true);
        setChart(initialChart);
    }

    void setPalette(UiTheme.Palette newPalette) {
        this.palette = newPalette;
        invalidate();
    }

    void setPlaybackSpeed(float speed) {
        this.playbackSpeed = Math.max(0.5f, Math.min(2.0f, speed));
    }

    float playbackSpeed() {
        return playbackSpeed;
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
        int target = stepTarget(direction);
        setCursor(target, true);
        playDiscreteStepCue(target);
        return true;
    }

    void playDiscreteStepCue(int pointIndex) {
        if (pointer != MotionEvent.INVALID_POINTER_ID || isPlaying()) return;
        double ratio = chart.heightRatio(activeSeries, pointIndex);
        double hz = ChartEngine.frequencyForHeightRatio(ratio);
        if (!Double.isNaN(hz)) {
            tone.playStepBlip(hz, activeSeries);
        }
    }

    void playRange(int startIndex, int endIndex, Runnable onComplete) {
        stopPlayback(false);
        cancelDragOnly();
        int s = Math.max(0, Math.min(chart.pointCount() - 1, startIndex));
        int e = Math.max(s, Math.min(chart.pointCount() - 1, endIndex));
        if (s == e) {
            setCursor(s, true);
            playDiscreteStepCue(s);
            if (onComplete != null) onComplete.run();
            return;
        }
        lastHapticMarkerIdx = -1;
        playbackToneStarted = false;
        long baseMs = Math.max(1350L, (e - s) * 680L);
        long durationMs = Math.max(750L, Math.round(baseMs / playbackSpeed));
        ValueAnimator animator = ValueAnimator.ofFloat((float) s, (float) e);
        animator.setDuration(durationMs);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            if (playbackAnimator != anim) return;
            float pos = (Float) anim.getAnimatedValue();
            double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, pos);
            double hz = ChartEngine.frequencyForHeightRatio(ratio);
            livePitchHz = hz;
            setCursor(pos, false);
            checkFeatureCross(pos);
            if (!Double.isNaN(hz)) {
                if (!playbackToneStarted) {
                    tone.startTone(hz, activeSeries);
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
                    livePitchHz = Double.NaN;
                    tone.stopTone();
                    listener.onPlaybackStateChanged(false);
                    if (!cancelled) {
                        setCursor(e, false);
                        if (onComplete != null) onComplete.run();
                    } else {
                        invalidate();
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
            livePitchHz = Double.NaN;
            anim.cancel();
            tone.stopTone();
            invalidate();
            if (notify) listener.onPlaybackStateChanged(false);
        }
    }

    void cancelExploration() {
        stopPlayback(true);
        cancelDragOnly();
    }

    private void cancelDragOnly() {
        pointer = MotionEvent.INVALID_POINTER_ID;
        livePitchHz = Double.NaN;
        tone.stopTone();
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        float leftInset = Math.min(dp(50), w / 4f);
        plot.set(leftInset, dp(42), Math.max(leftInset + 1, w - dp(22)), Math.max(dp(60), h - dp(38)));
        rebuildPaths();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (chart == null || plot.width() <= 1 || plot.height() <= 1) return;

        paint.setShader(null);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(palette.surface);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(18), dp(18), paint);
        if (palette.dark) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(palette.border);
            canvas.drawRoundRect(dp(0.5f), dp(0.5f), getWidth() - dp(0.5f), getHeight() - dp(0.5f),
                    dp(18), dp(18), paint);
        }

        drawTopHeader(canvas);
        drawGridAndAxes(canvas);
        drawHighlightBand(canvas);

        // Cursor vertical line sits cleanly behind data points like the reference mockup
        float cursorX = xAtPosition(cursor);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(palette.cursorLine);
        canvas.drawLine(cursorX, plot.top, cursorX, plot.bottom, paint);

        if (chart.seriesCount() == 2) {
            int other = 1 - activeSeries;
            drawSeries(canvas, other, false);
        }
        drawSeries(canvas, activeSeries, true);

        drawActiveBullseyeAndCompare(canvas, cursorX);
    }

    private void drawTopHeader(Canvas canvas) {
        // Left: "单位：分" (plus quiet Hz indicator while sounding)
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(dp(12.5f));
        paint.setColor(palette.inkSecondary);

        String baseCaption = chart.yAxis.domain != null
                ? (chart.yAxis.unit != null && !chart.yAxis.unit.isEmpty() ? ("单位：" + chart.yAxis.unit) : "")
                : getContext().getString(R.string.relative_trend_axis);
        boolean sounding = (pointer != MotionEvent.INVALID_POINTER_ID || isPlaying())
                && !Double.isNaN(livePitchHz);
        String leftCaption = sounding
                ? (baseCaption.isEmpty() ? (Math.round(livePitchHz) + " Hz")
                : (baseCaption + "  ·  " + Math.round(livePitchHz) + " Hz"))
                : baseCaption;
        if (!leftCaption.isEmpty()) {
            canvas.drawText(leftCaption, dp(16), dp(24), paint);
        }

        // Right: crisp inline geometric legend (—●— 甲组   - ■ - 乙组)
        float cursorRight = getWidth() - dp(16);
        float centerY = dp(20);
        for (int s = chart.seriesCount() - 1; s >= 0; s--) {
            String name = chart.seriesName(s);
            int color = seriesColor(s);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(dp(12.5f));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(palette.inkPrimary);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(name, cursorRight, centerY + dp(4.3f), paint);

            float nameW = paint.measureText(name);
            float glyphRight = cursorRight - nameW - dp(6);
            float glyphLeft = glyphRight - dp(20);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2.0f));
            paint.setColor(color);
            paint.setPathEffect(s == 0 ? null : legendDash);
            canvas.drawLine(glyphLeft, centerY, glyphRight, centerY, paint);
            paint.setPathEffect(null);

            paint.setStyle(Paint.Style.FILL);
            float midX = (glyphLeft + glyphRight) / 2f;
            float r = dp(3.4f);
            if (s == 0) {
                canvas.drawCircle(midX, centerY, r, paint);
            } else {
                canvas.drawRoundRect(midX - r, centerY - r, midX + r, centerY + r, dp(1f), dp(1f), paint);
            }
            cursorRight = glyphLeft - dp(14);
        }
    }

    private void drawGridAndAxes(Canvas canvas) {
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(dp(12f));
        paint.setTextAlign(Paint.Align.RIGHT);

        for (int tick = 0; tick <= 4; tick++) {
            double frac = tick / 4.0;
            float y = yAtRatio(frac);
            if (tick > 0) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setColor(palette.gridLine);
                paint.setPathEffect(gridDash);
                canvas.drawLine(plot.left, y, plot.right, y, paint);
                paint.setPathEffect(null);
            }

            if (chart.yAxis.domain != null) {
                double val = chart.yAxis.domain.min + frac * (chart.yAxis.domain.max - chart.yAxis.domain.min);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.inkSecondary);
                canvas.drawText(ChartEngine.formatNumber(val), plot.left - dp(8), y + dp(4.2f), paint);
            }
        }

        // Left vertical axis & bottom horizontal baseline matching the uploaded mockup
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(palette.axisLine);
        canvas.drawLine(plot.left, plot.top, plot.left, plot.bottom, paint);
        canvas.drawLine(plot.left, plot.bottom, plot.right, plot.bottom, paint);

        // X-axis point labels with warm-latte capsule on active month
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(12.5f));
        int nearest = (int) Math.round(cursor);
        int count = chart.pointCount();
        float xPad = Math.min(dp(22), plot.width() * 0.08f);
        float usableW = Math.max(1f, plot.width() - 2f * xPad);

        for (int i = 0; i < count; i++) {
            float x = plot.left + xPad + (float) (chart.xAxis.points.get(i).xRatio * usableW);
            String label = chart.pointLabel(i);
            if (i == nearest) {
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                float w = paint.measureText(label) + dp(18);
                badgeRect.set(x - w / 2f, plot.bottom + dp(8), x + w / 2f, plot.bottom + dp(29));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.lattePill);
                canvas.drawRoundRect(badgeRect, dp(10.5f), dp(10.5f), paint);
                paint.setColor(palette.inkPrimary);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.inkSecondary);
                paint.setTypeface(Typeface.DEFAULT);
            }
            canvas.drawText(label, x, plot.bottom + dp(23), paint);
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
        paint.setColor(palette.accentBand);
        canvas.drawRoundRect(x0, plot.top, x1, plot.bottom, dp(6), dp(6), paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(palette.brand);
        paint.setPathEffect(gridDash);
        canvas.drawLine(x0, plot.top, x0, plot.bottom, paint);
        canvas.drawLine(x1, plot.top, x1, plot.bottom, paint);
        paint.setPathEffect(null);

        if (highlightBadge != null && !highlightBadge.isEmpty()) {
            paint.setTextSize(dp(11f));
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            float textW = paint.measureText(highlightBadge);
            float pillW = textW + dp(14);
            float pillH = dp(20);
            float cx = Math.max(plot.left + pillW / 2f, Math.min(plot.right - pillW / 2f, (x0 + x1) / 2f));
            badgeRect.set(cx - pillW / 2f, plot.top + dp(4), cx + pillW / 2f, plot.top + dp(4) + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(palette.lattePill);
            canvas.drawRoundRect(badgeRect, dp(10), dp(10), paint);
            paint.setColor(palette.brandInk);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(highlightBadge, cx, badgeRect.bottom - dp(5.5f), paint);
            paint.setTypeface(Typeface.DEFAULT);
        }
    }

    private void drawSeries(Canvas canvas, int seriesIdx, boolean active) {
        int color = seriesColor(seriesIdx);
        paint.setColor(color);
        paint.setAlpha(active || comparing ? 255 : 220);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(seriesIdx == 0 ? 2.5f : 2.2f));
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setPathEffect(seriesIdx == 0 ? null : seriesDash);
        canvas.drawPath(linePaths[seriesIdx], paint);
        paint.setPathEffect(null);
        paint.setAlpha(255);

        for (int p = 0; p < chart.pointCount(); p++) {
            double h = chart.heightRatio(seriesIdx, p);
            if (Double.isNaN(h)) continue;
            float x = xAtPointIndex(p);
            float y = yAtRatio(h);
            ChartContract.Reading r = chart.sample(seriesIdx, p).reading;

            if (r.quality == ChartContract.Reading.Quality.ESTIMATED
                    && r.bounds != null && chart.yAxis.domain != null) {
                double span = chart.yAxis.domain.max - chart.yAxis.domain.min;
                float yTop = yAtRatio(ChartContract.clamp01((r.bounds.max - chart.yAxis.domain.min) / span));
                float yBot = yAtRatio(ChartContract.clamp01((r.bounds.min - chart.yAxis.domain.min) / span));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.2f));
                paint.setColor(Color.argb(active ? 150 : 95,
                        Color.red(color), Color.green(color), Color.blue(color)));
                canvas.drawLine(x, yTop, x, yBot, paint);
                canvas.drawLine(x - dp(2.8f), yTop, x + dp(2.8f), yTop, paint);
                canvas.drawLine(x - dp(2.8f), yBot, x + dp(2.8f), yBot, paint);
            }

            float radius = dp(seriesIdx == 0 ? 4.3f : 4.0f);
            if (r.quality == ChartContract.Reading.Quality.MISSING) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.surface);
                canvas.drawCircle(x, y, radius, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.8f));
                paint.setColor(color);
                canvas.drawCircle(x, y, radius, paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                if (seriesIdx == 0) {
                    canvas.drawCircle(x, y, radius, paint);
                } else {
                    canvas.drawRoundRect(x - radius, y - radius, x + radius, y + radius,
                            dp(1.2f), dp(1.2f), paint);
                }
            }
        }
    }

    private void drawActiveBullseyeAndCompare(Canvas canvas, float cursorX) {
        if (comparing && chart.seriesCount() == 2) {
            int idx = (int) Math.round(cursor);
            float cx = xAtPointIndex(idx);
            double h0 = chart.heightRatio(0, idx);
            double h1 = chart.heightRatio(1, idx);
            if (!Double.isNaN(h0) && !Double.isNaN(h1)) {
                float y0 = yAtRatio(h0);
                float y1 = yAtRatio(h1);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.8f));
                paint.setColor(palette.brand);
                paint.setPathEffect(gridDash);
                canvas.drawLine(cx, y0, cx, y1, paint);
                paint.setPathEffect(null);

                drawBullseyeNode(canvas, cx, y0, seriesColor(0));
                drawBullseyeNode(canvas, cx, y1, seriesColor(1));

                ChartContract.Reading r0 = chart.sample(0, idx).reading;
                ChartContract.Reading r1 = chart.sample(1, idx).reading;
                if (r0.hasNumericValue() && r1.hasNumericValue()) {
                    ChartContract.Reading diff = ChartEngine.computeDifference(r0, r1);
                    String label = "相差 " + ChartEngine.formatReading(diff, chart.unitOrEmpty());
                    drawComparePill(canvas, label, cx, (y0 + y1) / 2f);
                }
                return;
            }
        }

        double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, cursor);
        if (!Double.isNaN(ratio)) {
            drawBullseyeNode(canvas, cursorX, yAtRatio(ratio), seriesColor(activeSeries));
        }
    }

    /** Exact concentric double-ring bullseye cursor node from the reference mockup. */
    private void drawBullseyeNode(Canvas canvas, float x, float y, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(palette.surface);
        canvas.drawCircle(x, y, dp(9.2f), paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.6f));
        paint.setColor(color);
        canvas.drawCircle(x, y, dp(8.4f), paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawCircle(x, y, dp(4.3f), paint);
    }

    private void drawComparePill(Canvas canvas, String label, float anchorX, float midY) {
        paint.setTextSize(dp(11.5f));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        float w = paint.measureText(label) + dp(16);
        float h = dp(23);

        float left = anchorX + dp(12);
        if (left + w > plot.right) {
            left = anchorX - dp(12) - w;
        }
        left = Math.max(plot.left + dp(2), Math.min(plot.right - w - dp(2), left));
        float cy = Math.max(plot.top + h / 2f + dp(2), Math.min(plot.bottom - h / 2f - dp(2), midY));
        badgeRect.set(left, cy - h / 2f, left + w, cy + h / 2f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(palette.tooltipBg);
        canvas.drawRoundRect(badgeRect, dp(9), dp(9), paint);
        paint.setColor(palette.tooltipFg);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(label, badgeRect.centerX(), badgeRect.bottom - dp(6.5f), paint);
        paint.setTypeface(Typeface.DEFAULT);
    }

    private int seriesColor(int seriesIdx) {
        return seriesIdx == 0 ? palette.series1 : palette.series2;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (event.getY() < plot.top - dp(18) || event.getY() > plot.bottom + dp(26)) {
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
        float xPad = Math.min(dp(22), plot.width() * 0.08f);
        double position = ChartEngine.positionForX(chart, x, plot.left + xPad, plot.right - xPad);
        long nearest = Math.round(position);
        if (Math.abs(x - xAtPointIndex((int) nearest)) <= dp(4.5f)) {
            position = nearest;
        }
        double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, position);
        double hz = ChartEngine.frequencyForHeightRatio(ratio);
        livePitchHz = hz;
        setCursor(position, false);
        checkFeatureCross(position);
        if (!Double.isNaN(hz)) {
            if (start) tone.startTone(hz, activeSeries);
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
            if (s >= chart.seriesCount()) continue;
            boolean started = false;
            for (int p = 0; p < chart.pointCount(); p++) {
                double h = chart.heightRatio(s, p);
                if (Double.isNaN(h)) continue;
                float x = xAtPointIndex(p);
                float y = yAtRatio(h);
                if (!started) {
                    linePaths[s].moveTo(x, y);
                    started = true;
                } else {
                    linePaths[s].lineTo(x, y);
                }
            }
        }
    }

    private int stepTarget(int direction) {
        return direction > 0 ? (int) Math.floor(cursor) + 1 : (int) Math.ceil(cursor) - 1;
    }

    private float xAtPointIndex(int index) {
        float xPad = Math.min(dp(22), plot.width() * 0.08f);
        float usableW = Math.max(1f, plot.width() - 2f * xPad);
        return plot.left + xPad + (float) (chart.xAxis.points.get(index).xRatio * usableW);
    }

    private float xAtPosition(double position) {
        float xPad = Math.min(dp(22), plot.width() * 0.08f);
        float usableW = Math.max(1f, plot.width() - 2f * xPad);
        return plot.left + xPad + (float) (ChartEngine.xRatioAtPosition(chart, position) * usableW);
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
