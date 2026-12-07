package com.touchcurve.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/** Editorial sparkline thumbnail preview for Chart Library cards. */
final class MiniChartView extends View {
    private final ChartContract.Chart chart;
    private final UiTheme.Palette palette;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path areaPath = new Path();
    private final DashPathEffect dash;

    MiniChartView(Context context, ChartContract.Chart chart, UiTheme.Palette palette) {
        super(context);
        this.chart = chart;
        this.palette = palette;
        this.dash = new DashPathEffect(new float[]{dp(3.5f), dp(2.8f)}, 0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 4 || h <= 4) return;

        paint.setShader(null);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(palette.surfaceAlt);
        canvas.drawRoundRect(0, 0, w, h, dp(14), dp(14), paint);

        if (palette.dark) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(palette.border);
            canvas.drawRoundRect(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f), dp(14), dp(14), paint);
        }

        float left = dp(10);
        float right = w - dp(10);
        float top = dp(10);
        float bottom = h - dp(10);
        if (right <= left || bottom <= top) return;

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(palette.divider);
        float midY = (top + bottom) / 2f;
        canvas.drawLine(left, midY, right, midY, paint);

        for (int s = chart.seriesCount() - 1; s >= 0; s--) {
            int color = s == 0 ? palette.series1 : palette.series2;
            linePath.rewind();
            areaPath.rewind();
            boolean started = false;
            float firstX = 0;
            float lastX = 0;

            for (int p = 0; p < chart.pointCount(); p++) {
                double hr = chart.heightRatio(s, p);
                if (Double.isNaN(hr)) continue;
                float x = left + (float) (chart.xAxis.points.get(p).xRatio * (right - left));
                float y = bottom - (float) (ChartContract.clamp01(hr) * (bottom - top));
                if (!started) {
                    linePath.moveTo(x, y);
                    areaPath.moveTo(x, bottom);
                    areaPath.lineTo(x, y);
                    firstX = x;
                    started = true;
                } else {
                    linePath.lineTo(x, y);
                    areaPath.lineTo(x, y);
                }
                lastX = x;
            }

            if (s == 0 && started && lastX > firstX) {
                areaPath.lineTo(lastX, bottom);
                areaPath.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new LinearGradient(
                        0, top, 0, bottom,
                        palette.series1FillTop, palette.surfaceAlt & 0x00FFFFFF, Shader.TileMode.CLAMP));
                canvas.drawPath(areaPath, paint);
                paint.setShader(null);
            }

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(s == 0 ? 2.1f : 1.7f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            paint.setPathEffect(s == 0 ? null : dash);
            canvas.drawPath(linePath, paint);
            paint.setPathEffect(null);

            for (int p = 0; p < chart.pointCount(); p++) {
                double hr = chart.heightRatio(s, p);
                if (Double.isNaN(hr)) continue;
                ChartContract.Reading r = chart.sample(s, p).reading;
                boolean isEndpoint = p == 0 || p == chart.pointCount() - 1;
                if (!r.hasNumericValue()) {
                    float x = left + (float) (chart.xAxis.points.get(p).xRatio * (right - left));
                    float y = bottom - (float) (ChartContract.clamp01(hr) * (bottom - top));
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(palette.surfaceAlt);
                    canvas.drawCircle(x, y, dp(2.4f), paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1.3f));
                    paint.setColor(color);
                    canvas.drawCircle(x, y, dp(2.1f), paint);
                } else if (isEndpoint) {
                    float x = left + (float) (chart.xAxis.points.get(p).xRatio * (right - left));
                    float y = bottom - (float) (ChartContract.clamp01(hr) * (bottom - top));
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(palette.surfaceAlt);
                    canvas.drawCircle(x, y, dp(3.1f), paint);
                    paint.setColor(color);
                    canvas.drawCircle(x, y, dp(2.1f), paint);
                }
            }
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
