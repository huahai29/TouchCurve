package com.touchcurve.app;

final class Curve {
    final String name;
    private final double[] values;

    Curve(String name, double... values) {
        this.name = name;
        this.values = values.clone();
    }

    int size() { return values.length; }
    double point(int index) { return values[index]; }

    double value(double position) {
        position = Math.max(0, Math.min(size() - 1, position));
        int start = (int) position;
        return start == size() - 1 ? values[start]
                : values[start] + (position - start) * (values[start + 1] - values[start]);
    }
}
