package com.touchcurve.app;

public final class CoreTests {
    private static final int RATE = 48000;

    public static void main(String[] args) {
        ChartData data = ChartData.DEMO;
        Curve first = data.series(0);
        double[] values = {20, 40, 70, 35, 55};
        double[] pitches = {320, 440, 620, 410, 530};
        String[] labels = {"一月", "二月", "三月", "四月", "五月"};
        for (int i = 0; i < values.length; i++) {
            double pos = data.position(10 + 100 * i, 10, 410);
            equal(i, pos);
            equal(values[i], first.value(pos));
            equal(pitches[i], data.frequency(first.value(pos)));
            check(data.label(i).equals(labels[i]), "point label " + i);
        }
        equal(0, data.position(-100, 10, 410));
        equal(4, data.position(900, 10, 410));
        equal(0, data.position(400, 10, 10));
        double mid = data.position(160, 10, 410);
        equal(1.5, mid);
        equal(55, first.value(mid));
        equal(52.5, first.value(2.5));
        for (int i = 0; i < 4; i++) {
            double a = first.value(i + 0.25), b = first.value(i + 0.75);
            check(i == 2 ? a > b : a < b, "slope " + i);
        }

        Curve second = data.series(1);
        equal(63, second.point(3));
        equal(28, data.gap(3));
        equal(6, data.gap(2));
        check(java.util.Arrays.equals(new int[]{3}, data.largestGapPoints()), "April has the largest gap");
        equal(data.frequency(40), data.frequency(first.point(1)));
        ChartData tied = new ChartData(new String[]{"A", "B", "C"}, -10, 10, "分",
                new Curve("first", -4, 0, 6), new Curve("second", 0, 0, 2));
        check(java.util.Arrays.equals(new int[]{0, 2}, tied.largestGapPoints()), "ties keep both points");
        equal(200, tied.frequency(-10));
        equal(500, tied.frequency(0));
        equal(800, tied.frequency(10));

        Oscillator osc = new Oscillator(RATE);
        short[] oneSecond = new short[RATE];
        short[] change = new short[RATE];
        osc.reset(320);
        osc.render(oneSecond, 320);
        check(oneSecond[0] == 0, "attack begins at silence");
        equal(320, measuredHz(oneSecond, 24000, 48000));
        osc.render(change, 620);
        check(Math.abs(change[0] - oneSecond[RATE-1]) < 600,
                "retune preserves waveform phase");
        check(measuredHz(change, 480, 1440) < 620, "pitch does not instantly jump");
        equal(620, measuredHz(change, 24000, 48000));
        for (short s : change) check(Math.abs((int) s) < 5600, "safe digital amplitude");
        osc.reset(410);
        osc.render(oneSecond, 410);
        check(oneSecond[0] == 0, "new tone begins at silence");
        equal(410, measuredHz(oneSecond, 24000, 48000));
        System.out.println("PASS: endpoints, all labels, midpoint, clamping, slopes, "
                + "frequency mapping, comparison, ties, PCM pitch, phase continuity, smoothing, gain.");
    }

    private static double measuredHz(short[] wave, int start, int end) {
        int rises = 0;
        for (int i = start; i < end; i++) {
            if (wave[i - 1] < 0 && wave[i] >= 0) rises++;
        }
        return rises * (double) RATE / (end - start);
    }
    private static void equal(double expected, double got) {
        check(Math.abs(expected - got) < 1e-8, "expected " + expected + ", got " + got);
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
