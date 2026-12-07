package com.touchcurve.app;

import java.util.Arrays;

final class ChartData {
    static final ChartData DEMO = new ChartData(
            new String[]{"一月", "二月", "三月", "四月", "五月"}, 0, 100, "分",
            new Curve("甲组", 20, 40, 70, 35, 55),
            new Curve("乙组", 29, 48, 64, 63, 60));

    final double minimum;
    final double maximum;
    final String unit;
    private final String[] labels;
    private final Curve[] series;

    ChartData(String[] labels, double minimum, double maximum, String unit, Curve first, Curve second) {
        if (labels.length < 2 || !(minimum < maximum)
                || first.size() != labels.length || second.size() != labels.length) {
            throw new IllegalArgumentException("Expected aligned series on a shared axis");
        }
        this.labels = labels.clone();
        this.series = new Curve[]{first, second};
        this.minimum = minimum;
        this.maximum = maximum;
        this.unit = unit;
    }

    int size() { return labels.length; }
    String label(int index) { return labels[index]; }
    Curve series(int index) { return series[index]; }

    double position(double x, double left, double right) {
        if (right <= left) return 0;
        return Math.max(0, Math.min(size() - 1, (x - left) / (right - left) * (size() - 1)));
    }

    double fraction(double value) { return (value - minimum) / (maximum - minimum); }
    double frequency(double value) { return 200 + fraction(value) * 600; }

    double gap(int index) {
        return Math.abs(series[0].point(index) - series[1].point(index));
    }

    int[] largestGapPoints() {
        double largest = -1;
        int[] points = new int[size()];
        int count = 0;
        for (int index = 0; index < size(); index++) {
            double gap = gap(index);
            if (gap > largest) {
                largest = gap;
                count = 0;
            }
            if (Double.compare(gap, largest) == 0) points[count++] = index;
        }
        return Arrays.copyOf(points, count);
    }
}
