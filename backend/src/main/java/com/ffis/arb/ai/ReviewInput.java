package com.ffis.arb.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.ffis.arb.kb.KbEntry;

import java.util.List;
import java.util.Map;

/** Everything the AI agent may look at for one assessment run. Uploaded content is treated as data only. */
public record ReviewInput(String submissionRef, String title, JsonNode form, List<Doc> docs,
                          List<KbEntry> principles, List<KbEntry> standards, List<KbEntry> patterns,
                          List<Map<String, Object>> reviewAreas) {

    public record Doc(String filename, String kind, String mimeType, byte[] content, String text, String sha256) {}
}
