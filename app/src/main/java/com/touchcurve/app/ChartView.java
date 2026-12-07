package com.touchcurve.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

final class ChartView extends View {
    interface OnCursor { void changed(boolean discrete); }

    private static final int[] LINE_COLORS = {0xff00695c, 0xff713785};
    private static final int ACCENT = 0xffa44112;
    private static final int GRID = 0xffc7d3d4;

    private final ChartData data;
    private final TonePlayer tone;
    private final OnCursor onCursor;
    private final Runnable onTouchStart;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] lines = {new Path(), new Path()};
    private final RectF plot = new RectF();
    private final DashPathEffect dash;
    private int series;
    private double cursor;
    private int pointer = MotionEvent.INVALID_POINTER_ID;

    ChartView(Context context, ChartData data, TonePlayer tone, OnCursor onCursor,
              Runnable onTouchStart) {
        super(context);
        this.data = data;
        this.tone = tone;
        this.onCursor = onCursor;
        this.onTouchStart = onTouchStart;
        dash = new DashPathEffect(new float[]{dp(7), dp(5)}, 0);
        setContentDescription(context.getString(R.string.graph_name));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(true);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        float inset = Math.min(dp(42), w / 4f);
        plot.set(inset, dp(18), Math.max(inset + 1, w - dp(25)), h - dp(34));
        for (int seriesIndex = 0; seriesIndex < lines.length; seriesIndex++) {
            Path path = lines[seriesIndex];
            Curve curve = data.series(seriesIndex);
            path.rewind();
            path.moveTo(xAt(0), yAt(curve.point(0)));
            for (int index = 1; index < data.size(); index++) {
                path.lineTo(xAt(index), yAt(curve.point(index)));
            }
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(14), dp(14), paint);

        paint.setTypeface(Typeface.DEFAULT);
        // The same labels are available through the scalable readout and TalkBack.
        paint.setTextSize(dp(13));
        paint.setStrokeWidth(dp(1));
        paint.setTextAlign(Paint.Align.RIGHT);
        for (int tick = 0; tick <= 4; tick++) {
            double value = data.minimum + tick * (data.maximum - data.minimum) / 4;
            float y = yAt(value);
            paint.setColor(GRID);
            canvas.drawLine(plot.left, y, plot.right, y, paint);
            paint.setColor(MainActivity.INK);
            canvas.drawText(Integer.toString((int) value), plot.left - dp(6), y + dp(4), paint);
        }
        canvas.drawLine(plot.left, plot.top, plot.left, plot.bottom, paint);
        canvas.drawLine(plot.left, plot.bottom, plot.right, plot.bottom, paint);
        paint.setTextAlign(Paint.Align.CENTER);
        for (int index = 0; index < data.size(); index++) {
            canvas.drawText(data.label(index), xAt(index), plot.bottom + dp(20), paint);
        }

        float x = xAt(cursor);
        paint.setColor(ACCENT);
        paint.setStrokeWidth(dp(1.5f));
        canvas.drawLine(x, plot.top, x, plot.bottom, paint);
        drawSeries(canvas, 1 - series, false);
        drawSeries(canvas, series, true);
        float y = yAt(data.series(series).value(cursor));
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, dp(8), paint);
        paint.setColor(ACCENT);
        canvas.drawCircle(x, y, dp(5), paint);
    }

    private void drawSeries(Canvas canvas, int index, boolean active) {
        paint.setColor(LINE_COLORS[index]);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(active ? 3.5f : 2.5f));
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setPathEffect(index == 0 ? null : dash);
        canvas.drawPath(lines[index], paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        for (int point = 0; point < data.size(); point++) {
            float x = xAt(point), y = yAt(data.series(index).point(point));
            float radius = dp(3.5f);
            if (index == 0) canvas.drawCircle(x, y, radius, paint);
            else canvas.drawRect(x - radius, y - radius, x + radius, y + radius, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!plot.contains(event.getX(), event.getY())) return false;
                pointer = event.getPointerId(0);
                getParent().requestDisallowInterceptTouchEvent(true);
                onTouchStart.run();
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
                int finalIndex = event.findPointerIndex(pointer);
                if (finalIndex >= 0) finishDrag(event.getX(finalIndex));
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelExploration();
                return true;
            default:
                return true;
        }
    }

    private void finishDrag(float x) {
        drag(x, false);
        cancelExploration();
    }

    void cancelExploration() {
        pointer = MotionEvent.INVALID_POINTER_ID;
        tone.stopTone();
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    @Override protected void onDetachedFromWindow() {
        cancelExploration();
        super.onDetachedFromWindow();
    }

    private void drag(float x, boolean start) {
        double position = data.position(x, plot.left, plot.right);
        long nearest = Math.round(position);
        if (Math.abs(x - xAt(nearest)) <= dp(0.55f)) position = nearest;
        setCursor(position, false);
        double hz = data.frequency(data.series(series).value(cursor));
        if (start) tone.startTone(hz);
        else tone.retune(hz);
    }

    double cursor() { return cursor; }
    int series() { return series; }

    void setSeries(int index) {
        series = index;
        invalidate();
    }

    void setCursor(double position, boolean discrete) {
        cursor = Math.max(0, Math.min(data.size() - 1, position));
        invalidate();
        onCursor.changed(discrete);
    }

    boolean canStep(int direction) {
        return stepTarget(direction) >= 0 && stepTarget(direction) < data.size();
    }

    boolean step(int direction) {
        if (pointer != MotionEvent.INVALID_POINTER_ID || !canStep(direction)) return false;
        setCursor(stepTarget(direction), true);
        return true;
    }

    private int stepTarget(int direction) {
        return direction > 0 ? (int) Math.floor(cursor) + 1 : (int) Math.ceil(cursor) - 1;
    }

    private float xAt(double position) {
        return plot.left + (float) (position * plot.width() / (data.size() - 1));
    }

    private float yAt(double value) {
        return plot.bottom - (float) (data.fraction(value) * plot.height());
    }

    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo node) {
        super.onInitializeAccessibilityNodeInfo(node);
        node.setClassName("android.widget.SeekBar");
        node.setScrollable(true);
        if (canStep(1)) node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        if (canStep(-1)) node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        int index = (int) Math.round(cursor);
        node.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 1, data.size(), index + 1));
        String state = getContext().getString(R.string.graph_state, data.series(series).name,
                data.label(index));
        if (android.os.Build.VERSION.SDK_INT >= 30) node.setStateDescription(state);
        else node.setContentDescription(getContentDescription() + " " + state);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1);
        return super.performAccessibilityAction(action, args);
    }

    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT && step(1)) return true;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && step(-1)) return true;
        return super.onKeyDown(code, event);
    }
}
