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
        ArrayNode integrations = deriveIntegrations(root, json);
        if (!integrations.isEmpty()) facts.add(new Fact("integrations", integrations, Fact.CALM, 1.0, cite + ": derived from connects relationships"));
        facts.add(new Fact("calm.present", json.getNodeFactory().booleanNode(true), Fact.CALM, 1.0, cite));
        facts.add(new Fact("calm.nodes", nodes, Fact.CALM, 1.0, cite));
        facts.add(new Fact("calm.connections", connections, Fact.CALM, 1.0, cite));
        if (!others.isEmpty()) facts.add(new Fact("calm.otherRelationships", others, Fact.CALM, 1.0, cite));
        if (root.has("controls")) facts.add(new Fact("calm.controls", root.get("controls"), Fact.CALM, 1.0, cite));
        return facts;
    }

    /**
     * Derives the integration catalogue from CALM "connects" relationships (deterministic, no AI).
     * Database and network hops are excluded. Fields CALM does not carry (e.g. style, frequency) stay missing,
     * so the tollgate reports INSUFFICIENT_INFO for them instead of guessing.
     */
    static ArrayNode deriveIntegrations(JsonNode root, ObjectMapper json) {
        java.util.Map<String, JsonNode> nodes = new java.util.HashMap<>();
        for (JsonNode n : root.path("nodes")) nodes.put(n.path("unique-id").asText(), n);
        ArrayNode out = json.createArrayNode();
        for (JsonNode r : root.path("relationships")) {
            JsonNode c = r.path("relationship-type").path("connects");
            if (c.isMissingNode()) continue;
            JsonNode src = nodes.get(c.path("source").path("node").asText());
            JsonNode dst = nodes.get(c.path("destination").path("node").asText());
            if (src == null || dst == null) continue;
            String dstType = dst.path("node-type").asText();
            if (dstType.equals("database") || dstType.equals("network") || dstType.equals("ldap")) continue;
            String dstName = (dst.path("unique-id").asText() + " " + dst.path("name").asText()).toLowerCase();
            if (dstName.contains("keycloak") || dstName.contains("identity provider") || dstName.contains(" idp")) continue; // IdP login flows are not catalogue integrations
            JsonNode meta = r.path("metadata");
            ObjectNode o = json.createObjectNode();
            o.put("name", r.path("unique-id").asText());
            o.put("consumer", src.path("name").asText());
            o.put("provider", dst.path("name").asText());
            if (r.hasNonNull("protocol")) o.put("protocol", r.get("protocol").asText().toUpperCase());
            boolean queue = dst.path("unique-id").asText().contains("queue") || src.path("unique-id").asText().contains("queue");
            o.put("pattern", queue ? "MSG" : "API");
            if (meta.hasNonNull("schedule")) { o.put("style", "BATCH"); o.put("frequency", meta.get("schedule").asText()); }
            else if (queue) o.put("style", "ASYNC");
            if (meta.hasNonNull("data_classification")) o.put("classification", meta.get("data_classification").asText().toUpperCase());
            if (r.hasNonNull("description")) o.put("data", r.get("description").asText());
            boolean gatewayHop = isGateway(src) || isGateway(dst);
            o.put("viaGateway", meta.has("via_gateway") ? meta.get("via_gateway").asBoolean() : gatewayHop);
            String so = metadataValue(src.path("metadata"), "owner"), dOwner = metadataValue(dst.path("metadata"), "owner");
            o.put("crossDomain", so != null && dOwner != null && !so.equals(dOwner));
            o.put("external", dOwner != null && dOwner.toLowerCase().startsWith("vendor"));
            o.put("source", "CALM relationship " + r.path("unique-id").asText());
            out.add(o);
        }
        return out;
    }

    private static boolean isGateway(JsonNode n) {
        String s = (n.path("unique-id").asText() + " " + n.path("name").asText()).toLowerCase();
        return s.contains("gateway") || s.contains("kong") || s.contains("apigee");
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
