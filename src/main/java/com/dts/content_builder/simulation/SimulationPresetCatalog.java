package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

@Component
public class SimulationPresetCatalog {
    public static final String SOURCE_SHA="3af2ee063103eaafd4020e80edda39bb3f1bcd934726712bb8b8b3ea5bc655d2";
    public static final String SOURCE_VERSION="dts-simulation-presets-15-v1";
    private static final List<Integer> QUOTA=List.of(2,1,2,1,2,2);
    private final SimulationSourceCatalog bankSource;private final Source source;
    @Autowired
    public SimulationPresetCatalog(ObjectMapper mapper,SimulationSourceCatalog bankSource){this(mapper,bankSource,resource("simulation-exam-sets.json"),SOURCE_SHA,resource("simulation-scenarios.json"));}
    SimulationPresetCatalog(ObjectMapper mapper,SimulationSourceCatalog bankSource,byte[] bytes,String expected,byte[] scenarioBytes){
        this.bankSource=bankSource;
        try {
            bytes=normalize(bytes);scenarioBytes=normalize(scenarioBytes);
            if(!SimulationSourceCatalog.sha(bytes).equals(expected)||!SimulationSourceCatalog.sha(scenarioBytes).equals(SimulationSourceCatalog.SOURCE_SHA))throw new IllegalArgumentException("Source checksum differs");
            JsonNode rows=mapper.readTree(bytes),scenarios=mapper.readTree(scenarioBytes);
            if(!rows.isArray()||rows.size()!=15||!scenarios.isArray()||scenarios.size()!=120)throw new IllegalArgumentException("Source cardinality differs");
            Map<Integer,Integer> numberById=new HashMap<>(),chapterById=new HashMap<>();Set<Integer> numbers=new HashSet<>();
            for(JsonNode row:scenarios){int id=integer(row.get("id"),1,120),number=integer(row.get("scenario_number"),1,120),chapter=integer(row.get("chapter_id"),1,6);
                if(numberById.put(id,number)!=null||!numbers.add(number))throw new IllegalArgumentException("Duplicate source identity");chapterById.put(id,chapter);}
            List<SourceSet> sets=new ArrayList<>();Set<Integer> coverage=new HashSet<>();
            for(int i=0;i<rows.size();i++){
                JsonNode row=rows.get(i);Set<String> fields=new HashSet<>();row.fieldNames().forEachRemaining(fields::add);
                if(!row.isObject()||!fields.equals(Set.of("set_id","title","total_questions","max_score","passing_score","scenario_ids"))||integer(row.get("set_id"),1,15)!=i+1
                        ||integer(row.get("total_questions"),10,10)!=10||integer(row.get("max_score"),50,50)!=50||integer(row.get("passing_score"),35,35)!=35)throw new IllegalArgumentException("Invalid set header");
                String title=row.path("title").asText("");if(!row.path("title").isTextual()||title.isBlank()||title.length()>200||title.chars().anyMatch(c->c<32))throw new IllegalArgumentException("Invalid set title");
                JsonNode ids=row.get("scenario_ids");if(ids==null||!ids.isArray()||ids.size()!=10)throw new IllegalArgumentException("Ten ordered source IDs required");
                List<Integer> selected=new ArrayList<>(),ordinals=new ArrayList<>();int[] counts=new int[6];
                for(JsonNode idNode:ids){int id=integer(idNode,1,120);if(selected.contains(id)||!numberById.containsKey(id))throw new IllegalArgumentException("Duplicate or unknown scenario");selected.add(id);ordinals.add(numberById.get(id));counts[chapterById.get(id)-1]++;coverage.add(id);}
                for(int chapter=0;chapter<6;chapter++)if(counts[chapter]!=QUOTA.get(chapter))throw new IllegalArgumentException("Chapter quota differs");
                sets.add(new SourceSet(i+1,String.format(Locale.ROOT,"SIM-SET-%02d",i+1),title,i+1,List.copyOf(selected),List.copyOf(ordinals)));
            }
            if(coverage.size()!=120)throw new IllegalArgumentException("Preset source must cover all120 scenarios");
            source=new Source(SOURCE_VERSION,expected,15,10,QUOTA,List.copyOf(sets));
        }catch(Exception e){throw new IllegalStateException("Cannot load verified simulation preset source",e);}
    }
    private static int integer(JsonNode node,int min,int max){if(node==null||!node.isIntegralNumber()||!node.canConvertToInt()||node.asInt()<min||node.asInt()>max)throw new IllegalArgumentException("Invalid integer");return node.asInt();}
    private static byte[] normalize(byte[] bytes){return new String(bytes,StandardCharsets.UTF_8).replace("\r\n","\n").getBytes(StandardCharsets.UTF_8);}
    private static byte[] resource(String name){try(var in=new ClassPathResource("simulation-source/"+name).getInputStream()){return in.readAllBytes();}catch(Exception e){throw new IllegalStateException("Missing portable preset source",e);}}
    public Source source(){return source;}
    public List<PresetSnapshot> snapshots(SimulationBankModel.Bank bank){
        if(bank==null||!"PUBLISHED".equals(bank.status())||!bank.current())throw SimulationPresetException.conflict("A current published simulation bank is required");
        var snapshot=bank.snapshot();var bindings=snapshot.scenarios().stream().map(s->new SimulationBankModel.Binding(s.scenarioNumber(),s.videoMediaId(),s.thumbnailMediaId())).toList();
        if(!bankSource.snapshot(new SimulationBankModel.ImportRequest(snapshot.bankVersion(),bindings)).equals(snapshot))throw SimulationPresetException.conflict("Published bank differs from verified portable source");
        Map<Integer,SimulationBankModel.Scenario> byNumber=new HashMap<>();for(var s:snapshot.scenarios())byNumber.put(s.scenarioNumber(),s);
        return source.items().stream().map(set->new PresetSnapshot(source.sourceVersion(),source.sourceSha256(),set.sourceSetId(),set.code(),set.title(),set.displayOrder(),
                snapshot.bankVersion(),snapshot.manifestSha256(),snapshot.scoringVersion(),10,50,35,set.scenarioNumbers().stream().map(byNumber::get).toList())).toList();
    }
    static String hash(PresetSnapshot snapshot){try{return SimulationSourceCatalog.sha(new ObjectMapper().writeValueAsBytes(snapshot));}catch(Exception e){throw new IllegalStateException("Cannot fingerprint preset snapshot",e);}}
}
