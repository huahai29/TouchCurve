package com.touchcurve.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure-Java v1.0 data contract models and built-in demonstration charts. */
final class ChartContract {
    static final String SCHEMA_VERSION = "1.0";

    private ChartContract() {}

    static final class Bounds {
        final double min;
        final double max;

        Bounds(double min, double max) {
            if (!Double.isFinite(min) || !Double.isFinite(max) || min > max) {
                throw new IllegalArgumentException("Invalid bounds: [" + min + ", " + max + "]");
            }
            this.min = min;
            this.max = max;
        }
    }

    static final class PointRange {
        final String startPointId;
        final String endPointId;

        PointRange(String startPointId, String endPointId) {
            this.startPointId = requireNonBlank(startPointId, "startPointId");
            this.endPointId = requireNonBlank(endPointId, "endPointId");
        }
    }

    static final class Reading {
        enum Quality {
            EXACT("exact"),
            ESTIMATED("estimated"),
            MISSING("missing");

            final String wire;

            Quality(String wire) {
                this.wire = wire;
            }
        }

        final Quality quality;
        final Double value;
        final Bounds bounds;
        final String reason;

        private Reading(Quality quality, Double value, Bounds bounds, String reason) {
            this.quality = quality;
            this.value = value;
            this.bounds = bounds;
            this.reason = reason;
        }

        static Reading exact(double value) {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite exact reading");
            }
            return new Reading(Quality.EXACT, value, null, null);
        }

        static Reading estimated(double value, Bounds bounds) {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite estimated reading");
            }
            if (bounds != null && (value < bounds.min - 1e-9 || value > bounds.max + 1e-9)) {
                throw new IllegalArgumentException("Estimated value " + value + " outside bounds");
            }
            return new Reading(Quality.ESTIMATED, value, bounds, null);
        }

        static Reading missing(String reason) {
            return new Reading(Quality.MISSING, null, null, requireNonBlank(reason, "reason"));
        }

        boolean hasNumericValue() {
            return quality != Quality.MISSING && value != null;
        }
    }

    static final class Point {
        final String pointId;
        final String label;
        final double xRatio;

        Point(String pointId, String label, double xRatio) {
            this.pointId = requireNonBlank(pointId, "pointId");
            this.label = label;
            if (!Double.isFinite(xRatio) || xRatio < 0.0 || xRatio > 1.0) {
                throw new IllegalArgumentException("xRatio out of [0,1]: " + xRatio);
            }
            this.xRatio = xRatio;
        }
    }

    static final class Sample {
        final String pointId;
        final Reading reading;
        final Double heightRatio;

        Sample(String pointId, Reading reading, Double heightRatio) {
            this.pointId = requireNonBlank(pointId, "pointId");
            if (reading == null) throw new IllegalArgumentException("reading is null");
            if (heightRatio != null && (!Double.isFinite(heightRatio) || heightRatio < -0.5 || heightRatio > 1.5)) {
                throw new IllegalArgumentException("Invalid heightRatio: " + heightRatio);
            }
            this.reading = reading;
            this.heightRatio = heightRatio;
        }
    }

    static final class Series {
        final String seriesId;
        final String name;
        final List<Sample> samples;

        Series(String seriesId, String name, List<Sample> samples) {
            this.seriesId = requireNonBlank(seriesId, "seriesId");
            this.name = name;
            if (samples == null) throw new IllegalArgumentException("samples is null");
            this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
        }
    }

    static final class XAxis {
        final String name;
        final List<Point> points;

        XAxis(String name, List<Point> points) {
            this.name = name;
            if (points == null || points.size() < 2) {
                throw new IllegalArgumentException("xAxis requires at least 2 points");
            }
            this.points = Collections.unmodifiableList(new ArrayList<>(points));
        }
    }

    static final class YAxis {
        final String name;
        final String unit;
        final Bounds domain;

        YAxis(String name, String unit, Bounds domain) {
            this.name = name;
            this.unit = unit;
            if (domain != null && !(domain.min < domain.max)) {
                throw new IllegalArgumentException("yAxis domain requires min < max");
            }
            this.domain = domain;
        }
    }

    enum DataQualityTag {
        EXACT,
        ESTIMATED,
        TREND_ONLY
    }

    static final class Chart {
        final String schemaVersion;
        final String chartId;
        final int revision;
        final String title;
        final XAxis xAxis;
        final YAxis yAxis;
        final List<Series> series;

        private final Map<String, Integer> pointIndexById = new HashMap<>();
        private final Map<String, Integer> seriesIndexById = new HashMap<>();
        private final Sample[][] alignedSamples;

        Chart(String schemaVersion, String chartId, int revision, String title,
              XAxis xAxis, YAxis yAxis, List<Series> series) {
            if (!SCHEMA_VERSION.equals(schemaVersion)) {
                throw new IllegalArgumentException("Unsupported schemaVersion: " + schemaVersion);
            }
            this.schemaVersion = schemaVersion;
            this.chartId = requireNonBlank(chartId, "chartId");
            if (revision < 1) throw new IllegalArgumentException("revision must be >= 1");
            this.revision = revision;
            this.title = title;
            if (xAxis == null) throw new IllegalArgumentException("xAxis is null");
            if (yAxis == null) throw new IllegalArgumentException("yAxis is null");
            if (series == null || series.isEmpty() || series.size() > 2) {
                throw new IllegalArgumentException("Chart must contain 1 or 2 series");
            }
            this.xAxis = xAxis;
            this.yAxis = yAxis;
            this.series = Collections.unmodifiableList(new ArrayList<>(series));

            int nPoints = xAxis.points.size();
            double prevRatio = -1.0;
            for (int i = 0; i < nPoints; i++) {
                Point p = xAxis.points.get(i);
                if (pointIndexById.containsKey(p.pointId)) {
                    throw new IllegalArgumentException("Duplicate pointId: " + p.pointId);
                }
                if (p.xRatio < prevRatio) {
                    throw new IllegalArgumentException("xRatio must be non-decreasing");
                }
                prevRatio = p.xRatio;
                pointIndexById.put(p.pointId, i);
            }

            this.alignedSamples = new Sample[this.series.size()][nPoints];
            for (int sIdx = 0; sIdx < this.series.size(); sIdx++) {
                Series s = this.series.get(sIdx);
                if (seriesIndexById.containsKey(s.seriesId)) {
                    throw new IllegalArgumentException("Duplicate seriesId: " + s.seriesId);
                }
                seriesIndexById.put(s.seriesId, sIdx);
                if (s.samples.size() != nPoints) {
                    throw new IllegalArgumentException("Series sample count mismatch for " + s.seriesId);
                }
                Set<String> seen = new HashSet<>();
                for (Sample sample : s.samples) {
                    Integer pIdx = pointIndexById.get(sample.pointId);
                    if (pIdx == null || !seen.add(sample.pointId)) {
                        throw new IllegalArgumentException("Unaligned sample " + sample.pointId + " in " + s.seriesId);
                    }
                    alignedSamples[sIdx][pIdx] = sample;
                }
            }
        }

        int pointCount() {
            return xAxis.points.size();
        }

        int seriesCount() {
            return series.size();
        }

        int indexOfPoint(String pointId) {
            Integer idx = pointIndexById.get(pointId);
            return idx == null ? -1 : idx;
        }

        int indexOfSeries(String seriesId) {
            Integer idx = seriesIndexById.get(seriesId);
            return idx == null ? -1 : idx;
        }

        String pointLabel(int index) {
            String lbl = xAxis.points.get(index).label;
            return (lbl != null && !lbl.isEmpty()) ? lbl : ("第" + (index + 1) + "点");
        }

        String seriesName(int index) {
            String name = series.get(index).name;
            return (name != null && !name.isEmpty()) ? name : ("系列" + (index + 1));
        }

        Sample sample(int seriesIndex, int pointIndex) {
            return alignedSamples[seriesIndex][pointIndex];
        }

        double heightRatio(int seriesIndex, int pointIndex) {
            Sample s = alignedSamples[seriesIndex][pointIndex];
            if (s.heightRatio != null) {
                return clamp01(s.heightRatio);
            }
            if (s.reading.hasNumericValue() && yAxis.domain != null) {
                double frac = (s.reading.value - yAxis.domain.min) / (yAxis.domain.max - yAxis.domain.min);
                return clamp01(frac);
            }
            return Double.NaN;
        }

        String unitOrEmpty() {
            return yAxis.unit == null ? "" : yAxis.unit;
        }

        DataQualityTag dataQualityTag() {
            boolean hasEstimated = false;
            boolean hasMissing = false;
            for (int s = 0; s < seriesCount(); s++) {
                for (int p = 0; p < pointCount(); p++) {
                    Reading.Quality q = sample(s, p).reading.quality;
                    if (q == Reading.Quality.ESTIMATED) hasEstimated = true;
                    else if (q == Reading.Quality.MISSING) hasMissing = true;
                }
            }
            if (hasMissing) return DataQualityTag.TREND_ONLY;
            if (hasEstimated) return DataQualityTag.ESTIMATED;
            return DataQualityTag.EXACT;
        }
    }

    static final class Operation {
        enum Op {
            LOOKUP("lookup"),
            COMPARE("compare"),
            MAXIMUM("maximum"),
            MAX_GAP("max_gap"),
            DECLINE("decline");

            final String wire;

            Op(String wire) {
                this.wire = wire;
            }
        }

        final Op op;
        final String seriesId;
        final String secondSeriesId;
        final String pointId;
        final PointRange range;

        private Operation(Op op, String seriesId, String secondSeriesId, String pointId, PointRange range) {
            this.op = op;
            this.seriesId = seriesId;
            this.secondSeriesId = secondSeriesId;
            this.pointId = pointId;
            this.range = range;
        }

        static Operation lookup(String seriesId, String pointId) {
            return new Operation(Op.LOOKUP, requireNonBlank(seriesId, "seriesId"), null,
                    requireNonBlank(pointId, "pointId"), null);
        }

        static Operation compare(String firstSeriesId, String secondSeriesId, String pointId) {
            requireDifferent(firstSeriesId, secondSeriesId);
            return new Operation(Op.COMPARE, firstSeriesId, secondSeriesId,
                    requireNonBlank(pointId, "pointId"), null);
        }

        static Operation maximum(String seriesId, PointRange range) {
            return new Operation(Op.MAXIMUM, requireNonBlank(seriesId, "seriesId"), null, null, range);
        }

        static Operation maxGap(String firstSeriesId, String secondSeriesId, PointRange range) {
            requireDifferent(firstSeriesId, secondSeriesId);
            return new Operation(Op.MAX_GAP, firstSeriesId, secondSeriesId, null, range);
        }

        static Operation decline(String seriesId, PointRange range) {
            return new Operation(Op.DECLINE, requireNonBlank(seriesId, "seriesId"), null, null, range);
        }

        private static void requireDifferent(String a, String b) {
            requireNonBlank(a, "firstSeriesId");
            requireNonBlank(b, "secondSeriesId");
            if (a.equals(b)) {
                throw new IllegalArgumentException("Pair seriesIds must be distinct");
            }
        }
    }

    static final class Anchor {
        enum Kind {
            POINT("point"),
            RANGE("range");

            final String wire;

            Kind(String wire) {
                this.wire = wire;
            }
        }

        final Kind kind;
        final String pointId;
        final String startPointId;
        final String endPointId;
        final List<String> seriesIds;

        private Anchor(Kind kind, String pointId, String startPointId, String endPointId, List<String> seriesIds) {
            this.kind = kind;
            this.pointId = pointId;
            this.startPointId = startPointId;
            this.endPointId = endPointId;
            this.seriesIds = Collections.unmodifiableList(new ArrayList<>(seriesIds));
        }

        static Anchor point(String pointId, List<String> seriesIds) {
            return new Anchor(Kind.POINT, requireNonBlank(pointId, "pointId"), null, null, seriesIds);
        }

        static Anchor range(String startPointId, String endPointId, List<String> seriesIds) {
            return new Anchor(Kind.RANGE, null, requireNonBlank(startPointId, "startPointId"),
                    requireNonBlank(endPointId, "endPointId"), seriesIds);
        }
    }

    static final class Evidence {
        final String pointId;
        final String seriesId;
        final Reading reading;

        Evidence(String pointId, String seriesId, Reading reading) {
            this.pointId = requireNonBlank(pointId, "pointId");
            this.seriesId = requireNonBlank(seriesId, "seriesId");
            if (reading == null) throw new IllegalArgumentException("reading is null");
            this.reading = reading;
        }
    }

    static final class Finding {
        enum Status {
            OK("ok"),
            UNCERTAIN("uncertain"),
            INSUFFICIENT("insufficient");

            final String wire;

            Status(String wire) {
                this.wire = wire;
            }
        }

        final String factId;
        final Status status;
        final String text;
        final List<Anchor> anchors;
        final List<Evidence> evidence;
        final Reading difference;

        Finding(String factId, Status status, String text, List<Anchor> anchors,
                List<Evidence> evidence, Reading difference) {
            this.factId = requireNonBlank(factId, "factId");
            this.status = status;
            this.text = requireNonBlank(text, "text");
            this.anchors = Collections.unmodifiableList(new ArrayList<>(anchors));
            this.evidence = Collections.unmodifiableList(new ArrayList<>(evidence));
            this.difference = difference;
        }
    }

    static final class FeatureMarker {
        enum Type {
            PEAK("局部峰值"),
            VALLEY("局部谷值"),
            INTERSECTION("两线交点");

            final String label;

            Type(String label) {
                this.label = label;
            }
        }

        final Type type;
        final double position;
        final double xRatio;
        final String label;

        FeatureMarker(Type type, double position, double xRatio, String label) {
            this.type = type;
            this.position = position;
            this.xRatio = xRatio;
            this.label = label;
        }
    }

    static final class IntentRequest {
        final String schemaVersion = SCHEMA_VERSION;
        final String chartId;
        final int revision;
        final String requestId;
        final String question;
        final Chart chart;
        final String activeSeriesId;
        final String currentPointId;

        IntentRequest(Chart chart, String requestId, String question, String activeSeriesId, String currentPointId) {
            this.chart = chart;
            this.chartId = chart.chartId;
            this.revision = chart.revision;
            this.requestId = requireNonBlank(requestId, "requestId");
            this.question = requireNonBlank(question, "question");
            this.activeSeriesId = requireNonBlank(activeSeriesId, "activeSeriesId");
            this.currentPointId = currentPointId;
        }
    }

    static final class IntentResponse {
        enum Status {
            OK("ok"),
            CLARIFY("clarify"),
            UNSUPPORTED("unsupported");

            final String wire;

            Status(String wire) {
                this.wire = wire;
            }
        }

        final String schemaVersion;
        final String chartId;
        final int revision;
        final String requestId;
        final Status status;
        final Operation operation;
        final String message;

        private IntentResponse(String schemaVersion, String chartId, int revision, String requestId,
                               Status status, Operation operation, String message) {
            this.schemaVersion = schemaVersion;
            this.chartId = chartId;
            this.revision = revision;
            this.requestId = requestId;
            this.status = status;
            this.operation = operation;
            this.message = message;
        }

        static IntentResponse ok(Chart chart, String requestId, Operation operation) {
            return new IntentResponse(chart.schemaVersion, chart.chartId, chart.revision, requestId,
                    Status.OK, operation, null);
        }

        static IntentResponse clarify(Chart chart, String requestId, String message) {
            return new IntentResponse(chart.schemaVersion, chart.chartId, chart.revision, requestId,
                    Status.CLARIFY, null, requireNonBlank(message, "message"));
        }

        static IntentResponse unsupported(Chart chart, String requestId, String message) {
            return new IntentResponse(chart.schemaVersion, chart.chartId, chart.revision, requestId,
                    Status.UNSUPPORTED, null, requireNonBlank(message, "message"));
        }
    }

    static final class ExplainRequest {
        final String schemaVersion = SCHEMA_VERSION;
        final String chartId;
        final int revision;
        final String requestId;
        final String question;
        final String unit;
        final List<Finding> findings;

        ExplainRequest(Chart chart, String requestId, String question, List<Finding> findings) {
            this.chartId = chart.chartId;
            this.revision = chart.revision;
            this.requestId = requireNonBlank(requestId, "requestId");
            this.question = requireNonBlank(question, "question");
            this.unit = chart.yAxis.unit;
            this.findings = Collections.unmodifiableList(new ArrayList<>(findings));
        }
    }

    static final class ExplainSegment {
        final String text;
        final List<String> factIds;

        ExplainSegment(String text, List<String> factIds) {
            this.text = requireNonBlank(text, "text");
            this.factIds = Collections.unmodifiableList(new ArrayList<>(factIds));
        }
    }

    static final class ExplainResponse {
        final String schemaVersion;
        final String chartId;
        final int revision;
        final String requestId;
        final List<ExplainSegment> segments;

        ExplainResponse(String schemaVersion, String chartId, int revision, String requestId,
                        List<ExplainSegment> segments) {
            this.schemaVersion = schemaVersion;
            this.chartId = chartId;
            this.revision = revision;
            this.requestId = requestId;
            this.segments = Collections.unmodifiableList(new ArrayList<>(segments));
        }
    }

    static final class DemoCharts {
        private DemoCharts() {}

        static List<Chart> all() {
            return Collections.unmodifiableList(Arrays.asList(scores(), estimatedTemperature(), trendOnly()));
        }

        /** Demo 1: exact scores matching V0.2 (一月..五月, 0..100 分, 甲组 vs 乙组). */
        static Chart scores() {
            List<Point> points = Arrays.asList(
                    new Point("p1", "一月", 0.0),
                    new Point("p2", "二月", 0.25),
                    new Point("p3", "三月", 0.50),
                    new Point("p4", "四月", 0.75),
                    new Point("p5", "五月", 1.0)
            );
            Series a = exactSeries("s1", "甲组", points, 20, 40, 70, 35, 55);
            Series b = exactSeries("s2", "乙组", points, 29, 48, 64, 63, 60);
            return new Chart(
                    SCHEMA_VERSION, "demo-scores", 1, "甲、乙两组月度成绩对比",
                    new XAxis("月份", points),
                    new YAxis("成绩", "分", new Bounds(0, 100)),
                    Arrays.asList(a, b)
            );
        }

        /** Demo 2: estimated readings with overlapping gap bounds on 周三 and 周五. */
        static Chart estimatedTemperature() {
            List<Point> points = Arrays.asList(
                    new Point("d1", "周一", 0.0),
                    new Point("d2", "周二", 0.25),
                    new Point("d3", "周三", 0.50),
                    new Point("d4", "周四", 0.75),
                    new Point("d5", "周五", 1.0)
            );
            List<Sample> afternoon = Arrays.asList(
                    new Sample("d1", Reading.estimated(18, new Bounds(17, 19)), null),
                    new Sample("d2", Reading.estimated(20, new Bounds(19, 21)), null),
                    new Sample("d3", Reading.estimated(24, new Bounds(22, 26)), null),
                    new Sample("d4", Reading.estimated(19, new Bounds(18, 20)), null),
                    new Sample("d5", Reading.estimated(25, new Bounds(23, 27)), null)
            );
            List<Sample> morning = Arrays.asList(
                    new Sample("d1", Reading.estimated(15, new Bounds(14, 16)), null),
                    new Sample("d2", Reading.estimated(17, new Bounds(16, 18)), null),
                    new Sample("d3", Reading.estimated(16, new Bounds(15, 17)), null),
                    new Sample("d4", Reading.estimated(16, new Bounds(15, 17)), null),
                    new Sample("d5", Reading.estimated(16, new Bounds(15, 17)), null)
            );
            return new Chart(
                    SCHEMA_VERSION, "demo-estimated-temp", 1, "本周早晚气温对比（图像估读）",
                    new XAxis("星期", points),
                    new YAxis("气温", "℃", new Bounds(0, 30)),
                    Arrays.asList(
                            new Series("s_afternoon", "午后气温", afternoon),
                            new Series("s_morning", "清晨气温", morning)
                    )
            );
        }

        /** Demo 3: blurred scale with missing readings while retaining curve heightRatio for trend sonification. */
        static Chart trendOnly() {
            List<Point> points = Arrays.asList(
                    new Point("t1", "第1次", 0.0),
                    new Point("t2", "第2次", 0.25),
                    new Point("t3", "第3次", 0.50),
                    new Point("t4", "第4次", 0.75),
                    new Point("t5", "第5次", 1.0)
            );
            List<Sample> samples = Arrays.asList(
                    new Sample("t1", Reading.estimated(22, new Bounds(20, 24)), 0.22),
                    new Sample("t2", Reading.missing("纵轴刻度模糊"), 0.45),
                    new Sample("t3", Reading.missing("纵轴刻度模糊"), 0.78),
                    new Sample("t4", Reading.missing("纵轴刻度模糊"), 0.40),
                    new Sample("t5", Reading.estimated(65, new Bounds(62, 68)), 0.65)
            );
            return new Chart(
                    SCHEMA_VERSION, "demo-trend-only", 1, "实验波动记录（部分刻度模糊）",
                    new XAxis("采样点", points),
                    new YAxis("相对强度", null, null),
                    Collections.singletonList(new Series("s_exp", "实验组", samples))
            );
        }

        private static Series exactSeries(String seriesId, String name, List<Point> points, double... values) {
            List<Sample> samples = new ArrayList<>(points.size());
            for (int i = 0; i < points.size(); i++) {
                samples.add(new Sample(points.get(i).pointId, Reading.exact(values[i]), null));
            }
            return new Series(seriesId, name, samples);
        }
    }

    static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    static String requireNonBlank(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must be non-blank");
        }
        return value;
    }
}
