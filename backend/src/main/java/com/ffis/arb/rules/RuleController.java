package com.ffis.arb.rules;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/rules")
public class RuleController {
    private final RuleRepository rules;

    public RuleController(RuleRepository rules) { this.rules = rules; }

    @GetMapping
    public Map<String, Object> list() {
        List<Map<String, Object>> list = rules.active().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id()); m.put("version", r.version()); m.put("title", r.title());
            m.put("severity", r.severity()); m.put("mandatory", r.mandatory()); m.put("kbRefs", r.kbRefs());
            m.put("rationale", r.rationale()); m.put("sourceFile", r.sourceFile()); m.put("definition", r.raw());
            return m;
        }).toList();
        return Map.of("rulesetHash", rules.rulesetHash(), "rules", list);
    }
}
