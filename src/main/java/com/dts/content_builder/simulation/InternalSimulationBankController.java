package com.dts.content_builder.simulation;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
@RestController
@RequestMapping("/api/v1/content-builder/internal/simulation-banks")
public class InternalSimulationBankController {
    private final SimulationBankService service; private final SimulationSourceAccess access;
    public InternalSimulationBankController(SimulationBankService service,SimulationSourceAccess access) { this.service = service; this.access = access; }
    @GetMapping("/current") public ResponseEntity<Bank> current(@RequestHeader(value=SimulationSourceAccess.HEADER_NAME,required=false) String token) {
        access.requireAccess(token); return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.published(null));
    }
    @GetMapping("/{bankVersion}") public ResponseEntity<Bank> version(@PathVariable String bankVersion,@RequestHeader(value=SimulationSourceAccess.HEADER_NAME,required=false) String token) {
        access.requireAccess(token); return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.published(bankVersion));
    }
}
