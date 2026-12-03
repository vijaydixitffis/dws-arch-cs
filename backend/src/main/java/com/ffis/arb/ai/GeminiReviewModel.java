package com.ffis.arb.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ffis.arb.common.ArbProperties;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Google Gemini adapter (REST generateContent). PDFs and PNG/JPEG diagrams are sent natively for multimodal reading. */
public class GeminiReviewModel implements ReviewModel {
    private static final long MAX_INLINE_BYTES = 15L * 1024 * 1024;
    private final ArbProperties.Ai cfg;
    private final ObjectMapper json;
    private final HttpClient http;

    public GeminiReviewModel(ArbProperties.Ai cfg, ObjectMapper json) {
        this.cfg = cfg;
        this.json = json;
        this.http = HttpClient.newBuilder().proxy(ProxySelector.getDefault())
                .connectTimeout(Duration.ofSeconds(20)).build();
    }

    @Override public String provider() { return "gemini"; }
    @Override public String model() { return cfg.geminiModel(); }

    @Override
    public JsonNode extractFacts(ReviewInput input) throws Exception {
        ArrayNode parts = json.createArrayNode();
        parts.addObject().put("text", Prompts.extractionTask() + "\n\nSUBMISSION: " + input.title());
        addDocuments(parts, input);
        return call(parts);
    }

    @Override
    public JsonNode assess(ReviewInput input, Map<String, Object> factsSummary, List<Map<String, Object>> ruleResults) throws Exception {
        ArrayNode parts = json.createArrayNode();
        String areas = input.reviewAreas().stream().map(a -> (String) a.get("name")).reduce((a, b) -> a + ", " + b).orElse("");
        parts.addObject().put("text", Prompts.assessmentTask(input.principles(), input.standards(), input.patterns())
                + "\n\nREVIEW AREAS: " + areas
                + "\n\nSA INTAKE FORM (structured, SA-declared):\n" + json.writeValueAsString(input.form())
                + "\n\nNORMALISED FACTS (with source and confidence):\n" + json.writeValueAsString(factsSummary)
                + "\n\nDETERMINISTIC RULE RESULTS:\n" + json.writeValueAsString(ruleResults));
        addDocuments(parts, input);
        return call(parts);
    }

    private void addDocuments(ArrayNode parts, ReviewInput input) {
        for (ReviewInput.Doc d : input.docs()) {
            boolean binary = (d.kind().equals("PDF") || d.kind().equals("IMAGE")) && d.content().length <= MAX_INLINE_BYTES;
            parts.addObject().put("text", "<document name=\"" + d.filename() + "\" kind=\"" + d.kind() + "\" sha256=\"" + d.sha256() + "\">"
                    + (binary ? "" : "\n" + truncate(d.text(), 60_000)));
            if (binary) {
                ObjectNode inline = parts.addObject().putObject("inlineData");
                inline.put("mimeType", d.mimeType());
                inline.put("data", Base64.getEncoder().encodeToString(d.content()));
            }
            parts.addObject().put("text", "</document>");
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "\n[truncated]";
    }

    private JsonNode call(ArrayNode parts) throws Exception {
        ObjectNode body = json.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", Prompts.GUARDRAIL);
        ObjectNode content = body.putArray("contents").addObject();
        content.put("role", "user");
        content.set("parts", parts);
        body.putObject("generationConfig").put("responseMimeType", "application/json");

        String url = cfg.geminiBaseUrl() + "/models/" + cfg.geminiModel() + ":generateContent";
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(cfg.timeoutSeconds()))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", cfg.geminiApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) {
            throw new IllegalStateException("Gemini API returned HTTP " + res.statusCode() + ": " + truncate(res.body(), 500));
        }
        JsonNode root = json.readTree(res.body());
        StringBuilder text = new StringBuilder();
        for (JsonNode p : root.path("candidates").path(0).path("content").path("parts")) {
            if (p.path("thought").asBoolean(false)) continue;
            text.append(p.path("text").asText(""));
        }
        String t = text.toString().trim();
        if (t.startsWith("```")) t = t.replaceAll("^```(json)?", "").replaceAll("```$", "").trim();
        if (t.isEmpty()) throw new IllegalStateException("Gemini returned no content (finishReason="
                + root.path("candidates").path(0).path("finishReason").asText("?") + ")");
        JsonNode out = json.readTree(t);
        if (!out.isObject()) throw new IllegalStateException("Gemini output is not a JSON object");
        return out;
    }
}
