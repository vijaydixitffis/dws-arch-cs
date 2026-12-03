package com.ffis.arb.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ffis.arb.common.ApiException;
import com.ffis.arb.common.ArbProperties;
import com.ffis.arb.common.Hashing;
import com.ffis.arb.evidence.EvidenceService;
import com.ffis.arb.ingest.ArtifactKind;
import com.ffis.arb.ingest.TextExtractor;
import com.ffis.arb.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.Year;
import java.util.*;

@Service
public class SubmissionService {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final ArbProperties props;
    private final EvidenceService evidence;
    private final ReviewOrchestrator orchestrator;
    private final Outcomes outcomes;

    public SubmissionService(JdbcClient db, ObjectMapper json, ArbProperties props, EvidenceService evidence,
                             ReviewOrchestrator orchestrator, Outcomes outcomes) {
        this.db = db; this.json = json; this.props = props; this.evidence = evidence;
        this.orchestrator = orchestrator; this.outcomes = outcomes;
    }

    // ---------------------------------------------------------------- intake

    @Transactional
    public long submit(CurrentUser u, String formJson, List<MultipartFile> files) throws Exception {
        JsonNode form = parseForm(formJson);
        String title = form.path("solution").path("name").asText("").trim();
        if (title.isEmpty()) throw ApiException.badRequest("Solution name is required");
        long id = db.sql("INSERT INTO submission(ref, title, sa_user_id, state) VALUES ('TMP-' || gen_random_uuid(), ?, ?, ?) RETURNING id")
                .params(title, u.id(), States.SUBMITTED).query(Long.class).single();
        String ref = "ARB-" + Year.now() + "-" + String.format("%04d", id);
        db.sql("UPDATE submission SET ref = ? WHERE id = ?").params(ref, id).update();
        db.sql("INSERT INTO submission_revision(submission_id, revision_no, form) VALUES (?,1,CAST(? AS jsonb))")
                .params(id, json.writeValueAsString(form)).update();
        List<Map<String, Object>> manifest = storeFiles(id, 1, files);
        evidence.append(id, "INPUT_RECEIVED", u.actor(), Map.of(
                "ref", ref, "revision", 1, "channel", "WEB_FORM",
                "formSha256", Hashing.sha256(json.writeValueAsString(form)), "artifacts", manifest));
        startReviewAfterCommit(id);
        return id;
    }

    @Transactional
    public void resubmit(CurrentUser u, long id, String formJson, List<MultipartFile> files, String note) throws Exception {
        var s = load(id);
        requireOwner(u, s);
        String state = (String) s.get("state");
        if (!Set.of(States.INFO_REQUESTED, States.PENDING_EA_REVIEW, States.REVIEW_FAILED).contains(state)) {
            throw ApiException.conflict("Cannot resubmit in state " + state);
        }
        JsonNode form = parseForm(formJson);
        int rev = ((Number) s.get("current_revision")).intValue() + 1;
        db.sql("INSERT INTO submission_revision(submission_id, revision_no, form, note) VALUES (?,?,CAST(? AS jsonb),?)")
                .params(id, rev, json.writeValueAsString(form), note).update();
        String title = form.path("solution").path("name").asText((String) s.get("title"));
        db.sql("UPDATE submission SET current_revision = ?, title = ?, state = ?, updated_at = now() WHERE id = ?")
                .params(rev, title, States.SUBMITTED, id).update();
        List<Map<String, Object>> manifest = storeFiles(id, rev, files);
        evidence.append(id, "INPUT_RECEIVED", u.actor(), Map.of(
                "revision", rev, "channel", "WEB_FORM", "note", note == null ? "" : note,
                "formSha256", Hashing.sha256(json.writeValueAsString(form)), "artifacts", manifest));
        startReviewAfterCommit(id);
    }

    private void startReviewAfterCommit(long id) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { orchestrator.runAsync(id); }
        });
    }

    private JsonNode parseForm(String formJson) {
        try {
            JsonNode n = json.readTree(formJson == null ? "{}" : formJson);
            if (!n.isObject()) throw ApiException.badRequest("Form must be a JSON object");
            return n;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("Invalid form JSON");
        }
    }

    private List<Map<String, Object>> storeFiles(long id, int rev, List<MultipartFile> files) throws Exception {
        List<Map<String, Object>> manifest = new ArrayList<>();
        if (files == null) return manifest;
        Path dir = Path.of(props.uploadPath(), String.valueOf(id), String.valueOf(rev));
        Files.createDirectories(dir);
        for (MultipartFile f : files) {
            if (f == null || f.isEmpty()) continue;
            String name = Path.of(Objects.requireNonNullElse(f.getOriginalFilename(), "file")).getFileName().toString()
                    .replaceAll("[^A-Za-z0-9._ -]", "_");
            byte[] content = f.getBytes();
            ArtifactKind kind = ArtifactKind.detect(name, content);
            if (kind == null) throw ApiException.badRequest("Unsupported file type: " + name + " (allowed: md, txt, pdf, svg, png, jpg, json)");
            String sha = Hashing.sha256(content);
            Path target = dir.resolve(sha.substring(0, 12) + "-" + name);
            Files.write(target, content);
            String text = TextExtractor.extract(kind, content);
            db.sql("""
                    INSERT INTO artifact(submission_id, revision_no, filename, content_type, kind, size_bytes, sha256, storage_path, extracted_text)
                    VALUES (?,?,?,?,?,?,?,?,?)""")
                    .params(id, rev, name, kind.mimeType(name), kind.name(), content.length, sha, target.toString(), text).update();
            manifest.add(Map.of("file", name, "kind", kind.name(), "bytes", content.length, "sha256", sha));
        }
        return manifest;
    }

    // ---------------------------------------------------------------- queries

    public List<Map<String, Object>> list(CurrentUser u) {
        String where = u.role().equals("SA") ? "WHERE s.sa_user_id = " + u.id() : "";
        return db.sql("""
                SELECT s.id, s.ref, s.title, s.state, s.current_revision, s.escalated, s.escalation_reason, s.created_at, s.updated_at,
                       u.full_name AS submitted_by,
                       (SELECT recommendation FROM assessment_run r WHERE r.submission_id = s.id ORDER BY r.id DESC LIMIT 1) AS recommendation
                FROM submission s JOIN app_user u ON u.id = s.sa_user_id """ + " " + where + " ORDER BY s.updated_at DESC")
                .query().listOfRows();
    }

    public Map<String, Object> load(long id) {
        return db.sql("SELECT s.*, u.full_name AS submitted_by, u.username AS submitted_by_username FROM submission s JOIN app_user u ON u.id = s.sa_user_id WHERE s.id = ?")
                .param(id).query().listOfRows().stream().findFirst().orElseThrow(() -> ApiException.notFound("Submission"));
    }

    public void requireAccess(CurrentUser u, Map<String, Object> s) {
        if (u.role().equals("SA") && ((Number) s.get("sa_user_id")).longValue() != u.id()) throw ApiException.forbidden("Not your submission");
    }

    private void requireOwner(CurrentUser u, Map<String, Object> s) {
        if (!u.role().equals("SA") || ((Number) s.get("sa_user_id")).longValue() != u.id()) throw ApiException.forbidden("Only the submitting SA can do this");
    }

    public Optional<Long> latestRunId(long id) {
        return db.sql("SELECT id FROM assessment_run WHERE submission_id = ? ORDER BY id DESC LIMIT 1").param(id).query(Long.class).optional();
    }

    public Map<String, Object> detail(CurrentUser u, long id) throws Exception {
        var s = load(id);
        requireAccess(u, s);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("submission", s);
        int rev = ((Number) s.get("current_revision")).intValue();
        var revRow = db.sql("SELECT id, revision_no, form::text AS form, note, created_at FROM submission_revision WHERE submission_id = ? AND revision_no = ?")
                .params(id, rev).query().singleRow();
        out.put("form", json.readTree((String) revRow.get("form")));
        out.put("revisions", db.sql("SELECT revision_no, note, created_at FROM submission_revision WHERE submission_id = ? ORDER BY revision_no").param(id).query().listOfRows());
        out.put("artifacts", db.sql("SELECT id, revision_no, filename, kind, size_bytes, sha256, created_at, length(extracted_text) AS text_chars FROM artifact WHERE submission_id = ? ORDER BY id")
                .param(id).query().listOfRows());
        long revisionId = ((Number) revRow.get("id")).longValue();
        out.put("facts", db.sql("SELECT fact_key, value::text AS value, source, confidence, citation FROM fact WHERE revision_id = ? ORDER BY fact_key, source")
                .param(revisionId).query().listOfRows());
        Optional<Long> runId = latestRunId(id);
        if (runId.isPresent()) {
            var run = db.sql("SELECT id, revision_no, ruleset_hash, ai_provider, ai_model, prompt_version, status, recommendation, ai_summary, error, started_at, completed_at, ai_raw::text AS ai_raw FROM assessment_run WHERE id = ?")
                    .param(runId.get()).query().singleRow();
            Map<String, Object> runMap = new LinkedHashMap<>(run);
            String raw = (String) run.get("ai_raw");
            runMap.remove("ai_raw");
            if (raw != null) {
                JsonNode rawNode = json.readTree(raw);
                runMap.put("patternsIdentified", rawNode.path("patternsIdentified"));
                runMap.put("aiNotes", rawNode.path("notes").asText(""));
            }
            out.put("run", runMap);
            Outcomes.Summary sum = outcomes.summarise(id, runId.get());
            List<Map<String, Object>> results = new ArrayList<>();
            for (var r : sum.results()) {
                Map<String, Object> m = new LinkedHashMap<>(r);
                m.put("kb_refs", json.readTree(r.get("kb_refs").toString()));
                m.put("details", json.readTree(r.get("details").toString()));
                results.add(m);
            }
            out.put("ruleResults", results);
            out.put("currentRecommendation", sum.recommendation());
            out.put("missingInformation", sum.mandatoryInsufficient());
            out.put("escalations", sum.escalations());
            out.put("findings", db.sql("SELECT id, result_type, kb_ref, title, review_area, assessment, severity, rationale, recommendation, detail::text AS detail, citations::text AS citations, confidence, ea_verdict, ea_note FROM ai_finding WHERE run_id = ? ORDER BY CASE result_type WHEN 'FINDING' THEN 0 WHEN 'ISSUE' THEN 1 WHEN 'ACTION' THEN 2 ELSE 3 END, CASE severity WHEN 'BLOCKING' THEN 0 WHEN 'MAJOR' THEN 1 WHEN 'MINOR' THEN 2 ELSE 3 END, CASE coalesce(assessment,'') WHEN 'CONCERN' THEN 0 WHEN 'NOT_ADDRESSED' THEN 1 ELSE 2 END, id")
                    .param(runId.get()).query().listOfRows().stream().map(f -> {
                        Map<String, Object> m = new LinkedHashMap<>(f);
                        try { m.put("citations", json.readTree((String) f.get("citations"))); } catch (Exception e) { m.put("citations", List.of()); }
                        try { m.put("detail", json.readTree((String) f.get("detail"))); } catch (Exception e) { m.put("detail", Map.of()); }
                        return m;
                    }).toList());
        }
        out.put("exceptions", db.sql("SELECT e.*, ru.full_name AS requested_by_name, du.full_name AS decided_by_name FROM exception_request e JOIN app_user ru ON ru.id = e.requested_by LEFT JOIN app_user du ON du.id = e.decided_by WHERE submission_id = ? ORDER BY e.id")
                .param(id).query().listOfRows());
        out.put("decisions", db.sql("SELECT d.id, d.revision_no, d.outcome, d.rationale, d.conditions, d.checklist::text AS checklist, d.created_at, u.full_name AS ea_name FROM decision d JOIN app_user u ON u.id = d.ea_user_id WHERE submission_id = ? ORDER BY d.id")
                .param(id).query().listOfRows().stream().map(d -> {
                    Map<String, Object> m = new LinkedHashMap<>(d);
                    try { m.put("checklist", json.readTree((String) d.get("checklist"))); } catch (Exception e) { m.put("checklist", List.of()); }
                    return m;
                }).toList());
        out.put("evidenceVerification", evidence.verify(id));
        return out;
    }

    // ---------------------------------------------------------------- SA actions

    public record ExceptionRequest(String ruleId, String justification, String compensatingControl, Integer requestedDays) {}

    @Transactional
    public void requestException(CurrentUser u, long id, ExceptionRequest req) {
        var s = load(id);
        requireOwner(u, s);
        if (!Set.of(States.PENDING_EA_REVIEW, States.INFO_REQUESTED).contains((String) s.get("state")))
            throw ApiException.conflict("Exceptions can be requested only while the submission awaits review");
        if (req.justification() == null || req.justification().isBlank()) throw ApiException.badRequest("Justification is required");
        long runId = latestRunId(id).orElseThrow(() -> ApiException.conflict("No assessment yet"));
        var rr = db.sql("SELECT rule_id, rule_version, outcome, severity, exception_allowed, details::text AS details FROM rule_result WHERE run_id = ? AND rule_id = ?")
                .params(runId, req.ruleId()).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Rule result " + req.ruleId()));
        if (!"FAIL".equals(rr.get("outcome"))) throw ApiException.conflict("Exceptions apply only to failed rules");
        if (!(Boolean) rr.get("exception_allowed")) throw ApiException.conflict("This rule does not allow exceptions; the design must change");
        int max;
        try { max = json.readTree((String) rr.get("details")).path("maxExceptionDays").asInt(90); } catch (Exception e) { max = 90; }
        int days = req.requestedDays() == null ? max : Math.min(Math.max(1, req.requestedDays()), max);
        boolean pending = db.sql("SELECT count(*) FROM exception_request WHERE submission_id = ? AND rule_id = ? AND status IN ('REQUESTED','APPROVED')")
                .params(id, req.ruleId()).query(Long.class).single() > 0;
        if (pending) throw ApiException.conflict("An exception for this rule already exists");
        long exId = db.sql("""
                INSERT INTO exception_request(submission_id, rule_id, rule_version, justification, compensating_control, requested_days, status, requested_by)
                VALUES (?,?,?,?,?,?,'REQUESTED',?) RETURNING id""")
                .params(id, rr.get("rule_id"), rr.get("rule_version"), req.justification(), req.compensatingControl(), days, u.id())
                .query(Long.class).single();
        if ("BLOCKING".equals(rr.get("severity"))) {
            db.sql("UPDATE submission SET escalated = true, escalation_reason = concat_ws('; ', escalation_reason, ?) WHERE id = ?")
                    .params("Exception requested on BLOCKING rule " + req.ruleId() + " -> EA_LEAD", id).update();
        }
        evidence.append(id, "EXCEPTION_REQUESTED", u.actor(), Map.of(
                "exceptionId", exId, "ruleId", req.ruleId(), "ruleVersion", rr.get("rule_version"),
                "justification", req.justification(), "compensatingControl", Objects.toString(req.compensatingControl(), ""),
                "requestedDays", days));
    }

    // ---------------------------------------------------------------- EA actions

    public record ExceptionDecision(boolean approve, String note) {}

    @Transactional
    public void decideException(CurrentUser u, long id, long exId, ExceptionDecision d) {
        requireEa(u);
        var ex = db.sql("SELECT * FROM exception_request WHERE id = ? AND submission_id = ?").params(exId, id).query().listOfRows()
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Exception"));
        if (!"REQUESTED".equals(ex.get("status"))) throw ApiException.conflict("Exception already decided");
        if (d.approve() && (d.note() == null || d.note().isBlank())) throw ApiException.badRequest("A note is required to approve an exception");
        LocalDate expires = d.approve() ? LocalDate.now().plusDays(((Number) ex.get("requested_days")).intValue()) : null;
        db.sql("UPDATE exception_request SET status = ?, decided_by = ?, decision_note = ?, expires_on = ?, decided_at = now() WHERE id = ?")
                .params(d.approve() ? "APPROVED" : "REJECTED", u.id(), d.note(), expires, exId).update();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("exceptionId", exId); p.put("ruleId", ex.get("rule_id")); p.put("approved", d.approve());
        p.put("note", Objects.toString(d.note(), "")); p.put("expiresOn", expires == null ? "" : expires.toString());
        evidence.append(id, "EXCEPTION_DECIDED", u.actor(), p);
    }

    public record FindingVerdict(String verdict, String note) {}

    @Transactional
    public void findingVerdict(CurrentUser u, long id, long findingId, FindingVerdict v) {
        requireEa(u);
        if (!Set.of("AGREE", "DISAGREE").contains(v.verdict())) throw ApiException.badRequest("verdict must be AGREE or DISAGREE");
        long runId = latestRunId(id).orElseThrow(() -> ApiException.notFound("Assessment"));
        int n = db.sql("""
                UPDATE ai_finding SET ea_verdict = ?, ea_note = ?,
                       detail = CASE WHEN result_type = 'ADR' THEN jsonb_set(detail, '{status}', to_jsonb(CAST(? AS text))) ELSE detail END
                WHERE id = ? AND run_id = ?""")
                .params(v.verdict(), v.note(), v.verdict().equals("AGREE") ? "ACCEPTED" : "REJECTED", findingId, runId).update();
        if (n == 0) throw ApiException.notFound("Finding");
        evidence.append(id, "AI_FINDING_REVIEWED", u.actor(), Map.of("findingId", findingId, "verdict", v.verdict(), "note", Objects.toString(v.note(), "")));
    }

    public record ChecklistItem(String item, boolean checked, String note) {}
    public record Decision(String outcome, String rationale, String conditions, List<ChecklistItem> checklist) {}

    @Transactional
    public void decide(CurrentUser u, long id, Decision d) throws Exception {
        requireEa(u);
        var s = load(id);
        if (!States.PENDING_EA_REVIEW.equals(s.get("state"))) throw ApiException.conflict("Submission is not awaiting EA review (state " + s.get("state") + ")");
        if (d.rationale() == null || d.rationale().isBlank()) throw ApiException.badRequest("Rationale is required");
        Set<String> allowed = Set.of(States.APPROVED, States.APPROVED_WITH_CONDITIONS, States.REJECTED, States.INFO_REQUESTED);
        if (!allowed.contains(d.outcome())) throw ApiException.badRequest("Invalid outcome");
        long runId = latestRunId(id).orElseThrow(() -> ApiException.conflict("No assessment"));
        Outcomes.Summary sum = outcomes.summarise(id, runId);
        long pendingEx = db.sql("SELECT count(*) FROM exception_request WHERE submission_id = ? AND status = 'REQUESTED'").param(id).query(Long.class).single();
        boolean blockingFail = sum.results().stream().anyMatch(r -> "FAIL".equals(r.get("effective_outcome")) && "BLOCKING".equals(r.get("severity")));
        boolean anyFail = sum.results().stream().anyMatch(r -> "FAIL".equals(r.get("effective_outcome")));
        boolean anyEx = sum.results().stream().anyMatch(r -> "EXCEPTION".equals(r.get("effective_outcome")));
        if (d.outcome().startsWith("APPROVED")) {
            if (pendingEx > 0) throw ApiException.conflict("Decide all pending exception requests first");
            if (blockingFail) throw ApiException.conflict("Cannot approve: BLOCKING rule failures without an approved exception");
            if (d.outcome().equals(States.APPROVED) && (anyFail || anyEx))
                throw ApiException.conflict("Use 'Approved with conditions': there are failed rules or exceptions");
            if (d.outcome().equals(States.APPROVED_WITH_CONDITIONS) && (d.conditions() == null || d.conditions().isBlank()) && !anyEx)
                throw ApiException.badRequest("State the conditions");
        }
        int rev = ((Number) s.get("current_revision")).intValue();
        String checklistJson = json.writeValueAsString(d.checklist() == null ? List.of() : d.checklist());
        db.sql("INSERT INTO decision(submission_id, revision_no, ea_user_id, outcome, rationale, conditions, checklist) VALUES (?,?,?,?,?,?,CAST(? AS jsonb))")
                .params(id, rev, u.id(), d.outcome(), d.rationale(), d.conditions(), checklistJson).update();
        db.sql("UPDATE submission SET state = ?, updated_at = now() WHERE id = ?").params(d.outcome(), id).update();
        long agreed = db.sql("SELECT count(*) FROM ai_finding WHERE run_id = ? AND ea_verdict = 'AGREE'").param(runId).query(Long.class).single();
        long disagreed = db.sql("SELECT count(*) FROM ai_finding WHERE run_id = ? AND ea_verdict = 'DISAGREE'").param(runId).query(Long.class).single();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("revision", rev); p.put("outcome", d.outcome()); p.put("rationale", d.rationale());
        p.put("conditions", Objects.toString(d.conditions(), "")); p.put("agentRecommendation", sum.recommendation());
        p.put("checklist", d.checklist() == null ? List.of() : d.checklist());
        p.put("aiFindingsAgreed", agreed); p.put("aiFindingsDisagreed", disagreed);
        evidence.append(id, "EA_DECISION", u.actor(), p);
    }

    @Transactional
    public void rerun(CurrentUser u, long id) {
        requireEa(u);
        var s = load(id);
        if (States.isFinal((String) s.get("state"))) throw ApiException.conflict("Submission already decided");
        evidence.append(id, "REVIEW_RERUN_REQUESTED", u.actor(), Map.of("revision", s.get("current_revision")));
        startReviewAfterCommit(id);
    }

    private void requireEa(CurrentUser u) {
        if (!u.role().equals("EA")) throw ApiException.forbidden("Only an Enterprise Architect can do this");
    }

    public Map<String, Object> artifact(CurrentUser u, long id, long artifactId) {
        requireAccess(u, load(id));
        return db.sql("SELECT filename, content_type, storage_path FROM artifact WHERE id = ? AND submission_id = ?").params(artifactId, id)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> ApiException.notFound("Artifact"));
    }

    /** Monitoring: how often EAs agree with the AI and how rules behave. */
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("submissionsByState", db.sql("SELECT state, count(*) AS n FROM submission GROUP BY state ORDER BY state").query().listOfRows());
        m.put("aiVerdicts", db.sql("SELECT result_type, coalesce(ea_verdict,'NOT_REVIEWED') AS verdict, count(*) AS n FROM ai_finding GROUP BY 1, 2 ORDER BY 1, 2").query().listOfRows());
        m.put("ruleOutcomes", db.sql("SELECT rule_id, outcome, count(*) AS n FROM rule_result GROUP BY rule_id, outcome ORDER BY rule_id, outcome").query().listOfRows());
        m.put("decisionsVsRecommendation", db.sql("""
                SELECT d.outcome AS ea_decision, r.recommendation AS agent_recommendation, count(*) AS n
                FROM decision d JOIN LATERAL (SELECT recommendation FROM assessment_run a WHERE a.submission_id = d.submission_id AND a.revision_no = d.revision_no ORDER BY a.id DESC LIMIT 1) r ON true
                GROUP BY 1, 2""").query().listOfRows());
        return m;
    }
}
