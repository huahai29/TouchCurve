package com.touchcurve.app;

/** Synthesizes legato bamboo flute and xiao phrases on the same pentatonic scale. */
final class Oscillator {
    private static final double TAU = 2 * Math.PI;
    private static final double[] NOTES = {220, 246.94, 329.63, 277.18, 246.94, 220, 277.18, 329.63, 369.99, 329.63, 277.18};
    private final int sampleRate;
    private final double radiansPerHz;
    private final double glide;
    private final double fade;
    private double phase;
    private double vibratoPhase;
    private double hz;
    private double gain;
    private double beat;
    private int note;
    private int noiseState = 65;
    private double breath;
    private double risingMix;
    private double fallingMix;
    private ChartEngine.Direction direction;

    Oscillator(int sampleRate) {
        this.sampleRate = sampleRate;
        radiansPerHz = TAU / sampleRate;
        glide = -Math.expm1(-1.0 / (sampleRate * 0.024));
        fade = -Math.expm1(-1.0 / (sampleRate * 0.017));
    }

    void reset(ChartEngine.Sound sound) {
        phase = 0;
        vibratoPhase = 0;
        hz = NOTES[0];
        gain = 0;
        beat = 0;
        note = 0;
        breath = 0;
        direction = sound.direction;
        risingMix = direction == ChartEngine.Direction.RISING ? 1 : 0;
        fallingMix = direction == ChartEngine.Direction.FALLING ? 1 : 0;
    }

    void render(short[] pcm, ChartEngine.Sound sound) {
        if (sound.direction != direction) {
            direction = sound.direction;
            note = 0;
            beat = 0;
        }
        double rising = direction == ChartEngine.Direction.RISING ? 1 : 0;
        double falling = direction == ChartEngine.Direction.FALLING ? 1 : 0;
        boolean moving = direction != ChartEngine.Direction.FLAT;
        double beatStep = sound.notesPerSecond / sampleRate;
        for (int i = 0; i < pcm.length; i++) {
            hz += ((moving ? NOTES[note] : NOTES[0]) - hz) * glide;
            risingMix += (rising - risingMix) * fade;
            fallingMix += (falling - fallingMix) * fade;
            noiseState ^= noiseState << 13;
            noiseState ^= noiseState >>> 17;
            noiseState ^= noiseState << 5;
            breath += 0.14 * (noiseState / 2147483648.0 - breath);
            double bamboo = 0.80 * Math.sin(2 * phase) + 0.125 * Math.sin(4 * phase)
                    + 0.065 * Math.sin(6 * phase) + 0.055 * breath;
            double base = Math.sin(phase);
            double xiao = 0.85 * base + 0.10 * Math.sin(2 * phase)
                    + 0.05 * Math.sin(3 * phase) + 0.23 * breath;
            double steady = 0.9 * base;
            double sample = risingMix * bamboo + fallingMix * xiao + (1.0 - risingMix - fallingMix) * steady;
            double articulation = moving ? 0.94 + 0.06 * Math.cos(TAU * beat) : 1.0;
            pcm[i] = (short) Math.round(sample * gain * articulation * 1.5 * Short.MAX_VALUE);
            gain += (sound.gain - gain) * fade;
            phase += hz * (1 + 0.003 * Math.sin(vibratoPhase)) * radiansPerHz;
            if (phase >= TAU) phase -= TAU;
            vibratoPhase += 4.6 * radiansPerHz;
            if (vibratoPhase >= TAU) vibratoPhase -= TAU;
            beat += beatStep;
            if (beat >= 1) {
                beat -= 1;
                note = (note + 1) % NOTES.length;
            }
        }
    }
}
