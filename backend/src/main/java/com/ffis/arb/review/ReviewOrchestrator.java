package com.ffis.arb.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ffis.arb.ai.ReviewInput;
import com.ffis.arb.ai.ReviewModel;
import com.ffis.arb.common.ArbProperties;
import com.ffis.arb.evidence.EvidenceService;
import com.ffis.arb.ingest.CalmParser;
import com.ffis.arb.kb.KbEntry;
import com.ffis.arb.kb.KbService;
import com.ffis.arb.rules.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * The automated tollgate: ingestion -> facts (form, CALM, AI) -> deterministic rules -> AI conformance review
 * -> recommendation -> routing. Every step is written to the evidence ledger.
 */
@Service
public class ReviewOrchestrator {
    private static final Logger log = LoggerFactory.getLogger(ReviewOrchestrator.class);
    private static final String SYSTEM = "SYSTEM:arb-agent";

    private final JdbcClient db;
    private final ObjectMapper json;
    private final ArbProperties props;
    private final RuleRepository rules;
    private final KbService kb;
    private final ReviewModel model;
    private final EvidenceService evidence;
    private final Outcomes outcomes;

    public ReviewOrchestrator(JdbcClient db, ObjectMapper json, ArbProperties props, RuleRepository rules, KbService kb,
                              ReviewModel model, EvidenceService evidence, Outcomes outcomes) {
        this.db = db; this.json = json; this.props = props; this.rules = rules; this.kb = kb;
        this.model = model; this.evidence = evidence; this.outcomes = outcomes;
    }

    @Async
    public void runAsync(long submissionId) {
        run(submissionId);
    }

    public void run(long submissionId) {
        var sub = db.sql("SELECT ref, title, current_revision FROM submission WHERE id = ?").param(submissionId).query().singleRow();
        int revNo = ((Number) sub.get("current_revision")).intValue();
        var rev = db.sql("SELECT id, form::text AS form FROM submission_revision WHERE submission_id = ? AND revision_no = ?")
                .params(submissionId, revNo).query().singleRow();
        long revisionId = ((Number) rev.get("id")).longValue();
        setState(submissionId, States.IN_AUTOMATED_REVIEW);
        long runId = db.sql("""
                INSERT INTO assessment_run(submission_id, revision_no, ruleset_hash, ai_provider, ai_model, prompt_version, status)
                VALUES (?,?,?,?,?,?,'RUNNING') RETURNING id""")
                .params(submissionId, revNo, rules.rulesetHash(), model.provider(), model.model(), props.ai().promptVersion())
                .query(Long.class).single();
        try {
            JsonNode form = json.readTree((String) rev.get("form"));
            List<ReviewInput.Doc> docs = loadDocs(submissionId, revNo);

            // 1. Deterministic facts: form + CALM
            db.sql("DELETE FROM fact WHERE revision_id = ?").param(revisionId).update();
            List<Fact> facts = new ArrayList<>(FormFacts.from(form, json));
            for (ReviewInput.Doc d : docs) {
                if (!d.kind().equals("CALM")) continue;
                try {
                    JsonNode calm = json.readTree(d.content());
                    if (CalmParser.looksLikeCalm(calm)) facts.addAll(CalmParser.toFacts(calm, d.filename(), json));
                } catch (Exception e) {
                    log.warn("Invalid CALM JSON {}: {}", d.filename(), e.getMessage());
                }
            }

            if (facts.stream().noneMatch(f -> f.key().equals("calm.present"))) {
                facts.add(new Fact("calm.present", json.getNodeFactory().booleanNode(false), Fact.CALM, 1.0, "No CALM model supplied"));
            }

            // 2. AI fact extraction from documents and diagrams
            ReviewInput input = buildInput((String) sub.get("ref"), (String) sub.get("title"), form, docs);
            String aiNotes = "";
            List<String> aiErrors = new ArrayList<>();
            boolean hasUnstructured = docs.stream().anyMatch(d -> !d.kind().equals("CALM"));
            if (hasUnstructured) {
                try {
                    JsonNode extracted = model.extractFacts(input);
                    facts.addAll(validateAiFacts(extracted));
                    aiNotes = extracted.path("notes").asText("");
                } catch (Exception e) {
                    log.error("AI extraction failed", e);
                    aiErrors.add("Fact extraction failed: " + e.getMessage());
                }
            }
            for (Fact f : facts) {
                db.sql("INSERT INTO fact(revision_id, fact_key, value, source, confidence, citation) VALUES (?,?,CAST(? AS jsonb),?,?,?)")
                        .params(revisionId, f.key(), json.writeValueAsString(f.value()), f.source(), f.confidence(), f.citation()).update();
            }
            FactSet factSet = new FactSet(facts);
            Map<String, Object> factSummary = new LinkedHashMap<>();
            for (Fact f : factSet.effective()) {
                factSummary.put(f.key(), Map.of("value", f.value(), "source", f.source(), "confidence", f.confidence()));
            }
            evidence.append(submissionId, "FACTS_EXTRACTED", SYSTEM, Map.of(
                    "revision", revNo, "factCount", facts.size(), "effectiveFacts", factSet.keys(),
                    "aiProvider", model.provider(), "aiModel", model.model(), "aiNotes", aiNotes, "errors", aiErrors));

            // 3. Deterministic tollgate rules
            RuleEngine engine = new RuleEngine(props.confidenceThreshold());
            List<Map<String, Object>> ruleSummaries = new ArrayList<>();
            for (RuleDefinition r : rules.active()) {
                RuleOutcome o = engine.evaluate(r, factSet);
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("missing", o.missing()); details.put("failing", o.failing()); details.put("evidence", o.evidence());
                details.put("rationale", r.rationale()); details.put("sourceFile", r.sourceFile()); details.put("ruleSha256", r.sha256());
                details.put("maxExceptionDays", r.maxExceptionDays());
                db.sql("""
                        INSERT INTO rule_result(run_id, rule_id, rule_version, title, outcome, severity, mandatory, kb_refs, message, details,
                                                exception_allowed, escalate_to)
                        VALUES (?,?,?,?,?,?,?,CAST(? AS jsonb),?,CAST(? AS jsonb),?,?)""")
                        .params(runId, r.id(), r.version(), r.title(), o.outcome(), r.severity(), r.mandatory(),
                                json.writeValueAsString(r.kbRefs()), o.message(), json.writeValueAsString(details),
                                r.exceptionAllowed(), escalates(r, o.outcome()) ? r.escalateTo() : null)
                        .update();
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("ruleId", r.id()); s.put("version", r.version()); s.put("title", r.title());
                s.put("outcome", o.outcome()); s.put("severity", r.severity()); s.put("kbRefs", r.kbRefs()); s.put("message", o.message());
                ruleSummaries.add(s);
            }
            evidence.append(submissionId, "RULES_EVALUATED", SYSTEM, Map.of(
                    "revision", revNo, "rulesetHash", rules.rulesetHash(), "results", ruleSummaries));

            // 4. AI conformance review against the knowledge base
            String summary = null;
            JsonNode assessed = null;
            List<Map<String, Object>> aiFindingsLog = new ArrayList<>();
            try {
                assessed = model.assess(input, factSummary, ruleSummaries);
                summary = assessed.path("summary").asText(null);
                Map<String, KbEntry> byId = kb.byId();
                for (JsonNode f : assessed.path("findings")) aiFindingsLog.add(persistResult(runId, "FINDING", f, byId));
                for (JsonNode f : assessed.path("issues")) aiFindingsLog.add(persistResult(runId, "ISSUE", f, byId));
                for (JsonNode f : assessed.path("actions")) aiFindingsLog.add(persistResult(runId, "ACTION", f, byId));
                for (JsonNode f : assessed.path("adrs")) aiFindingsLog.add(persistResult(runId, "ADR", f, byId));
            } catch (Exception e) {
                log.error("AI assessment failed", e);
                aiErrors.add("Conformance review failed: " + e.getMessage());
            }
            Map<String, Object> aiEvent = new LinkedHashMap<>();
            aiEvent.put("revision", revNo); aiEvent.put("provider", model.provider()); aiEvent.put("model", model.model());
            aiEvent.put("promptVersion", props.ai().promptVersion());
            aiEvent.put("inputs", input.docs().stream().map(d -> Map.of("file", d.filename(), "sha256", d.sha256())).toList());
            aiEvent.put("kbEntriesProvided", input.principles().size());
            aiEvent.put("findings", aiFindingsLog); aiEvent.put("errors", aiErrors);
            aiEvent.put("patternsIdentified", assessed == null ? List.of() : json.convertValue(assessed.path("patternsIdentified"), List.class));
            evidence.append(submissionId, "AI_REVIEW_COMPLETED", SYSTEM, aiEvent);

            // 5. Recommendation, escalation, routing
            Outcomes.Summary sumry = outcomes.summarise(submissionId, runId);
            String status = aiErrors.isEmpty() ? "COMPLETED" : "COMPLETED_WITH_AI_ERRORS";
            db.sql("UPDATE assessment_run SET status = ?, recommendation = ?, ai_summary = ?, ai_raw = CAST(? AS jsonb), error = ?, completed_at = now() WHERE id = ?")
                    .params(status, sumry.recommendation(), summary, assessed == null ? null : json.writeValueAsString(assessed),
                            aiErrors.isEmpty() ? null : String.join("; ", aiErrors), runId).update();
            String next = sumry.mandatoryInsufficient().isEmpty() ? States.PENDING_EA_REVIEW : States.INFO_REQUESTED;
            db.sql("UPDATE submission SET state = ?, escalated = ?, escalation_reason = ?, updated_at = now() WHERE id = ?")
                    .params(next, !sumry.escalations().isEmpty(), sumry.escalations().isEmpty() ? null : String.join("; ", sumry.escalations()), submissionId)
                    .update();
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("revision", revNo); done.put("recommendation", sumry.recommendation()); done.put("routedTo", next);
            done.put("missingInformation", sumry.mandatoryInsufficient()); done.put("escalations", sumry.escalations());
            evidence.append(submissionId, "TOLLGATE_COMPLETED", SYSTEM, done);
        } catch (Exception e) {
            log.error("Review run failed for submission {}", submissionId, e);
            db.sql("UPDATE assessment_run SET status = 'FAILED', error = ?, completed_at = now() WHERE id = ?").params(e.getMessage(), runId).update();
            setState(submissionId, States.REVIEW_FAILED);
            evidence.append(submissionId, "TOLLGATE_FAILED", SYSTEM, Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    private static final Set<String> SEVERITIES = Set.of("BLOCKING", "MAJOR", "MINOR", "ADVISORY");

    /** Persists one AI review result (FINDING, ISSUE, ACTION or ADR) after schema and KB-reference validation. */
    private Map<String, Object> persistResult(long runId, String type, JsonNode f, Map<String, KbEntry> byId) throws Exception {
        String ref = f.hasNonNull("kbRef") ? f.get("kbRef").asText() : null;
        KbEntry entry = ref == null ? null : byId.get(ref);
        double conf = Math.max(0, Math.min(1, f.path("confidence").asDouble(type.equals("FINDING") ? 0.5 : 0.6)));
        String weightSeverity = entry == null ? "ADVISORY" : KbEntry.severityForWeight(entry.weight());
        String assessment = null, severity, rationale = f.path("rationale").asText(null), recommendation = f.path("recommendation").asText(null);
        Map<String, Object> detail = new LinkedHashMap<>();
        switch (type) {
            case "FINDING" -> {
                assessment = f.path("assessment").asText("NOT_ADDRESSED").toUpperCase();
                if (!Set.of("ALIGNED", "CONCERN", "NOT_ADDRESSED").contains(assessment)) assessment = "CONCERN";
                severity = weightSeverity;
            }
            case "ISSUE" -> {
                String sv = f.path("severity").asText("").toUpperCase();
                severity = SEVERITIES.contains(sv) ? sv : weightSeverity;
                detail.put("impact", f.path("impact").asText(""));
            }
            case "ACTION" -> {
                String pr = f.path("priority").asText("MEDIUM").toUpperCase();
                severity = switch (pr) { case "HIGH" -> "MAJOR"; case "LOW" -> "ADVISORY"; default -> "MINOR"; };
                recommendation = f.path("doneWhen").asText(recommendation);
                detail.put("owner", f.path("owner").asText("SA"));
                detail.put("priority", pr);
                detail.put("dueInDays", f.path("dueInDays").asInt(30));
            }
            default -> { // ADR
                severity = "ADVISORY";
                rationale = f.path("context").asText(rationale);
                recommendation = f.path("decision").asText(recommendation);
                detail.put("alternatives", json.convertValue(f.path("alternatives").isArray() ? f.path("alternatives") : json.createArrayNode(), List.class));
                detail.put("consequences", f.path("consequences").asText(""));
                detail.put("status", "PROPOSED");
            }
        }
        String title = f.path("title").asText(entry == null ? type : entry.title());
        db.sql("""
                INSERT INTO ai_finding(run_id, result_type, kb_ref, title, review_area, assessment, severity, rationale, recommendation,
                                       detail, citations, confidence)
                VALUES (?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?)""")
                .params(runId, type, entry == null ? null : ref, title, f.path("reviewArea").asText(null), assessment, severity,
                        rationale, recommendation, json.writeValueAsString(detail),
                        json.writeValueAsString(f.path("citations").isArray() ? f.path("citations") : json.createArrayNode()), conf)
                .update();
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("type", type); log.put("kbRef", String.valueOf(ref)); log.put("title", title);
        log.put("assessment", assessment == null ? "" : assessment); log.put("severity", severity);
        log.put("confidence", conf); log.put("kbVerified", entry != null);
        return log;
    }

    private boolean escalates(RuleDefinition r, String outcome) {
        if (r.escalateTo() == null) return false;
        JsonNode on = r.raw().path("escalation").path("outcomes");
        for (JsonNode o : on) if (o.asText().equals(outcome)) return true;
        return false;
    }

    private void setState(long id, String state) {
        db.sql("UPDATE submission SET state = ?, updated_at = now() WHERE id = ?").params(state, id).update();
    }

    private List<ReviewInput.Doc> loadDocs(long submissionId, int revNo) throws Exception {
        List<ReviewInput.Doc> docs = new ArrayList<>();
        var rows = db.sql("SELECT filename, kind, content_type, storage_path, extracted_text, sha256 FROM artifact WHERE submission_id = ? AND revision_no <= ? ORDER BY id")
                .params(submissionId, revNo).query().listOfRows();
        for (var r : rows) {
            byte[] content = Files.readAllBytes(Path.of((String) r.get("storage_path")));
            docs.add(new ReviewInput.Doc((String) r.get("filename"), (String) r.get("kind"), (String) r.get("content_type"),
                    content, (String) r.get("extracted_text"), (String) r.get("sha256")));
        }
        return docs;
    }

    private ReviewInput buildInput(String ref, String title, JsonNode form, List<ReviewInput.Doc> docs) {
        List<KbEntry> all = kb.all();
        List<KbEntry> principles = all.stream()
                .filter(e -> e.type().endsWith("PRINCIPLE"))
                .filter(e -> e.weight() != null && (e.weight().equalsIgnoreCase("Critical") || e.weight().equalsIgnoreCase("High")))
                .toList();
        List<KbEntry> standards = all.stream().filter(e -> e.type().equals("STANDARD")).toList();
        List<KbEntry> patterns = all.stream().filter(e -> e.type().equals("PATTERN")).toList();
        return new ReviewInput(ref, title, form, docs, principles, standards, patterns, kb.reviewAreas());
    }

    private List<Fact> validateAiFacts(JsonNode extracted) {
        List<Fact> out = new ArrayList<>();
        for (JsonNode f : extracted.path("facts")) {
            String key = f.path("key").asText("");
            if (!FormFacts.AI_ALLOWED_KEYS.contains(key)) continue;          // schema guard: unknown keys dropped
            JsonNode v = f.get("value");
            if (v == null || FactSet.isEmpty(v)) continue;
            double conf = Math.max(0, Math.min(1, f.path("confidence").asDouble(0.5)));
            String cite = f.path("source").asText("document") + (f.hasNonNull("quote") ? " — \"" + f.get("quote").asText() + "\"" : "");
            out.add(new Fact(key, v, Fact.AI, conf, cite.length() > 500 ? cite.substring(0, 500) : cite));
        }
        return out;
    }
}
