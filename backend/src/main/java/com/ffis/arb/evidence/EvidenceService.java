package com.ffis.arb.evidence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.ffis.arb.common.Hashing;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Append-only, hash-chained evidence ledger. event_hash = sha256(prev_hash | seq | type | actor | time | payload_sha256).
 * The database also rejects UPDATE/DELETE on evidence_event.
 */
@Service
public class EvidenceService {
    public static final String GENESIS = "0".repeat(64);
    private final JdbcClient db;
    private final ObjectMapper canonical = JsonMapper.builder()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();

    public EvidenceService(JdbcClient db) { this.db = db; }

    public record Event(long id, int seq, String type, String actor, String createdAt, String payload,
                        String payloadSha256, String prevHash, String eventHash) {}

    @Transactional
    public Event append(long submissionId, String type, String actor, Map<String, ?> payload) {
        // serialise appends per submission
        db.sql("SELECT id FROM submission WHERE id = ? FOR UPDATE").param(submissionId).query().listOfRows();
        var last = db.sql("SELECT seq, event_hash FROM evidence_event WHERE submission_id = ? ORDER BY seq DESC LIMIT 1")
                .param(submissionId).query().listOfRows().stream().findFirst();
        int seq = last.map(r -> ((Number) r.get("seq")).intValue() + 1).orElse(1);
        String prev = last.map(r -> (String) r.get("event_hash")).orElse(GENESIS);
        String payloadJson;
        try { payloadJson = canonical.writeValueAsString(canonical.convertValue(payload, Map.class)); } catch (Exception e) { throw new IllegalStateException(e); }
        String payloadSha = Hashing.sha256(payloadJson);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        String eventHash = chainHash(prev, seq, type, actor, now.toString(), payloadSha);
        long id = db.sql("""
                INSERT INTO evidence_event(submission_id, seq, event_type, actor, created_at, payload, payload_sha256, prev_hash, event_hash)
                VALUES (?,?,?,?,?,?,?,?,?) RETURNING id""")
                .params(submissionId, seq, type, actor, now, payloadJson, payloadSha, prev, eventHash)
                .query(Long.class).single();
        return new Event(id, seq, type, actor, now.toString(), payloadJson, payloadSha, prev, eventHash);
    }

    static String chainHash(String prev, int seq, String type, String actor, String time, String payloadSha) {
        return Hashing.sha256(prev + "|" + seq + "|" + type + "|" + actor + "|" + time + "|" + payloadSha);
    }

    public List<Event> list(long submissionId) {
        return db.sql("""
                SELECT id, seq, event_type, actor, created_at, payload, payload_sha256, prev_hash, event_hash
                FROM evidence_event WHERE submission_id = ? ORDER BY seq""")
                .param(submissionId)
                .query((rs, i) -> new Event(rs.getLong("id"), rs.getInt("seq"), rs.getString("event_type"),
                        rs.getString("actor"),
                        rs.getObject("created_at", OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toString(),
                        rs.getString("payload"), rs.getString("payload_sha256"), rs.getString("prev_hash"),
                        rs.getString("event_hash"))).list();
    }

    public record Verification(boolean valid, int events, String headHash, String problem) {}

    /** Recomputes payload hashes and the chain. */
    public Verification verify(long submissionId) {
        List<Event> events = list(submissionId);
        String prev = GENESIS;
        for (Event e : events) {
            String recomputedPayload = Hashing.sha256(e.payload());
            if (!recomputedPayload.equals(e.payloadSha256()))
                return new Verification(false, events.size(), prev, "Payload hash mismatch at seq " + e.seq());
            if (!e.prevHash().equals(prev))
                return new Verification(false, events.size(), prev, "Broken chain link at seq " + e.seq());
            String h = chainHash(prev, e.seq(), e.type(), e.actor(), e.createdAt(), e.payloadSha256());
            if (!h.equals(e.eventHash()))
                return new Verification(false, events.size(), prev, "Event hash mismatch at seq " + e.seq());
            prev = e.eventHash();
        }
        return new Verification(true, events.size(), prev, null);
    }
}
