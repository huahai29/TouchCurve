package com.touchcurve.app;

/**
 * Phase-continuous oscillator supporting distinct series timbres
 * (0 = pure sine, 1 = soft octave-harmonic blend); independent of Android for repeatable tests.
 */
final class Oscillator {
    private static final double TAU = 2 * Math.PI;
    private static final double PEAK = Short.MAX_VALUE * 0.17;
    private final double radiansPerHz;
    private final double pitchSpeed;
    private final double attackStep;
    private double phase;
    private double hz;
    private double gain;
    private int timbre;

    Oscillator(int sampleRate) {
        radiansPerHz = TAU / sampleRate;
        pitchSpeed = -Math.expm1(-1.0 / (sampleRate * 0.012));
        attackStep = 1.0 / (sampleRate * 0.009);
    }

    void setTimbre(int timbre) {
        this.timbre = timbre == 1 ? 1 : 0;
    }

    int timbre() {
        return timbre;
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
            double sample = timbre == 1
                    ? (0.80 * Math.sin(phase) + 0.20 * Math.sin(2.0 * phase))
                    : Math.sin(phase);
            pcm[i] = (short) Math.round(sample * gain * PEAK);
            phase += hz * radiansPerHz;
            if (phase >= TAU) phase -= TAU;
        }
    }
}
