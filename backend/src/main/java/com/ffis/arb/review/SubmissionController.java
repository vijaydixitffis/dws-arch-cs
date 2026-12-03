package com.ffis.arb.review;

import com.ffis.arb.dossier.DossierService;
import com.ffis.arb.evidence.EvidenceService;
import com.ffis.arb.security.CurrentUser;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class SubmissionController {
    /** Manual review checklist: where automation is insufficient (Challenge 4). */
    public static final List<String> MANUAL_CHECKLIST = List.of(
            "Business fit and strategic alignment to target architecture / roadmap confirmed",
            "Economics: TCO (3 and 5 years) and budget alignment are reasonable",
            "NFR reasoning (capacity, resilience, performance) is credible, not only present",
            "Diagram content matches the narrative (AI extraction from images verified)",
            "Exception justifications and compensating controls are adequate",
            "Reuse of shared platforms considered; no unjustified duplication",
            "Novel patterns or risks not covered by rules or KB have been assessed",
            "AI findings reviewed: disagreements recorded with a reason");

    private final SubmissionService service;
    private final EvidenceService evidence;
    private final DossierService dossier;

    public SubmissionController(SubmissionService service, EvidenceService evidence, DossierService dossier) {
        this.service = service; this.evidence = evidence; this.dossier = dossier;
    }

    @PostMapping(value = "/submissions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('SA')")
    public Map<String, Object> submit(@RequestPart("form") String form,
                                      @RequestPart(value = "files", required = false) List<MultipartFile> files) throws Exception {
        long id = service.submit(CurrentUser.get(), form, files);
        return Map.of("id", id);
    }

    @PostMapping(value = "/submissions/{id}/resubmit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('SA')")
    public Map<String, Object> resubmit(@PathVariable long id, @RequestPart("form") String form,
                                        @RequestPart(value = "note", required = false) String note,
                                        @RequestPart(value = "files", required = false) List<MultipartFile> files) throws Exception {
        service.resubmit(CurrentUser.get(), id, form, files, note);
        return Map.of("id", id);
    }

    @GetMapping("/submissions")
    public List<Map<String, Object>> list() { return service.list(CurrentUser.get()); }

    @GetMapping("/submissions/{id}")
    public Map<String, Object> detail(@PathVariable long id) throws Exception { return service.detail(CurrentUser.get(), id); }

    @PostMapping("/submissions/{id}/exceptions")
    @PreAuthorize("hasRole('SA')")
    public Map<String, String> requestException(@PathVariable long id, @RequestBody SubmissionService.ExceptionRequest req) {
        service.requestException(CurrentUser.get(), id, req);
        return Map.of("status", "REQUESTED");
    }

    @PostMapping("/submissions/{id}/exceptions/{exId}/decision")
    @PreAuthorize("hasRole('EA')")
    public Map<String, String> decideException(@PathVariable long id, @PathVariable long exId, @RequestBody SubmissionService.ExceptionDecision d) {
        service.decideException(CurrentUser.get(), id, exId, d);
        return Map.of("status", "OK");
    }

    @PostMapping("/submissions/{id}/findings/{fid}/verdict")
    @PreAuthorize("hasRole('EA')")
    public Map<String, String> verdict(@PathVariable long id, @PathVariable long fid, @RequestBody SubmissionService.FindingVerdict v) {
        service.findingVerdict(CurrentUser.get(), id, fid, v);
        return Map.of("status", "OK");
    }

    @PostMapping("/submissions/{id}/decision")
    @PreAuthorize("hasRole('EA')")
    public Map<String, String> decide(@PathVariable long id, @RequestBody SubmissionService.Decision d) throws Exception {
        service.decide(CurrentUser.get(), id, d);
        return Map.of("status", d.outcome());
    }

    @PostMapping("/submissions/{id}/rerun")
    @PreAuthorize("hasRole('EA')")
    public Map<String, String> rerun(@PathVariable long id) {
        service.rerun(CurrentUser.get(), id);
        return Map.of("status", "RERUN_STARTED");
    }

    @GetMapping("/submissions/{id}/evidence")
    public Map<String, Object> evidence(@PathVariable long id) {
        service.requireAccess(CurrentUser.get(), service.load(id));
        return Map.of("events", evidence.list(id), "verification", evidence.verify(id));
    }

    @GetMapping("/submissions/{id}/artifacts/{aid}")
    public ResponseEntity<Resource> artifact(@PathVariable long id, @PathVariable long aid) {
        var a = service.artifact(CurrentUser.get(), id, aid);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) a.get("filename")).build().toString())
                .contentType(MediaType.parseMediaType((String) a.get("content_type")))
                .body(new FileSystemResource(Path.of((String) a.get("storage_path"))));
    }

    @GetMapping("/submissions/{id}/dossier.pdf")
    public ResponseEntity<byte[]> dossier(@PathVariable long id) throws Exception {
        CurrentUser u = CurrentUser.get();
        var s = service.load(id);
        service.requireAccess(u, s);
        byte[] pdf = dossier.generate(u, id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(s.get("ref") + "-ARB-dossier.pdf").build().toString())
                .contentType(MediaType.APPLICATION_PDF).body(pdf);
    }

    @GetMapping("/meta/manual-checklist")
    public List<String> manualChecklist() { return MANUAL_CHECKLIST; }

    @GetMapping("/stats")
    @PreAuthorize("hasAnyRole('EA','ADMIN')")
    public Map<String, Object> stats() { return service.stats(); }
}
