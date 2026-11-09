package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

final class PresetFixtures {
    static final ObjectMapper MAPPER=new ObjectMapper();
    static final UUID ACTOR=UUID.fromString("00000000-0000-4000-8000-000000000001");
    static final SimulationSourceCatalog SOURCE=new SimulationSourceCatalog(MAPPER);
    static final SimulationPresetCatalog CATALOG=new SimulationPresetCatalog(MAPPER,SOURCE);
    static byte[] resource(String name)throws Exception{try(var in=PresetFixtures.class.getResourceAsStream("/simulation-source/"+name)){return Objects.requireNonNull(in).readAllBytes();}}
    static SimulationBankModel.Bank bank(String version){
        List<SimulationBankModel.Binding> bindings=new ArrayList<>();for(int i=1;i<=120;i++)bindings.add(new SimulationBankModel.Binding(i,UUID.randomUUID(),UUID.randomUUID()));
        return new SimulationBankModel.Bank(SOURCE.snapshot(new SimulationBankModel.ImportRequest(version,bindings)),"PUBLISHED",true,ACTOR,Instant.parse("2026-01-01T00:00:00Z"),ACTOR,Instant.parse("2026-01-01T00:01:00Z"));
    }
    static Version version(PresetSnapshot snapshot,String status){return new Version(UUID.randomUUID(),UUID.randomUUID(),snapshot,SimulationPresetCatalog.hash(snapshot),status,"PUBLISHED".equals(status),ACTOR,Instant.parse("2026-01-01T00:00:00Z"),"DRAFT".equals(status)?null:ACTOR,"DRAFT".equals(status)?null:Instant.parse("2026-01-01T00:01:00Z"),"ARCHIVED".equals(status)?ACTOR:null,"ARCHIVED".equals(status)?Instant.parse("2026-01-01T00:02:00Z"):null);}
    static PresetSnapshot withScenarios(PresetSnapshot s,List<SimulationBankModel.Scenario> rows){return new PresetSnapshot(s.sourceVersion(),s.sourceSha256(),s.sourceSetId(),s.code(),s.title(),s.displayOrder(),s.bankVersion(),s.bankManifestSha256(),s.scoringVersion(),s.totalScenarios(),s.maxTotalScore(),s.passingScore(),rows);}
}
