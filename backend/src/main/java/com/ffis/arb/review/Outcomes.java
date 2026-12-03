package com.ffis.arb.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

/**
 * Effective outcomes (a FAIL covered by an approved, unexpired exception becomes EXCEPTION)
 * and the advisory tollgate recommendation.
 */
@Service
public class Outcomes {
    public static final String READY = "READY";
    public static final String READY_WITH_CONDITIONS = "READY_WITH_CONDITIONS";
    public static final String MORE_INFO_NEEDED = "MORE_INFO_NEEDED";
    public static final String NOT_READY = "NOT_READY";

    private final JdbcClient db;
    private final ObjectMapper json;

    public Outcomes(JdbcClient db, ObjectMapper json) { this.db = db; this.json = json; }

    public record Summary(String recommendation, List<String> mandatoryInsufficient, List<String> escalations,
                          List<Map<String, Object>> results) {}

    public Summary summarise(long submissionId, long runId) {
        Map<String, Map<String, Object>> approvedEx = new HashMap<>();
        for (var e : db.sql("SELECT * FROM exception_request WHERE submission_id = ? AND status = 'APPROVED'").param(submissionId).query().listOfRows()) {
            Object exp = e.get("expires_on");
            if (exp == null || !((java.sql.Date) exp).toLocalDate().isBefore(LocalDate.now())) approvedEx.put((String) e.get("rule_id"), e);
        }
        List<Map<String, Object>> results = new ArrayList<>();
        List<String> insufficient = new ArrayList<>();
        List<String> escalations = new ArrayList<>();
        boolean blockingFail = false, anyFail = false, anyException = false, anyInsufficient = false;
        for (var r : db.sql("SELECT * FROM rule_result WHERE run_id = ? ORDER BY id").param(runId).query().listOfRows()) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            String outcome = (String) r.get("outcome");
            String effective = outcome;
            if (outcome.equals("FAIL") && approvedEx.containsKey((String) r.get("rule_id"))) effective = "EXCEPTION";
            m.put("effective_outcome", effective);
            results.add(m);
            boolean mandatory = (Boolean) r.get("mandatory");
            String sev = (String) r.get("severity");
            if (effective.equals("FAIL")) { anyFail = true; if (sev.equals("BLOCKING")) blockingFail = true; }
            if (effective.equals("EXCEPTION")) anyException = true;
            if (effective.equals("INSUFFICIENT_INFO")) {
                anyInsufficient = true;
                if (mandatory) insufficient.add(r.get("rule_id") + ": " + r.get("message"));
            }
            if (r.get("escalate_to") != null && !effective.equals("EXCEPTION")) {
                escalations.add(r.get("rule_id") + " " + effective + " -> " + r.get("escalate_to"));
            }
        }
        long criticalConcerns = db.sql("SELECT count(*) FROM ai_finding WHERE run_id = ? AND ((result_type = 'FINDING' AND assessment = 'CONCERN') OR result_type = 'ISSUE') AND severity = 'BLOCKING'")
                .param(runId).query(Long.class).single();
        String rec;
        if (blockingFail) rec = NOT_READY;
        else if (!insufficient.isEmpty()) rec = MORE_INFO_NEEDED;
        else if (anyFail || anyException || anyInsufficient || criticalConcerns > 0) rec = READY_WITH_CONDITIONS;
        else rec = READY;
        return new Summary(rec, insufficient, escalations, results);
    }
}
