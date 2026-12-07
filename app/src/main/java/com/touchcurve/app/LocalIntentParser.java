package com.touchcurve.app;

import java.util.ArrayList;
import java.util.List;

/** Pure-Java offline Chinese question parser producing v1.0 IntentResponse objects. */
final class LocalIntentParser {
    private LocalIntentParser() {}

    static boolean isSummaryQuestion(String question) {
        if (question == null) return false;
        String q = question.trim();
        return q.contains("摘要") || q.contains("总结") || q.contains("概览") || q.contains("总体情况");
    }

    static ChartContract.IntentResponse parse(
            ChartContract.Chart chart, String requestId, String activeSeriesId,
            String currentPointId, String question) {
        String q = question == null ? "" : question.trim();
        if (q.isEmpty()) {
            return ChartContract.IntentResponse.clarify(chart, requestId, buildClarifyHint(chart));
        }

        // External attribution / why questions: explain observable chart facts need external material.
        if (containsAny(q, "为什么", "原因", "怎么回事", "为何", "影响因素")) {
            return ChartContract.IntentResponse.unsupported(
                    chart,
                    requestId,
                    "图表仅呈现数值变化，无法直接判断背后原因。您可以先查数值或对比差距，再结合教材或笔记分析原因。"
            );
        }

        List<Integer> matchedSeries = matchSeriesIndices(chart, q);
        List<Integer> matchedPoints = matchPointIndices(chart, q);
        ChartContract.PointRange range = extractRange(chart, matchedPoints, q);

        String targetSeriesId = !matchedSeries.isEmpty()
                ? chart.series.get(matchedSeries.get(0)).seriesId
                : resolveActiveSeriesId(chart, activeSeriesId);

        // 1. Max gap between two series
        if (containsAny(q, "相差最多", "差距最大", "差值最大", "差得最多", "差距最悬殊", "差最多")) {
            if (chart.seriesCount() < 2) {
                return ChartContract.IntentResponse.unsupported(
                        chart, requestId, "当前图表只有一条曲线，无法比较两条曲线的差距。");
            }
            return ChartContract.IntentResponse.ok(
                    chart,
                    requestId,
                    ChartContract.Operation.maxGap(
                            chart.series.get(0).seriesId,
                            chart.series.get(1).seriesId,
                            range
                    )
            );
        }

        // 2. Decline / downward interval
        if (containsAny(q, "下降", "降低", "下跌", "回落", "减少", "下滑", "哪段降")) {
            return ChartContract.IntentResponse.ok(
                    chart,
                    requestId,
                    ChartContract.Operation.decline(targetSeriesId, range)
            );
        }

        // 3. Maximum point
        if (containsAny(q, "最高", "最大", "峰值", "最多", "顶峰")) {
            if (matchedSeries.isEmpty() && chart.seriesCount() == 2 && containsAny(q, "两组", "两条")) {
                return ChartContract.IntentResponse.clarify(
                        chart,
                        requestId,
                        "您想查询哪一组的最大值？请说明「" + chart.seriesName(0) + "」或「"
                                + chart.seriesName(1) + "」。"
                );
            }
            return ChartContract.IntentResponse.ok(
                    chart,
                    requestId,
                    ChartContract.Operation.maximum(targetSeriesId, range)
            );
        }

        // 4. Compare two series at a point
        if (containsAny(q, "比较", "对比", "相差", "差距", "差多少")) {
            if (chart.seriesCount() < 2) {
                return ChartContract.IntentResponse.unsupported(
                        chart, requestId, "当前图表只有一条曲线，无法进行双线比较。");
            }
            String pointId = resolveSinglePointId(chart, matchedPoints, currentPointId, q);
            if (pointId == null) {
                return ChartContract.IntentResponse.clarify(
                        chart,
                        requestId,
                        "请说明要比较哪一个位置，例如「比较" + chart.pointLabel(0) + "两组数值」。"
                );
            }
            return ChartContract.IntentResponse.ok(
                    chart,
                    requestId,
                    ChartContract.Operation.compare(
                            chart.series.get(0).seriesId,
                            chart.series.get(1).seriesId,
                            pointId
                    )
            );
        }

        // 5. Lookup specific point
        if (!matchedPoints.isEmpty() || containsAny(q, "当前点", "当前位置", "这里", "多少", "数值", "查")) {
            String pointId = resolveSinglePointId(chart, matchedPoints, currentPointId, q);
            if (pointId == null) {
                return ChartContract.IntentResponse.clarify(
                        chart,
                        requestId,
                        "您想查询哪一个位置的数据？当前图表包含：" + joinAllPointLabels(chart) + "。"
                );
            }
            return ChartContract.IntentResponse.ok(
                    chart,
                    requestId,
                    ChartContract.Operation.lookup(targetSeriesId, pointId)
            );
        }

        return ChartContract.IntentResponse.clarify(chart, requestId, buildClarifyHint(chart));
    }

    private static List<Integer> matchSeriesIndices(ChartContract.Chart chart, String q) {
        List<Integer> matches = new ArrayList<>();
        for (int i = 0; i < chart.seriesCount(); i++) {
            String name = chart.seriesName(i);
            if (q.contains(name)) {
                matches.add(i);
            } else if (name.endsWith("组") && name.length() >= 2 && q.contains(name.substring(0, name.length() - 1))) {
                matches.add(i);
            }
        }
        if (matches.isEmpty()) {
            if (containsAny(q, "第一条", "第一组", "系列一", "曲线一")) matches.add(0);
            if (chart.seriesCount() > 1 && containsAny(q, "第二条", "第二组", "系列二", "曲线二")) matches.add(1);
        }
        return matches;
    }

    private static List<Integer> matchPointIndices(ChartContract.Chart chart, String q) {
        List<Integer> matches = new ArrayList<>();
        for (int i = 0; i < chart.pointCount(); i++) {
            String label = chart.pointLabel(i);
            if (q.contains(label)) {
                matches.add(i);
            }
        }
        // Preserve order of appearance in question when detecting ranges like "五月到二月" or "二月到四月".
        matches.sort((a, b) -> Integer.compare(q.indexOf(chart.pointLabel(a)), q.indexOf(chart.pointLabel(b))));
        return matches;
    }

    private static ChartContract.PointRange extractRange(
            ChartContract.Chart chart, List<Integer> matchedPoints, String q) {
        if (matchedPoints.size() >= 2 && containsAny(q, "到", "至", "之间", "期间", "范围")) {
            int first = matchedPoints.get(0);
            int second = matchedPoints.get(1);
            int start = Math.min(first, second);
            int end = Math.max(first, second);
            return new ChartContract.PointRange(
                    chart.xAxis.points.get(start).pointId,
                    chart.xAxis.points.get(end).pointId
            );
        }
        return null;
    }

    private static String resolveSinglePointId(
            ChartContract.Chart chart, List<Integer> matchedPoints, String currentPointId, String q) {
        if (!matchedPoints.isEmpty()) {
            return chart.xAxis.points.get(matchedPoints.get(0)).pointId;
        }
        if (containsAny(q, "当前", "这里", "这个点", "本点", "本月") && currentPointId != null
                && chart.indexOfPoint(currentPointId) >= 0) {
            return currentPointId;
        }
        return null;
    }

    private static String resolveActiveSeriesId(ChartContract.Chart chart, String activeSeriesId) {
        if (activeSeriesId != null && chart.indexOfSeries(activeSeriesId) >= 0) {
            return activeSeriesId;
        }
        return chart.series.get(0).seriesId;
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String k : keywords) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private static String joinAllPointLabels(ChartContract.Chart chart) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < chart.pointCount(); i++) {
            if (i > 0) sb.append("、");
            sb.append(chart.pointLabel(i));
        }
        return sb.toString();
    }

    private static String buildClarifyHint(ChartContract.Chart chart) {
        String s0 = chart.seriesName(0);
        String pMid = chart.pointLabel(Math.min(2, chart.pointCount() - 1));
        if (chart.seriesCount() == 2) {
            return "您可以问我：「" + s0 + "哪段下降过？」「" + s0 + "什么时候最高？」「哪个位置两组相差最多？」或「"
                    + pMid + "两组差多少？」。";
        }
        return "您可以问我：「" + s0 + "哪段下降过？」「" + s0 + "什么时候最高？」或「" + pMid + "数值是多少？」。";
    }
}
