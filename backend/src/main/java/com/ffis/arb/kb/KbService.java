package com.ffis.arb.kb;

import com.fasterxml.jackson.core.type.TypeReference;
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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/** Loads the EA knowledge base markdown files into DB tables at startup (MVP1: tables, not RAG). */
@Service
@Order(2)
public class KbService implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(KbService.class);
    private final JdbcClient db;
    private final ObjectMapper json;
    private final ArbProperties props;

    public KbService(JdbcClient db, ObjectMapper json, ArbProperties props) {
        this.db = db; this.json = json; this.props = props;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        Path root = Path.of(props.kbPath());
        if (!Files.isDirectory(root)) {
            log.warn("Knowledge base folder {} not found; KB is empty", root.toAbsolutePath());
            return;
        }
        List<KbEntry> entries = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".md")).sorted().toList()) {
                String name = p.getFileName().toString();
                String md = Files.readString(p);
                if (name.contains("taxonomy")) {
                    loadTaxonomy(md);
                } else if (name.contains("integration-principles")) {
                    entries.addAll(KbParser.parseIdDocument(md, "INTEGRATION_PRINCIPLE", name));
                } else if (name.contains("principles")) {
                    entries.addAll(KbParser.parseIdDocument(md, "PRINCIPLE", name));
                } else if (name.contains("standards")) {
                    entries.addAll(KbParser.parseIdDocument(md, "STANDARD", name));
                } else if (name.contains("patterns")) {
                    entries.addAll(KbParser.parsePatterns(md, name));
                }
            }
        }
        db.sql("DELETE FROM kb_entry").update();
        Set<String> seen = new HashSet<>();
        for (KbEntry e : entries) {
            if (!seen.add(e.id())) continue;
            db.sql("""
                    INSERT INTO kb_entry(id, type, category, title, weight, content, checklist, source_file, content_sha256)
                    VALUES (?,?,?,?,?,?,CAST(? AS jsonb),?,?)""")
                    .params(e.id(), e.type(), e.category(), e.title(), e.weight(), e.content(),
                            toJson(e.checklist()), e.sourceFile(), Hashing.sha256(e.content()))
                    .update();
        }
        log.info("Knowledge base loaded: {} entries from {}", seen.size(), root.toAbsolutePath());
    }

    private void loadTaxonomy(String md) {
        db.sql("DELETE FROM review_area").update();
        for (var a : KbParser.parseTaxonomy(md)) {
            db.sql("INSERT INTO review_area(id, name, items, ord) VALUES (?,?,CAST(? AS jsonb),?)")
                    .params(a.id(), a.name(), toJson(a.items()), a.ord()).update();
        }
    }

    public List<KbEntry> all() {
        return db.sql("SELECT * FROM kb_entry ORDER BY type, id").query((rs, i) -> new KbEntry(
                rs.getString("id"), rs.getString("type"), rs.getString("category"), rs.getString("title"),
                rs.getString("weight"), rs.getString("content"), fromJson(rs.getString("checklist")),
                rs.getString("source_file"))).list();
    }

    public Map<String, KbEntry> byId() {
        Map<String, KbEntry> m = new LinkedHashMap<>();
        all().forEach(e -> m.put(e.id(), e));
        return m;
    }

    public List<Map<String, Object>> reviewAreas() {
        return db.sql("SELECT id, name, items::text AS items FROM review_area ORDER BY ord").query().listOfRows()
                .stream().map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>(r);
                    m.put("items", fromJson((String) r.get("items")));
                    return m;
                }).toList();
    }

    private String toJson(Object o) {
        try { return json.writeValueAsString(o); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private List<String> fromJson(String s) {
        try { return json.readValue(s, new TypeReference<>() {}); } catch (Exception e) { return List.of(); }
    }
}
