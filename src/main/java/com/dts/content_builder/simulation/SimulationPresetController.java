package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

@RestController
@RequestMapping("/api/v1/content-builder/simulation-presets")
public class SimulationPresetController {
    private final SimulationPresetService service;
    public SimulationPresetController(SimulationPresetService service){this.service=service;}
    private <T>ResponseEntity<T> response(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @GetMapping("/source") @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:read')")
    public ResponseEntity<Source> source(){return response(service.source());}
    @GetMapping @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:read')")
    public ResponseEntity<List<Version>> list(){return response(service.list());}
    @GetMapping("/versions/{id}") @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:read')")
    public ResponseEntity<Version> get(@PathVariable String id){return response(service.get(uuid(id)));}
    @PostMapping("/imports") @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:create')")
    public ResponseEntity<List<Version>> imports(@RequestBody JsonNode body,@RequestHeader(value="Authorization",required=false)String bearer){
        Set<String> fields=new HashSet<>();if(body!=null&&body.isObject())body.fieldNames().forEachRemaining(fields::add);
        if(!fields.equals(Set.of("bankVersion","sourceSha256"))||!body.path("bankVersion").isTextual()||!body.path("bankVersion").asText().matches("[A-Za-z0-9][A-Za-z0-9._-]{0,95}")||!body.path("sourceSha256").isTextual()||!body.path("sourceSha256").asText().matches("[a-f0-9]{64}"))throw SimulationPresetException.invalid("Expected only bankVersion and sourceSha256");
        return response(service.importSource(new ImportRequest(body.path("bankVersion").asText(),body.path("sourceSha256").asText()),bearer));
    }
    @PostMapping("/versions/{id}/publish") @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:publish')")
    public ResponseEntity<Version> publish(@PathVariable String id,@RequestHeader(value="Authorization",required=false)String bearer){return response(service.publish(uuid(id),bearer));}
    @PostMapping("/versions/{id}/archive") @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:publish')")
    public ResponseEntity<Version> archive(@PathVariable String id){return response(service.archive(uuid(id)));}
    static UUID uuid(String value){try{UUID id=UUID.fromString(value);if(!id.toString().equals(value))throw new IllegalArgumentException();return id;}catch(Exception e){throw SimulationPresetException.invalid("A canonical UUID is required");}}
}
