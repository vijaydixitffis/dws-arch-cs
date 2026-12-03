package com.ffis.arb.kb;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/kb")
public class KbController {
    private final KbService kb;

    public KbController(KbService kb) { this.kb = kb; }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(required = false) String type) {
        return kb.all().stream().filter(e -> type == null || e.type().equalsIgnoreCase(type))
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", e.id()); m.put("type", e.type()); m.put("category", e.category());
                    m.put("title", e.title()); m.put("weight", e.weight());
                    return m;
                }).toList();
    }

    @GetMapping("/{id}")
    public KbEntry get(@PathVariable String id) {
        KbEntry e = kb.byId().get(id);
        if (e == null) throw com.ffis.arb.common.ApiException.notFound("KB entry " + id);
        return e;
    }

    @GetMapping("/review-areas")
    public List<Map<String, Object>> areas() { return kb.reviewAreas(); }
}
