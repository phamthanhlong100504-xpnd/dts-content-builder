package com.dts.content_builder.simulation;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin/simulations")
public class SimulationAdminActivationController {
    private final SimulationAdminActivationService service;
    public SimulationAdminActivationController(SimulationAdminActivationService service){this.service=service;}
    /** Requires a verified BE01+BE02 release and exact Practice PREPARED checksum acknowledgement. */
    @PostMapping("/bank-drafts/{draftId}/activate")
    public ResponseEntity<SimulationAdminActivationService.Result> activate(@PathVariable UUID draftId,@RequestParam UUID releaseId){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.activate(draftId,releaseId));
    }
}
