package com.dts.content_builder.simulation;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static com.dts.content_builder.simulation.SimulationAdminReadService.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin/simulations")
public class SimulationAdminReadController {
    private final SimulationAdminReadService service;
    public SimulationAdminReadController(SimulationAdminReadService service){this.service=service;}
    private <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @GetMapping("/banks") public ResponseEntity<List<Bank>> banks(){return ok(service.banks());}
    @GetMapping("/banks/current") public ResponseEntity<Bank> current(){return ok(service.current());}
    @GetMapping("/chapters") public ResponseEntity<List<Chapter>> chapters(@RequestParam(required=false) String bankVersion){return ok(service.chapters(bankVersion));}
    @GetMapping("/scenarios") public ResponseEntity<Page<ScenarioItem>> scenarios(
        @RequestParam(required=false) String bankVersion,@RequestParam(required=false) Integer chapterId,
        @RequestParam(required=false) String query,@RequestParam(required=false) Integer sourceScenarioId,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return ok(service.scenarios(bankVersion,chapterId,query,sourceScenarioId,page,size));
    }
    @GetMapping("/scenarios/{id}") public ResponseEntity<ScenarioItem> scenario(@PathVariable UUID id,
        @RequestParam(required=false) String bankVersion){return ok(service.scenario(id,bankVersion));}
    @PatchMapping("/scenarios/{id}/name")
    public ResponseEntity<Renamed> renameScenario(@PathVariable UUID id, @RequestBody RenameRequest request) {
        return ok(service.renameScenario(id, request));
    }
    @PatchMapping("/scenarios/{id}")
    public ResponseEntity<ScenarioItem> editScenario(@PathVariable UUID id, @RequestBody EditScenarioRequest request) {
        return ok(service.editScenario(id, request));
    }
    @PatchMapping("/chapters/{id}/name")
    public ResponseEntity<Renamed> renameChapter(@PathVariable int id, @RequestBody RenameRequest request) {
        return ok(service.renameChapter(id, request));
    }
    @GetMapping("/exam-sets") public ResponseEntity<Page<PresetItem>> examSets(
        @RequestParam(required=false) String bankVersion,@RequestParam(required=false) String status,@RequestParam(required=false) String query,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return ok(service.examSets(bankVersion,status,query,page,size));
    }
    @GetMapping("/exam-sets/{id}") public ResponseEntity<PresetItem> examSet(@PathVariable UUID id){return ok(service.examSet(id));}
}
