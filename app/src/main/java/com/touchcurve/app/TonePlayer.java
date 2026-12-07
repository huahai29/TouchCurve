package com.touchcurve.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

/** Owns one streaming track on one worker. Supports continuous touch/playback tone and brief step blips. */
final class TonePlayer implements AutoCloseable {
    private final Object signal = new Object();
    private final Runnable onError;
    private Thread worker;
    private boolean active;
    private boolean closed;
    private long generation;
    private double targetHz;
    private int targetTimbre;
    private long autoStopUptimeMs;
    private long turningCueUntilMs;
    private int pendingCuePulses;
    private boolean curveAudible;

    TonePlayer(Runnable onError) {
        this.onError = onError;
    }

    void startTone(double hz) {
        startTone(hz, 0);
    }

    void startTone(double hz, int timbre) {
        startInternal(hz, timbre, 0L);
    }

    /** Plays a subtle 105ms pitch cue when stepping discretely across data points. */
    void playStepBlip(double hz, int timbre) {
        if (Double.isNaN(hz) || hz <= 0) return;
        startInternal(hz, timbre, SystemClock.uptimeMillis() + 105L);
    }

    private void startInternal(double hz, int timbre, long stopAtMs) {
        synchronized (signal) {
            if (closed) return;
            targetHz = hz;
            targetTimbre = timbre;
            autoStopUptimeMs = stopAtMs;
            pendingCuePulses = 0;
            turningCueUntilMs = 0;
            curveAudible = true;
            active = true;
            generation++;
            if (worker == null) {
                worker = new Thread(this::run, "touchcurve-audio");
                worker.start();
            }
            signal.notifyAll();
        }
    }

    void retune(double hz) {
        synchronized (signal) {
            if (active && !closed) targetHz = hz;
        }
    }

    void playTurningCue(int pulses) {
        synchronized (signal) {
            if (!active || closed) return;
            pendingCuePulses = pulses;
            turningCueUntilMs = SystemClock.uptimeMillis() + TurningFeedback.durationMs(pulses) + 40;
        }
    }

    /** Stops the drag tone while allowing a cue at the release point to finish. */
    void finishTouchTone() {
        synchronized (signal) {
            if (active && SystemClock.uptimeMillis() < turningCueUntilMs) {
                curveAudible = false;
                autoStopUptimeMs = turningCueUntilMs;
            } else {
                stopTone();
            }
        }
    }

    void stopTone() {
        synchronized (signal) {
            active = false;
            autoStopUptimeMs = 0L;
            pendingCuePulses = 0;
            turningCueUntilMs = 0;
            generation++;
            signal.notifyAll();
        }
    }

    @Override
    public void close() {
        synchronized (signal) {
            closed = true;
            active = false;
            autoStopUptimeMs = 0L;
            signal.notifyAll();
        }
    }

    private void run() {
        AudioTrack track = null;
        boolean playing = false;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            int sampleRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
            if (sampleRate <= 0) sampleRate = 48000;
            int min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) throw new IllegalStateException("AudioTrack buffer: " + min);

            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(min)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                throw new IllegalStateException("AudioTrack initialization");
            }
            short[] pcm = new short[Math.max(1, sampleRate / 200)];
            Oscillator oscillator = new Oscillator(sampleRate);
            int offset = pcm.length;
            long playingGeneration = -1;

            while (true) {
                double hz;
                int timbre;
                long currentGeneration;
                synchronized (signal) {
                    if (closed) break;
                    if (active && autoStopUptimeMs > 0 && SystemClock.uptimeMillis() >= autoStopUptimeMs) {
                        active = false;
                        autoStopUptimeMs = 0L;
                    }
                    if (!active) {
                        if (playing) {
                            track.pause();
                            track.flush();
                            playing = false;
                        }
                        signal.wait();
                        continue;
                    }
                    hz = targetHz;
                    timbre = targetTimbre;
                    currentGeneration = generation;
                }
                if (!playing || playingGeneration != currentGeneration) {
                    if (playing) {
                        track.pause();
                        track.flush();
                    }
                    oscillator.setTimbre(timbre);
                    oscillator.reset(hz);
                    offset = pcm.length;
                    track.play();
                    playing = true;
                    playingGeneration = currentGeneration;
                }
                if (offset == pcm.length) {
                    oscillator.setTimbre(timbre);
                    boolean soundCurve;
                    int pulses;
                    synchronized (signal) {
                        if (!active || closed || generation != currentGeneration) continue;
                        pulses = pendingCuePulses;
                        pendingCuePulses = 0;
                        soundCurve = curveAudible;
                    }
                    if (pulses > 0) oscillator.startTurningCue(pulses);
                    oscillator.render(pcm, hz, soundCurve);
                    offset = 0;
                }
                synchronized (signal) {
                    if (!active || closed || generation != currentGeneration) continue;
                    int written = track.write(pcm, offset, pcm.length - offset,
                            AudioTrack.WRITE_NON_BLOCKING);
                    if (written < 0) throw new IllegalStateException("AudioTrack write: " + written);
                    offset += written;
                    if (written == 0) signal.wait(2);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            Log.w("TouchCurve", "Cannot play chart tone", e);
            synchronized (signal) {
                active = false;
                if (!closed) onError.run();
            }
        } finally {
            if (track != null) {
                if (playing) {
                    try {
                        track.pause();
                        track.flush();
                    } catch (IllegalStateException ignored) {
                    }
                }
                track.release();
            }
            synchronized (signal) {
                worker = null;
            }
        }
    }
}
