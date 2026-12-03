package com.ffis.arb.kb;

import java.util.List;

public record KbEntry(String id, String type, String category, String title, String weight,
                      String content, List<String> checklist, String sourceFile) {

    /** Maps the ARB weight from the knowledge base to a finding severity. */
    public static String severityForWeight(String weight) {
        if (weight == null) return "MAJOR";
        return switch (weight.toLowerCase()) {
            case "critical" -> "BLOCKING";
            case "high" -> "MAJOR";
            case "medium" -> "MINOR";
            default -> "ADVISORY";
        };
    }
}
