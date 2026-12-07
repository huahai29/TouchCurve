package com.touchcurve.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Pure-Java local calculation engine, sonification math, feature detector, and summary generator. */
final class ChartEngine {
    private static final double EPS = 1e-9;

    private ChartEngine() {}

    static double positionForX(ChartContract.Chart chart, double x, double left, double right) {
        if (right <= left) return 0.0;
        double ratio = ChartContract.clamp01((x - left) / (right - left));
        List<ChartContract.Point> points = chart.xAxis.points;
        int n = points.size();
        if (ratio <= points.get(0).xRatio) return 0.0;
        if (ratio >= points.get(n - 1).xRatio) return n - 1.0;
        for (int i = 0; i < n - 1; i++) {
            double r0 = points.get(i).xRatio;
            double r1 = points.get(i + 1).xRatio;
            if (ratio <= r1 + EPS) {
                double span = r1 - r0;
                if (span <= EPS) return i;
                return i + ChartContract.clamp01((ratio - r0) / span);
            }
        }
        return n - 1.0;
    }

    static double xRatioAtPosition(ChartContract.Chart chart, double position) {
        List<ChartContract.Point> points = chart.xAxis.points;
        int n = points.size();
        double clamped = Math.max(0.0, Math.min(n - 1.0, position));
        int left = (int) Math.floor(clamped);
        if (left >= n - 1) return points.get(n - 1).xRatio;
        double frac = clamped - left;
        double r0 = points.get(left).xRatio;
        double r1 = points.get(left + 1).xRatio;
        return r0 + frac * (r1 - r0);
    }

    static double interpolatedHeightRatio(ChartContract.Chart chart, int seriesIndex, double position) {
        int n = chart.pointCount();
        double clamped = Math.max(0.0, Math.min(n - 1.0, position));
        int left = (int) Math.floor(clamped);
        if (left >= n - 1) return chart.heightRatio(seriesIndex, n - 1);
        double frac = clamped - left;
        if (frac <= EPS) return chart.heightRatio(seriesIndex, left);
        if (1.0 - frac <= EPS) return chart.heightRatio(seriesIndex, left + 1);
        double h0 = chart.heightRatio(seriesIndex, left);
        double h1 = chart.heightRatio(seriesIndex, left + 1);
        if (Double.isNaN(h0) || Double.isNaN(h1)) return Double.NaN;
        return h0 + frac * (h1 - h0);
    }

    static double interpolatedValue(ChartContract.Chart chart, int seriesIndex, double position) {
        int n = chart.pointCount();
        double clamped = Math.max(0.0, Math.min(n - 1.0, position));
        int left = (int) Math.floor(clamped);
        if (left >= n - 1) {
            ChartContract.Reading r = chart.sample(seriesIndex, n - 1).reading;
            return r.hasNumericValue() ? r.value : Double.NaN;
        }
        double frac = clamped - left;
        ChartContract.Reading r0 = chart.sample(seriesIndex, left).reading;
        ChartContract.Reading r1 = chart.sample(seriesIndex, left + 1).reading;
        if (frac <= EPS) return r0.hasNumericValue() ? r0.value : Double.NaN;
        if (1.0 - frac <= EPS) return r1.hasNumericValue() ? r1.value : Double.NaN;
        if (!r0.hasNumericValue() || !r1.hasNumericValue()) return Double.NaN;
        return r0.value + frac * (r1.value - r0.value);
    }

    enum Direction { RISING, FALLING, FLAT }

    static final class Sound {
        final Direction direction;
        final double gain;
        final double notesPerSecond;

        Sound(Direction direction, double gain, double notesPerSecond) {
            this.direction = direction;
            this.gain = gain;
            this.notesPerSecond = notesPerSecond;
        }
    }

    static Sound curveSound(ChartContract.Chart chart, int series, double position, boolean incoming) {
        double height = interpolatedHeightRatio(chart, series, position);
        if (Double.isNaN(height)) return null;
        int intervals = chart.pointCount() - 1;
        double slope = 0;
        if (intervals > 0) {
            // At a sampled point, use the upcoming segment unless the read moves into that point.
            int left = incoming ? (int) Math.ceil(position) - 1 : (int) Math.floor(position);
            left = Math.max(0, Math.min(intervals - 1, left));
            double width = chart.xAxis.points.get(left + 1).xRatio - chart.xAxis.points.get(left).xRatio;
            double change = chart.heightRatio(series, left + 1) - chart.heightRatio(series, left);
            if (width > EPS && !Double.isNaN(change)) slope = change / (width * intervals);
        }
        Direction direction = slope > EPS ? Direction.RISING : slope < -EPS ? Direction.FALLING : Direction.FLAT;
        double pace = 1.15 + 3.1 * Math.pow(Math.min(1.0, Math.abs(slope) / 0.35), 0.8);
        return new Sound(direction, 0.16 * Math.pow(10.0, (-22 + 22 * height) / 20), pace);
    }

    static boolean[] turningPoints(ChartContract.Chart chart, int series) {
        boolean[] turns = new boolean[chart.pointCount()];
        int previousDirection = 0;
        double previousHeight = chart.heightRatio(series, 0);
        for (int point = 1; point < turns.length; point++) {
            double height = chart.heightRatio(series, point);
            double change = height - previousHeight;
            previousHeight = height;
            if (Double.isNaN(change)) {
                previousDirection = 0;
            } else if (Math.abs(change) > EPS) {
                int direction = change > 0 ? 1 : -1;
                turns[point - 1] = previousDirection == -direction;
                previousDirection = direction;
            }
        }
        return turns;
    }

    static int crossedTurn(boolean[] turns, double from, double to) {
        if (to > from) {
            for (int point = (int) Math.floor(from) + 1; point <= to && point < turns.length; point++) {
                if (turns[point]) return point;
            }
        } else if (to < from) {
            for (int point = (int) Math.ceil(from) - 1; point >= to && point >= 0; point--) {
                if (turns[point]) return point;
            }
        }
        return -1;
    }

    static String formatNumber(double value) {
        double rounded = Math.rint(value);
        if (Math.abs(value - rounded) < 1e-6) {
            return Long.toString((long) rounded);
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    static String formatReading(ChartContract.Reading reading, String unit) {
        String u = unit == null ? "" : unit;
        if (reading.quality == ChartContract.Reading.Quality.MISSING) {
            return "数值缺失（" + reading.reason + "）";
        }
        String prefix = reading.quality == ChartContract.Reading.Quality.ESTIMATED ? "约 " : "";
        return prefix + formatNumber(reading.value) + u;
    }

    /** Detects reliable local peaks, valleys, and two-series intersections using heightRatio. */
    static List<ChartContract.FeatureMarker> detectFeatures(ChartContract.Chart chart, int activeSeriesIndex) {
        List<ChartContract.FeatureMarker> markers = new ArrayList<>();
        int n = chart.pointCount();
        for (int i = 1; i < n - 1; i++) {
            double prev = chart.heightRatio(activeSeriesIndex, i - 1);
            double curr = chart.heightRatio(activeSeriesIndex, i);
            double next = chart.heightRatio(activeSeriesIndex, i + 1);
            if (Double.isNaN(prev) || Double.isNaN(curr) || Double.isNaN(next)) continue;
            if (curr > prev + 0.02 && curr > next + 0.02) {
                markers.add(new ChartContract.FeatureMarker(
                        ChartContract.FeatureMarker.Type.PEAK,
                        i,
                        chart.xAxis.points.get(i).xRatio,
                        chart.pointLabel(i) + " " + ChartContract.FeatureMarker.Type.PEAK.label
                ));
            } else if (curr < prev - 0.02 && curr < next - 0.02) {
                markers.add(new ChartContract.FeatureMarker(
                        ChartContract.FeatureMarker.Type.VALLEY,
                        i,
                        chart.xAxis.points.get(i).xRatio,
                        chart.pointLabel(i) + " " + ChartContract.FeatureMarker.Type.VALLEY.label
                ));
            }
        }
        if (chart.seriesCount() == 2) {
            for (int i = 0; i < n; i++) {
                double d0 = chart.heightRatio(0, i) - chart.heightRatio(1, i);
                if (Double.isNaN(d0)) continue;
                if (Math.abs(d0) <= 0.005) {
                    markers.add(new ChartContract.FeatureMarker(
                            ChartContract.FeatureMarker.Type.INTERSECTION,
                            i,
                            chart.xAxis.points.get(i).xRatio,
                            chart.pointLabel(i) + " 两线交点"
                    ));
                    continue;
                }
                if (i < n - 1) {
                    double d1 = chart.heightRatio(0, i + 1) - chart.heightRatio(1, i + 1);
                    if (!Double.isNaN(d1) && ((d0 < 0 && d1 > 0) || (d0 > 0 && d1 < 0))) {
                        double t = Math.abs(d0) / (Math.abs(d0) + Math.abs(d1));
                        double pos = i + t;
                        markers.add(new ChartContract.FeatureMarker(
                                ChartContract.FeatureMarker.Type.INTERSECTION,
                                pos,
                                xRatioAtPosition(chart, pos),
                                chart.pointLabel(i) + "至" + chart.pointLabel(i + 1) + "之间 两线交点"
                        ));
                    }
                }
            }
        }
        return markers;
    }

    static ChartContract.Finding execute(ChartContract.Chart chart, ChartContract.Operation op, String factId) {
        switch (op.op) {
            case LOOKUP:
                return executeLookup(chart, op, factId);
            case COMPARE:
                return executeCompare(chart, op, factId);
            case MAXIMUM:
                return executeMaximum(chart, op, factId);
            case MAX_GAP:
                return executeMaxGap(chart, op, factId);
            case DECLINE:
                return executeDecline(chart, op, factId);
            default:
                throw new IllegalArgumentException("Unsupported op: " + op.op);
        }
    }

    static List<ChartContract.Finding> summarize(ChartContract.Chart chart) {
        List<ChartContract.Finding> findings = new ArrayList<>();
        int n = chart.pointCount();
        String s0Id = chart.series.get(0).seriesId;
        String title = chart.title != null ? chart.title : "当前折线图";
        String unit = chart.unitOrEmpty();

        StringBuilder overview = new StringBuilder();
        overview.append("这是「").append(title).append("」，共 ").append(n).append(" 个横轴点（从")
                .append(chart.pointLabel(0)).append("到").append(chart.pointLabel(n - 1)).append("），包含");
        if (chart.seriesCount() == 1) {
            overview.append("「").append(chart.seriesName(0)).append("」1 条曲线。");
        } else {
            overview.append("「").append(chart.seriesName(0)).append("」和「").append(chart.seriesName(1)).append("」2 条曲线。");
        }

        List<ChartContract.Evidence> overviewEvidence = new ArrayList<>();
        for (int s = 0; s < chart.seriesCount(); s++) {
            ChartContract.Reading start = chart.sample(s, 0).reading;
            ChartContract.Reading end = chart.sample(s, n - 1).reading;
            overviewEvidence.add(new ChartContract.Evidence(chart.xAxis.points.get(0).pointId, chart.series.get(s).seriesId, start));
            overviewEvidence.add(new ChartContract.Evidence(chart.xAxis.points.get(n - 1).pointId, chart.series.get(s).seriesId, end));
            if (start.hasNumericValue() && end.hasNumericValue()) {
                double delta = end.value - start.value;
                String trendWord = Math.abs(delta) < EPS ? "持平" : (delta > 0 ? "总体上升" : "总体下降");
                overview.append(chart.seriesName(s)).append("从").append(chart.pointLabel(0))
                        .append("的").append(formatReading(start, unit)).append("变化到")
                        .append(chart.pointLabel(n - 1)).append("的").append(formatReading(end, unit))
                        .append("，").append(trendWord).append("。");
            }
        }
        ChartContract.DataQualityTag qTag = chart.dataQualityTag();
        if (qTag == ChartContract.DataQualityTag.ESTIMATED) {
            overview.append("注：部分数值为图像估读（含“约”字）。");
        } else if (qTag == ChartContract.DataQualityTag.TREND_ONLY) {
            overview.append("注：部分刻度缺失，仍可听整体走势，但部分位置无法读出具体数值。");
        }
        findings.add(new ChartContract.Finding(
                "summary-overview",
                ChartContract.Finding.Status.OK,
                overview.toString(),
                Collections.singletonList(ChartContract.Anchor.range(
                        chart.xAxis.points.get(0).pointId,
                        chart.xAxis.points.get(n - 1).pointId,
                        allSeriesIds(chart)
                )),
                overviewEvidence,
                null
        ));

        ChartContract.Finding maxFinding = execute(chart, ChartContract.Operation.maximum(s0Id, null), "summary-max");
        findings.add(maxFinding);

        ChartContract.Finding declineFinding = execute(chart, ChartContract.Operation.decline(s0Id, null), "summary-decline");
        if (!declineFinding.anchors.isEmpty() || declineFinding.status != ChartContract.Finding.Status.OK) {
            findings.add(declineFinding);
        }

        if (chart.seriesCount() == 2) {
            String s1Id = chart.series.get(1).seriesId;
            findings.add(execute(chart, ChartContract.Operation.maxGap(s0Id, s1Id, null), "summary-max-gap"));
        }
        return findings;
    }

    private static ChartContract.Finding executeLookup(ChartContract.Chart chart, ChartContract.Operation op, String factId) {
        int sIdx = requireSeriesIndex(chart, op.seriesId);
        int pIdx = requirePointIndex(chart, op.pointId);
        ChartContract.Reading r = chart.sample(sIdx, pIdx).reading;
        List<ChartContract.Evidence> evidence = Collections.singletonList(
                new ChartContract.Evidence(op.pointId, op.seriesId, r)
        );
        if (!r.hasNumericValue()) {
            String text = chart.pointLabel(pIdx) + "，" + chart.seriesName(sIdx)
                    + "无法读出具体数值：" + r.reason + "。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.INSUFFICIENT,
                    text, Collections.emptyList(), evidence, null);
        }
        String text = chart.pointLabel(pIdx) + "，" + chart.seriesName(sIdx) + " "
                + formatReading(r, chart.unitOrEmpty()) + "。";
        ChartContract.Anchor anchor = ChartContract.Anchor.point(op.pointId, Collections.singletonList(op.seriesId));
        return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK, text,
                Collections.singletonList(anchor), evidence, null);
    }

    private static ChartContract.Finding executeCompare(ChartContract.Chart chart, ChartContract.Operation op, String factId) {
        int s0 = requireSeriesIndex(chart, op.seriesId);
        int s1 = requireSeriesIndex(chart, op.secondSeriesId);
        int pIdx = requirePointIndex(chart, op.pointId);
        ChartContract.Reading r0 = chart.sample(s0, pIdx).reading;
        ChartContract.Reading r1 = chart.sample(s1, pIdx).reading;
        List<ChartContract.Evidence> evidence = Arrays.asList(
                new ChartContract.Evidence(op.pointId, op.seriesId, r0),
                new ChartContract.Evidence(op.pointId, op.secondSeriesId, r1)
        );
        if (!r0.hasNumericValue() || !r1.hasNumericValue()) {
            String reason = !r0.hasNumericValue() ? r0.reason : r1.reason;
            String text = chart.pointLabel(pIdx) + "缺少有效数值（" + reason + "），无法比较两组差距。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.INSUFFICIENT,
                    text, Collections.emptyList(), evidence, null);
        }
        ChartContract.Reading diff = computeDifference(r0, r1);
        String unit = chart.unitOrEmpty();
        String text = chart.pointLabel(pIdx) + "，" + chart.seriesName(s0) + " " + formatReading(r0, unit)
                + "，" + chart.seriesName(s1) + " " + formatReading(r1, unit)
                + "，相差 " + formatReading(diff, unit) + "。";
        ChartContract.Anchor anchor = ChartContract.Anchor.point(
                op.pointId, Arrays.asList(op.seriesId, op.secondSeriesId));
        return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK, text,
                Collections.singletonList(anchor), evidence, diff);
    }

    private static ChartContract.Finding executeMaximum(ChartContract.Chart chart, ChartContract.Operation op, String factId) {
        int sIdx = requireSeriesIndex(chart, op.seriesId);
        int[] span = resolveRange(chart, op.range);
        int start = span[0];
        int end = span[1];
        String unit = chart.unitOrEmpty();

        List<Integer> missingIndices = new ArrayList<>();
        List<ChartContract.Evidence> allEvidence = new ArrayList<>();
        boolean anyUnknownBounds = false;
        double maxNominal = Double.NEGATIVE_INFINITY;

        for (int i = start; i <= end; i++) {
            ChartContract.Reading r = chart.sample(sIdx, i).reading;
            allEvidence.add(new ChartContract.Evidence(chart.xAxis.points.get(i).pointId, op.seriesId, r));
            if (!r.hasNumericValue()) {
                missingIndices.add(i);
            } else {
                if (r.quality == ChartContract.Reading.Quality.ESTIMATED && r.bounds == null) {
                    anyUnknownBounds = true;
                }
                if (r.value > maxNominal) {
                    maxNominal = r.value;
                }
            }
        }

        if (!missingIndices.isEmpty()) {
            String text = chart.seriesName(sIdx) + "在" + joinLabels(chart, missingIndices)
                    + "缺少有效数值，无法确定最高点。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.INSUFFICIENT,
                    text, Collections.emptyList(), allEvidence, null);
        }

        if (anyUnknownBounds) {
            List<Integer> nominalBest = new ArrayList<>();
            for (int i = start; i <= end; i++) {
                double v = chart.sample(sIdx, i).reading.value;
                if (Math.abs(v - maxNominal) <= EPS) nominalBest.add(i);
            }
            List<ChartContract.Anchor> anchors = pointAnchors(chart, nominalBest, Collections.singletonList(op.seriesId));
            List<ChartContract.Evidence> bestEv = pointEvidence(chart, nominalBest, sIdx);
            String text = chart.seriesName(sIdx) + "含未知误差边界的估读数值，难以确定最高点，可逐一核对："
                    + joinLabels(chart, nominalBest) + "（约 " + formatNumber(maxNominal) + unit + "）。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.UNCERTAIN,
                    text, anchors, bestEv, null);
        }

        double maxLower = Double.NEGATIVE_INFINITY;
        for (int i = start; i <= end; i++) {
            double lo = lowerBound(chart.sample(sIdx, i).reading);
            if (lo > maxLower) maxLower = lo;
        }
        List<Integer> candidates = new ArrayList<>();
        boolean anyEstimated = false;
        for (int i = start; i <= end; i++) {
            ChartContract.Reading r = chart.sample(sIdx, i).reading;
            if (upperBound(r) >= maxLower - EPS) {
                candidates.add(i);
                if (r.quality == ChartContract.Reading.Quality.ESTIMATED) anyEstimated = true;
            }
        }

        List<ChartContract.Anchor> anchors = pointAnchors(chart, candidates, Collections.singletonList(op.seriesId));
        List<ChartContract.Evidence> ev = pointEvidence(chart, candidates, sIdx);
        String labels = joinLabels(chart, candidates);

        if (!anyEstimated) {
            ChartContract.Reading best = chart.sample(sIdx, candidates.get(0)).reading;
            String text = candidates.size() == 1
                    ? chart.seriesName(sIdx) + "在" + labels + "最高，为 " + formatReading(best, unit) + "。"
                    : chart.seriesName(sIdx) + "在" + labels + "并列最高，均为 " + formatReading(best, unit) + "。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK, text, anchors, ev, null);
        }

        if (candidates.size() == 1) {
            ChartContract.Reading best = chart.sample(sIdx, candidates.get(0)).reading;
            String text = chart.seriesName(sIdx) + "在" + labels + "最高，为" + formatReading(best, unit) + "。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK, text, anchors, ev, null);
        }

        String text = chart.seriesName(sIdx) + "的估读误差区间重叠，难以区分最高点，候选位置有："
                + labels + "，可回到图上逐一核对。";
        return new ChartContract.Finding(factId, ChartContract.Finding.Status.UNCERTAIN, text, anchors, ev, null);
    }

    private static ChartContract.Finding executeMaxGap(ChartContract.Chart chart, ChartContract.Operation op, String factId) {
        int s0 = requireSeriesIndex(chart, op.seriesId);
        int s1 = requireSeriesIndex(chart, op.secondSeriesId);
        int[] span = resolveRange(chart, op.range);
        int start = span[0];
        int end = span[1];
        String unit = chart.unitOrEmpty();
        List<String> pairIds = Arrays.asList(op.seriesId, op.secondSeriesId);

        ChartContract.Reading[] diffs = new ChartContract.Reading[end - start + 1];
        List<Integer> missingIndices = new ArrayList<>();
        List<ChartContract.Evidence> allEvidence = new ArrayList<>();
        boolean anyUnknownBounds = false;
        double maxNominal = Double.NEGATIVE_INFINITY;

        for (int i = start; i <= end; i++) {
            ChartContract.Reading r0 = chart.sample(s0, i).reading;
            ChartContract.Reading r1 = chart.sample(s1, i).reading;
            String pid = chart.xAxis.points.get(i).pointId;
            allEvidence.add(new ChartContract.Evidence(pid, op.seriesId, r0));
            allEvidence.add(new ChartContract.Evidence(pid, op.secondSeriesId, r1));
            if (!r0.hasNumericValue() || !r1.hasNumericValue()) {
                missingIndices.add(i);
            } else {
                ChartContract.Reading d = computeDifference(r0, r1);
                diffs[i - start] = d;
                if (d.quality == ChartContract.Reading.Quality.ESTIMATED && d.bounds == null) {
                    anyUnknownBounds = true;
                }
                if (d.value > maxNominal) {
                    maxNominal = d.value;
                }
            }
        }

        if (!missingIndices.isEmpty()) {
            String text = joinLabels(chart, missingIndices) + "缺少有效数值，无法判断两组差距最大的位置。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.INSUFFICIENT,
                    text, Collections.emptyList(), allEvidence, null);
        }

        if (anyUnknownBounds) {
            List<Integer> nominalBest = new ArrayList<>();
            for (int i = start; i <= end; i++) {
                if (Math.abs(diffs[i - start].value - maxNominal) <= EPS) nominalBest.add(i);
            }
            List<ChartContract.Anchor> anchors = pointAnchors(chart, nominalBest, pairIds);
            List<ChartContract.Evidence> ev = pairEvidence(chart, nominalBest, s0, s1);
            String text = "部分读数误差边界未知，难以区分差距最大位置，可逐一核对："
                    + joinLabels(chart, nominalBest) + "（约相差 " + formatNumber(maxNominal) + unit + "）。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.UNCERTAIN,
                    text, anchors, ev, null);
        }

        double maxLower = Double.NEGATIVE_INFINITY;
        for (ChartContract.Reading d : diffs) {
            double lo = lowerBound(d);
            if (lo > maxLower) maxLower = lo;
        }
        List<Integer> candidates = new ArrayList<>();
        boolean anyEstimated = false;
        for (int i = start; i <= end; i++) {
            ChartContract.Reading d = diffs[i - start];
            if (upperBound(d) >= maxLower - EPS) {
                candidates.add(i);
                if (d.quality == ChartContract.Reading.Quality.ESTIMATED) anyEstimated = true;
            }
        }

        List<ChartContract.Anchor> anchors = pointAnchors(chart, candidates, pairIds);
        List<ChartContract.Evidence> ev = pairEvidence(chart, candidates, s0, s1);
        String labels = joinLabels(chart, candidates);

        if (!anyEstimated) {
            ChartContract.Reading bestDiff = diffs[candidates.get(0) - start];
            String text = candidates.size() == 1
                    ? labels + "差距最大，相差 " + formatReading(bestDiff, unit) + "。"
                    : labels + "的差距并列最大，均相差 " + formatReading(bestDiff, unit) + "。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK,
                    text, anchors, ev, bestDiff);
        }

        if (candidates.size() == 1) {
            ChartContract.Reading bestDiff = diffs[candidates.get(0) - start];
            String text = labels + "差距最大，相差 " + formatReading(bestDiff, unit) + "。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK,
                    text, anchors, ev, bestDiff);
        }

        StringBuilder candidateDesc = new StringBuilder();
        for (int idx = 0; idx < candidates.size(); idx++) {
            if (idx > 0) candidateDesc.append("、");
            int pIdx = candidates.get(idx);
            ChartContract.Reading d = diffs[pIdx - start];
            candidateDesc.append(chart.pointLabel(pIdx)).append("（约相差 ")
                    .append(formatNumber(d.value)).append(unit).append("，范围 ")
                    .append(formatNumber(d.bounds.min)).append("～").append(formatNumber(d.bounds.max))
                    .append(unit).append("）");
        }
        String text = "估读误差区间存在重叠，目前难以区分哪处差距最大，候选位置有："
                + candidateDesc + "，可回到图上逐一核对。";
        return new ChartContract.Finding(factId, ChartContract.Finding.Status.UNCERTAIN,
                text, anchors, ev, null);
    }

    private static ChartContract.Finding executeDecline(ChartContract.Chart chart, ChartContract.Operation op, String factId) {
        int sIdx = requireSeriesIndex(chart, op.seriesId);
        int[] span = resolveRange(chart, op.range);
        int start = span[0];
        int end = span[1];
        String unit = chart.unitOrEmpty();
        List<String> seriesList = Collections.singletonList(op.seriesId);

        List<int[]> confirmedSegments = new ArrayList<>();
        List<int[]> possibleSegments = new ArrayList<>();
        int validPairs = 0;

        int confStart = -1;
        int possStart = -1;

        for (int i = start; i < end; i++) {
            ChartContract.Reading cur = chart.sample(sIdx, i).reading;
            ChartContract.Reading nxt = chart.sample(sIdx, i + 1).reading;
            boolean pairValid = cur.hasNumericValue() && nxt.hasNumericValue();
            if (pairValid) validPairs++;

            boolean confirmedStep = false;
            boolean possibleStep = false;
            if (pairValid) {
                if (cur.quality == ChartContract.Reading.Quality.EXACT
                        && nxt.quality == ChartContract.Reading.Quality.EXACT) {
                    confirmedStep = nxt.value < cur.value - EPS;
                } else {
                    if (cur.bounds != null && nxt.bounds != null && nxt.bounds.max < cur.bounds.min - EPS) {
                        confirmedStep = true;
                    } else if (nxt.value < cur.value - EPS) {
                        possibleStep = true;
                    }
                }
            }

            if (confirmedStep) {
                if (confStart < 0) confStart = i;
            } else if (confStart >= 0) {
                confirmedSegments.add(new int[]{confStart, i});
                confStart = -1;
            }

            if (confirmedStep || possibleStep) {
                if (possStart < 0) possStart = i;
            } else if (possStart >= 0) {
                possibleSegments.add(new int[]{possStart, i});
                possStart = -1;
            }
        }
        if (confStart >= 0) confirmedSegments.add(new int[]{confStart, end});
        if (possStart >= 0) possibleSegments.add(new int[]{possStart, end});

        if (!confirmedSegments.isEmpty()) {
            List<ChartContract.Anchor> anchors = new ArrayList<>();
            List<ChartContract.Evidence> evidence = new ArrayList<>();
            StringBuilder desc = new StringBuilder();
            for (int idx = 0; idx < confirmedSegments.size(); idx++) {
                int[] seg = confirmedSegments.get(idx);
                if (idx > 0) desc.append("；");
                String sId = chart.xAxis.points.get(seg[0]).pointId;
                String eId = chart.xAxis.points.get(seg[1]).pointId;
                anchors.add(ChartContract.Anchor.range(sId, eId, seriesList));
                ChartContract.Reading rStart = chart.sample(sIdx, seg[0]).reading;
                ChartContract.Reading rEnd = chart.sample(sIdx, seg[1]).reading;
                evidence.add(new ChartContract.Evidence(sId, op.seriesId, rStart));
                evidence.add(new ChartContract.Evidence(eId, op.seriesId, rEnd));
                desc.append("从").append(chart.pointLabel(seg[0])).append("到").append(chart.pointLabel(seg[1]))
                        .append("（").append(formatReading(rStart, unit)).append("降至")
                        .append(formatReading(rEnd, unit)).append("）");
            }
            String text = chart.seriesName(sIdx) + "在" + desc + "出现下降。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK, text, anchors, evidence, null);
        }

        if (!possibleSegments.isEmpty()) {
            List<ChartContract.Anchor> anchors = new ArrayList<>();
            List<ChartContract.Evidence> evidence = new ArrayList<>();
            StringBuilder desc = new StringBuilder();
            for (int idx = 0; idx < possibleSegments.size(); idx++) {
                int[] seg = possibleSegments.get(idx);
                if (idx > 0) desc.append("；");
                String sId = chart.xAxis.points.get(seg[0]).pointId;
                String eId = chart.xAxis.points.get(seg[1]).pointId;
                anchors.add(ChartContract.Anchor.range(sId, eId, seriesList));
                evidence.add(new ChartContract.Evidence(sId, op.seriesId, chart.sample(sIdx, seg[0]).reading));
                evidence.add(new ChartContract.Evidence(eId, op.seriesId, chart.sample(sIdx, seg[1]).reading));
                desc.append("从").append(chart.pointLabel(seg[0])).append("到").append(chart.pointLabel(seg[1]));
            }
            String text = chart.seriesName(sIdx) + "在" + desc + "看似下降，但估读误差区间重叠，无法完全确认。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.UNCERTAIN, text, anchors, evidence, null);
        }

        if (validPairs == 0) {
            List<ChartContract.Evidence> ev = new ArrayList<>();
            for (int i = start; i <= end; i++) {
                ev.add(new ChartContract.Evidence(chart.xAxis.points.get(i).pointId, op.seriesId, chart.sample(sIdx, i).reading));
            }
            String text = chart.seriesName(sIdx) + "在当前范围内缺少连续数值，无法判断是否下降。";
            return new ChartContract.Finding(factId, ChartContract.Finding.Status.INSUFFICIENT,
                    text, Collections.emptyList(), ev, null);
        }

        String text = chart.seriesName(sIdx) + "在" + chart.pointLabel(start) + "到"
                + chart.pointLabel(end) + "范围内没有下降区间。";
        return new ChartContract.Finding(factId, ChartContract.Finding.Status.OK,
                text, Collections.emptyList(), Collections.emptyList(), null);
    }

    static ChartContract.Reading computeDifference(ChartContract.Reading a, ChartContract.Reading b) {
        double nominal = Math.abs(a.value - b.value);
        if (a.quality == ChartContract.Reading.Quality.EXACT && b.quality == ChartContract.Reading.Quality.EXACT) {
            return ChartContract.Reading.exact(nominal);
        }
        if (a.quality != ChartContract.Reading.Quality.MISSING && b.quality != ChartContract.Reading.Quality.MISSING) {
            boolean aHasBounds = a.quality == ChartContract.Reading.Quality.EXACT || a.bounds != null;
            boolean bHasBounds = b.quality == ChartContract.Reading.Quality.EXACT || b.bounds != null;
            if (!aHasBounds || !bHasBounds) {
                return ChartContract.Reading.estimated(nominal, null);
            }
            double aMin = lowerBound(a);
            double aMax = upperBound(a);
            double bMin = lowerBound(b);
            double bMax = upperBound(b);
            double diffMin;
            if (aMax < bMin) diffMin = bMin - aMax;
            else if (bMax < aMin) diffMin = aMin - bMax;
            else diffMin = 0.0;
            double diffMax = Math.max(Math.abs(aMax - bMin), Math.abs(bMax - aMin));
            diffMin = Math.min(diffMin, nominal);
            diffMax = Math.max(diffMax, nominal);
            return ChartContract.Reading.estimated(nominal, new ChartContract.Bounds(diffMin, diffMax));
        }
        return ChartContract.Reading.missing("缺少有效数值");
    }

    private static double lowerBound(ChartContract.Reading r) {
        return r.bounds != null ? r.bounds.min : r.value;
    }

    private static double upperBound(ChartContract.Reading r) {
        return r.bounds != null ? r.bounds.max : r.value;
    }

    private static int requireSeriesIndex(ChartContract.Chart chart, String seriesId) {
        int idx = chart.indexOfSeries(seriesId);
        if (idx < 0) throw new IllegalArgumentException("Unknown seriesId: " + seriesId);
        return idx;
    }

    private static int requirePointIndex(ChartContract.Chart chart, String pointId) {
        int idx = chart.indexOfPoint(pointId);
        if (idx < 0) throw new IllegalArgumentException("Unknown pointId: " + pointId);
        return idx;
    }

    private static int[] resolveRange(ChartContract.Chart chart, ChartContract.PointRange range) {
        if (range == null) return new int[]{0, chart.pointCount() - 1};
        int s = requirePointIndex(chart, range.startPointId);
        int e = requirePointIndex(chart, range.endPointId);
        if (s > e) {
            throw new IllegalArgumentException("Invalid range: start after end");
        }
        return new int[]{s, e};
    }

    private static List<ChartContract.Anchor> pointAnchors(
            ChartContract.Chart chart, List<Integer> indices, List<String> seriesIds) {
        List<ChartContract.Anchor> list = new ArrayList<>(indices.size());
        for (int idx : indices) {
            list.add(ChartContract.Anchor.point(chart.xAxis.points.get(idx).pointId, seriesIds));
        }
        return list;
    }

    private static List<ChartContract.Evidence> pointEvidence(
            ChartContract.Chart chart, List<Integer> indices, int seriesIdx) {
        List<ChartContract.Evidence> list = new ArrayList<>(indices.size());
        String sId = chart.series.get(seriesIdx).seriesId;
        for (int idx : indices) {
            String pId = chart.xAxis.points.get(idx).pointId;
            list.add(new ChartContract.Evidence(pId, sId, chart.sample(seriesIdx, idx).reading));
        }
        return list;
    }

    private static List<ChartContract.Evidence> pairEvidence(
            ChartContract.Chart chart, List<Integer> indices, int s0, int s1) {
        List<ChartContract.Evidence> list = new ArrayList<>(indices.size() * 2);
        String id0 = chart.series.get(s0).seriesId;
        String id1 = chart.series.get(s1).seriesId;
        for (int idx : indices) {
            String pId = chart.xAxis.points.get(idx).pointId;
            list.add(new ChartContract.Evidence(pId, id0, chart.sample(s0, idx).reading));
            list.add(new ChartContract.Evidence(pId, id1, chart.sample(s1, idx).reading));
        }
        return list;
    }

    private static String joinLabels(ChartContract.Chart chart, List<Integer> indices) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < indices.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(chart.pointLabel(indices.get(i)));
        }
        return sb.toString();
    }

    private static List<String> allSeriesIds(ChartContract.Chart chart) {
        List<String> ids = new ArrayList<>(chart.seriesCount());
        for (ChartContract.Series s : chart.series) ids.add(s.seriesId);
        return ids;
    }
}
