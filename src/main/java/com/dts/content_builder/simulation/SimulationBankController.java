package com.dts.content_builder.simulation;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import java.util.List;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
@RestController
@RequestMapping("/api/v1/content-builder/simulation-banks")
public class SimulationBankController {
    private final SimulationBankService service;
    public SimulationBankController(SimulationBankService service) { this.service = service; }
    private <T> ResponseEntity<T> response(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:read')")
    @GetMapping("/source") public ResponseEntity<Source> source() { return response(service.source()); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:read')")
    @GetMapping public ResponseEntity<List<Bank>> list() { return response(service.list()); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:read')")
    @GetMapping("/{bankVersion}") public ResponseEntity<Bank> get(@PathVariable String bankVersion) { return response(service.get(bankVersion)); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:create')")
    @PostMapping("/resolve-media") public ResponseEntity<List<Binding>> resolve(@RequestHeader(value="Authorization",required=false) String bearer) { return response(service.resolve(bearer)); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:create')")
    @PostMapping("/imports") public ResponseEntity<Bank> importBank(@RequestBody ImportRequest request,@RequestHeader(value="Authorization",required=false) String bearer) { return response(service.importBank(request,bearer)); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-scenarios:publish')")
    @PostMapping("/{bankVersion}/publish") public ResponseEntity<Bank> publish(@PathVariable String bankVersion,@RequestHeader(value="Authorization",required=false) String bearer) { return response(service.publish(bankVersion,bearer)); }
}
