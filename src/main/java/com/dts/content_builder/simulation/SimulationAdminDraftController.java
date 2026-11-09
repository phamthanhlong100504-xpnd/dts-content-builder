package com.dts.content_builder.simulation;

import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.dts.content_builder.simulation.SimulationAdminDraftModel.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin/simulations")
public class SimulationAdminDraftController {
    private final SimulationAdminDraftService service;
    public SimulationAdminDraftController(SimulationAdminDraftService service){this.service=service;}
    private <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @GetMapping("/bank-drafts") public ResponseEntity<List<BankDraft>> list(){return ok(service.list());}
    @GetMapping("/bank-drafts/{draftId}") public ResponseEntity<BankDraft> get(@PathVariable UUID draftId){return ok(service.get(draftId));}
    @PostMapping("/banks/clone-draft") public ResponseEntity<BankDraft> cloneBank(@RequestBody CloneBank request){return ok(service.cloneBank(request));}
    @PatchMapping("/bank-drafts/{draftId}/scenarios/{scenarioId}") public ResponseEntity<BankDraft> updateScenario(
        @PathVariable UUID draftId,@PathVariable UUID scenarioId,@RequestBody UpdateScenario request){return ok(service.updateScenario(draftId,scenarioId,request));}
    @PatchMapping("/bank-drafts/{draftId}/chapters/{chapterId}") public ResponseEntity<BankDraft> updateChapter(
        @PathVariable UUID draftId,@PathVariable int chapterId,@RequestBody UpdateChapter request){return ok(service.updateChapter(draftId,chapterId,request));}
    @PostMapping("/bank-drafts/{draftId}/validate") public ResponseEntity<Validation> validate(@PathVariable UUID draftId,
        @RequestHeader(value="Authorization",required=false) String bearer){return ok(service.validate(draftId,bearer));}
    @GetMapping("/bank-drafts/{draftId}/scenarios/{scenarioId}/score-preview") public ResponseEntity<ScorePreview> preview(
        @PathVariable UUID draftId,@PathVariable UUID scenarioId,@RequestParam int mediaTimeMs){return ok(service.scorePreview(draftId,scenarioId,mediaTimeMs));}
    @PostMapping("/bank-drafts/{draftId}/stage") public ResponseEntity<BankDraft> stage(
        @PathVariable UUID draftId,@RequestParam long expectedRevision,
        @RequestHeader(value="Authorization",required=false) String bearer){return ok(service.stage(draftId,expectedRevision,bearer));}
    @GetMapping("/bank-drafts/{draftId}/audit") public ResponseEntity<List<DraftAudit>> audit(@PathVariable UUID draftId){return ok(service.audit(draftId));}
}
