package com.ffis.arb.ingest;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deterministic text extraction. Images have no text: they are analysed by the AI agent (vision). */
public final class TextExtractor {
    private static final Pattern SVG_TEXT = Pattern.compile("<(text|tspan|title|desc)[^>]*>([^<]+)</\\1>", Pattern.CASE_INSENSITIVE);

    private TextExtractor() {}

    public static String extract(ArtifactKind kind, byte[] content) {
        try {
            return switch (kind) {
                case MARKDOWN, CALM -> new String(content, StandardCharsets.UTF_8);
                case PDF -> pdf(content);
                case SVG -> svg(new String(content, StandardCharsets.UTF_8));
                case IMAGE -> "";
            };
        } catch (Exception e) {
            return "[text extraction failed: " + e.getMessage() + "]";
        }
    }

    private static String pdf(byte[] content) throws Exception {
        try (PDDocument doc = Loader.loadPDF(content)) {
            PDFTextStripper s = new PDFTextStripper();
            StringBuilder sb = new StringBuilder();
            for (int p = 1; p <= doc.getNumberOfPages(); p++) {
                s.setStartPage(p); s.setEndPage(p);
                sb.append("[page ").append(p).append("]\n").append(s.getText(doc)).append('\n');
            }
            return sb.toString();
        }
    }

    private static String svg(String xml) {
        List<String> labels = new ArrayList<>();
        Matcher m = SVG_TEXT.matcher(xml);
        while (m.find()) {
            String t = m.group(2).replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").trim();
            if (!t.isEmpty()) labels.add(t);
        }
        return "[SVG diagram labels]\n" + String.join("\n", labels);
    }
}
