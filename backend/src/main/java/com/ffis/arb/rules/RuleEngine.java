package com.ffis.arb.rules;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Deterministic tollgate rule evaluator with three-valued logic.
 * TRUE -> PASS, FALSE -> FAIL, UNKNOWN (missing or low-confidence facts) -> INSUFFICIENT_INFO.
 * Missing information is never treated as a pass or a fail.
 */
public class RuleEngine {
    enum Tri { TRUE, FALSE, UNKNOWN }

    private final double confidenceThreshold;

    public RuleEngine(double confidenceThreshold) { this.confidenceThreshold = confidenceThreshold; }

    public RuleOutcome evaluate(RuleDefinition rule, FactSet facts) {
        Ctx ctx = new Ctx(facts);
        for (String in : rule.inputs()) ctx.leaf(in);   // record evidence/missing for declared inputs
        Set<String> missingInputs = new LinkedHashSet<>(ctx.missing);

        if (rule.appliesWhen() != null && !rule.appliesWhen().isNull()) {
            Ctx c2 = new Ctx(facts);
            Tri applies = eval(rule.appliesWhen(), c2, null);
            ctx.evidence.putAll(c2.evidence);
            if (applies == Tri.FALSE) {
                return new RuleOutcome(rule, RuleOutcome.NOT_APPLICABLE, "Not applicable: applicability condition not met",
                        List.of(), List.of(), ctx.evidence);
            }
            if (applies == Tri.UNKNOWN) {
                List<String> m = new ArrayList<>(c2.missing);
                return new RuleOutcome(rule, RuleOutcome.INSUFFICIENT,
                        "Cannot determine whether the rule applies. Missing: " + String.join(", ", m), m, List.of(), ctx.evidence);
            }
        }
        Tri result = eval(rule.check(), ctx, null);
        List<String> missing = new ArrayList<>(new LinkedHashSet<>(ctx.missing));
        if (result == Tri.FALSE) {
            String msg = rule.failMessage() == null ? "Check failed" : rule.failMessage();
            msg = msg.replace("{{failing}}", ctx.failing.isEmpty() ? "-" : String.join("; ", ctx.failing));
            return new RuleOutcome(rule, RuleOutcome.FAIL, msg, missing, ctx.failing, ctx.evidence);
        }
        if (result == Tri.UNKNOWN || !missingInputs.isEmpty()) {
            missing.addAll(missingInputs.stream().filter(m -> !missing.contains(m)).toList());
            return new RuleOutcome(rule, RuleOutcome.INSUFFICIENT,
                    "Insufficient information. Provide: " + String.join(", ", missing), missing, List.of(), ctx.evidence);
        }
        return new RuleOutcome(rule, RuleOutcome.PASS, "Compliant", List.of(), List.of(), ctx.evidence);
    }

    private final class Ctx {
        final FactSet facts;
        final List<String> missing = new ArrayList<>();
        final List<String> failing = new ArrayList<>();
        final Map<String, Object> evidence = new LinkedHashMap<>();

        Ctx(FactSet facts) { this.facts = facts; }

        /** Resolves a top-level path; records provenance; returns null when missing or not trusted. */
        JsonNode leaf(String path) {
            Optional<Fact> f = facts.factFor(path);
            JsonNode v = facts.resolve(path);
            if (f.isEmpty() || FactSet.isEmpty(v)) {
                if (!missing.contains(path)) missing.add(path);
                return null;
            }
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("value", v.isValueNode() ? v.asText() : (v.isArray() ? v.size() + " item(s)" : "object"));
            ev.put("source", f.get().source());
            ev.put("confidence", f.get().confidence());
            if (f.get().citation() != null) ev.put("citation", f.get().citation());
            evidence.put(path, ev);
            if (f.get().confidence() < confidenceThreshold) {
                String m = path + " (low confidence " + f.get().confidence() + ")";
                if (!missing.contains(m)) missing.add(m);
                return null;
            }
            return v;
        }
    }

    private Tri eval(JsonNode cond, Ctx ctx, JsonNode item) {
        if (cond.has("all_of")) {
            boolean unknown = false;
            Tri res = Tri.TRUE;
            for (JsonNode c : cond.get("all_of")) {
                Tri t = eval(c, ctx, item);
                if (t == Tri.FALSE) res = Tri.FALSE;
                if (t == Tri.UNKNOWN) unknown = true;
            }
            return res == Tri.FALSE ? Tri.FALSE : (unknown ? Tri.UNKNOWN : Tri.TRUE);
        }
        if (cond.has("any_of")) {
            boolean unknown = false;
            for (JsonNode c : cond.get("any_of")) {
                Tri t = eval(c, ctx, item);
                if (t == Tri.TRUE) return Tri.TRUE;
                if (t == Tri.UNKNOWN) unknown = true;
            }
            return unknown ? Tri.UNKNOWN : Tri.FALSE;
        }
        if (cond.has("not")) {
            Tri t = eval(cond.get("not"), ctx, item);
            return t == Tri.UNKNOWN ? t : (t == Tri.TRUE ? Tri.FALSE : Tri.TRUE);
        }
        if (cond.has("each")) return evalEach(cond, ctx);
        return evalLeaf(cond, ctx, item);
    }

    private Tri evalEach(JsonNode cond, Ctx ctx) {
        String path = cond.get("each").asText();
        JsonNode list = ctx.leaf(path);
        if (list == null) return Tri.UNKNOWN;
        if (!list.isArray()) return Tri.UNKNOWN;
        String label = cond.path("label").asText("name");
        boolean unknown = false; boolean failed = false;
        int idx = 0;
        for (JsonNode it : list) {
            idx++;
            String itemName = it.path(label).asText(path + "[" + idx + "]");
            if (cond.has("where")) {
                Ctx tmp = new Ctx(ctx.facts);
                Tri w = eval(cond.get("where"), tmp, it);
                if (w == Tri.FALSE) continue;
                if (w == Tri.UNKNOWN) { unknown = true; tmp.missing.forEach(m -> ctx.missing.add(itemName + ": " + m)); continue; }
            }
            Ctx tmp = new Ctx(ctx.facts);
            Tri r = eval(cond.get("require"), tmp, it);
            if (r == Tri.FALSE) { failed = true; ctx.failing.add(itemName + (tmp.failing.isEmpty() ? "" : " (" + String.join(", ", tmp.failing) + ")")); }
            if (r == Tri.UNKNOWN) { unknown = true; tmp.missing.forEach(m -> ctx.missing.add(itemName + ": " + m)); }
        }
        if (failed) return Tri.FALSE;
        return unknown ? Tri.UNKNOWN : Tri.TRUE;
    }

    private Tri evalLeaf(JsonNode cond, Ctx ctx, JsonNode item) {
        String path = cond.path("fact").asText();
        String op = cond.path("op").asText("not_empty");
        JsonNode expected = cond.get("value");
        JsonNode v;
        if (item != null) {
            v = item;
            for (String part : path.split("\\.")) v = v.path(part);
            if (FactSet.isEmpty(v)) {
                if (op.equals("present")) { ctx.failing.add(path + " missing"); return Tri.FALSE; }
                ctx.missing.add(path); return Tri.UNKNOWN;
            }
        } else {
            v = ctx.leaf(path);
            if (v == null) return Tri.UNKNOWN;
        }
        boolean ok = switch (op) {
            case "not_empty", "exists", "present" -> true;
            case "equals" -> norm(v).equals(norm(expected));
            case "is_true" -> v.asBoolean(false) || "yes".equalsIgnoreCase(v.asText()) || "true".equalsIgnoreCase(v.asText());
            case "in" -> contains(expected, v);
            case "not_in" -> !contains(expected, v);
            case "gte" -> v.asDouble(Double.NaN) >= expected.asDouble();
            case "lte" -> v.asDouble(Double.NaN) <= expected.asDouble();
            case "matches" -> Pattern.compile(expected.asText()).matcher(v.asText()).find();
            default -> throw new IllegalArgumentException("Unknown operator " + op);
        };
        if (!ok) ctx.failing.add(path + "=" + (v.isValueNode() ? v.asText() : v.toString()));
        return ok ? Tri.TRUE : Tri.FALSE;
    }

    private static String norm(JsonNode n) {
        return n == null ? "" : n.asText().trim().toUpperCase().replaceAll("[\\s-]+", "_");
    }

    private static boolean contains(JsonNode list, JsonNode v) {
        String nv = norm(v);
        for (JsonNode e : list) if (norm(e).equals(nv)) return true;
        return false;
    }
}
