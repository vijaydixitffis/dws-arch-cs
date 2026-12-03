package com.ffis.arb.rules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;

import java.util.*;

/**
 * Merged view of facts. Precedence: FORM (explicit SA statement) > CALM (machine-readable model) > AI (extracted).
 * Paths: "nfr.availability", "integrations", "calm.nodes". A path may also navigate inside a fact's JSON value.
 */
public class FactSet {
    private final Map<String, Fact> facts = new LinkedHashMap<>();

    public FactSet(Collection<Fact> all) {
        for (Fact f : all) {
            if (isEmpty(f.value())) continue;
            Fact existing = facts.get(f.key());
            if (existing == null || rank(f) > rank(existing)
                    || (rank(f) == rank(existing) && f.confidence() > existing.confidence())) {
                facts.put(f.key(), f);
            }
        }
    }

    private static int rank(Fact f) {
        return switch (f.source()) { case Fact.FORM -> 3; case Fact.CALM -> 2; default -> 1; };
    }

    public static boolean isEmpty(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) return true;
        if (v.isTextual()) return v.asText().isBlank();
        if (v.isContainerNode()) return v.isEmpty();
        return false;
    }

    /** Returns the fact that supplies this path (exact key or nearest parent key), if any. */
    public Optional<Fact> factFor(String path) {
        String p = path;
        while (true) {
            Fact f = facts.get(p);
            if (f != null) return Optional.of(f);
            int dot = p.lastIndexOf('.');
            if (dot < 0) return Optional.empty();
            p = p.substring(0, dot);
        }
    }

    public JsonNode resolve(String path) {
        Optional<Fact> f = factFor(path);
        if (f.isEmpty()) return MissingNode.getInstance();
        String rest = path.equals(f.get().key()) ? "" : path.substring(f.get().key().length() + 1);
        JsonNode n = f.get().value();
        if (!rest.isEmpty()) {
            for (String part : rest.split("\\.")) n = n.path(part);
        }
        return n;
    }

    public Collection<Fact> effective() { return facts.values(); }

    public Set<String> keys() { return facts.keySet(); }
}
