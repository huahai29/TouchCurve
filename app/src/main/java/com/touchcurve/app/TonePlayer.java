package com.touchcurve.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

/** Owns one streaming track for curve exploration and discrete step previews. */
final class TonePlayer implements AutoCloseable {
    private final Object signal = new Object();
    private final Runnable onError;
    private Thread worker;
    private boolean active;
    private boolean closed;
    private long generation;
    private ChartEngine.Sound target;
    private float volume = 1f;
    private long autoStopUptimeMs;

    TonePlayer(Runnable onError) {
        this.onError = onError;
    }

    void playStepBlip(ChartEngine.Sound sound) {
        if (sound == null) return;
        synchronized (signal) {
            if (!closed) startLocked(sound, SystemClock.uptimeMillis() + 160L);
        }
    }

    void playCurve(ChartEngine.Sound sound) {
        synchronized (signal) {
            if (closed) return;
            if (sound == null) {
                stopLocked();
            } else if (active && autoStopUptimeMs == 0L) {
                target = sound;
            } else {
                startLocked(sound, 0L);
            }
        }
    }

    private void startLocked(ChartEngine.Sound sound, long stopAtMs) {
        target = sound;
        autoStopUptimeMs = stopAtMs;
        active = true;
        generation++;
        if (worker == null) {
            worker = new Thread(this::run, "touchcurve-audio");
            worker.start();
        }
        signal.notifyAll();
    }

    void setVolume(float volume) {
        synchronized (signal) {
            this.volume = volume;
        }
    }

    void stopTone() {
        synchronized (signal) {
            stopLocked();
        }
    }

    private void stopLocked() {
        if (!active) return;
        active = false;
        autoStopUptimeMs = 0L;
        generation++;
        signal.notifyAll();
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
            float appliedVolume = 1f;

            while (true) {
                ChartEngine.Sound sound;
                float currentVolume;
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
                    sound = target;
                    currentVolume = volume;
                    currentGeneration = generation;
                }
                if (currentVolume != appliedVolume) {
                    if (track.setVolume(currentVolume) != AudioTrack.SUCCESS) {
                        throw new IllegalStateException("AudioTrack volume");
                    }
                    appliedVolume = currentVolume;
                }
                if (!playing || playingGeneration != currentGeneration) {
                    if (playing) {
                        track.pause();
                        track.flush();
                    }
                    oscillator.reset(sound);
                    offset = pcm.length;
                    track.play();
                    playing = true;
                    playingGeneration = currentGeneration;
                }
                if (offset == pcm.length) {
                    oscillator.render(pcm, sound);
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
