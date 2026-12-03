package com.ffis.arb.rules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ffis.arb.common.ArbProperties;
import com.ffis.arb.common.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * Governance as code: loads governance/rules/*.yaml (version-controlled in Git), validates them,
 * stores every (id, version) immutably and computes the active ruleset hash.
 */
@Service
@Order(3)
public class RuleRepository implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(RuleRepository.class);
    private static final Set<String> SEVERITIES = Set.of("BLOCKING", "MAJOR", "MINOR", "ADVISORY");

    private final JdbcClient db;
    private final ObjectMapper json;
    private final ArbProperties props;
    private volatile List<RuleDefinition> active = List.of();
    private volatile String rulesetHash = "none";

    public RuleRepository(JdbcClient db, ObjectMapper json, ArbProperties props) {
        this.db = db; this.json = json; this.props = props;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        Path dir = Path.of(props.rulesPath());
        if (!Files.isDirectory(dir)) {
            log.warn("Rules folder {} not found; no rules loaded", dir.toAbsolutePath());
            return;
        }
        List<RuleDefinition> rules = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".yaml") || f.toString().endsWith(".yml")).sorted().toList()) {
                rules.add(parse(Files.readString(p), p.getFileName().toString()));
            }
        }
        db.sql("UPDATE rule SET active = false").update();
        for (RuleDefinition r : rules) {
            var existing = db.sql("SELECT sha256 FROM rule WHERE id = ? AND version = ?").params(r.id(), r.version())
                    .query(String.class).optional();
            if (existing.isPresent()) {
                if (!existing.get().equals(r.sha256())) {
                    log.warn("Rule {} v{} changed without a version bump ({}). Bump the version so that evidence stays traceable.",
                            r.id(), r.version(), r.sourceFile());
                }
                db.sql("UPDATE rule SET active = true WHERE id = ? AND version = ?").params(r.id(), r.version()).update();
            } else {
                db.sql("""
                        INSERT INTO rule(id, version, title, severity, mandatory, kb_refs, definition, source_file, sha256, active)
                        VALUES (?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?,true)""")
                        .params(r.id(), r.version(), r.title(), r.severity(), r.mandatory(),
                                json.writeValueAsString(r.kbRefs()), json.writeValueAsString(r.raw()), r.sourceFile(), r.sha256())
                        .update();
            }
        }
        List<String> manifest = rules.stream().map(r -> r.id() + "@" + r.version() + ":" + r.sha256()).sorted().toList();
        String hash = Hashing.sha256(String.join("\n", manifest));
        db.sql("INSERT INTO ruleset(hash, rule_count, rules) VALUES (?,?,CAST(? AS jsonb)) ON CONFLICT (hash) DO NOTHING")
                .params(hash, rules.size(), json.writeValueAsString(manifest)).update();
        this.active = List.copyOf(rules);
        this.rulesetHash = hash;
        log.info("Governance ruleset loaded: {} rules, hash {}", rules.size(), hash.substring(0, 12));
    }

    @SuppressWarnings("unchecked")
    public RuleDefinition parse(String yaml, String sourceFile) {
        Map<String, Object> m = new Yaml().load(yaml);
        JsonNode raw = json.valueToTree(m);
        List<String> errors = new ArrayList<>();
        for (String req : List.of("id", "version", "title", "severity", "check", "rationale")) {
            if (!raw.hasNonNull(req)) errors.add("missing '" + req + "'");
        }
        String severity = raw.path("severity").asText();
        if (!SEVERITIES.contains(severity)) errors.add("severity must be one of " + SEVERITIES);
        if (!raw.path("version").asText().matches("\\d+\\.\\d+\\.\\d+")) errors.add("version must be semantic (x.y.z)");
        if (!errors.isEmpty()) throw new IllegalStateException("Invalid rule file " + sourceFile + ": " + errors);

        List<String> kbRefs = new ArrayList<>();
        raw.path("kb_refs").forEach(n -> kbRefs.add(n.asText()));
        List<String> inputs = new ArrayList<>();
        raw.path("inputs").forEach(n -> inputs.add(n.asText()));
        JsonNode onFail = raw.path("on_fail");
        return new RuleDefinition(
                raw.get("id").asText(), raw.get("version").asText(), raw.get("title").asText(), kbRefs, severity,
                raw.path("mandatory").asBoolean(true), raw.path("rationale").asText(), inputs,
                raw.get("applies_when"), raw.get("check"),
                onFail.path("message").asText(null), onFail.path("exception_allowed").asBoolean(false),
                onFail.path("max_exception_days").asInt(90), raw.path("escalation").path("to").asText(null),
                raw.path("owner").asText(null), sourceFile, Hashing.sha256(yaml), raw);
    }

    public List<RuleDefinition> active() { return active; }

    public String rulesetHash() { return rulesetHash; }

    public Optional<RuleDefinition> find(String id) {
        return active.stream().filter(r -> r.id().equals(id)).findFirst();
    }
}
