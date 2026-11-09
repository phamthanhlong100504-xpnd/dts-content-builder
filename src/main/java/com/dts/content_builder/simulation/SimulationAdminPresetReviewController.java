package com.dts.content_builder.simulation;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin/simulations/exam-set-drafts")
public final class SimulationAdminPresetReviewController {
    private final SimulationAdminPresetReviewService service;
    public SimulationAdminPresetReviewController(SimulationAdminPresetReviewService service){this.service=service;}
    @GetMapping("/{draftId}/review")
    public ResponseEntity<SimulationAdminPresetReviewService.Review> read(@PathVariable UUID draftId){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.read(draftId));
    }
    @PostMapping("/{draftId}/review")
    public ResponseEntity<SimulationAdminPresetReviewService.Review> review(@PathVariable UUID draftId,
            @RequestBody SimulationAdminPresetReviewService.Request request){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.review(draftId,request));
    }
}
