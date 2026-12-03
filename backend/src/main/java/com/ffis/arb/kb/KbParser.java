package com.ffis.arb.kb;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the EA knowledge base markdown files as provided (no reformatting needed).
 * Principles and standards: "### ID — Title" headings. Patterns: "### Name" headings.
 * Weights: appendix quick-reference table "| ID | Name | Category | ARB Weight |".
 */
public final class KbParser {
    private static final Pattern ID_HEADING = Pattern.compile("^###\\s+([A-Z]+(?:-[A-Z]+)?-\\d+)\\s+[—–-]\\s+(.+)$");
    private static final Pattern PLAIN_HEADING = Pattern.compile("^###\\s+(.+)$");
    private static final Pattern SECTION = Pattern.compile("^##\\s+(?:CATEGORY|DOMAIN)\\s+\\d+:\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern WEIGHT_ROW = Pattern.compile("^\\|\\s*([A-Z]+(?:-[A-Z]+)?-\\d+)\\s*\\|.*\\|\\s*\\**(Critical|High|Medium|Low)\\**\\s*\\|\\s*$");
    private static final Pattern CHECK_ITEM = Pattern.compile("^\\s*-\\s*\\[[ xX]?]\\s+(.+)$");
    private static final Pattern BULLET = Pattern.compile("^\\s*-\\s+(.+)$");

    private KbParser() {}

    public static List<KbEntry> parseIdDocument(String md, String type, String sourceFile) {
        Map<String, String> weights = new HashMap<>();
        for (String line : md.split("\n")) {
            Matcher w = WEIGHT_ROW.matcher(line.trim());
            if (w.matches()) weights.put(w.group(1), w.group(2));
        }
        List<KbEntry> out = new ArrayList<>();
        String category = null;
        String id = null, title = null;
        StringBuilder body = new StringBuilder();
        for (String line : md.split("\n")) {
            if (line.startsWith("## ")) {
                if (id != null) { out.add(build(id, title, category, type, body.toString(), weights, sourceFile)); id = null; }
                Matcher s = SECTION.matcher(line.trim());
                category = s.matches() ? titleCase(s.group(1)) : null;
                if (line.toUpperCase().contains("APPENDIX")) break;
                continue;
            }
            Matcher h = ID_HEADING.matcher(line.trim());
            if (h.matches()) {
                if (id != null) out.add(build(id, title, category, type, body.toString(), weights, sourceFile));
                id = h.group(1); title = h.group(2).trim(); body.setLength(0);
                continue;
            }
            if (id != null) body.append(line).append('\n');
        }
        if (id != null) out.add(build(id, title, category, type, body.toString(), weights, sourceFile));
        return out;
    }

    private static KbEntry build(String id, String title, String category, String type, String body,
                                 Map<String, String> weights, String sourceFile) {
        String content = body.replaceAll("(?m)^---\\s*$", "").trim();
        List<String> checklist = new ArrayList<>();
        boolean inStandard = false;
        for (String line : content.split("\n")) {
            Matcher c = CHECK_ITEM.matcher(line);
            if (c.matches()) { checklist.add(c.group(1).trim()); continue; }
            // Standards have no checkboxes: requirements are the bullets under "The Standard"
            if (line.trim().startsWith("**")) inStandard = line.contains("The Standard");
            else if (inStandard) {
                Matcher b = BULLET.matcher(line);
                if (b.matches()) checklist.add(b.group(1).trim());
            }
        }
        return new KbEntry(id, type, category, title, weights.get(id), content, checklist, sourceFile);
    }

    public static List<KbEntry> parsePatterns(String md, String sourceFile) {
        List<KbEntry> out = new ArrayList<>();
        String category = null;
        String name = null;
        StringBuilder body = new StringBuilder();
        for (String line : md.split("\n")) {
            if (line.startsWith("# ")) { category = line.substring(2).trim(); continue; }
            Matcher h = PLAIN_HEADING.matcher(line.trim());
            if (h.matches() && line.startsWith("###")) {
                if (name != null) out.add(pattern(name, category, body.toString(), sourceFile));
                name = h.group(1).trim(); body.setLength(0);
                continue;
            }
            if (name != null) body.append(line).append('\n');
        }
        if (name != null) out.add(pattern(name, category, body.toString(), sourceFile));
        return out;
    }

    private static KbEntry pattern(String name, String category, String body, String sourceFile) {
        String prefix = sourceFile.replaceAll("^(\\d+).*", "$1");
        String slug = name.toUpperCase().replaceAll("[^A-Z0-9]+", "-").replaceAll("(^-|-$)", "");
        String id = "PAT-" + prefix + "-" + slug;
        if (id.length() > 60) id = id.substring(0, 60);
        String content = body.replaceAll("(?m)^---\\s*$", "").trim();
        return new KbEntry(id, "PATTERN", category, name, null, content, List.of(), sourceFile);
    }

    /** Review taxonomy: "## n. Area" with "### Sub" and bullet items. */
    public static List<ReviewArea> parseTaxonomy(String md) {
        List<ReviewArea> out = new ArrayList<>();
        Pattern area = Pattern.compile("^##\\s+(\\d+)\\.\\s+(.+)$");
        String areaName = null; int ord = 0; String sub = null;
        List<String> items = new ArrayList<>();
        for (String line : md.split("\n")) {
            Matcher a = area.matcher(line.trim());
            if (a.matches()) {
                if (areaName != null) out.add(new ReviewArea("AREA-" + ord, areaName, items, ord));
                ord = Integer.parseInt(a.group(1)); areaName = a.group(2).trim(); items = new ArrayList<>(); sub = null;
                continue;
            }
            if (areaName == null) continue;
            if (line.startsWith("### ")) { sub = line.substring(4).trim(); continue; }
            Matcher b = BULLET.matcher(line);
            if (b.matches()) items.add((sub != null ? sub + ": " : "") + b.group(1).trim());
            else if (line.startsWith("|") && !line.contains("---") && !line.startsWith("| Field")) {
                String[] cells = line.split("\\|");
                if (cells.length > 2) items.add("Integration catalogue field: " + cells[1].trim() + " (" + cells[2].trim() + ")");
            }
        }
        if (areaName != null) out.add(new ReviewArea("AREA-" + ord, areaName, items, ord));
        return out;
    }

    public record ReviewArea(String id, String name, List<String> items, int ord) {}

    private static String titleCase(String s) {
        String lower = s.toLowerCase().replace(" principles", "").replace(" standards", "");
        StringBuilder sb = new StringBuilder();
        for (String w : lower.split(" ")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }
}
