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
    public record RenameRequest(String name, String bankVersion) {}
    public record Renamed(String name) {}
    public record EditScenarioRequest(String bankVersion, String scenarioName, String chapterName) {}
    public record ScenarioItem(UUID scenarioId,int sourceScenarioId,int scenarioNumber,int chapterId,String chapterName,
            String title,int durationMs,UUID videoMediaId,UUID thumbnailMediaId,String hazardSign,
            String recognitionTip,Timeline scoringTimeline,String bankVersion,String scoringVersion,
            String mediaStatus,String status) {}
    public record PresetItem(UUID presetSetId,UUID presetVersionId,String code,String title,
            String bankVersion,Integer versionNumber,int displayOrder,int totalScenarios,int maxTotalScore,
            int passingScore,String status,boolean current,List<UUID> orderedScenarioIds,
            List<Integer> chapterQuota,String editHash) {}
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
        SimulationAdminAccess.require("simulation-scenarios","read");
        var snapshot = bank(bankVersion).snapshot();
        var names = banks.displayNames(snapshot.bankVersion()).chapters();
        return snapshot.chapters().stream()
                .map(c -> new Chapter(c.chapterId(), names.getOrDefault(c.chapterId(), c.name()), c.totalScenarios()))
                .toList();
    }
    public Renamed renameScenario(UUID id, RenameRequest request) {
        SimulationAdminAccess.require("simulation-scenarios", "update");
        var snapshot = writableSnapshot(request);
        if (snapshot.scenarios().stream().noneMatch(s -> s.scenarioId().equals(id))) {
            throw new SimulationBankException(404, "SIM-404", "Không tìm thấy tình huống.");
        }
        String name = displayName(request.name());
        banks.renameScenario(snapshot.bankVersion(), id, name);
        return new Renamed(name);
    }
    public Renamed renameChapter(int id, RenameRequest request) {
        SimulationAdminAccess.require("simulation-scenarios", "update");
        var snapshot = writableSnapshot(request);
        if (snapshot.chapters().stream().noneMatch(c -> c.chapterId() == id)) {
            throw new SimulationBankException(404, "SIM-404", "Không tìm thấy chương.");
        }
        String name = displayName(request.name());
        banks.renameChapter(snapshot.bankVersion(), id, name);
        return new Renamed(name);
    }
    private Snapshot writableSnapshot(RenameRequest request) {
        if (request == null) throw SimulationBankException.invalid("Thiếu tên hiển thị.");
        var snapshot = bank(null).snapshot();
        if (request.bankVersion() != null && !snapshot.bankVersion().equals(request.bankVersion())) {
            throw SimulationBankException.conflict("Chỉ có thể sửa tên trong danh mục đang dùng.");
        }
        return snapshot;
    }
    static String displayName(String input) {
        String name = input == null ? "" : input.strip();
        if (name.isBlank() || name.length() > 200 || name.chars().anyMatch(Character::isISOControl)) {
            throw SimulationBankException.invalid("Tên hiển thị phải có từ 1 đến 200 ký tự và nằm trên một dòng.");
        }
        return name;
    }
    public ScenarioItem editScenario(UUID id, EditScenarioRequest request) {
        SimulationAdminAccess.require("simulation-scenarios", "update");
        if (request == null || request.bankVersion() == null || request.bankVersion().isBlank()
                || (request.scenarioName() == null && request.chapterName() == null)) {
            throw SimulationBankException.invalid("Thiếu thông tin cần chỉnh sửa.");
        }
        var snapshot = writableSnapshot(new RenameRequest(null, request.bankVersion()));
        var scenario = snapshot.scenarios().stream().filter(s -> s.scenarioId().equals(id)).findFirst()
                .orElseThrow(() -> new SimulationBankException(404, "SIM-404", "Không tìm thấy tình huống."));
        String name = request.scenarioName() == null ? null : displayName(request.scenarioName());
        String chapterName = request.chapterName() == null ? null : displayName(request.chapterName());
        banks.editNames(snapshot.bankVersion(), id, scenario.chapterId(), name, chapterName);
        var names = banks.displayNames(snapshot.bankVersion());
        return item(scenario, snapshot, "PUBLISHED", chapterNames(snapshot, names), names.scenarios().getOrDefault(id, scenario.title()));
    }
    private static void page(int page,int size){
        if(page<0 || size<1 || size>100)throw SimulationBankException.invalid("page >= 0 and size between 1 and 100 required");
    }
    private ScenarioItem item(Scenario s,Snapshot b,String status,Map<Integer,String> chapters,String title){
        return new ScenarioItem(s.scenarioId(),s.scenarioNumber(),s.scenarioNumber(),s.chapterId(),
            chapters.get(s.chapterId()),title,s.durationMs(),s.videoMediaId(),s.thumbnailMediaId(),
            s.hazardSign(),s.recognitionTip(),s.scoringTimeline(),b.bankVersion(),b.scoringVersion(),
            "NOT_REVERIFIED_ON_READ",status);
    }
    public Page<ScenarioItem> scenarios(String bankVersion,Integer chapterId,String query,
            Integer sourceScenarioId,int page,int size){
        SimulationAdminAccess.require("simulation-scenarios","read");page(page,size);
        Bank bank=bank(bankVersion);Snapshot snapshot=bank.snapshot();
        var names = banks.displayNames(snapshot.bankVersion());
        Map<Integer,String> chapters = chapterNames(snapshot, names);
        if(chapterId!=null && (chapterId<1 || chapterId>6))throw SimulationBankException.invalid("Invalid chapterId");
        if(sourceScenarioId!=null && (sourceScenarioId<1 || sourceScenarioId>120))throw SimulationBankException.invalid("Invalid sourceScenarioId");
        if(query!=null && query.length()>200)throw SimulationBankException.invalid("Search term too long");
        String search=query==null?"":query.strip().toLowerCase(Locale.ROOT);
        var rows=snapshot.scenarios().stream().filter(s->chapterId==null || s.chapterId()==chapterId)
                .filter(s->sourceScenarioId==null || s.scenarioNumber()==sourceScenarioId)
                .filter(s->search.isEmpty() || names.scenarios().getOrDefault(s.scenarioId(), s.title()).toLowerCase(Locale.ROOT).contains(search) ||
                    Integer.toString(s.scenarioNumber()).contains(search))
                .sorted(Comparator.comparingInt(Scenario::scenarioNumber))
                .map(s->item(s,snapshot,bank.status(),chapters,names.scenarios().getOrDefault(s.scenarioId(),s.title()))).toList();
        int from=(int)Math.min((long)page*size,rows.size());int to=Math.min(from+size,rows.size());
        return new PageImpl<>(rows.subList(from,to),PageRequest.of(page,size),rows.size());
    }
    public ScenarioItem scenario(UUID scenarioId,String bankVersion){
        SimulationAdminAccess.require("simulation-scenarios","read");Bank bank=bank(bankVersion);
        Scenario row=bank.snapshot().scenarios().stream().filter(s->s.scenarioId().equals(scenarioId))
            .findFirst().orElseThrow(()->new SimulationBankException(404,"SIM-404","Scenario does not exist"));
        var names = banks.displayNames(bank.snapshot().bankVersion());
        return item(row, bank.snapshot(), bank.status(), chapterNames(bank.snapshot(), names),
                names.scenarios().getOrDefault(row.scenarioId(), row.title()));
    }
    private Map<Integer, String> chapterNames(Snapshot snapshot, DisplayNames names) {
        return snapshot.chapters().stream().collect(Collectors.toMap(Chapter::chapterId,
                c -> names.chapters().getOrDefault(c.chapterId(), c.name())));
    }
    public Page<PresetItem> examSets(String bankVersion,String status,String query,int page,int size){
        SimulationAdminAccess.require("simulation-exam-sets","read");page(page,size);
        if(status!=null && !Set.of("DRAFT","PUBLISHED","ARCHIVED").contains(status))
            throw SimulationBankException.invalid("Invalid preset status");
        String search = query == null ? "" : query.strip();
        if (search.length() > 200) throw SimulationBankException.invalid("Từ khóa tối đa 200 ký tự.");
        return presets.search(bankVersion, status, search, PageRequest.of(page, size)).map(SimulationAdminReadService::presetItem);
    }
    public PresetItem examSet(UUID id){
        SimulationAdminAccess.require("simulation-exam-sets","read");
        return presets.find(id).map(SimulationAdminReadService::presetItem)
            .orElseThrow(()->new SimulationBankException(404,"SIM-404","Preset version does not exist"));
    }
    static PresetItem presetItem(Version version){
        PresetSnapshot snapshot=version.snapshot();
        return new PresetItem(version.presetSetId(),version.presetVersionId(),snapshot.code(),snapshot.title(),
            snapshot.bankVersion(),null,snapshot.displayOrder(),snapshot.scenarios().size(),snapshot.maxTotalScore(),
            snapshot.passingScore(),version.status(),version.current(),snapshot.scenarios().stream().map(Scenario::scenarioId).toList(),
            SimulationPresetService.effectiveQuota(snapshot),version.manifestSha256());
    }
}
