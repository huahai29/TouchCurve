package com.touchcurve.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Timing and crossing rules shared by drag, playback and the feedback cues. */
final class TurningFeedback {
    static final int PULSE_MS = 42;
    static final int GAP_MS = 58;
    static final int HOLD_MS = 200;
    private static final double TOUCH_RADIUS = 0.08;
    private static final double LEAVE_RADIUS = 0.12;

    private TurningFeedback() {}

    static int pulses(ChartContract.FeatureMarker marker) {
        switch (marker.type) {
            case PEAK: return 1;
            case VALLEY: return 2;
            default: return 0;
        }
    }

    static int durationMs(int pulses) {
        return pulses * PULSE_MS + (pulses - 1) * GAP_MS;
    }

    static ChartContract.FeatureMarker crossed(List<ChartContract.FeatureMarker> markers,
                                               double previous, double position,
                                               ChartContract.FeatureMarker last) {
        ChartContract.FeatureMarker selected = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (ChartContract.FeatureMarker marker : markers) {
            if (marker == last && Math.abs(previous - marker.position) < LEAVE_RADIUS) continue;
            double distance = Math.abs(position - marker.position);
            boolean crossed = Double.isNaN(previous) ? distance <= TOUCH_RADIUS
                    : (previous < marker.position && marker.position <= position)
                    || (previous > marker.position && marker.position >= position);
            if (!crossed) continue;
            // When one movement sample crosses several points, favor a turning point over an intersection.
            boolean turning = pulses(marker) > 0;
            if (selected == null || (turning && pulses(selected) == 0)
                    || (turning == (pulses(selected) > 0) && distance < nearest)) {
                selected = marker;
                nearest = distance;
            }
        }
        return selected;
    }

    static final class Playback {
        private final double start;
        private final double end;
        private final double msPerPoint;
        private final List<Double> holds = new ArrayList<>();

        Playback(int start, int end, long travelMs, List<ChartContract.FeatureMarker> markers) {
            this.start = start;
            this.end = end;
            this.msPerPoint = (double) travelMs / (end - start);
            for (ChartContract.FeatureMarker marker : markers) {
                if (pulses(marker) > 0 && marker.position >= start && marker.position <= end
                        && !holds.contains(marker.position)) holds.add(marker.position);
            }
            Collections.sort(holds);
        }

        long durationMs() {
            return Math.round((end - start) * msPerPoint) + (long) holds.size() * HOLD_MS;
        }

        double positionAt(double elapsedMs) {
            double travelMs = elapsedMs;
            for (double hold : holds) {
                double arrivalMs = (hold - start) * msPerPoint;
                if (travelMs < arrivalMs) break;
                if (travelMs < arrivalMs + HOLD_MS) return hold;
                travelMs -= HOLD_MS;
            }
            return Math.max(start, Math.min(end, start + travelMs / msPerPoint));
        }
    }
}
