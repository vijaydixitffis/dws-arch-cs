package com.ffis.arb.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.ffis.arb.rules.Fact;
import com.ffis.arb.rules.FactSet;

import java.util.*;

/** Turns the SA intake form into deterministic facts (source FORM, confidence 1.0). */
public final class FormFacts {
    private FormFacts() {}

    public static final List<String> SECTIONS = List.of("solution", "business", "application", "nfr", "data", "security", "infra", "devsecops");

    public static final Set<String> AI_ALLOWED_KEYS = Set.of(
            "solution.customerFacing", "solution.exposure", "solution.architectureStyle", "solution.techStack",
            "business.problemStatement", "business.successMetrics",
            "nfr.availability", "nfr.rpoMinutes", "nfr.rtoMinutes", "nfr.responseTimeMs", "nfr.tps", "nfr.spofs", "nfr.spofMitigation",
            "data.classification", "data.containsPii", "data.residency", "data.consentMechanism", "data.retentionPeriod", "data.owner",
            "security.userAuth", "security.serviceAuth", "security.authorization", "security.secretsManagement", "security.encryptionAtRest",
            "infra.hosting", "infra.iac", "devsecops.cicd", "devsecops.sast", "devsecops.threatModel", "devsecops.observability",
            "devsecops.healthChecks", "integrations");

    public static List<Fact> from(JsonNode form, ObjectMapper json) {
        List<Fact> out = new ArrayList<>();
        for (String section : SECTIONS) {
            JsonNode s = form.path(section);
            if (!s.isObject()) continue;
            s.fields().forEachRemaining(e -> {
                if (!FactSet.isEmpty(e.getValue())) {
                    out.add(new Fact(section + "." + e.getKey(), e.getValue(), Fact.FORM, 1.0, "Intake form"));
                }
            });
        }
        ArrayNode integrations = json.createArrayNode();
        for (JsonNode i : form.path("integrations")) {
            boolean any = false;
            for (Iterator<JsonNode> it = i.elements(); it.hasNext(); ) if (!FactSet.isEmpty(it.next())) any = true;
            if (any) integrations.add(i);
        }
        if (!integrations.isEmpty()) out.add(new Fact("integrations", integrations, Fact.FORM, 1.0, "Intake form: integration catalogue"));
        return out;
    }
}
