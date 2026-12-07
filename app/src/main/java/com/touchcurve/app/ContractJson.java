package com.touchcurve.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Pure-Java UTF-8 JSON serializer/validator for the v1.0 TouchCurve Q&A contract. */
final class ContractJson {
    private ContractJson() {}

    static final class ProtocolException extends Exception {
        private static final long serialVersionUID = 1L;
        final boolean staleChart;

        ProtocolException(String message, boolean staleChart) {
            super(message);
            this.staleChart = staleChart;
        }
    }

    static String serializeIntentRequest(ChartContract.IntentRequest req) {
        StringBuilder sb = new StringBuilder(512);
        sb.append('{');
        writeField(sb, "schemaVersion", req.schemaVersion, true);
        writeField(sb, "chartId", req.chartId, true);
        writeIntField(sb, "revision", req.revision, true);
        writeField(sb, "requestId", req.requestId, true);
        writeField(sb, "question", req.question, true);
        writeKey(sb, "context");
        sb.append('{');
        writeField(sb, "title", req.chart.title, true);
        writeKey(sb, "series");
        sb.append('[');
        for (int i = 0; i < req.chart.seriesCount(); i++) {
            if (i > 0) sb.append(',');
            ChartContract.Series s = req.chart.series.get(i);
            sb.append('{');
            writeField(sb, "seriesId", s.seriesId, true);
            writeField(sb, "name", s.name, false);
            sb.append('}');
        }
        sb.append("],");
        writeKey(sb, "points");
        sb.append('[');
        for (int i = 0; i < req.chart.pointCount(); i++) {
            if (i > 0) sb.append(',');
            ChartContract.Point p = req.chart.xAxis.points.get(i);
            sb.append('{');
            writeField(sb, "pointId", p.pointId, true);
            writeField(sb, "label", p.label, false);
            sb.append('}');
        }
        sb.append("],");
        writeField(sb, "activeSeriesId", req.activeSeriesId, true);
        writeField(sb, "currentPointId", req.currentPointId, false);
        sb.append('}');
        sb.append('}');
        return sb.toString();
    }

    static String serializeExplainRequest(ChartContract.ExplainRequest req) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append('{');
        writeField(sb, "schemaVersion", req.schemaVersion, true);
        writeField(sb, "chartId", req.chartId, true);
        writeIntField(sb, "revision", req.revision, true);
        writeField(sb, "requestId", req.requestId, true);
        writeField(sb, "question", req.question, true);
        writeField(sb, "unit", req.unit, true);
        writeKey(sb, "findings");
        sb.append('[');
        for (int i = 0; i < req.findings.size(); i++) {
            if (i > 0) sb.append(',');
            writeFinding(sb, req.findings.get(i));
        }
        sb.append(']');
        sb.append('}');
        return sb.toString();
    }

    static ChartContract.IntentResponse parseIntentResponse(
            String json, ChartContract.Chart chart, String expectedRequestId) throws ProtocolException {
        Map<String, Object> obj = asObject(parseValue(json), "IntentResponse");
        validateEnvelope(obj, chart, expectedRequestId);

        String statusStr = requireString(obj, "status");
        if ("ok".equals(statusStr)) {
            Map<String, Object> opObj = asObject(obj.get("operation"), "operation");
            ChartContract.Operation op = parseOperation(opObj, chart);
            return ChartContract.IntentResponse.ok(chart, expectedRequestId, op);
        }
        if ("clarify".equals(statusStr)) {
            return ChartContract.IntentResponse.clarify(chart, expectedRequestId, requireNonBlankString(obj, "message"));
        }
        if ("unsupported".equals(statusStr)) {
            return ChartContract.IntentResponse.unsupported(chart, expectedRequestId, requireNonBlankString(obj, "message"));
        }
        throw new ProtocolException("Unknown IntentResponse status: " + statusStr, false);
    }

    static ChartContract.ExplainResponse parseExplainResponse(
            String json, ChartContract.Chart chart, String expectedRequestId, List<ChartContract.Finding> localFindings)
            throws ProtocolException {
        Map<String, Object> obj = asObject(parseValue(json), "ExplainResponse");
        validateEnvelope(obj, chart, expectedRequestId);

        Set<String> validFactIds = new HashSet<>();
        for (ChartContract.Finding f : localFindings) {
            validFactIds.add(f.factId);
        }

        List<Object> segArray = asArray(obj.get("segments"), "segments");
        if (segArray.isEmpty()) {
            throw new ProtocolException("ExplainResponse segments cannot be empty", false);
        }
        List<ChartContract.ExplainSegment> segments = new ArrayList<>(segArray.size());
        for (Object item : segArray) {
            Map<String, Object> segObj = asObject(item, "segment");
            String text = requireNonBlankString(segObj, "text");
            List<Object> rawFactIds = asArray(segObj.get("factIds"), "factIds");
            List<String> factIds = new ArrayList<>(rawFactIds.size());
            for (Object fidObj : rawFactIds) {
                if (!(fidObj instanceof String)) {
                    throw new ProtocolException("factId must be string", false);
                }
                String fid = (String) fidObj;
                if (!validFactIds.contains(fid)) {
                    throw new ProtocolException("Unknown factId in ExplainResponse: " + fid, false);
                }
                factIds.add(fid);
            }
            segments.add(new ChartContract.ExplainSegment(text, factIds));
        }
        return new ChartContract.ExplainResponse(
                chart.schemaVersion, chart.chartId, chart.revision, expectedRequestId, segments);
    }

    private static void validateEnvelope(
            Map<String, Object> obj, ChartContract.Chart chart, String expectedRequestId) throws ProtocolException {
        String schemaVersion = requireString(obj, "schemaVersion");
        if (!ChartContract.SCHEMA_VERSION.equals(schemaVersion)) {
            throw new ProtocolException("Unsupported schemaVersion: " + schemaVersion, false);
        }
        String chartId = requireString(obj, "chartId");
        int revision = requireInt(obj, "revision");
        if (!chart.chartId.equals(chartId) || chart.revision != revision) {
            throw new ProtocolException("Chart updated or mismatched; please re-ask", true);
        }
        String requestId = requireString(obj, "requestId");
        if (!expectedRequestId.equals(requestId)) {
            throw new ProtocolException("Mismatched requestId: " + requestId, false);
        }
    }

    private static ChartContract.Operation parseOperation(Map<String, Object> opObj, ChartContract.Chart chart)
            throws ProtocolException {
        String op = requireString(opObj, "op");
        try {
            if ("lookup".equals(op)) {
                String seriesId = requireValidSeriesId(opObj, "seriesId", chart);
                String pointId = requireValidPointId(opObj, "pointId", chart);
                return ChartContract.Operation.lookup(seriesId, pointId);
            }
            if ("compare".equals(op)) {
                String[] pair = requireSeriesPair(opObj, chart);
                String pointId = requireValidPointId(opObj, "pointId", chart);
                return ChartContract.Operation.compare(pair[0], pair[1], pointId);
            }
            if ("maximum".equals(op)) {
                String seriesId = requireValidSeriesId(opObj, "seriesId", chart);
                ChartContract.PointRange range = parseOptionalRange(opObj.get("range"), chart);
                return ChartContract.Operation.maximum(seriesId, range);
            }
            if ("max_gap".equals(op)) {
                String[] pair = requireSeriesPair(opObj, chart);
                ChartContract.PointRange range = parseOptionalRange(opObj.get("range"), chart);
                return ChartContract.Operation.maxGap(pair[0], pair[1], range);
            }
            if ("decline".equals(op)) {
                String seriesId = requireValidSeriesId(opObj, "seriesId", chart);
                ChartContract.PointRange range = parseOptionalRange(opObj.get("range"), chart);
                return ChartContract.Operation.decline(seriesId, range);
            }
            throw new ProtocolException("Unsupported operation: " + op, false);
        } catch (IllegalArgumentException e) {
            throw new ProtocolException(e.getMessage(), false);
        }
    }

    private static String requireValidSeriesId(Map<String, Object> obj, String key, ChartContract.Chart chart)
            throws ProtocolException {
        String id = requireNonBlankString(obj, key);
        if (chart.indexOfSeries(id) < 0) {
            throw new ProtocolException("Unknown seriesId in operation: " + id, false);
        }
        return id;
    }

    private static String requireValidPointId(Map<String, Object> obj, String key, ChartContract.Chart chart)
            throws ProtocolException {
        String id = requireNonBlankString(obj, key);
        if (chart.indexOfPoint(id) < 0) {
            throw new ProtocolException("Unknown pointId in operation: " + id, false);
        }
        return id;
    }

    private static String[] requireSeriesPair(Map<String, Object> obj, ChartContract.Chart chart)
            throws ProtocolException {
        List<Object> raw = asArray(obj.get("seriesIds"), "seriesIds");
        if (raw.size() != 2 || !(raw.get(0) instanceof String) || !(raw.get(1) instanceof String)) {
            throw new ProtocolException("seriesIds must be a Pair of 2 strings", false);
        }
        String a = (String) raw.get(0);
        String b = (String) raw.get(1);
        if (a.equals(b) || chart.indexOfSeries(a) < 0 || chart.indexOfSeries(b) < 0) {
            throw new ProtocolException("Invalid seriesIds pair", false);
        }
        return new String[]{a, b};
    }

    private static ChartContract.PointRange parseOptionalRange(Object rawRange, ChartContract.Chart chart)
            throws ProtocolException {
        if (rawRange == null) return null;
        Map<String, Object> rangeObj = asObject(rawRange, "range");
        String startId = requireValidPointId(rangeObj, "startPointId", chart);
        String endId = requireValidPointId(rangeObj, "endPointId", chart);
        if (chart.indexOfPoint(startId) > chart.indexOfPoint(endId)) {
            throw new ProtocolException("range startPointId cannot be after endPointId", false);
        }
        return new ChartContract.PointRange(startId, endId);
    }

    private static void writeFinding(StringBuilder sb, ChartContract.Finding f) {
        sb.append('{');
        writeField(sb, "factId", f.factId, true);
        writeField(sb, "status", f.status.wire, true);
        writeField(sb, "text", f.text, true);
        writeKey(sb, "anchors");
        sb.append('[');
        for (int i = 0; i < f.anchors.size(); i++) {
            if (i > 0) sb.append(',');
            writeAnchor(sb, f.anchors.get(i));
        }
        sb.append("],");
        writeKey(sb, "evidence");
        sb.append('[');
        for (int i = 0; i < f.evidence.size(); i++) {
            if (i > 0) sb.append(',');
            ChartContract.Evidence ev = f.evidence.get(i);
            sb.append('{');
            writeField(sb, "pointId", ev.pointId, true);
            writeField(sb, "seriesId", ev.seriesId, true);
            writeKey(sb, "reading");
            writeReading(sb, ev.reading);
            sb.append('}');
        }
        sb.append("],");
        writeKey(sb, "difference");
        if (f.difference == null) {
            sb.append("null");
        } else {
            writeReading(sb, f.difference);
        }
        sb.append('}');
    }

    private static void writeAnchor(StringBuilder sb, ChartContract.Anchor a) {
        sb.append('{');
        writeField(sb, "kind", a.kind.wire, true);
        if (a.kind == ChartContract.Anchor.Kind.POINT) {
            writeField(sb, "pointId", a.pointId, true);
        } else {
            writeField(sb, "startPointId", a.startPointId, true);
            writeField(sb, "endPointId", a.endPointId, true);
        }
        writeKey(sb, "seriesIds");
        writeStringArray(sb, a.seriesIds);
        sb.append('}');
    }

    private static void writeReading(StringBuilder sb, ChartContract.Reading r) {
        sb.append('{');
        writeField(sb, "quality", r.quality.wire, true);
        if (r.quality == ChartContract.Reading.Quality.EXACT) {
            writeKey(sb, "value");
            sb.append(formatJsonNumber(r.value));
        } else if (r.quality == ChartContract.Reading.Quality.ESTIMATED) {
            writeKey(sb, "value");
            sb.append(formatJsonNumber(r.value)).append(',');
            writeKey(sb, "bounds");
            if (r.bounds == null) {
                sb.append("null");
            } else {
                sb.append('{');
                writeKey(sb, "min");
                sb.append(formatJsonNumber(r.bounds.min)).append(',');
                writeKey(sb, "max");
                sb.append(formatJsonNumber(r.bounds.max));
                sb.append('}');
            }
        } else {
            writeKey(sb, "value");
            sb.append("null,");
            writeField(sb, "reason", r.reason, false);
        }
        sb.append('}');
    }

    private static void writeStringArray(StringBuilder sb, List<String> items) {
        sb.append('[');
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            writeJsonString(sb, items.get(i));
        }
        sb.append(']');
    }

    private static void writeKey(StringBuilder sb, String key) {
        writeJsonString(sb, key);
        sb.append(':');
    }

    private static void writeField(StringBuilder sb, String key, String value, boolean comma) {
        writeKey(sb, key);
        if (value == null) sb.append("null");
        else writeJsonString(sb, value);
        if (comma) sb.append(',');
    }

    private static void writeIntField(StringBuilder sb, String key, int value, boolean comma) {
        writeKey(sb, key);
        sb.append(value);
        if (comma) sb.append(',');
    }

    private static String formatJsonNumber(double v) {
        double r = Math.rint(v);
        if (Math.abs(v - r) < 1e-9) {
            return Long.toString((long) r);
        }
        return String.format(Locale.ROOT, "%.4f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static void writeJsonString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    // ---- Minimal recursive-descent JSON parser ----

    static Object parseValue(String json) throws ProtocolException {
        if (json == null) throw new ProtocolException("Empty JSON", false);
        Parser p = new Parser(json);
        Object value = p.readValue();
        p.skipWhitespace();
        if (!p.atEnd()) {
            throw new ProtocolException("Trailing characters in JSON", false);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object val, String name) throws ProtocolException {
        if (!(val instanceof Map)) {
            throw new ProtocolException(name + " must be a JSON object", false);
        }
        return (Map<String, Object>) val;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asArray(Object val, String name) throws ProtocolException {
        if (!(val instanceof List)) {
            throw new ProtocolException(name + " must be a JSON array", false);
        }
        return (List<Object>) val;
    }

    private static String requireString(Map<String, Object> obj, String key) throws ProtocolException {
        Object v = obj.get(key);
        if (!(v instanceof String)) {
            throw new ProtocolException("Missing or non-string field: " + key, false);
        }
        return (String) v;
    }

    private static String requireNonBlankString(Map<String, Object> obj, String key) throws ProtocolException {
        String s = requireString(obj, key);
        if (s.trim().isEmpty()) {
            throw new ProtocolException("Blank string field: " + key, false);
        }
        return s;
    }

    private static int requireInt(Map<String, Object> obj, String key) throws ProtocolException {
        Object v = obj.get(key);
        if (!(v instanceof Number)) {
            throw new ProtocolException("Missing or non-number field: " + key, false);
        }
        double d = ((Number) v).doubleValue();
        if (d != Math.rint(d)) {
            throw new ProtocolException("Non-integer field: " + key, false);
        }
        return (int) Math.round(d);
    }

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) {
            this.src = src;
        }

        boolean atEnd() {
            return pos >= src.length();
        }

        void skipWhitespace() {
            while (!atEnd()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        Object readValue() throws ProtocolException {
            skipWhitespace();
            if (atEnd()) throw new ProtocolException("Unexpected end of JSON", false);
            char c = src.charAt(pos);
            if (c == '{') return readObject();
            if (c == '[') return readArray();
            if (c == '"') return readString();
            if (c == 't' || c == 'f') return readBoolean();
            if (c == 'n') return readNull();
            if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
            throw new ProtocolException("Unexpected JSON char '" + c + "' at " + pos, false);
        }

        private Map<String, Object> readObject() throws ProtocolException {
            pos++; // '{'
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) throw new ProtocolException("Expected object key at " + pos, false);
                String key = readString();
                skipWhitespace();
                expect(':');
                Object val = readValue();
                map.put(key, val);
                skipWhitespace();
                if (peek('}')) {
                    pos++;
                    return map;
                }
                expect(',');
            }
        }

        private List<Object> readArray() throws ProtocolException {
            pos++; // '['
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                list.add(readValue());
                skipWhitespace();
                if (peek(']')) {
                    pos++;
                    return list;
                }
                expect(',');
            }
        }

        private String readString() throws ProtocolException {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (!atEnd()) {
                char c = src.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (atEnd()) throw new ProtocolException("Unterminated escape", false);
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > src.length()) {
                                throw new ProtocolException("Invalid unicode escape", false);
                            }
                            String hex = src.substring(pos, pos + 4);
                            pos += 4;
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException e) {
                                throw new ProtocolException("Invalid unicode escape: " + hex, false);
                            }
                            break;
                        default:
                            throw new ProtocolException("Invalid escape: \\" + esc, false);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new ProtocolException("Unterminated JSON string", false);
        }

        private Boolean readBoolean() throws ProtocolException {
            if (src.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (src.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            throw new ProtocolException("Invalid boolean at " + pos, false);
        }

        private Object readNull() throws ProtocolException {
            if (src.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            throw new ProtocolException("Invalid null at " + pos, false);
        }

        private Double readNumber() throws ProtocolException {
            int start = pos;
            if (peek('-')) pos++;
            if (atEnd() || !Character.isDigit(src.charAt(pos))) {
                throw new ProtocolException("Invalid number at " + start, false);
            }
            while (!atEnd() && Character.isDigit(src.charAt(pos))) pos++;
            if (peek('.')) {
                pos++;
                if (atEnd() || !Character.isDigit(src.charAt(pos))) {
                    throw new ProtocolException("Invalid fraction at " + start, false);
                }
                while (!atEnd() && Character.isDigit(src.charAt(pos))) pos++;
            }
            if (peek('e') || peek('E')) {
                pos++;
                if (peek('+') || peek('-')) pos++;
                if (atEnd() || !Character.isDigit(src.charAt(pos))) {
                    throw new ProtocolException("Invalid exponent at " + start, false);
                }
                while (!atEnd() && Character.isDigit(src.charAt(pos))) pos++;
            }
            try {
                return Double.parseDouble(src.substring(start, pos));
            } catch (NumberFormatException e) {
                throw new ProtocolException("Invalid number format", false);
            }
        }

        private boolean peek(char c) {
            return !atEnd() && src.charAt(pos) == c;
        }

        private void expect(char c) throws ProtocolException {
            if (atEnd() || src.charAt(pos) != c) {
                throw new ProtocolException("Expected '" + c + "' at " + pos, false);
            }
            pos++;
        }
    }
}
