package com.dts.content_builder.simulation;

import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.dts.content_builder.simulation.SimulationAdminPresetDraftService.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin/simulations")
public class SimulationAdminPresetDraftController {
    private final SimulationAdminPresetDraftService service;
    public SimulationAdminPresetDraftController(SimulationAdminPresetDraftService service){this.service=service;}
    private <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @GetMapping("/exam-set-drafts") public ResponseEntity<List<Draft>> list(@RequestParam(required=false) UUID bankDraftId){return ok(service.list(bankDraftId));}
    @GetMapping("/exam-set-drafts/{id}") public ResponseEntity<Draft> get(@PathVariable UUID id){return ok(service.get(id));}
    @PostMapping("/exam-sets/clone-draft") public ResponseEntity<Draft> clonePreset(@RequestBody Clone request){return ok(service.clonePreset(request));}
    @PatchMapping("/exam-set-drafts/{id}") public ResponseEntity<Draft> update(@PathVariable UUID id,@RequestBody Update request){return ok(service.update(id,request));}
    @PostMapping("/exam-set-drafts/{id}/validate") public ResponseEntity<Validation> validate(@PathVariable UUID id,
        @RequestHeader(value="Authorization",required=false) String bearer){return ok(service.validate(id,bearer));}
    @PostMapping("/exam-set-drafts/{id}/stage") public ResponseEntity<Draft> stage(@PathVariable UUID id,
        @RequestParam long expectedRevision,@RequestHeader(value="Authorization",required=false) String bearer){return ok(service.stage(id,expectedRevision,bearer));}
}
