package com.dts.content_builder.simulation;

import java.util.*;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

/** Read actual versioned DB snapshots. Never uses JSON V1 as a runtime Admin catalogue. */
@Service
public class SimulationAdminReadService {
    public record ScenarioItem(UUID scenarioId,int sourceScenarioId,int scenarioNumber,int chapterId,String chapterName,
            String title,int durationMs,UUID videoMediaId,UUID thumbnailMediaId,String hazardSign,
            String recognitionTip,Timeline scoringTimeline,String bankVersion,String scoringVersion,
            String mediaStatus,String status) {}
    public record PresetItem(UUID presetSetId,UUID presetVersionId,String code,String title,
            String bankVersion,Integer versionNumber,int displayOrder,int totalScenarios,int maxTotalScore,
            int passingScore,String status,boolean current,List<UUID> orderedScenarioIds) {}
    private final SimulationBankRepository banks;
    private final SimulationPresetRepository presets;
    public SimulationAdminReadService(SimulationBankRepository banks,SimulationPresetRepository presets){
        this.banks=banks;this.presets=presets;
    }
    public List<Bank> banks(){SimulationAdminAccess.require("simulation-scenarios","read");return banks.list();}
    private Bank bank(String version){
        if(version==null || version.isBlank())
            return banks.current().orElseThrow(()->new SimulationBankException(404,"SIM-404","No published simulation bank"));
        return banks.find(version).orElseThrow(()->new SimulationBankException(404,"SIM-404","Bank version does not exist"));
    }
    public Bank current(){SimulationAdminAccess.require("simulation-scenarios","read");return bank(null);}
    public List<Chapter> chapters(String bankVersion){
        SimulationAdminAccess.require("simulation-scenarios","read");return bank(bankVersion).snapshot().chapters();
    }
    private static void page(int page,int size){
        if(page<0 || size<1 || size>100)throw SimulationBankException.invalid("page >= 0 and size between 1 and 100 required");
    }
    private ScenarioItem item(Scenario s,Snapshot b,String status,Map<Integer,String> chapters){
        return new ScenarioItem(s.scenarioId(),s.scenarioNumber(),s.scenarioNumber(),s.chapterId(),
            chapters.get(s.chapterId()),s.title(),s.durationMs(),s.videoMediaId(),s.thumbnailMediaId(),
            s.hazardSign(),s.recognitionTip(),s.scoringTimeline(),b.bankVersion(),b.scoringVersion(),
            "NOT_REVERIFIED_ON_READ",status);
    }
    public Page<ScenarioItem> scenarios(String bankVersion,Integer chapterId,String query,
            Integer sourceScenarioId,int page,int size){
        SimulationAdminAccess.require("simulation-scenarios","read");page(page,size);
        Bank bank=bank(bankVersion);Snapshot snapshot=bank.snapshot();
        Map<Integer,String> chapters=snapshot.chapters().stream().collect(Collectors.toMap(Chapter::chapterId,Chapter::name));
        if(chapterId!=null && (chapterId<1 || chapterId>6))throw SimulationBankException.invalid("Invalid chapterId");
        if(sourceScenarioId!=null && (sourceScenarioId<1 || sourceScenarioId>120))throw SimulationBankException.invalid("Invalid sourceScenarioId");
        if(query!=null && query.length()>200)throw SimulationBankException.invalid("Search term too long");
        String search=query==null?"":query.strip().toLowerCase(Locale.ROOT);
        var rows=snapshot.scenarios().stream().filter(s->chapterId==null || s.chapterId()==chapterId)
                .filter(s->sourceScenarioId==null || s.scenarioNumber()==sourceScenarioId)
                .filter(s->search.isEmpty() || s.title().toLowerCase(Locale.ROOT).contains(search) ||
                    Integer.toString(s.scenarioNumber()).contains(search))
                .sorted(Comparator.comparingInt(Scenario::scenarioNumber))
                .map(s->item(s,snapshot,bank.status(),chapters)).toList();
        int from=(int)Math.min((long)page*size,rows.size());int to=Math.min(from+size,rows.size());
        return new PageImpl<>(rows.subList(from,to),PageRequest.of(page,size),rows.size());
    }
    public ScenarioItem scenario(UUID scenarioId,String bankVersion){
        SimulationAdminAccess.require("simulation-scenarios","read");Bank bank=bank(bankVersion);
        Scenario row=bank.snapshot().scenarios().stream().filter(s->s.scenarioId().equals(scenarioId))
            .findFirst().orElseThrow(()->new SimulationBankException(404,"SIM-404","Scenario does not exist"));
        Map<Integer,String> names=bank.snapshot().chapters().stream().collect(Collectors.toMap(Chapter::chapterId,Chapter::name));
        return item(row,bank.snapshot(),bank.status(),names);
    }
    public Page<PresetItem> examSets(String bankVersion,String status,int page,int size){
        SimulationAdminAccess.require("simulation-exam-sets","read");page(page,size);
        if(status!=null && !Set.of("DRAFT","PUBLISHED","ARCHIVED").contains(status))
            throw SimulationBankException.invalid("Invalid preset status");
        List<Version> versions=presets.list();
        var filtered=versions.stream().filter(s->bankVersion==null || bankVersion.equals(s.snapshot().bankVersion()))
            .filter(s->status==null || status.equals(s.status()))
            .sorted(Comparator.comparingInt((Version v)->v.snapshot().displayOrder()).thenComparing(Version::createdAt,Comparator.reverseOrder()))
            .map(SimulationAdminReadService::presetItem).toList();
        int from=(int)Math.min((long)page*size,filtered.size()),to=Math.min(from+size,filtered.size());
        return new PageImpl<>(filtered.subList(from,to),PageRequest.of(page,size),filtered.size());
    }
    public PresetItem examSet(UUID id){
        SimulationAdminAccess.require("simulation-exam-sets","read");
        return presets.find(id).map(SimulationAdminReadService::presetItem)
            .orElseThrow(()->new SimulationBankException(404,"SIM-404","Preset version does not exist"));
    }
    private static PresetItem presetItem(Version version){
        PresetSnapshot snapshot=version.snapshot();
        return new PresetItem(version.presetSetId(),version.presetVersionId(),snapshot.code(),snapshot.title(),
            snapshot.bankVersion(),null,snapshot.displayOrder(),snapshot.totalScenarios(),snapshot.maxTotalScore(),
            snapshot.passingScore(),version.status(),version.current(),snapshot.scenarios().stream().map(Scenario::scenarioId).toList());
    }
}
