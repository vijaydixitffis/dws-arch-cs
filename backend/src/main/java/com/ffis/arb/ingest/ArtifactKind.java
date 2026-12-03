package com.ffis.arb.ingest;

import java.util.Locale;

public enum ArtifactKind {
    MARKDOWN, PDF, SVG, IMAGE, CALM;

    public static ArtifactKind detect(String filename, byte[] content) {
        String n = filename.toLowerCase(Locale.ROOT);
        if (n.endsWith(".md") || n.endsWith(".markdown") || n.endsWith(".txt")) return MARKDOWN;
        if (n.endsWith(".pdf")) return PDF;
        if (n.endsWith(".svg")) return SVG;
        if (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg")) return IMAGE;
        if (n.endsWith(".json")) return CALM;
        return null;
    }

    public String mimeType(String filename) {
        return switch (this) {
            case MARKDOWN -> "text/markdown";
            case PDF -> "application/pdf";
            case SVG -> "image/svg+xml";
            case IMAGE -> filename.toLowerCase(Locale.ROOT).endsWith(".png") ? "image/png" : "image/jpeg";
            case CALM -> "application/json";
        };
    }
}
