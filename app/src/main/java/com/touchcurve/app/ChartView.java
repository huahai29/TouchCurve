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
 * Publication-grade interactive multi-sensory line chart with horizontal hairlines,
 * white-haloed data nodes, pointer-tip dark ink tooltips, live Hz indicator, and TalkBack SeekBar semantics.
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
    private final Path[] areaPaths = {new Path(), new Path()};
    private final Path pointerPath = new Path();
    private final RectF plot = new RectF();
    private final RectF badgeRect = new RectF();
    private final DashPathEffect seriesDash;
    private final DashPathEffect subtleDash;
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
    private boolean curveToneStarted;
    private double livePitchHz = Double.NaN;
    private double feedbackPosition = Double.NaN;
    private ChartContract.FeatureMarker lastFeedbackMarker;
    private long turningHapticUntilMs;

    ChartView(Context context, ChartContract.Chart initialChart, UiTheme.Palette palette,
              TonePlayer tone, Listener listener) {
        super(context);
        this.palette = palette;
        this.tone = tone;
        this.listener = listener;
        this.vibrator = context.getSystemService(Vibrator.class);
        this.seriesDash = new DashPathEffect(new float[]{dp(6f), dp(4.5f)}, 0);
        this.subtleDash = new DashPathEffect(new float[]{dp(3.5f), dp(3.5f)}, 0);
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

    ChartContract.FeatureMarker currentTurningPoint() {
        for (ChartContract.FeatureMarker marker : features) {
            if (TurningFeedback.pulses(marker) > 0 && Math.abs(cursor - marker.position) < 1e-6) {
                return marker;
            }
        }
        return null;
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
        resetFeatureFeedback();
        long baseMs = Math.max(1350L, (e - s) * 680L);
        long durationMs = Math.max(750L, Math.round(baseMs / playbackSpeed));
        TurningFeedback.Playback timeline = new TurningFeedback.Playback(s, e, durationMs, features);
        ValueAnimator animator = ValueAnimator.ofFloat(0, (float) timeline.durationMs());
        animator.setDuration(timeline.durationMs());
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            if (playbackAnimator != anim) return;
            double pos = timeline.positionAt((Float) anim.getAnimatedValue());
            updateCurveTone(pos);
            setCursor(pos, false);
            checkFeatureCross(pos);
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
                    curveToneStarted = false;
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
            curveToneStarted = false;
            livePitchHz = Double.NaN;
            anim.cancel();
            tone.stopTone();
            if (vibrator != null) vibrator.cancel();
            invalidate();
            if (notify) listener.onPlaybackStateChanged(false);
        }
    }

    void cancelExploration() {
        stopPlayback(true);
        cancelDragOnly();
    }

    private void cancelDragOnly() {
        finishDragFeedback(false);
    }

    private void finishDragFeedback(boolean completeCue) {
        pointer = MotionEvent.INVALID_POINTER_ID;
        curveToneStarted = false;
        resetFeatureFeedback();
        livePitchHz = Double.NaN;
        if (completeCue) {
            tone.finishTouchTone();
        } else {
            tone.stopTone();
            if (vibrator != null) vibrator.cancel();
        }
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        float leftInset = Math.min(dp(38), w / 4.5f);
        plot.set(leftInset, dp(34), Math.max(leftInset + 1, w - dp(14)), Math.max(dp(52), h - dp(32)));
        rebuildPaths();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (chart == null || plot.width() <= 1 || plot.height() <= 1) return;

        paint.setShader(null);
        paint.setPathEffect(null);

        drawTopCanvasHeader(canvas);
        drawGridAndAxes(canvas);
        drawHighlightBand(canvas);

        if (chart.seriesCount() == 2) {
            int other = 1 - activeSeries;
            drawSeries(canvas, other, false);
        }
        drawAreaFill(canvas, activeSeries);
        drawSeries(canvas, activeSeries, true);

        drawFeatureHalos(canvas);
        drawCursorAndOverlay(canvas);
    }

    private void drawTopCanvasHeader(Canvas canvas) {
        // Left: subtle axis unit caption
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(dp(11));
        paint.setColor(palette.inkMuted);
        String yCaption = chart.yAxis.domain != null
                ? (chart.yAxis.unit != null && !chart.yAxis.unit.isEmpty() ? chart.yAxis.unit : "")
                : getContext().getString(R.string.relative_trend_axis);
        if (!yCaption.isEmpty()) {
            canvas.drawText(yCaption, dp(4), dp(17), paint);
        }

        // Right: Live Pitch Hz capsule while sounding (clean geometric dot + Hz, zero ASCII symbols)
        boolean sounding = (pointer != MotionEvent.INVALID_POINTER_ID || isPlaying())
                && !Double.isNaN(livePitchHz);
        if (sounding) {
            String hzText = Math.round(livePitchHz) + " Hz";
            paint.setTextSize(dp(11));
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            float textW = paint.measureText(hzText);
            float pillW = textW + dp(24);
            float right = getWidth() - dp(4);
            badgeRect.set(right - pillW, dp(4), right, dp(23));

            int bg = activeSeries == 0 ? palette.series1Soft : palette.series2Soft;
            int fg = seriesColor(activeSeries);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(bg);
            canvas.drawRoundRect(badgeRect, dp(9.5f), dp(9.5f), paint);

            paint.setColor(fg);
            canvas.drawCircle(badgeRect.left + dp(9), badgeRect.centerY(), dp(2.8f), paint);
            paint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(hzText, badgeRect.left + dp(15.5f), badgeRect.bottom - dp(5.5f), paint);
            paint.setTypeface(Typeface.DEFAULT);
            return;
        }

        // Quiet geometric legend at top-right
        float cursorRight = getWidth() - dp(4);
        float centerY = dp(13.5f);
        for (int s = chart.seriesCount() - 1; s >= 0; s--) {
            String name = chart.seriesName(s);
            boolean active = comparing || s == activeSeries;
            int color = seriesColor(s);
            paint.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            paint.setTextSize(dp(11));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? palette.inkPrimary : palette.inkMuted);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(name, cursorRight, centerY + dp(4), paint);
            float nameW = paint.measureText(name);
            float glyphRight = cursorRight - nameW - dp(5);
            float glyphLeft = glyphRight - dp(14);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.8f));
            paint.setColor(color);
            paint.setPathEffect(s == 0 ? null : legendDash);
            canvas.drawLine(glyphLeft, centerY, glyphRight, centerY, paint);
            paint.setPathEffect(null);

            paint.setStyle(Paint.Style.FILL);
            float midX = (glyphLeft + glyphRight) / 2f;
            float r = dp(2.5f);
            if (s == 0) {
                canvas.drawCircle(midX, centerY, r, paint);
            } else {
                canvas.drawRoundRect(midX - r, centerY - r, midX + r, centerY + r, dp(1), dp(1), paint);
            }
            cursorRight = glyphLeft - dp(12);
        }
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void drawGridAndAxes(Canvas canvas) {
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(dp(11));
        paint.setTextAlign(Paint.Align.RIGHT);

        // Airy horizontal hairlines only (no boxy left vertical wall)
        for (int tick = 0; tick <= 4; tick++) {
            double frac = tick / 4.0;
            float y = yAtRatio(frac);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(tick == 0 ? palette.divider : palette.gridLine);
            canvas.drawLine(plot.left, y, plot.right, y, paint);

            if (chart.yAxis.domain != null) {
                double val = chart.yAxis.domain.min + frac * (chart.yAxis.domain.max - chart.yAxis.domain.min);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.inkMuted);
                canvas.drawText(ChartEngine.formatNumber(val), plot.left - dp(8), y + dp(3.8f), paint);
            }
        }

        // X-axis labels with subtle stone capsule on active point
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(11.5f));
        int nearest = (int) Math.round(cursor);
        for (int i = 0; i < chart.pointCount(); i++) {
            float x = xAtPointIndex(i);
            String label = chart.pointLabel(i);
            if (i == nearest) {
                float w = paint.measureText(label) + dp(14);
                badgeRect.set(x - w / 2f, plot.bottom + dp(6), x + w / 2f, plot.bottom + dp(24));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.surfaceAlt);
                canvas.drawRoundRect(badgeRect, dp(9), dp(9), paint);
                paint.setColor(palette.inkPrimary);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.inkMuted);
                paint.setTypeface(Typeface.DEFAULT);
            }
            canvas.drawText(label, x, plot.bottom + dp(19), paint);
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
        paint.setColor(palette.accent);
        paint.setPathEffect(subtleDash);
        canvas.drawLine(x0, plot.top, x0, plot.bottom, paint);
        canvas.drawLine(x1, plot.top, x1, plot.bottom, paint);
        paint.setPathEffect(null);

        if (highlightBadge != null && !highlightBadge.isEmpty()) {
            paint.setTextSize(dp(10.5f));
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            float textW = paint.measureText(highlightBadge);
            float pillW = textW + dp(14);
            float pillH = dp(19);
            float cx = Math.max(plot.left + pillW / 2f, Math.min(plot.right - pillW / 2f, (x0 + x1) / 2f));
            badgeRect.set(cx - pillW / 2f, plot.top + dp(4), cx + pillW / 2f, plot.top + dp(4) + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(palette.accentSoft);
            canvas.drawRoundRect(badgeRect, dp(9.5f), dp(9.5f), paint);
            paint.setColor(palette.accent);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(highlightBadge, cx, badgeRect.bottom - dp(5), paint);
            paint.setTypeface(Typeface.DEFAULT);
        }
    }

    private void drawAreaFill(Canvas canvas, int seriesIdx) {
        if (areaPaths[seriesIdx].isEmpty()) return;
        int topColor = seriesIdx == 0 ? palette.series1FillTop : palette.series2FillTop;
        int botColor = palette.surface & 0x00FFFFFF;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(
                0, plot.top, 0, plot.bottom,
                topColor, botColor, Shader.TileMode.CLAMP));
        canvas.drawPath(areaPaths[seriesIdx], paint);
        paint.setShader(null);
    }

    private void drawSeries(Canvas canvas, int seriesIdx, boolean active) {
        int color = seriesColor(seriesIdx);
        paint.setColor(color);
        paint.setAlpha(active || comparing ? 255 : 145);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(active ? 3.0f : 2.0f));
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

            // Delicate error range bar for estimated readings
            if (r.quality == ChartContract.Reading.Quality.ESTIMATED
                    && r.bounds != null && chart.yAxis.domain != null) {
                double span = chart.yAxis.domain.max - chart.yAxis.domain.min;
                float yTop = yAtRatio(ChartContract.clamp01((r.bounds.max - chart.yAxis.domain.min) / span));
                float yBot = yAtRatio(ChartContract.clamp01((r.bounds.min - chart.yAxis.domain.min) / span));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.2f));
                paint.setColor(Color.argb(active ? 150 : 90,
                        Color.red(color), Color.green(color), Color.blue(color)));
                canvas.drawLine(x, yTop, x, yBot, paint);
                canvas.drawLine(x - dp(2.8f), yTop, x + dp(2.8f), yTop, paint);
                canvas.drawLine(x - dp(2.8f), yBot, x + dp(2.8f), yBot, paint);
            }

            float radius = dp(active ? 3.9f : 3.0f);
            float halo = radius + dp(1.8f);
            if (r.quality == ChartContract.Reading.Quality.MISSING) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.surface);
                canvas.drawCircle(x, y, halo, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.8f));
                paint.setColor(color);
                canvas.drawCircle(x, y, radius, paint);
            } else {
                // Crisp surface halo separates jewel node from line stroke
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(palette.surface);
                if (seriesIdx == 0) {
                    canvas.drawCircle(x, y, halo, paint);
                } else {
                    canvas.drawRoundRect(x - halo, y - halo, x + halo, y + halo,
                            dp(2.2f), dp(2.2f), paint);
                }

                paint.setColor(color);
                paint.setAlpha(active || comparing ? 255 : 160);
                if (seriesIdx == 0) {
                    canvas.drawCircle(x, y, radius, paint);
                } else {
                    canvas.drawRoundRect(x - radius, y - radius, x + radius, y + radius,
                            dp(1.6f), dp(1.6f), paint);
                }
                paint.setAlpha(255);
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
            paint.setStrokeWidth(dp(1.1f));
            int c = m.type == ChartContract.FeatureMarker.Type.INTERSECTION
                    ? palette.inkSecondary : seriesColor(activeSeries);
            paint.setColor(Color.argb(95, Color.red(c), Color.green(c), Color.blue(c)));
            canvas.drawCircle(x, y, dp(8.2f), paint);
        }
    }

    private void drawCursorAndOverlay(Canvas canvas) {
        float x = xAtPosition(cursor);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(palette.border);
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
                paint.setStrokeWidth(dp(2.0f));
                paint.setColor(palette.inkPrimary);
                paint.setPathEffect(subtleDash);
                canvas.drawLine(cx, y0, cx, y1, paint);
                paint.setPathEffect(null);

                drawCursorDot(canvas, cx, y0, seriesColor(0));
                drawCursorDot(canvas, cx, y1, seriesColor(1));

                ChartContract.Reading r0 = chart.sample(0, idx).reading;
                ChartContract.Reading r1 = chart.sample(1, idx).reading;
                if (r0.hasNumericValue() && r1.hasNumericValue()) {
                    ChartContract.Reading diff = ChartEngine.computeDifference(r0, r1);
                    String label = "相差 " + ChartEngine.formatReading(diff, chart.unitOrEmpty());
                    drawSideTooltip(canvas, label, cx, (y0 + y1) / 2f);
                }
                return;
            }
        }

        double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, cursor);
        if (!Double.isNaN(ratio)) {
            float cy = yAtRatio(ratio);
            int sColor = seriesColor(activeSeries);
            drawCursorDot(canvas, x, cy, sColor);

            String callout = buildSingleCursorLabel(ratio);
            if (callout != null) {
                drawPointedTooltip(canvas, callout, x, cy);
            }
        }
    }

    private String buildSingleCursorLabel(double ratio) {
        int nearest = (int) Math.round(cursor);
        String unit = chart.unitOrEmpty();
        if (Math.abs(cursor - nearest) < 1e-4) {
            ChartContract.Reading r = chart.sample(activeSeries, nearest).reading;
            if (r.hasNumericValue()) {
                return ChartEngine.formatReading(r, unit);
            }
            return Math.round(ratio * 100) + "%";
        }
        double val = ChartEngine.interpolatedValue(chart, activeSeries, cursor);
        if (!Double.isNaN(val)) {
            return "约 " + ChartEngine.formatNumber(val) + unit;
        }
        return Math.round(ratio * 100) + "%";
    }

    /** Draws an inverted dark-ink capsule with a crisp pointer triangle aimed at (dotX, dotY). */
    private void drawPointedTooltip(Canvas canvas, String label, float dotX, float dotY) {
        paint.setTextSize(dp(11.5f));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        float w = paint.measureText(label) + dp(16);
        float h = dp(23);
        float tipH = dp(4.5f);
        float gap = dp(11f);

        boolean placeBelow = (dotY - gap - tipH - h) < plot.top;
        float top = placeBelow ? (dotY + gap + tipH) : (dotY - gap - tipH - h);
        float left = Math.max(plot.left, Math.min(plot.right - w, dotX - w / 2f));
        badgeRect.set(left, top, left + w, top + h);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(palette.tooltipBg);
        canvas.drawRoundRect(badgeRect, dp(8), dp(8), paint);

        float tipX = Math.max(badgeRect.left + dp(9), Math.min(badgeRect.right - dp(9), dotX));
        pointerPath.rewind();
        if (placeBelow) {
            pointerPath.moveTo(tipX - dp(4.5f), badgeRect.top + dp(0.5f));
            pointerPath.lineTo(tipX + dp(4.5f), badgeRect.top + dp(0.5f));
            pointerPath.lineTo(tipX, badgeRect.top - tipH);
        } else {
            pointerPath.moveTo(tipX - dp(4.5f), badgeRect.bottom - dp(0.5f));
            pointerPath.lineTo(tipX + dp(4.5f), badgeRect.bottom - dp(0.5f));
            pointerPath.lineTo(tipX, badgeRect.bottom + tipH);
        }
        pointerPath.close();
        canvas.drawPath(pointerPath, paint);

        paint.setColor(palette.tooltipFg);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(label, badgeRect.centerX(), badgeRect.bottom - dp(6.8f), paint);
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void drawSideTooltip(Canvas canvas, String label, float anchorX, float midY) {
        paint.setTextSize(dp(11.5f));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        float w = paint.measureText(label) + dp(16);
        float h = dp(23);

        float left = anchorX + dp(11);
        if (left + w > plot.right) {
            left = anchorX - dp(11) - w;
        }
        left = Math.max(plot.left, Math.min(plot.right - w, left));
        float cy = Math.max(plot.top + h / 2f + dp(2), Math.min(plot.bottom - h / 2f - dp(2), midY));
        badgeRect.set(left, cy - h / 2f, left + w, cy + h / 2f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(palette.tooltipBg);
        canvas.drawRoundRect(badgeRect, dp(8), dp(8), paint);
        paint.setColor(palette.tooltipFg);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(label, badgeRect.centerX(), badgeRect.bottom - dp(6.8f), paint);
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void drawCursorDot(Canvas canvas, float x, float y, int innerColor) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(38, Color.red(innerColor), Color.green(innerColor), Color.blue(innerColor)));
        canvas.drawCircle(x, y, dp(13f), paint);
        paint.setColor(palette.surface);
        canvas.drawCircle(x, y, dp(7.8f), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.0f));
        paint.setColor(innerColor);
        canvas.drawCircle(x, y, dp(6.2f), paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(x, y, dp(3.4f), paint);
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
                resetFeatureFeedback();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                listener.onTouchExplorationStarted();
                drag(event.getX());
                return true;
            case MotionEvent.ACTION_MOVE:
                int index = event.findPointerIndex(pointer);
                if (index >= 0) drag(event.getX(index));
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
        drag(x);
        finishDragFeedback(true);
    }

    private void drag(float x) {
        double position = ChartEngine.positionForX(chart, x, plot.left, plot.right);
        long nearest = Math.round(position);
        if (Math.abs(x - xAtPointIndex((int) nearest)) <= dp(4f)) {
            position = nearest;
        }
        updateCurveTone(position);
        setCursor(position, false);
        checkFeatureCross(position);
    }

    private void updateCurveTone(double position) {
        double ratio = ChartEngine.interpolatedHeightRatio(chart, activeSeries, position);
        livePitchHz = ChartEngine.frequencyForHeightRatio(ratio);
        if (Double.isNaN(livePitchHz)) {
            if (curveToneStarted) tone.finishTouchTone();
            curveToneStarted = false;
        } else if (curveToneStarted) {
            tone.retune(livePitchHz);
        } else {
            tone.startTone(livePitchHz, activeSeries);
            curveToneStarted = true;
        }
    }

    private void checkFeatureCross(double position) {
        ChartContract.FeatureMarker marker = TurningFeedback.crossed(
                features, feedbackPosition, position, lastFeedbackMarker);
        feedbackPosition = position;
        if (marker == null) return;
        int pulses = TurningFeedback.pulses(marker);
        long now = SystemClock.uptimeMillis();
        if (pulses == 0 && now < turningHapticUntilMs) return;
        lastFeedbackMarker = marker;
        if (pulses > 0) {
            tone.playTurningCue(pulses);
            turningHapticUntilMs = now + TurningFeedback.durationMs(pulses);
        }
        triggerHapticTick(pulses);
        listener.onFeatureDetected(marker);
    }

    private void resetFeatureFeedback() {
        feedbackPosition = Double.NaN;
        lastFeedbackMarker = null;
        turningHapticUntilMs = 0;
    }

    @SuppressWarnings("deprecation")
    private void triggerHapticTick(int cuePulses) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        long pulseMs = TurningFeedback.PULSE_MS;
        long[] doublePulse = cuePulses == 2
                ? new long[]{0, pulseMs, TurningFeedback.GAP_MS, pulseMs} : null;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (doublePulse != null) {
                    VibrationEffect effect = vibrator.hasAmplitudeControl()
                            ? VibrationEffect.createWaveform(doublePulse, new int[]{0, 210, 0, 210}, -1)
                            : VibrationEffect.createWaveform(doublePulse, -1);
                    vibrator.vibrate(effect);
                } else {
                    int amplitude = vibrator.hasAmplitudeControl() ? 210 : VibrationEffect.DEFAULT_AMPLITUDE;
                    vibrator.vibrate(VibrationEffect.createOneShot(pulseMs, amplitude));
                }
            } else if (doublePulse != null) {
                vibrator.vibrate(doublePulse, -1);
            } else {
                vibrator.vibrate(pulseMs);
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
        resetFeatureFeedback();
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
