package com.touchcurve.app;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class CoreTests {
    private static final int RATE = 48000;

    public static void main(String[] args) throws Exception {
        testLegacyV02Core();
        testCurveSonification();
        testV03ContractAndDemoCharts();
        testV03OperationsAndUncertainty();
        testV03FeaturesAndTrendFallback();
        testV03ContractJson();
        testV03LocalIntentParser();
        System.out.println("PASS: charts, sonification, turning points, JSON codec, and local parser.");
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
    }

    private static void testCurveSonification() {
        ChartContract.Chart scores = ChartContract.DemoCharts.scores();
        ChartEngine.Sound rising = ChartEngine.curveSound(scores, 0, 2, true);
        ChartEngine.Sound falling = ChartEngine.curveSound(scores, 0, 2, false);
        check(rising.direction == ChartEngine.Direction.RISING, "incoming slope at the peak is rising");
        check(falling.direction == ChartEngine.Direction.FALLING, "outgoing slope at the peak is falling");
        equal(rising.gain, falling.gain);
        ChartEngine.Sound slightDecline = ChartEngine.curveSound(scores, 1, 2.4, false);
        check(slightDecline.direction == ChartEngine.Direction.FALLING, "one point decline keeps the xiao voice");
        check(slightDecline.notesPerSecond < falling.notesPerSecond, "a steeper decline has faster notes");
        check(ChartEngine.curveSound(scores, 0, 3, true).gain < falling.gain, "lower values play more softly");

        boolean[] turns = ChartEngine.turningPoints(scores, 0);
        check(Arrays.equals(new boolean[]{false, false, true, true, false}, turns),
                "only the active curve's peaks and valleys vibrate");
        equal(2, ChartEngine.crossedTurn(turns, 1.6, 2.4));
        equal(3, ChartEngine.crossedTurn(turns, 3.4, 2.6));
        equal(-1, ChartEngine.crossedTurn(turns, 2, 2));
        equal(-1, ChartEngine.crossedTurn(turns, 2.1, 2.9));
        boolean[] gentleTurns = ChartEngine.turningPoints(scores, 1);
        equal(2, ChartEngine.crossedTurn(gentleTurns, 1.8, 2.2));

        Oscillator osc = new Oscillator(RATE);
        short[] bamboo = new short[RATE];
        short[] xiao = new short[RATE];
        ChartEngine.Sound bambooNote = new ChartEngine.Sound(rising.direction, rising.gain, 0);
        ChartEngine.Sound xiaoNote = new ChartEngine.Sound(falling.direction, falling.gain, 0);
        osc.reset(bambooNote);
        osc.render(bamboo, bambooNote);
        osc.render(xiao, xiaoNote);
        check(bamboo[0] == 0, "attack begins at silence");
        check(Math.abs(xiao[0] - bamboo[RATE - 1]) < 600, "switching instruments preserves waveform continuity");
        check(measuredHz(bamboo, 24000, 48000) > 400, "bamboo uses the higher register");
        check(measuredHz(xiao, 24000, 48000) < 300, "xiao uses the lower register");
        for (short s : bamboo) check(Math.abs((int) s) < 12000, "safe bamboo amplitude");
        for (short s : xiao) check(Math.abs((int) s) < 12000, "safe xiao amplitude");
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
        ChartEngine.Sound trendSound = ChartEngine.curveSound(trend, 0, 1.5, false);
        check(trendSound != null && trendSound.gain > 0, "trend chart still produces audio");
        check(Double.isNaN(ChartEngine.interpolatedValue(trend, 0, 1.5)), "missing numeric value returns NaN");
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
