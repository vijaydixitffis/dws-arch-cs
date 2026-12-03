package com.ffis.arb.ai;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** Port for the AI review capability. Adapters: Gemini (real) and Mock (deterministic, offline). */
public interface ReviewModel {
    String provider();

    String model();

    /** Extract solution facts from unstructured documents and diagrams. Returns {"facts":[...], "notes": "..."}. */
    JsonNode extractFacts(ReviewInput input) throws Exception;

    /**
     * Assess the solution against KB principles that the deterministic rules do not fully cover.
     * Returns {"summary": "...", "findings": [...], "patternsIdentified": [...]}.
     */
    JsonNode assess(ReviewInput input, Map<String, Object> factsSummary, List<Map<String, Object>> ruleResults) throws Exception;
}
