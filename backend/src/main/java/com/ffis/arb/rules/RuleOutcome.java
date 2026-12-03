package com.ffis.arb.rules;

import java.util.List;
import java.util.Map;

public record RuleOutcome(RuleDefinition rule, String outcome, String message,
                          List<String> missing, List<String> failing, Map<String, Object> evidence) {
    public static final String PASS = "PASS";
    public static final String FAIL = "FAIL";
    public static final String INSUFFICIENT = "INSUFFICIENT_INFO";
    public static final String NOT_APPLICABLE = "NOT_APPLICABLE";
    public static final String EXCEPTION = "EXCEPTION";
}
