package com.ffis.arb.dossier;

import com.fasterxml.jackson.databind.JsonNode;
import com.ffis.arb.common.Hashing;
import com.ffis.arb.evidence.EvidenceService;
import com.ffis.arb.review.States;
import com.ffis.arb.review.SubmissionService;
import com.ffis.arb.security.CurrentUser;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

/** Builds the ARB dossier PDF from the stored assessment, decisions and evidence ledger. */
@Service
public class DossierService {
    private static final Color NAVY = new Color(0x1F, 0x3A, 0x5F);
    private static final Color GREY = new Color(0xF2, 0xF4, 0xF7);
    private static final Color LINE = new Color(0xC8, 0xCE, 0xD6);
    private static final Font H1 = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 20, NAVY);
    private static final Font H2 = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13, NAVY);
    private static final Font H3 = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Color.DARK_GRAY);
    private static final Font BODY = FontFactory.getFont(FontFactory.HELVETICA, 9, Color.BLACK);
    private static final Font SMALL = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.DARK_GRAY);
    private static final Font MONO = FontFactory.getFont(FontFactory.COURIER, 7, Color.DARK_GRAY);
    private static final Font TH = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, Color.WHITE);

    private final SubmissionService submissions;
    private final EvidenceService evidence;

    public DossierService(SubmissionService submissions, EvidenceService evidence) {
        this.submissions = submissions; this.evidence = evidence;
    }

    @SuppressWarnings("unchecked")
    public byte[] generate(CurrentUser u, long id) throws Exception {
        Map<String, Object> d = submissions.detail(u, id);
        Map<String, Object> s = (Map<String, Object>) d.get("submission");
        JsonNode form = (JsonNode) d.get("form");
        Map<String, Object> run = (Map<String, Object>) d.get("run");
        List<Map<String, Object>> rules = (List<Map<String, Object>>) d.getOrDefault("ruleResults", List.of());
        List<Map<String, Object>> findings = (List<Map<String, Object>>) d.getOrDefault("findings", List.of());
        List<Map<String, Object>> exceptions = (List<Map<String, Object>>) d.get("exceptions");
        List<Map<String, Object>> decisions = (List<Map<String, Object>>) d.get("decisions");
        List<Map<String, Object>> artifacts = (List<Map<String, Object>>) d.get("artifacts");
        List<Map<String, Object>> facts = (List<Map<String, Object>>) d.get("facts");
        String state = (String) s.get("state");
        boolean decided = States.isFinal(state);
        String now = OffsetDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'"));

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 40, 40, 50, 50);
        PdfWriter writer = PdfWriter.getInstance(doc, bos);
        writer.setPageEvent(new Footer(s.get("ref") + " · ARB Dossier · " + (decided ? "FINAL" : "INTERIM") + " · generated " + now
                + " by " + u.username() + " · AI output is advisory; the EA decision is authoritative"));
        doc.addTitle("ARB Dossier " + s.get("ref"));
        doc.addAuthor("ARB AI Agent");
        doc.open();

        // Cover
        doc.add(para("Architecture Review Board Dossier", H1, 4));
        doc.add(para(s.get("ref") + " · " + s.get("title"), H2, 10));
        PdfPTable cover = kv();
        row(cover, "Status", decided ? "FINAL: " + state : "INTERIM: " + state + " (no EA decision yet)");
        row(cover, "Submitted by", s.get("submitted_by") + " (Solution Architect)");
        row(cover, "Submitted", String.valueOf(s.get("created_at")));
        row(cover, "Revision", String.valueOf(s.get("current_revision")));
        row(cover, "Agent recommendation", String.valueOf(d.getOrDefault("currentRecommendation", "n/a")));
        if (!decisions.isEmpty()) {
            var last = decisions.get(decisions.size() - 1);
            row(cover, "EA decision", last.get("outcome") + " by " + last.get("ea_name") + " on " + last.get("created_at"));
        }
        row(cover, "Escalated", Boolean.TRUE.equals(s.get("escalated")) ? "Yes: " + s.get("escalation_reason") : "No");
        var ver = (EvidenceService.Verification) d.get("evidenceVerification");
        row(cover, "Evidence chain", (ver.valid() ? "VERIFIED" : "BROKEN: " + ver.problem()) + " · " + ver.events() + " events · head " + ver.headHash().substring(0, 16) + "…");
        if (run != null) {
            row(cover, "Ruleset", String.valueOf(run.get("ruleset_hash")));
            row(cover, "AI", run.get("ai_provider") + " / " + run.get("ai_model") + " · prompt " + run.get("prompt_version") + " · " + run.get("status"));
        }
        doc.add(cover);

        // 1 Solution
        section(doc, "1. Solution overview");
        PdfPTable sol = kv();
        JsonNode so = form.path("solution");
        row(sol, "Name", so.path("name").asText());
        row(sol, "Description", so.path("description").asText("-"));
        row(sol, "Business unit / owner", so.path("businessUnit").asText("-") + " / " + so.path("owner").asText("-"));
        row(sol, "Lifecycle / type", so.path("lifecycle").asText("-") + " / " + so.path("appType").asText("-"));
        row(sol, "Architecture style", so.path("architectureStyle").asText("-"));
        row(sol, "Customer facing / exposure", so.path("customerFacing").asText("-") + " / " + so.path("exposure").asText("-"));
        row(sol, "Problem statement", form.path("business").path("problemStatement").asText("-"));
        doc.add(sol);

        // 2 Inputs
        section(doc, "2. Inputs received (artefact manifest)");
        PdfPTable at = table(new float[]{0.6f, 3f, 1f, 1f, 4f}, "Rev", "File", "Type", "Bytes", "SHA-256");
        for (var a : artifacts) {
            cells(at, String.valueOf(a.get("revision_no")), String.valueOf(a.get("filename")), String.valueOf(a.get("kind")),
                    String.valueOf(a.get("size_bytes")), String.valueOf(a.get("sha256")));
        }
        if (artifacts.isEmpty()) doc.add(para("No documents or diagrams attached: assessment is based on the intake form only.", BODY, 4));
        else doc.add(at);

        // 3 Rules
        section(doc, "3. Automated tollgate results (governance as code)");
        doc.add(para("Deterministic rules from governance/rules, evaluated against normalised facts. Missing or low-confidence facts give INSUFFICIENT_INFO, never a silent pass.", SMALL, 4));
        PdfPTable rt = table(new float[]{1.3f, 3.2f, 1.1f, 1.4f, 4f}, "Rule@version", "Title", "Severity", "Outcome", "Detail");
        for (var r : rules) {
            String eff = String.valueOf(r.get("effective_outcome"));
            PdfPCell oc = cell(eff, BODY);
            oc.setBackgroundColor(outcomeColor(eff));
            rt.addCell(cell(r.get("rule_id") + "@" + r.get("rule_version"), BODY));
            rt.addCell(cell(String.valueOf(r.get("title")), BODY));
            rt.addCell(cell(String.valueOf(r.get("severity")) + (Boolean.TRUE.equals(r.get("mandatory")) ? " (M)" : ""), BODY));
            rt.addCell(oc);
            rt.addCell(cell(String.valueOf(r.get("message")) + "\nKB: " + r.get("kb_refs"), SMALL));
        }
        doc.add(rt);
        List<String> missing = (List<String>) d.getOrDefault("missingInformation", List.of());
        if (!missing.isEmpty()) {
            doc.add(para("Information requested from the SA:", H3, 2));
            for (String m : missing) doc.add(para("• " + m, BODY, 1));
        }
        List<String> esc = (List<String>) d.getOrDefault("escalations", List.of());
        if (!esc.isEmpty()) {
            doc.add(para("Escalations:", H3, 2));
            for (String m : esc) doc.add(para("• " + m, BODY, 1));
        }

        // 4 AI
        section(doc, "4. AI agent review (advisory)");
        if (run != null) {
            doc.add(para("Provider " + run.get("ai_provider") + ", model " + run.get("ai_model") + ", prompt " + run.get("prompt_version")
                    + ". Findings carry confidence and citations; each can be accepted or disputed by the EA.", SMALL, 4));
            if (run.get("ai_summary") != null) doc.add(para(String.valueOf(run.get("ai_summary")), BODY, 6));
            if (run.get("error") != null) doc.add(para("AI errors: " + run.get("error"), SMALL, 4));
        }
        for (String type : List.of("FINDING", "ISSUE", "ACTION", "ADR")) {
            List<Map<String, Object>> ofType = findings.stream().filter(f -> type.equals(f.get("result_type"))).toList();
            String heading = switch (type) { case "FINDING" -> "4.%d Findings against KB principles"; case "ISSUE" -> "4.%d Issues";
                case "ACTION" -> "4.%d Actions"; default -> "4.%d Proposed architecture decision records (ADRs)"; };
            int n = List.of("FINDING", "ISSUE", "ACTION", "ADR").indexOf(type) + 1;
            doc.add(para(String.format(heading, n) + " (" + ofType.size() + ")", H3, 3));
            if (ofType.isEmpty()) { doc.add(para("None.", BODY, 4)); continue; }
            String col3 = switch (type) { case "FINDING" -> "Assessment"; case "ACTION" -> "Owner / due"; case "ADR" -> "Status"; default -> "Impact"; };
            PdfPTable ft = table(new float[]{1f, 3.4f, 1.4f, 1f, 0.7f, 1.1f}, "KB ref", "Title and detail", col3, "Severity", "Conf.", "EA verdict");
            for (var f : ofType) {
                JsonNode det = (JsonNode) f.get("detail");
                ft.addCell(cell(String.valueOf(Objects.toString(f.get("kb_ref"), "-")), BODY));
                StringBuilder txt = new StringBuilder(String.valueOf(f.get("title")));
                String rLabel = type.equals("ADR") ? "Context: " : "";
                String dLabel = switch (type) { case "ADR" -> "Decision: "; case "ACTION" -> "Done when: "; default -> "-> "; };
                if (f.get("rationale") != null) txt.append("\n").append(rLabel).append(f.get("rationale"));
                if (f.get("recommendation") != null) txt.append("\n").append(dLabel).append(f.get("recommendation"));
                if (type.equals("ADR") && det != null) {
                    if (det.path("alternatives").size() > 0) {
                        List<String> alts = new ArrayList<>();
                        det.path("alternatives").forEach(a -> alts.add(a.asText()));
                        txt.append("\nAlternatives: ").append(String.join("; ", alts));
                    }
                    if (!det.path("consequences").asText("").isBlank()) txt.append("\nConsequences: ").append(det.path("consequences").asText());
                }
                JsonNode cits = (JsonNode) f.get("citations");
                if (cits != null) for (JsonNode c : cits) txt.append("\n[").append(c.path("file").asText()).append(" ").append(c.path("location").asText()).append("] ").append(c.path("quote").asText());
                ft.addCell(cell(txt.toString(), SMALL));
                String c3 = switch (type) {
                    case "FINDING" -> String.valueOf(f.get("assessment"));
                    case "ACTION" -> det == null ? "-" : det.path("owner").asText("-") + " / " + det.path("dueInDays").asText("-") + " days (" + det.path("priority").asText("") + ")";
                    case "ADR" -> det == null ? "PROPOSED" : det.path("status").asText("PROPOSED");
                    default -> det == null ? "-" : det.path("impact").asText("-");
                };
                PdfPCell ac = cell(c3, type.equals("ISSUE") ? SMALL : BODY);
                if (type.equals("FINDING")) ac.setBackgroundColor(assessmentColor(c3));
                ft.addCell(ac);
                ft.addCell(cell(String.valueOf(f.get("severity")), BODY));
                ft.addCell(cell(String.valueOf(f.get("confidence")), BODY));
                ft.addCell(cell(Objects.toString(f.get("ea_verdict"), "-") + (f.get("ea_note") != null ? "\n" + f.get("ea_note") : ""), SMALL));
            }
            doc.add(ft);
        }
        if (run != null && run.get("patternsIdentified") instanceof JsonNode pats && pats.size() > 0) {
            doc.add(para("Patterns identified:", H3, 2));
            for (JsonNode p : pats) doc.add(para("• " + p.path("name").asText() + " (" + p.path("kbRef").asText() + "): " + p.path("fit").asText(), BODY, 1));
        }

        // 5 Exceptions
        section(doc, "5. Exceptions");
        if (exceptions.isEmpty()) doc.add(para("No exceptions requested.", BODY, 4));
        else {
            PdfPTable et = table(new float[]{1f, 3.5f, 1.2f, 1.2f, 3f}, "Rule", "Justification / compensating control", "Status", "Expires", "EA note");
            for (var e : exceptions) {
                cells(et, String.valueOf(e.get("rule_id")) + "@" + e.get("rule_version"),
                        e.get("justification") + (e.get("compensating_control") != null ? "\nControl: " + e.get("compensating_control") : ""),
                        String.valueOf(e.get("status")), Objects.toString(e.get("expires_on"), "-"),
                        Objects.toString(e.get("decision_note"), "-") + (e.get("decided_by_name") != null ? " (" + e.get("decided_by_name") + ")" : ""));
            }
            doc.add(et);
        }

        // 6 Decision
        section(doc, "6. EA decision and manual review");
        if (decisions.isEmpty()) doc.add(para("Pending: the Enterprise Architect has not decided yet. This dossier is interim.", BODY, 4));
        for (var dec : decisions) {
            PdfPTable dt = kv();
            row(dt, "Outcome", String.valueOf(dec.get("outcome")) + " (revision " + dec.get("revision_no") + ")");
            row(dt, "Decided by", dec.get("ea_name") + " on " + dec.get("created_at"));
            row(dt, "Rationale", String.valueOf(dec.get("rationale")));
            row(dt, "Conditions", Objects.toString(dec.get("conditions"), "-"));
            StringBuilder cl = new StringBuilder();
            JsonNode checklist = (JsonNode) dec.get("checklist");
            if (checklist != null) for (JsonNode c : checklist) {
                cl.append(c.path("checked").asBoolean() ? "[x] " : "[ ] ").append(c.path("item").asText());
                if (!c.path("note").asText("").isBlank()) cl.append(": ").append(c.path("note").asText());
                cl.append("\n");
            }
            row(dt, "Manual checklist", cl.length() == 0 ? "-" : cl.toString());
            doc.add(dt);
        }

        // 7 Facts
        section(doc, "7. Facts and provenance");
        doc.add(para("Precedence when sources disagree: intake form > CALM model > AI extraction. Confidence threshold for AI facts: 0.7.", SMALL, 4));
        PdfPTable fa = table(new float[]{2f, 3.5f, 0.8f, 0.7f, 3f}, "Fact", "Value", "Source", "Conf.", "Citation");
        for (var f : facts) {
            String v = String.valueOf(f.get("value"));
            if (v.length() > 300) v = v.substring(0, 300) + "…";
            cells(fa, String.valueOf(f.get("fact_key")), v, String.valueOf(f.get("source")), String.valueOf(f.get("confidence")),
                    Objects.toString(f.get("citation"), ""));
        }
        doc.add(fa);

        // 8 Evidence
        section(doc, "8. Evidence trail (hash-chained)");
        doc.add(para("Each event hash = SHA-256(previous hash | seq | type | actor | time | payload hash). Verification: "
                + (ver.valid() ? "chain intact." : "FAILED " + ver.problem()), SMALL, 4));
        PdfPTable ev = table(new float[]{0.4f, 1.8f, 1.6f, 2f, 3.2f}, "#", "Event", "Actor", "Time (UTC)", "Event hash");
        for (var e : evidence.list(id)) {
            ev.addCell(cell(String.valueOf(e.seq()), BODY));
            ev.addCell(cell(e.type(), BODY));
            ev.addCell(cell(e.actor(), BODY));
            ev.addCell(cell(e.createdAt(), SMALL));
            ev.addCell(cell(e.eventHash(), MONO));
        }
        doc.add(ev);
        doc.close();

        byte[] pdf = bos.toByteArray();
        evidence.append(id, "DOSSIER_GENERATED", u.actor(), Map.of("sha256", Hashing.sha256(pdf), "bytes", pdf.length,
                "final", decided, "state", state));
        return pdf;
    }

    // ------------------------------------------------------------- helpers

    private static Color outcomeColor(String o) {
        return switch (o) {
            case "PASS" -> new Color(0xE3, 0xF1, 0xE4);
            case "FAIL" -> new Color(0xF8, 0xDE, 0xDC);
            case "INSUFFICIENT_INFO" -> new Color(0xFD, 0xF1, 0xD6);
            case "EXCEPTION" -> new Color(0xE4, 0xE9, 0xF5);
            default -> GREY;
        };
    }

    private static Color assessmentColor(String a) {
        return switch (a) {
            case "ALIGNED" -> new Color(0xE3, 0xF1, 0xE4);
            case "CONCERN" -> new Color(0xF8, 0xDE, 0xDC);
            default -> new Color(0xFD, 0xF1, 0xD6);
        };
    }

    private static Paragraph para(String text, Font f, float after) {
        Paragraph p = new Paragraph(text, f);
        p.setSpacingAfter(after);
        return p;
    }

    private static void section(Document doc, String title) throws DocumentException {
        Paragraph p = new Paragraph(title, H2);
        p.setSpacingBefore(14);
        p.setSpacingAfter(6);
        doc.add(p);
    }

    private static PdfPTable kv() {
        PdfPTable t = new PdfPTable(new float[]{1.3f, 4f});
        t.setWidthPercentage(100);
        t.setSpacingAfter(6);
        return t;
    }

    private static void row(PdfPTable t, String k, String v) {
        PdfPCell kc = cell(k, H3);
        kc.setBackgroundColor(GREY);
        t.addCell(kc);
        t.addCell(cell(v == null ? "-" : v, BODY));
    }

    private static PdfPTable table(float[] widths, String... headers) {
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        t.setSpacingAfter(6);
        for (String h : headers) {
            PdfPCell c = cell(h, TH);
            c.setBackgroundColor(NAVY);
            t.addCell(c);
        }
        return t;
    }

    private static void cells(PdfPTable t, String... values) {
        for (String v : values) t.addCell(cell(v, v != null && v.matches("[0-9a-f]{64}") ? MONO : BODY));
    }

    private static PdfPCell cell(String text, Font f) {
        PdfPCell c = new PdfPCell(new Phrase(text == null ? "" : text, f));
        c.setPadding(4);
        c.setBorderColor(LINE);
        return c;
    }

    private static final class Footer extends PdfPageEventHelper {
        private final String text;
        Footer(String text) { this.text = text; }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte cb = writer.getDirectContent();
            ColumnText.showTextAligned(cb, Element.ALIGN_LEFT, new Phrase(text, SMALL), document.left(), 25, 0);
            ColumnText.showTextAligned(cb, Element.ALIGN_RIGHT, new Phrase("Page " + writer.getPageNumber(), SMALL), document.right(), 25, 0);
        }
    }
}
