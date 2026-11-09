package com.dts.content_builder.simulation;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

@RestController
@RequestMapping("/api/v1/content-builder/internal/simulation-presets")
public class InternalSimulationPresetController {
    private final SimulationPresetService service;private final SimulationSourceAccess access;
    public InternalSimulationPresetController(SimulationPresetService service,SimulationSourceAccess access){this.service=service;this.access=access;}
    @GetMapping("/current") public ResponseEntity<Catalog> current(@RequestHeader(value=SimulationSourceAccess.HEADER_NAME,required=false)String token){access.requireAccess(token);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.published());}
    @GetMapping("/{id}") public ResponseEntity<Version> get(@PathVariable String id,@RequestHeader(value=SimulationSourceAccess.HEADER_NAME,required=false)String token){access.requireAccess(token);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.published(SimulationPresetController.uuid(id)));}
}
