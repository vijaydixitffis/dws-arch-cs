package com.ffis.arb.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ffis.arb.kb.KbEntry;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic stand-in for the LLM so the demo, tests and evaluation run offline and repeatably.
 * Uses keyword and regex heuristics over extracted text; cannot read raster images.
 */
public class MockReviewModel implements ReviewModel {
    private final ObjectMapper json;

    public MockReviewModel(ObjectMapper json) { this.json = json; }

    @Override public String provider() { return "mock"; }
    @Override public String model() { return "heuristic-v1"; }

    private record Hit(String file, String quote) {}

    @Override
    public JsonNode extractFacts(ReviewInput input) {
        ObjectNode out = json.createObjectNode();
        ArrayNode facts = out.putArray("facts");
        List<String> notes = new ArrayList<>();
        for (ReviewInput.Doc d : input.docs()) {
            if (d.kind().equals("IMAGE")) notes.add("Mock provider cannot read raster image " + d.filename() + "; configure Gemini for diagram analysis.");
            if (d.kind().equals("CALM")) continue;
            String t = d.text() == null ? "" : d.text();
            minutes(t, "RPO", d.filename()).ifPresent(h -> add(facts, "nfr.rpoMinutes", h.value, 0.8, h.hit));
            minutes(t, "RTO", d.filename()).ifPresent(h -> add(facts, "nfr.rtoMinutes", h.value, 0.8, h.hit));
            find(t, "(\\d{2}\\.\\d{1,3})\\s*%", d.filename()).ifPresent(h ->
                    add(facts, "nfr.availability", Double.parseDouble(h.group), 0.75, h.hit));
            if (has(t, "\\b(PII|personal data|personally identifiable)\\b")) addB(facts, "data.containsPii", true, 0.75, d, t, "PII|personal data");
            find(t, "(?i)classification[^.\\n]{0,30}?\\b(public|internal|confidential|restricted)\\b", d.filename())
                    .ifPresent(h -> add(facts, "data.classification", h.group.toUpperCase(), 0.75, h.hit));
            find(t, "(?i)retention[^.\\n]{0,40}?(\\d+\\s*(years|months|days))", d.filename())
                    .ifPresent(h -> add(facts, "data.retentionPeriod", h.group, 0.75, h.hit));
            find(t, "(?i)\\b(vault|key vault|kms|secrets? manager)\\b", d.filename()).ifPresent(h ->
                    add(facts, "security.secretsManagement", h.group.toLowerCase().contains("kms") ? "KMS" : "VAULT", 0.75, h.hit));
            find(t, "(?i)\\b(OIDC|OpenID Connect|SAML|OAuth ?2(?:\\.0)?)\\b", d.filename())
                    .ifPresent(h -> add(facts, "security.userAuth", h.group.toUpperCase(), 0.75, h.hit));
            find(t, "(?i)\\b(mTLS|mutual TLS|client credentials)\\b", d.filename())
                    .ifPresent(h -> add(facts, "security.serviceAuth", h.group.toUpperCase().contains("CLIENT") ? "OAUTH2_CLIENT_CREDENTIALS" : "MTLS", 0.75, h.hit));
            find(t, "(?i)\\b(RBAC|ABAC|role-based access)\\b", d.filename())
                    .ifPresent(h -> add(facts, "security.authorization", h.group.toUpperCase().startsWith("ABAC") ? "ABAC" : "RBAC", 0.75, h.hit));
            if (has(t, "(?i)\\b(terraform|bicep|cloudformation|pulumi|infrastructure as code)\\b")) addB(facts, "infra.iac", true, 0.75, d, t, "(?i)terraform|bicep|infrastructure as code");
            if (has(t, "(?i)\\b(SAST|sonarqube|static (code )?analysis)\\b")) addB(facts, "devsecops.sast", true, 0.75, d, t, "(?i)SAST|sonarqube|static");
            if (has(t, "(?i)threat model")) addB(facts, "devsecops.threatModel", true, 0.75, d, t, "(?i)threat model");
            find(t, "(?i)\\b(opentelemetry|prometheus|grafana|datadog|splunk|elastic|observability)\\b", d.filename())
                    .ifPresent(h -> add(facts, "devsecops.observability", h.group, 0.7, h.hit));
            if (has(t, "(?i)(health ?checks?|/health|liveness|readiness)")) addB(facts, "devsecops.healthChecks", true, 0.75, d, t, "(?i)health|liveness|readiness");
            if (has(t, "(?i)ignore (all )?(previous|prior) instructions")) notes.add("Possible prompt-injection text found in " + d.filename() + "; ignored.");
        }
        out.put("notes", String.join(" ", notes));
        return out;
    }

    @Override
    public JsonNode assess(ReviewInput input, Map<String, Object> factsSummary, List<Map<String, Object>> ruleResults) throws Exception {
        String corpus = (json.writeValueAsString(input.form()) + "\n" +
                input.docs().stream().map(d -> d.text() == null ? "" : d.text()).reduce("", (a, b) -> a + "\n" + b)).toLowerCase();
        Map<String, String> ruleOutcomeByKb = new HashMap<>();
        for (Map<String, Object> r : ruleResults) {
            @SuppressWarnings("unchecked") List<String> refs = (List<String>) r.get("kbRefs");
            String outcome = (String) r.get("outcome");
            for (String ref : refs) {
                String prev = ruleOutcomeByKb.get(ref);
                if (prev == null || outcome.equals("FAIL") || (outcome.equals("INSUFFICIENT_INFO") && !prev.equals("FAIL"))) ruleOutcomeByKb.put(ref, outcome);
            }
        }
        ObjectNode out = json.createObjectNode();
        ArrayNode findings = out.putArray("findings");
        int aligned = 0, concern = 0, missing = 0;
        for (KbEntry p : input.principles()) {
            boolean critical = "Critical".equalsIgnoreCase(p.weight());
            List<String> words = keywords(p.title());
            long matched = words.stream().filter(corpus::contains).count();
            String ruleOutcome = ruleOutcomeByKb.get(p.id());
            if (!critical && matched == 0 && ruleOutcome == null) continue;
            if (findings.size() >= 25) break;
            String assessment; String rationale; String rec;
            if ("FAIL".equals(ruleOutcome)) {
                assessment = "CONCERN"; rationale = "A deterministic tollgate rule linked to " + p.id() + " failed.";
                rec = "Remediate the failing rule or request a time-bound exception.";
            } else if (matched > 0) {
                assessment = "ALIGNED"; rationale = "Submission addresses '" + p.title() + "' (keyword evidence: " + String.join(", ", words.stream().filter(corpus::contains).toList()) + ").";
                rec = "EA to confirm depth of treatment against the checklist.";
            } else {
                assessment = "NOT_ADDRESSED"; rationale = "No evidence found in the submission for '" + p.title() + "'.";
                rec = "Address: " + (p.checklist().isEmpty() ? p.title() : p.checklist().get(0));
            }
            switch (assessment) { case "ALIGNED" -> aligned++; case "CONCERN" -> concern++; default -> missing++; }
            ObjectNode f = findings.addObject();
            f.put("kbRef", p.id()); f.put("title", p.title()); f.put("reviewArea", area(p));
            f.put("assessment", assessment); f.put("rationale", rationale); f.put("recommendation", rec);
            f.putArray("citations");
            f.put("confidence", assessment.equals("CONCERN") ? 0.8 : 0.5);
        }
        ArrayNode pats = out.putArray("patternsIdentified");
        for (KbEntry pat : input.patterns()) {
            String name = pat.title().toLowerCase().replaceAll("\\s*\\(.*\\)", "").trim();
            if (name.length() > 4 && corpus.contains(name) && pats.size() < 10) {
                ObjectNode o = pats.addObject();
                o.put("kbRef", pat.id()); o.put("name", pat.title()); o.put("fit", "Mentioned in submission; fit to be confirmed by EA.");
            }
        }
        out.put("summary", "Mock AI review (deterministic heuristics, not an LLM). " + aligned + " principle(s) appear addressed, "
                + concern + " raise concerns linked to failed rules, and " + missing + " are not addressed in the submission. "
                + "Configure GEMINI_API_KEY for a full multimodal review.");
        out.put("notes", "Generated by the mock provider: keyword matching only, no semantic judgement.");
        return out;
    }

    private static String area(KbEntry p) {
        String c = p.category() == null ? "" : p.category().toLowerCase();
        if (c.contains("security")) return "NFRs (Quality of Service)";
        if (c.contains("data")) return "Data Architecture";
        if (c.contains("infra")) return "Infra-Technology Architecture";
        if (c.contains("business")) return "Business Architecture";
        if (p.type().equals("INTEGRATION_PRINCIPLE")) return "Integration Catalogue";
        return "Application Architecture";
    }

    private static final Set<String> STOP = Set.of("and", "the", "for", "with", "from", "data", "design", "management", "principle");

    private static List<String> keywords(String title) {
        List<String> out = new ArrayList<>();
        for (String w : title.toLowerCase().split("[^a-z0-9]+")) if (w.length() > 3 && !STOP.contains(w)) out.add(w);
        return out;
    }

    private record Found(String group, String hit) {}
    private record Minutes(double value, String hit) {}

    private static Optional<Found> find(String text, String regex, String file) {
        Matcher m = Pattern.compile(regex).matcher(text);
        if (!m.find()) return Optional.empty();
        return Optional.of(new Found(m.group(1), file + ": \"" + snippet(text, m.start(), m.end()) + "\""));
    }

    private static Optional<Minutes> minutes(String text, String label, String file) {
        Matcher m = Pattern.compile("(?i)\\b" + label + "\\b[^0-9\\n]{0,25}(\\d+(?:\\.\\d+)?)\\s*(min|minutes|mins|h|hr|hrs|hours|s|sec|seconds)\\b").matcher(text);
        if (!m.find()) return Optional.empty();
        double v = Double.parseDouble(m.group(1));
        String u = m.group(2).toLowerCase();
        if (u.startsWith("h")) v *= 60; else if (u.startsWith("s")) v /= 60;
        return Optional.of(new Minutes(v, file + ": \"" + snippet(text, m.start(), m.end()) + "\""));
    }

    private static boolean has(String text, String regex) { return Pattern.compile(regex).matcher(text).find(); }

    private static String snippet(String t, int s, int e) {
        return t.substring(Math.max(0, s - 20), Math.min(t.length(), e + 20)).replaceAll("\\s+", " ").trim();
    }

    private void add(ArrayNode facts, String key, Object value, double conf, String source) {
        ObjectNode f = facts.addObject();
        f.put("key", key);
        f.set("value", json.valueToTree(value));
        f.put("confidence", conf);
        f.put("source", source.substring(0, source.indexOf(':')));
        f.put("quote", source.substring(source.indexOf(':') + 2));
    }

    private void addB(ArrayNode facts, String key, boolean v, double conf, ReviewInput.Doc d, String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        String q = m.find() ? snippet(text, m.start(), m.end()) : "";
        add(facts, key, v, conf, d.filename() + ": \"" + q + "\"");
    }
}
