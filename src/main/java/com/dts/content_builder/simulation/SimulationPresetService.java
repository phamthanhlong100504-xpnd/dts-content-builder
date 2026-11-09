package com.dts.content_builder.simulation;

import org.springframework.stereotype.Service;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

@Service
public class SimulationPresetService {
    private final SimulationPresetCatalog catalog;private final SimulationPresetRepository presets;private final SimulationBankRepository banks;private final SimulationMediaClient media;
    public SimulationPresetService(SimulationPresetCatalog catalog,SimulationPresetRepository presets,SimulationBankRepository banks,SimulationMediaClient media){this.catalog=catalog;this.presets=presets;this.banks=banks;this.media=media;}
    public Source source(){SimulationBankAccess.require("read");return catalog.source();}
    public List<Version> list(){SimulationBankAccess.require("read");return presets.list();}
    public Version get(UUID id){SimulationBankAccess.require("read");return find(id);}
    private Version find(UUID id){if(id==null)throw SimulationPresetException.invalid("A version UUID is required");return presets.find(id).orElseThrow(SimulationPresetException::missing);}
    private SimulationBankModel.Bank bank(){return banks.current().orElseThrow(()->SimulationPresetException.conflict("A current published bank is required"));}
    public List<Version> importSource(ImportRequest request,String bearer){
        UUID actor=SimulationBankAccess.require("create");var bank=bank();
        if(request==null||!bank.snapshot().bankVersion().equals(request.bankVersion())||!catalog.source().sourceSha256().equals(request.sourceSha256()))throw SimulationPresetException.conflict("Import source or current bank changed");
        var snapshots=catalog.snapshots(bank);List<Version> existing=new ArrayList<>();for(var snapshot:snapshots)presets.find(snapshot).ifPresent(existing::add);
        if(existing.size()==15)return List.copyOf(existing);
        // Verify each distinct source video once; imports never re-upload or move objects.
        for(var scenario:bank.snapshot().scenarios())media.verify(scenario.videoMediaId(),scenario.video(),bearer);
        return presets.insert(snapshots,actor);
    }
    public Version publish(UUID id,String bearer){
        UUID actor=SimulationBankAccess.require("publish");Version old=find(id);
        if("PUBLISHED".equals(old.status()))return old;
        if(!"DRAFT".equals(old.status()))throw SimulationPresetException.conflict("Archived preset versions cannot be republished");
        var current=bank();var candidates=catalog.snapshots(current);
        if(candidates.stream().noneMatch(s->s.equals(old.snapshot())))throw SimulationPresetException.conflict("Draft is not bound to the current verified bank/source");
        for(var scenario:old.snapshot().scenarios())media.verify(scenario.videoMediaId(),scenario.video(),bearer);
        return presets.publish(id,old.snapshot(),actor);
    }
    public Version archive(UUID id){return presets.archive(id,SimulationBankAccess.require("publish"));}
    Catalog published(){var bank=bank();return new Catalog(bank.snapshot().bankVersion(),bank.snapshot().manifestSha256(),presets.current(bank.snapshot().bankVersion()));}
    Version published(UUID id){var old=find(id);var bank=bank();if(!"PUBLISHED".equals(old.status())||!old.current()||!old.snapshot().bankVersion().equals(bank.snapshot().bankVersion())||!old.snapshot().bankManifestSha256().equals(bank.snapshot().manifestSha256()))throw SimulationPresetException.missing();return old;}
}
