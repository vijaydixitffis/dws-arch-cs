package com.ffis.arb.rules;

import com.fasterxml.jackson.databind.JsonNode;

/** A normalised statement about the solution, with provenance. */
public record Fact(String key, JsonNode value, String source, double confidence, String citation) {
    public static final String FORM = "FORM";
    public static final String CALM = "CALM";
    public static final String AI = "AI";
}
