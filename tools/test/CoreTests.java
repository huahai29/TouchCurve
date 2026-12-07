package com.touchcurve.app;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class CoreTests {
    private static final int RATE = 48000;

    public static void main(String[] args) throws Exception {
        testLegacyV02Core();
        testV03ContractAndDemoCharts();
        testV03OperationsAndUncertainty();
        testV03FeaturesAndTrendFallback();
        testTurningFeedback();
        testV03ContractJson();
        testV03LocalIntentParser();
        System.out.println("PASS: V0.2 core + V0.3 contract, engine, uncertainty, features, JSON codec, and local parser.");
    }

    private static void testLegacyV02Core() {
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
        check(Arrays.equals(new int[]{3}, data.largestGapPoints()), "April has the largest gap");
        equal(data.frequency(40), data.frequency(first.point(1)));
        ChartData tied = new ChartData(new String[]{"A", "B", "C"}, -10, 10, "分",
                new Curve("first", -4, 0, 6), new Curve("second", 0, 0, 2));
        check(Arrays.equals(new int[]{0, 2}, tied.largestGapPoints()), "ties keep both points");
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
        check(Math.abs(change[0] - oneSecond[RATE - 1]) < 600,
                "retune preserves waveform phase");
        check(measuredHz(change, 480, 1440) < 620, "pitch does not instantly jump");
        equal(620, measuredHz(change, 24000, 48000));
        for (short s : change) check(Math.abs((int) s) < 3650, "softened digital amplitude");
        osc.reset(410);
        osc.render(oneSecond, 410);
        check(oneSecond[0] == 0, "new tone begins at silence");
        equal(410, measuredHz(oneSecond, 24000, 48000));

        // Dual-series harmonic timbre (timbre = 1)
        Oscillator harmonic = new Oscillator(RATE);
        harmonic.setTimbre(1);
        check(harmonic.timbre() == 1, "timbre set to 1");
        short[] harmonicWave = new short[RATE];
        harmonic.reset(410);
        harmonic.render(harmonicWave, 410);
        check(harmonicWave[0] == 0, "harmonic tone begins at silence");
        equal(410, measuredHz(harmonicWave, 24000, 48000));
        boolean differsFromSine = false;
        for (int i = 24000; i < 26000; i++) {
            if (Math.abs(harmonicWave[i] - oneSecond[i]) > 250) {
                differsFromSine = true;
                break;
            }
        }
        check(differsFromSine, "timbre 1 produces distinct harmonic waveform from sine");
        for (short s : harmonicWave) {
            check(Math.abs((int) s) < 3650, "softened harmonic timbre amplitude");
        }
    }

    private static void testV03ContractAndDemoCharts() {
        List<ChartContract.Chart> demos = ChartContract.DemoCharts.all();
        check(demos.size() == 3, "Expected 3 demo charts");
        ChartContract.Chart scores = demos.get(0);
        check(scores.dataQualityTag() == ChartContract.DataQualityTag.EXACT, "scores should be EXACT");
        check(scores.pointCount() == 5 && scores.seriesCount() == 2, "scores dimensions");

        ChartContract.Chart temp = demos.get(1);
        check(temp.dataQualityTag() == ChartContract.DataQualityTag.ESTIMATED, "temp should be ESTIMATED");
        check(temp.seriesCount() == 2, "temp has 2 series");

        ChartContract.Chart trend = demos.get(2);
        check(trend.dataQualityTag() == ChartContract.DataQualityTag.TREND_ONLY, "trend should be TREND_ONLY");
        check(trend.seriesCount() == 1, "trend has 1 series");
        check(trend.yAxis.domain == null, "trend domain is null");
    }

    private static void testV03OperationsAndUncertainty() {
        ChartContract.Chart scores = ChartContract.DemoCharts.scores();

        // 1. lookup
        ChartContract.Finding lookupApril = ChartEngine.execute(
                scores, ChartContract.Operation.lookup("s1", "p4"), "f_lookup");
        check(lookupApril.status == ChartContract.Finding.Status.OK, "lookup OK");
        check(lookupApril.text.contains("四月") && lookupApril.text.contains("35分"), "lookup text");
        check(lookupApril.anchors.size() == 1 && lookupApril.anchors.get(0).pointId.equals("p4"), "lookup anchor");

        // 2. compare
        ChartContract.Finding cmpApril = ChartEngine.execute(
                scores, ChartContract.Operation.compare("s1", "s2", "p4"), "f_cmp");
        check(cmpApril.status == ChartContract.Finding.Status.OK, "compare OK");
        equal(28, cmpApril.difference.value);
        check(cmpApril.anchors.get(0).seriesIds.size() == 2, "compare anchor preserves both series");

        // 3. maximum
        ChartContract.Finding maxS1 = ChartEngine.execute(
                scores, ChartContract.Operation.maximum("s1", null), "f_max");
        check(maxS1.status == ChartContract.Finding.Status.OK, "maximum OK");
        check(maxS1.anchors.get(0).pointId.equals("p3"), "March is max for s1");

        // 4. max_gap on exact scores
        ChartContract.Finding gapScores = ChartEngine.execute(
                scores, ChartContract.Operation.maxGap("s1", "s2", null), "f_gap");
        check(gapScores.status == ChartContract.Finding.Status.OK, "scores max_gap OK");
        check(gapScores.anchors.size() == 1 && gapScores.anchors.get(0).pointId.equals("p4"), "April max gap");
        equal(28, gapScores.difference.value);

        // 5. decline on exact scores (三月 70 -> 四月 35)
        ChartContract.Finding decScores = ChartEngine.execute(
                scores, ChartContract.Operation.decline("s1", null), "f_dec");
        check(decScores.status == ChartContract.Finding.Status.OK, "decline OK");
        check(decScores.anchors.size() == 1, "one decline segment");
        check(decScores.anchors.get(0).kind == ChartContract.Anchor.Kind.RANGE, "decline anchor is RANGE");
        check("p3".equals(decScores.anchors.get(0).startPointId)
                && "p4".equals(decScores.anchors.get(0).endPointId), "decline p3->p4");

        // 6. Overlapping estimated gap bounds -> UNCERTAIN + 2 candidate anchors
        ChartContract.Chart temp = ChartContract.DemoCharts.estimatedTemperature();
        ChartContract.Finding tempGap = ChartEngine.execute(
                temp, ChartContract.Operation.maxGap("s_afternoon", "s_morning", null), "f_temp_gap");
        check(tempGap.status == ChartContract.Finding.Status.UNCERTAIN, "temp max_gap must be UNCERTAIN");
        check(tempGap.difference == null, "uncertain max_gap has null difference");
        check(tempGap.anchors.size() == 2, "temp max_gap keeps d3 and d5 candidates");
        check("d3".equals(tempGap.anchors.get(0).pointId) && "d5".equals(tempGap.anchors.get(1).pointId),
                "candidate points d3 and d5");

        // 7. Strict dominance in estimated chart (d3 24±2 [22..26] vs d4 19±1 [18..20] => confirmed decline)
        ChartContract.Finding tempDec = ChartEngine.execute(
                temp, ChartContract.Operation.decline("s_afternoon", null), "f_temp_dec");
        check(tempDec.status == ChartContract.Finding.Status.OK, "strict bounded decline confirmed");
        check("d3".equals(tempDec.anchors.get(0).startPointId)
                && "d4".equals(tempDec.anchors.get(0).endPointId), "d3->d4 decline");

        // 8. Estimated with unknown bounds -> UNCERTAIN
        List<ChartContract.Point> pts = Arrays.asList(
                new ChartContract.Point("a", "A", 0.0),
                new ChartContract.Point("b", "B", 1.0)
        );
        ChartContract.Chart unknownBoundsChart = new ChartContract.Chart(
                "1.0", "ub", 1, "Unknown bounds",
                new ChartContract.XAxis("X", pts),
                new ChartContract.YAxis("Y", "分", new ChartContract.Bounds(0, 100)),
                Collections.singletonList(new ChartContract.Series("s", "S", Arrays.asList(
                        new ChartContract.Sample("a", ChartContract.Reading.estimated(40, null), null),
                        new ChartContract.Sample("b", ChartContract.Reading.estimated(45, null), null)
                )))
        );
        ChartContract.Finding ubMax = ChartEngine.execute(
                unknownBoundsChart, ChartContract.Operation.maximum("s", null), "f_ub");
        check(ubMax.status == ChartContract.Finding.Status.UNCERTAIN, "unknown bounds maximum is UNCERTAIN");

        // 9. Missing values -> INSUFFICIENT with empty anchors
        ChartContract.Chart trend = ChartContract.DemoCharts.trendOnly();
        ChartContract.Finding trendLookup = ChartEngine.execute(
                trend, ChartContract.Operation.lookup("s_exp", "t3"), "f_t3");
        check(trendLookup.status == ChartContract.Finding.Status.INSUFFICIENT, "missing lookup is INSUFFICIENT");
        check(trendLookup.anchors.isEmpty(), "insufficient lookup has no anchors");

        ChartContract.Finding trendMax = ChartEngine.execute(
                trend, ChartContract.Operation.maximum("s_exp", null), "f_tmax");
        check(trendMax.status == ChartContract.Finding.Status.INSUFFICIENT, "missing points -> INSUFFICIENT max");
        check(trendMax.anchors.isEmpty(), "insufficient max has empty anchors");

        // 10. Exact tie in maximum
        ChartContract.Chart tieChart = new ChartContract.Chart(
                "1.0", "tie", 1, "Tie chart",
                new ChartContract.XAxis("X", Arrays.asList(
                        new ChartContract.Point("p1", "1月", 0.0),
                        new ChartContract.Point("p2", "2月", 0.5),
                        new ChartContract.Point("p3", "3月", 1.0)
                )),
                new ChartContract.YAxis("Y", "分", new ChartContract.Bounds(0, 100)),
                Collections.singletonList(new ChartContract.Series("s", "甲", Arrays.asList(
                        new ChartContract.Sample("p1", ChartContract.Reading.exact(80), null),
                        new ChartContract.Sample("p2", ChartContract.Reading.exact(50), null),
                        new ChartContract.Sample("p3", ChartContract.Reading.exact(80), null)
                )))
        );
        ChartContract.Finding tieMax = ChartEngine.execute(
                tieChart, ChartContract.Operation.maximum("s", null), "f_tie");
        check(tieMax.status == ChartContract.Finding.Status.OK, "exact tie is OK");
        check(tieMax.text.contains("并列"), "exact tie mentions 并列");
        check(tieMax.anchors.size() == 2, "tie keeps both anchors");

        // 11. Summary generation
        List<ChartContract.Finding> summary = ChartEngine.summarize(scores);
        check(summary.size() >= 3, "summary returns multiple structured findings");
    }

    private static void testV03FeaturesAndTrendFallback() {
        ChartContract.Chart scores = ChartContract.DemoCharts.scores();
        List<ChartContract.FeatureMarker> features = ChartEngine.detectFeatures(scores, 0);
        boolean hasPeak = false;
        boolean hasValley = false;
        boolean hasIntersection = false;
        for (ChartContract.FeatureMarker m : features) {
            if (m.type == ChartContract.FeatureMarker.Type.PEAK) hasPeak = true;
            if (m.type == ChartContract.FeatureMarker.Type.VALLEY) hasValley = true;
            if (m.type == ChartContract.FeatureMarker.Type.INTERSECTION) hasIntersection = true;
        }
        check(hasPeak && hasValley && hasIntersection, "scores detects peak, valley, and intersection");

        // Trend-only chart still produces valid interpolated heightRatio and audio frequency!
        ChartContract.Chart trend = ChartContract.DemoCharts.trendOnly();
        double midRatio = ChartEngine.interpolatedHeightRatio(trend, 0, 1.5);
        equal((0.45 + 0.78) / 2.0, midRatio);
        double hz = ChartEngine.frequencyForHeightRatio(midRatio);
        equal(200.0 + midRatio * 320.0, hz);
        equal(200.0, ChartEngine.frequencyForHeightRatio(0));
        equal(520.0, ChartEngine.frequencyForHeightRatio(1));
        check(Double.isNaN(ChartEngine.interpolatedValue(trend, 0, 1.5)), "missing numeric value returns NaN");
    }

    private static void testTurningFeedback() {
        List<ChartContract.FeatureMarker> markers = ChartEngine.detectFeatures(ChartContract.DemoCharts.scores(), 0);
        ChartContract.FeatureMarker peak = TurningFeedback.crossed(markers, 1.9, 2.07, null);
        ChartContract.FeatureMarker valley = TurningFeedback.crossed(markers, 2.9, 3.2, null);
        check(peak != null && TurningFeedback.pulses(peak) == 1, "fast movement catches the peak");
        check(valley != null && TurningFeedback.pulses(valley) == 2, "fast movement catches the valley");
        check(TurningFeedback.crossed(markers, 2.07, 1.98, peak) == null, "jitter does not repeat a cue");
        check(TurningFeedback.crossed(markers, 2.5, 1.9, peak) == peak, "returning after leaving plays the cue");
        check(TurningFeedback.crossed(markers, 3, 3, valley) == null, "staying at a turning point is quiet");

        TurningFeedback.Playback playback = new TurningFeedback.Playback(0, 4, 4000, markers);
        equal(4400, playback.durationMs());
        equal(1.6, playback.positionAt(1600));
        equal(2.0, playback.positionAt(2100));
        equal(2.1, playback.positionAt(2300));
        equal(3.0, playback.positionAt(3300));
        equal(4.0, playback.positionAt(4400));
        TurningFeedback.Playback range = new TurningFeedback.Playback(2, 3, 1000, markers);
        equal(2, range.positionAt(180));
        equal(3, range.positionAt(range.durationMs() - 100));

        Oscillator osc = new Oscillator(RATE);
        osc.reset(320);
        osc.render(new short[RATE / 2], 320, false);
        short[] pcm = new short[RATE / 5];
        osc.startTurningCue(1);
        osc.render(pcm, 320, false);
        check(cueHasSound(pcm, 4, 38), "peak has an audible knock");
        check(!cueHasSound(pcm, 45, 190), "peak has no second knock");
        osc.startTurningCue(2);
        osc.render(pcm, 320, false);
        check(cueHasSound(pcm, 4, 38), "valley has a first knock");
        check(!cueHasSound(pcm, 45, 97), "valley has an audible gap");
        check(cueHasSound(pcm, 104, 138), "valley has a second knock");
    }

    private static boolean cueHasSound(short[] pcm, int fromMs, int toMs) {
        for (int frame = fromMs * RATE / 1000; frame < toMs * RATE / 1000; frame++) {
            if (Math.abs((int) pcm[frame]) > 20) return true;
        }
        return false;
    }

    private static void testV03ContractJson() throws Exception {
        ChartContract.Chart scores = ChartContract.DemoCharts.scores();
        ChartContract.IntentRequest req = new ChartContract.IntentRequest(
                scores, "req-1", "哪个月两组相差最多？", "s1", "p1");
        String reqJson = ContractJson.serializeIntentRequest(req);
        check(reqJson.contains("\"schemaVersion\":\"1.0\""), "schemaVersion present");
        check(reqJson.contains("\"chartId\":\"demo-scores\""), "chartId present");
        check(!reqJson.contains("samples") && !reqJson.contains("70"), "IntentRequest omits numeric table");

        String okJson = "{\"schemaVersion\":\"1.0\",\"chartId\":\"demo-scores\",\"revision\":1,"
                + "\"requestId\":\"req-1\",\"status\":\"ok\","
                + "\"operation\":{\"op\":\"max_gap\",\"seriesIds\":[\"s1\",\"s2\"],\"range\":null}}";
        ChartContract.IntentResponse parsed = ContractJson.parseIntentResponse(okJson, scores, "req-1");
        check(parsed.status == ChartContract.IntentResponse.Status.OK, "parsed OK");
        check(parsed.operation.op == ChartContract.Operation.Op.MAX_GAP, "parsed MAX_GAP");

        // Stale revision must fail with staleChart=true
        String staleJson = "{\"schemaVersion\":\"1.0\",\"chartId\":\"demo-scores\",\"revision\":2,"
                + "\"requestId\":\"req-1\",\"status\":\"clarify\",\"message\":\"x\"}";
        boolean caughtStale = false;
        try {
            ContractJson.parseIntentResponse(staleJson, scores, "req-1");
        } catch (ContractJson.ProtocolException e) {
            caughtStale = e.staleChart;
        }
        check(caughtStale, "stale revision triggers staleChart ProtocolException");

        // Invalid reversed range must fail
        String badRangeJson = "{\"schemaVersion\":\"1.0\",\"chartId\":\"demo-scores\",\"revision\":1,"
                + "\"requestId\":\"req-1\",\"status\":\"ok\","
                + "\"operation\":{\"op\":\"decline\",\"seriesId\":\"s1\","
                + "\"range\":{\"startPointId\":\"p4\",\"endPointId\":\"p2\"}}}";
        boolean caughtBadRange = false;
        try {
            ContractJson.parseIntentResponse(badRangeJson, scores, "req-1");
        } catch (ContractJson.ProtocolException e) {
            caughtBadRange = true;
        }
        check(caughtBadRange, "reversed range rejected");

        // ExplainRequest & ExplainResponse roundtrip
        ChartContract.Finding f = ChartEngine.execute(scores, parsed.operation, "f1");
        List<ChartContract.Finding> findings = Collections.singletonList(f);
        String expReqJson = ContractJson.serializeExplainRequest(
                new ChartContract.ExplainRequest(scores, "req-1", "哪个月两组相差最多？", findings));
        check(expReqJson.contains("\"factId\":\"f1\"") && expReqJson.contains("\"kind\":\"point\""),
                "ExplainRequest serializes Finding and Anchor");

        String expResJson = "{\"schemaVersion\":\"1.0\",\"chartId\":\"demo-scores\",\"revision\":1,"
                + "\"requestId\":\"req-1\",\"segments\":[{\"text\":\"四月相差28分。\",\"factIds\":[\"f1\"]}]}";
        ChartContract.ExplainResponse expRes = ContractJson.parseExplainResponse(
                expResJson, scores, "req-1", findings);
        check(expRes.segments.size() == 1 && "f1".equals(expRes.segments.get(0).factIds.get(0)),
                "ExplainResponse parsed");
    }

    private static void testV03LocalIntentParser() {
        ChartContract.Chart scores = ChartContract.DemoCharts.scores();

        ChartContract.IntentResponse maxGap = LocalIntentParser.parse(
                scores, "r1", "s1", "p1", "哪个月两组相差最多？");
        check(maxGap.status == ChartContract.IntentResponse.Status.OK
                && maxGap.operation.op == ChartContract.Operation.Op.MAX_GAP, "parse max_gap");

        ChartContract.IntentResponse decRange = LocalIntentParser.parse(
                scores, "r2", "s1", "p1", "乙组二月到五月哪段下降过？");
        check(decRange.status == ChartContract.IntentResponse.Status.OK
                && decRange.operation.op == ChartContract.Operation.Op.DECLINE
                && "s2".equals(decRange.operation.seriesId)
                && decRange.operation.range != null
                && "p2".equals(decRange.operation.range.startPointId)
                && "p5".equals(decRange.operation.range.endPointId), "parse ranged decline");

        ChartContract.IntentResponse maxOp = LocalIntentParser.parse(
                scores, "r3", "s1", "p1", "甲组什么时候最高？");
        check(maxOp.status == ChartContract.IntentResponse.Status.OK
                && maxOp.operation.op == ChartContract.Operation.Op.MAXIMUM, "parse maximum");

        ChartContract.IntentResponse cmpOp = LocalIntentParser.parse(
                scores, "r4", "s1", "p3", "比较当前位置两组差多少");
        check(cmpOp.status == ChartContract.IntentResponse.Status.OK
                && cmpOp.operation.op == ChartContract.Operation.Op.COMPARE
                && "p3".equals(cmpOp.operation.pointId), "parse compare at current point");

        ChartContract.IntentResponse lookupOp = LocalIntentParser.parse(
                scores, "r5", "s1", "p1", "乙组四月是多少分？");
        check(lookupOp.status == ChartContract.IntentResponse.Status.OK
                && lookupOp.operation.op == ChartContract.Operation.Op.LOOKUP
                && "s2".equals(lookupOp.operation.seriesId)
                && "p4".equals(lookupOp.operation.pointId), "parse lookup");

        ChartContract.IntentResponse whyOp = LocalIntentParser.parse(
                scores, "r6", "s1", "p1", "为什么甲组四月下降了？");
        check(whyOp.status == ChartContract.IntentResponse.Status.UNSUPPORTED, "causal why -> UNSUPPORTED");

        ChartContract.IntentResponse unclearOp = LocalIntentParser.parse(
                scores, "r7", "s1", "p1", "你好");
        check(unclearOp.status == ChartContract.IntentResponse.Status.CLARIFY, "unclear -> CLARIFY");
        check(LocalIntentParser.isSummaryQuestion("听图表摘要"), "summary detected");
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
