package com.touchcurve.app;

import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Coordinates v1.0 cloud Q&A (/api/v1/chart/intent + /api/v1/chart/explain)
 * with local computation and automatic offline fallback.
 */
final class CloudQaClient {
    enum Source {
        OFFLINE("离线本地计算"),
        CLOUD("云端讲解"),
        CLOUD_LOCAL_FALLBACK("云端解析 · 本地结论"),
        OFFLINE_FALLBACK("网络不可用 · 已切回离线");

        final String label;

        Source(String label) {
            this.label = label;
        }
    }

    enum ReplyKind {
        ANSWER,
        CLARIFY,
        UNSUPPORTED
    }

    static final class QaResult {
        final String chartId;
        final int revision;
        final Source source;
        final ReplyKind replyKind;
        final List<ChartContract.ExplainSegment> segments;
        final List<ChartContract.Finding> findings;
        final String note;

        QaResult(String chartId, int revision, Source source, ReplyKind replyKind,
                 List<ChartContract.ExplainSegment> segments, List<ChartContract.Finding> findings, String note) {
            this.chartId = chartId;
            this.revision = revision;
            this.source = source;
            this.replyKind = replyKind;
            this.segments = Collections.unmodifiableList(new ArrayList<>(segments));
            this.findings = Collections.unmodifiableList(new ArrayList<>(findings));
            this.note = note;
        }

        ChartContract.Finding findById(String factId) {
            for (ChartContract.Finding f : findings) {
                if (f.factId.equals(factId)) return f;
            }
            return null;
        }

        String combinedText() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < segments.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(segments.get(i).text);
            }
            return sb.toString();
        }
    }

    interface Callback {
        void onResult(QaResult result);
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean shutDown;

    void ask(String rawBaseUrl, ChartContract.Chart chart, String activeSeriesId,
             String currentPointId, String question, Callback callback) {
        String baseUrl = normalizeBaseUrl(rawBaseUrl);
        if (LocalIntentParser.isSummaryQuestion(question)) {
            summarize(baseUrl, chart, callback);
            return;
        }
        String requestId = UUID.randomUUID().toString();
        if (baseUrl == null) {
            QaResult local = runLocalQa(chart, requestId, activeSeriesId, currentPointId, question,
                    Source.OFFLINE, null);
            postResult(callback, local);
            return;
        }
        executor.execute(() -> {
            if (shutDown) return;
            QaResult result = executeCloudQa(baseUrl, chart, requestId, activeSeriesId, currentPointId, question);
            postResult(callback, result);
        });
    }

    void summarize(String rawBaseUrl, ChartContract.Chart chart, Callback callback) {
        String baseUrl = normalizeBaseUrl(rawBaseUrl);
        List<ChartContract.Finding> summaryFindings = ChartEngine.summarize(chart);
        if (baseUrl == null) {
            postResult(callback, buildLocalSummaryResult(chart, summaryFindings, Source.OFFLINE, null));
            return;
        }
        String requestId = UUID.randomUUID().toString();
        executor.execute(() -> {
            if (shutDown) return;
            try {
                ChartContract.ExplainRequest explainReq = new ChartContract.ExplainRequest(
                        chart, requestId, "请生成图表摘要", summaryFindings);
                String explainJson = postJson(baseUrl + "/api/v1/chart/explain",
                        ContractJson.serializeExplainRequest(explainReq));
                ChartContract.ExplainResponse explainRes = ContractJson.parseExplainResponse(
                        explainJson, chart, requestId, summaryFindings);
                postResult(callback, new QaResult(
                        chart.chartId, chart.revision, Source.CLOUD, ReplyKind.ANSWER,
                        explainRes.segments, summaryFindings, null));
            } catch (ContractJson.ProtocolException e) {
                String note = e.staleChart ? "图表已更新，已使用本地摘要。" : "云端摘要校验失败，已切换本地摘要。";
                postResult(callback, buildLocalSummaryResult(chart, summaryFindings, Source.CLOUD_LOCAL_FALLBACK, note));
            } catch (IOException e) {
                postResult(callback, buildLocalSummaryResult(
                        chart, summaryFindings, Source.OFFLINE_FALLBACK, "无法连接云端，已使用离线本地摘要。"));
            }
        });
    }

    void shutdown() {
        shutDown = true;
        executor.shutdownNow();
    }

    private QaResult executeCloudQa(
            String baseUrl, ChartContract.Chart chart, String requestId,
            String activeSeriesId, String currentPointId, String question) {
        ChartContract.IntentResponse intentRes;
        try {
            ChartContract.IntentRequest intentReq = new ChartContract.IntentRequest(
                    chart, requestId, question, activeSeriesId, currentPointId);
            String intentJson = postJson(baseUrl + "/api/v1/chart/intent",
                    ContractJson.serializeIntentRequest(intentReq));
            intentRes = ContractJson.parseIntentResponse(intentJson, chart, requestId);
        } catch (ContractJson.ProtocolException e) {
            if (e.staleChart) {
                return new QaResult(
                        chart.chartId, chart.revision, Source.CLOUD, ReplyKind.CLARIFY,
                        Collections.singletonList(new ChartContract.ExplainSegment(
                                "图表内容已切换或更新，请重新提问。", Collections.emptyList())),
                        Collections.emptyList(),
                        "版本校验提示"
                );
            }
            return runLocalQa(chart, requestId, activeSeriesId, currentPointId, question,
                    Source.OFFLINE_FALLBACK, "云端解析返回格式异常，已切换离线解析。");
        } catch (IOException e) {
            return runLocalQa(chart, requestId, activeSeriesId, currentPointId, question,
                    Source.OFFLINE_FALLBACK, "云端服务暂不可达，已切换离线本地解答。");
        }

        if (intentRes.status == ChartContract.IntentResponse.Status.CLARIFY) {
            return new QaResult(
                    chart.chartId, chart.revision, Source.CLOUD, ReplyKind.CLARIFY,
                    Collections.singletonList(new ChartContract.ExplainSegment(
                            intentRes.message, Collections.emptyList())),
                    Collections.emptyList(), null
            );
        }
        if (intentRes.status == ChartContract.IntentResponse.Status.UNSUPPORTED) {
            return new QaResult(
                    chart.chartId, chart.revision, Source.CLOUD, ReplyKind.UNSUPPORTED,
                    Collections.singletonList(new ChartContract.ExplainSegment(
                            intentRes.message, Collections.emptyList())),
                    Collections.emptyList(), null
            );
        }

        ChartContract.Finding finding = ChartEngine.execute(chart, intentRes.operation, "f1");
        List<ChartContract.Finding> findings = Collections.singletonList(finding);
        try {
            ChartContract.ExplainRequest explainReq = new ChartContract.ExplainRequest(
                    chart, requestId, question, findings);
            String explainJson = postJson(baseUrl + "/api/v1/chart/explain",
                    ContractJson.serializeExplainRequest(explainReq));
            ChartContract.ExplainResponse explainRes = ContractJson.parseExplainResponse(
                    explainJson, chart, requestId, findings);
            return new QaResult(
                    chart.chartId, chart.revision, Source.CLOUD, ReplyKind.ANSWER,
                    explainRes.segments, findings, null);
        } catch (ContractJson.ProtocolException | IOException e) {
            return new QaResult(
                    chart.chartId, chart.revision, Source.CLOUD_LOCAL_FALLBACK, ReplyKind.ANSWER,
                    Collections.singletonList(new ChartContract.ExplainSegment(
                            finding.text, Collections.singletonList(finding.factId))),
                    findings,
                    "云端讲解不可用，已播报本地计算结论。"
            );
        }
    }

    private QaResult runLocalQa(
            ChartContract.Chart chart, String requestId, String activeSeriesId,
            String currentPointId, String question, Source source, String note) {
        ChartContract.IntentResponse intent = LocalIntentParser.parse(
                chart, requestId, activeSeriesId, currentPointId, question);
        if (intent.status == ChartContract.IntentResponse.Status.CLARIFY) {
            return new QaResult(
                    chart.chartId, chart.revision, source, ReplyKind.CLARIFY,
                    Collections.singletonList(new ChartContract.ExplainSegment(
                            intent.message, Collections.emptyList())),
                    Collections.emptyList(), note
            );
        }
        if (intent.status == ChartContract.IntentResponse.Status.UNSUPPORTED) {
            return new QaResult(
                    chart.chartId, chart.revision, source, ReplyKind.UNSUPPORTED,
                    Collections.singletonList(new ChartContract.ExplainSegment(
                            intent.message, Collections.emptyList())),
                    Collections.emptyList(), note
            );
        }
        ChartContract.Finding finding = ChartEngine.execute(chart, intent.operation, "f1");
        return new QaResult(
                chart.chartId, chart.revision, source, ReplyKind.ANSWER,
                Collections.singletonList(new ChartContract.ExplainSegment(
                        finding.text, Collections.singletonList(finding.factId))),
                Collections.singletonList(finding), note
        );
    }

    private QaResult buildLocalSummaryResult(
            ChartContract.Chart chart, List<ChartContract.Finding> findings, Source source, String note) {
        List<ChartContract.ExplainSegment> segments = new ArrayList<>(findings.size());
        for (ChartContract.Finding f : findings) {
            segments.add(new ChartContract.ExplainSegment(f.text, Collections.singletonList(f.factId)));
        }
        return new QaResult(
                chart.chartId, chart.revision, source, ReplyKind.ANSWER,
                segments, findings, note
        );
    }

    private void postResult(Callback callback, QaResult result) {
        if (shutDown) return;
        main.post(() -> {
            if (!shutDown) callback.onResult(result);
        });
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String postJson(String urlString, String body) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(10000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String response = stream == null ? "" : readAllUtf8(stream);
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + ": " + response);
            }
            return response;
        } finally {
            conn.disconnect();
        }
    }

    private static String readAllUtf8(InputStream stream) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
