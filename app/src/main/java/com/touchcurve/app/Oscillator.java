package com.touchcurve.app;

/** Phase-continuous sine oscillator; independent of Android for repeatable tests. */
final class Oscillator {
    private static final double TAU = 2 * Math.PI;
    private static final double PEAK = Short.MAX_VALUE * 0.17;
    private final double radiansPerHz;
    private final double pitchSpeed;
    private final double attackStep;
    private double phase;
    private double hz;
    private double gain;

    Oscillator(int sampleRate) {
        radiansPerHz = TAU / sampleRate;
        pitchSpeed = -Math.expm1(-1.0 / (sampleRate * 0.012));
        attackStep = 1.0 / (sampleRate * 0.009);
    }

    void reset(double firstHz) {
        phase = 0;
        hz = firstHz;
        gain = 0;
    }

    void render(short[] pcm, double targetHz) {
        for (int i = 0; i < pcm.length; i++) {
            hz += (targetHz - hz) * pitchSpeed;
            gain = Math.min(1.0, gain + attackStep);
            pcm[i] = (short) Math.round(Math.sin(phase) * gain * PEAK);
            phase += hz * radiansPerHz;
            if (phase >= TAU) phase -= TAU;
        }
    }
}
