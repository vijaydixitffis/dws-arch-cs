package com.ffis.arb.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ffis.arb.rules.Fact;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic parser for FINOS CALM 1.0 architecture documents (nodes, relationships, controls).
 * Produces high-confidence facts; the AI agent is not needed for CALM.
 */
public final class CalmParser {
    private CalmParser() {}

    public static boolean looksLikeCalm(JsonNode root) {
        return root != null && root.has("nodes") && root.get("nodes").isArray();
    }

    public static List<Fact> toFacts(JsonNode root, String filename, ObjectMapper json) {
        List<Fact> facts = new ArrayList<>();
        String cite = filename + " (CALM)";
        ArrayNode nodes = json.createArrayNode();
        for (JsonNode n : root.path("nodes")) {
            ObjectNode o = json.createObjectNode();
            o.put("id", n.path("unique-id").asText());
            o.put("type", n.path("node-type").asText());
            o.put("name", n.path("name").asText());
            o.put("description", n.path("description").asText());
            String owner = metadataValue(n.path("metadata"), "owner");
            if (owner != null) o.put("owner", owner);
            String classification = metadataValue(n.path("metadata"), "data-classification");
            if (classification != null) o.put("classification", classification);
            if (n.has("controls")) o.set("controls", n.get("controls"));
            nodes.add(o);
        }
        ArrayNode connections = json.createArrayNode();
        ArrayNode others = json.createArrayNode();
        for (JsonNode r : root.path("relationships")) {
            JsonNode type = r.path("relationship-type");
            ObjectNode o = json.createObjectNode();
            o.put("id", r.path("unique-id").asText());
            o.put("description", r.path("description").asText());
            if (r.hasNonNull("protocol")) o.put("protocol", r.get("protocol").asText());
            if (type.has("connects")) {
                o.put("type", "connects");
                o.put("source", type.path("connects").path("source").path("node").asText());
                o.put("destination", type.path("connects").path("destination").path("node").asText());
                connections.add(o);
            } else {
                o.put("type", type.fieldNames().hasNext() ? type.fieldNames().next() : "unknown");
                others.add(o);
            }
        }
        facts.add(new Fact("calm.present", json.getNodeFactory().booleanNode(true), Fact.CALM, 1.0, cite));
        facts.add(new Fact("calm.nodes", nodes, Fact.CALM, 1.0, cite));
        facts.add(new Fact("calm.connections", connections, Fact.CALM, 1.0, cite));
        if (!others.isEmpty()) facts.add(new Fact("calm.otherRelationships", others, Fact.CALM, 1.0, cite));
        if (root.has("controls")) facts.add(new Fact("calm.controls", root.get("controls"), Fact.CALM, 1.0, cite));
        return facts;
    }

    /** CALM metadata may be an object or an array of objects. */
    private static String metadataValue(JsonNode metadata, String key) {
        if (metadata.isObject() && metadata.hasNonNull(key)) return metadata.get(key).asText();
        if (metadata.isArray()) {
            for (JsonNode m : metadata) if (m.hasNonNull(key)) return m.get(key).asText();
        }
        return null;
    }
}
