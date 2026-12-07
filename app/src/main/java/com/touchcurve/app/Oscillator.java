package com.touchcurve.app;

/**
 * Phase-continuous oscillator supporting distinct series timbres
 * (0 = pure sine, 1 = soft octave-harmonic blend); independent of Android for repeatable tests.
 */
final class Oscillator {
    private static final double TAU = 2 * Math.PI;
    private static final double PEAK = Short.MAX_VALUE * 0.11;
    private static final double CUE_PEAK = Short.MAX_VALUE * 0.09;
    private final int sampleRate;
    private final double radiansPerHz;
    private final double pitchSpeed;
    private final double attackStep;
    private final int cuePulseFrames;
    private final int cuePeriodFrames;
    private double phase;
    private double hz;
    private double gain;
    private double curveLevel = 1.0;
    private int timbre;
    private int cueFrame;
    private int cueFrames;

    Oscillator(int sampleRate) {
        this.sampleRate = sampleRate;
        radiansPerHz = TAU / sampleRate;
        pitchSpeed = -Math.expm1(-1.0 / (sampleRate * 0.018));
        attackStep = 1.0 / (sampleRate * 0.024);
        cuePulseFrames = sampleRate * TurningFeedback.PULSE_MS / 1000;
        cuePeriodFrames = sampleRate * (TurningFeedback.PULSE_MS + TurningFeedback.GAP_MS) / 1000;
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
        curveLevel = 1.0;
        cueFrame = cueFrames = 0;
    }

    void startTurningCue(int pulses) {
        cueFrame = 0;
        cueFrames = (pulses - 1) * cuePeriodFrames + cuePulseFrames;
    }

    void render(short[] pcm, double targetHz) {
        render(pcm, targetHz, true);
    }

    void render(short[] pcm, double targetHz, boolean curveAudible) {
        for (int i = 0; i < pcm.length; i++) {
            hz += (targetHz - hz) * pitchSpeed;
            gain = Math.min(1.0, gain + attackStep);
            boolean cuePlaying = cueFrame < cueFrames;
            double level = curveAudible ? (cuePlaying ? 0.35 : 1.0) : 0.0;
            curveLevel += (level - curveLevel) * pitchSpeed;
            double sample = timbre == 1
                    ? (0.88 * Math.sin(phase) + 0.12 * Math.sin(2.0 * phase))
                    : Math.sin(phase);
            double envelope = gain * gain * (3 - 2 * gain);
            double cue = cuePlaying ? turningSample(cueFrame++ % cuePeriodFrames) : 0;
            pcm[i] = (short) Math.round(sample * envelope * curveLevel * PEAK + cue * CUE_PEAK);
            phase += hz * radiansPerHz;
            if (phase >= TAU) phase -= TAU;
        }
    }

    private double turningSample(int frame) {
        if (frame >= cuePulseFrames) return 0;
        double seconds = (double) frame / sampleRate;
        double progress = (double) frame / cuePulseFrames;
        double envelope = Math.min(1.0, seconds / 0.004) * (1 - progress) * (1 - progress);
        // A brief damped knock, separate from the sustained curve tone.
        return envelope * (0.75 * Math.sin(TAU * 365 * seconds)
                + 0.25 * Math.sin(TAU * 570 * seconds));
    }
}
