package com.ffis.arb.rules;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public record RuleDefinition(
        String id, String version, String title, List<String> kbRefs, String severity, boolean mandatory,
        String rationale, List<String> inputs, JsonNode appliesWhen, JsonNode check,
        String failMessage, boolean exceptionAllowed, int maxExceptionDays, String escalateTo,
        String owner, String sourceFile, String sha256, JsonNode raw) {}
