package com.dts.content_builder.simulation;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.dts.content_builder.simulation.SimulationAdminReadService.PresetItem;

@RestController
@RequestMapping("/api/v1/content-builder/admin/simulations/exam-sets")
public class SimulationAdminPresetController {
    private final SimulationPresetService service;

    public SimulationAdminPresetController(SimulationPresetService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<PresetItem> create(@RequestBody SimulationPresetService.DraftEdit edit) {
        return response(service.createDraft(edit));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<PresetItem> save(@PathVariable UUID id, @RequestBody SimulationPresetService.DraftEdit edit) {
        return response(service.saveDraft(id, edit));
    }

    @PostMapping("/{id}/draft")
    public ResponseEntity<PresetItem> revise(@PathVariable UUID id) {
        return response(service.reviseDraft(id));
    }

    @PostMapping("/{id}/publish")
    public ResponseEntity<PresetItem> publish(@PathVariable UUID id, @RequestBody SimulationPresetService.PublishRequest request,
                                              @RequestHeader(value = "Authorization", required = false) String bearer) {
        return response(service.publishDraft(id, request, bearer));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteDraft(@PathVariable UUID id) {
        service.deleteDraft(id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private ResponseEntity<PresetItem> response(SimulationPresetModel.Version version) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(SimulationAdminReadService.presetItem(version));
    }
}
