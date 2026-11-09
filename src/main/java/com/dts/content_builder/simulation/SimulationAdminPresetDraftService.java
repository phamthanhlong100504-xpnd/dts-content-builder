package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

/** V1 policy: only ten-scenario versions of the 15 existing logical sets may be edited. */
@Service
public class SimulationAdminPresetDraftService {
    public record Clone(UUID sourceVersionId,UUID bankDraftId) {}
    public record Update(long expectedRevision,String title,List<UUID> orderedScenarioIds) {}
    public record Draft(UUID draftId,UUID bankDraftId,UUID presetSetId,UUID sourceVersionId,long revision,String status,
         PresetSnapshot snapshot,String snapshotSha256,UUID createdBy,UUID lastEditedBy,Instant createdAt,Instant updatedAt,Instant stagedAt) {}
    public record Validation(UUID draftId,long revision,boolean passed,List<String> blockingErrors,
         List<Integer> chapterQuotas,String bankVersion,String snapshotSha256) {}
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;
    private final SimulationPresetRepository presets;private final SimulationBankRepository banks;
    private final SimulationMediaClient media;
    public SimulationAdminPresetDraftService(JdbcTemplate jdbc,ObjectMapper mapper,
          SimulationPresetRepository presets,SimulationBankRepository banks,SimulationMediaClient media){
        this.jdbc=jdbc;this.mapper=mapper;this.presets=presets;this.banks=banks;this.media=media;
    }
    private String json(Object o){try{return mapper.writeValueAsString(o);}catch(Exception e){throw new IllegalStateException("Cannot encode preset draft",e);}}
    private String hash(Object o){return o instanceof PresetSnapshot p ? SimulationPresetCatalog.hash(p) : SimulationSourceCatalog.sha(json(o).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    private Draft row(ResultSet r,int i)throws SQLException {
        try{return new Draft(r.getObject("draft_id",UUID.class),r.getObject("bank_draft_id",UUID.class),
            r.getObject("preset_set_id",UUID.class),r.getObject("source_version_id",UUID.class),r.getLong("revision"),
            r.getString("status"),mapper.readValue(r.getString("snapshot"),PresetSnapshot.class),r.getString("snapshot_sha256"),
            r.getObject("created_by",UUID.class),r.getObject("last_edited_by",UUID.class),r.getTimestamp("created_at").toInstant(),
            r.getTimestamp("updated_at").toInstant(),r.getTimestamp("staged_at")==null?null:r.getTimestamp("staged_at").toInstant());}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new SQLException("Stored preset draft invalid",e);}
    }
    private Draft load(UUID id,boolean lock){
        if(id==null)throw SimulationBankException.invalid("Preset draftId required");
        return jdbc.query("SELECT * FROM admin_simulation_preset_drafts WHERE draft_id=?"+(lock?" FOR UPDATE":""),this::row,id)
            .stream().findFirst().orElseThrow(()->new SimulationBankException(404,"SIM-404","Preset draft does not exist"));
    }
    private Snapshot bank(UUID bankDraftId,String version){
        if(bankDraftId!=null){
            var rows=jdbc.query("SELECT snapshot::text FROM admin_simulation_bank_drafts WHERE draft_id=?",
                (r,i)->r.getString(1),bankDraftId);
            if(rows.size()!=1)throw SimulationBankException.invalid("Bank draft does not exist");
            try {Snapshot b=mapper.readValue(rows.get(0),Snapshot.class);
                 if(!version.equals(b.bankVersion()))throw SimulationBankException.conflict("Preset bank does not match bank draft");
                 return b;}
            catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw SimulationBankException.invalid("Invalid bank draft");}
        }
        return banks.find(version).orElseThrow(()->new SimulationBankException(404,"SIM-404","Preset bank does not exist")).snapshot();
    }
    private void journal(Draft draft,UUID actor,String action){
        String trace=MDC.get("traceId");if(trace!=null && trace.length()>128)trace=trace.substring(0,128);
        jdbc.update("INSERT INTO admin_simulation_draft_audit(draft_id,draft_type,actor_id,action,revision,snapshot_sha256,correlation_id) VALUES(?,'PRESET',?,?,?,?,?)",
            draft.draftId(),actor,action,draft.revision(),draft.snapshotSha256(),trace);
    }
    @Transactional(readOnly=true)
    public List<Draft> list(UUID bankDraftId){
        SimulationAdminAccess.require("simulation-exam-sets","read");
        if(bankDraftId==null)return jdbc.query("SELECT * FROM admin_simulation_preset_drafts ORDER BY updated_at DESC LIMIT 100",this::row);
        return jdbc.query("SELECT * FROM admin_simulation_preset_drafts WHERE bank_draft_id=? ORDER BY updated_at DESC LIMIT 100",this::row,bankDraftId);
    }
    @Transactional(readOnly=true)
    public Draft get(UUID id){SimulationAdminAccess.require("simulation-exam-sets","read");return load(id,false);}
    @Transactional
    public Draft clonePreset(Clone request){
        UUID actor=SimulationAdminAccess.require("simulation-exam-sets","create");
        if(request==null || request.sourceVersionId()==null)throw SimulationBankException.invalid("sourceVersionId required");
        Version source=presets.find(request.sourceVersionId())
            .orElseThrow(()->new SimulationBankException(404,"SIM-404","Source preset version not found"));
        Snapshot b=request.bankDraftId()==null?bank(null,source.snapshot().bankVersion()) : bankFromDraft(request.bankDraftId());
        if(!"PUBLISHED".equals(source.status()) && !"ARCHIVED".equals(source.status()))
            throw SimulationBankException.conflict("Only published/history preset may be cloned");
        Map<UUID,Scenario> byId=b.scenarios().stream().collect(Collectors.toMap(Scenario::scenarioId,s->s));
        List<Scenario> copy=source.snapshot().scenarios().stream().map(s->byId.get(s.scenarioId())).toList();
        if(copy.contains(null))throw SimulationBankException.conflict("Source preset references scenarios missing from target bank");
        PresetSnapshot old=source.snapshot();
        PresetSnapshot snapshot=new PresetSnapshot(old.sourceVersion(),old.sourceSha256(),old.sourceSetId(),old.code(),old.title(),
            old.displayOrder(),b.bankVersion(),b.manifestSha256(),b.scoringVersion(),10,50,35,List.copyOf(copy));
        validateSnapshot(snapshot,b);
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO admin_simulation_preset_drafts(draft_id,bank_draft_id,preset_set_id,source_version_id,snapshot,snapshot_sha256,created_by,last_edited_by) VALUES(?,?,?,?,?::jsonb,?,?,?)",
            id,request.bankDraftId(),source.presetSetId(),source.presetVersionId(),json(snapshot),hash(snapshot),actor,actor);
        Draft draft=load(id,false);journal(draft,actor,"CREATE");return draft;
    }
    private Snapshot bankFromDraft(UUID id){
        var rows=jdbc.query("SELECT snapshot::text FROM admin_simulation_bank_drafts WHERE draft_id=?",
            (r,i)->r.getString(1),id);
        if(rows.size()!=1)throw new SimulationBankException(404,"SIM-404","Bank draft does not exist");
        try{return mapper.readValue(rows.get(0),Snapshot.class);}
        catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw SimulationBankException.invalid("Stored bank draft invalid");}
    }
    private static void validateSnapshot(PresetSnapshot p,Snapshot b){
        if(p==null || b==null || p.totalScenarios()!=10 || p.maxTotalScore()!=50 || p.passingScore()!=35 ||
           !p.bankVersion().equals(b.bankVersion()) || !p.bankManifestSha256().equals(b.manifestSha256()) ||
           !p.scoringVersion().equals(b.scoringVersion()) || p.scenarios()==null || p.scenarios().size()!=10)
            throw SimulationBankException.invalid("Preset metadata does not match V1 bank/policy");
        Map<UUID,Scenario> bankRows=b.scenarios().stream().collect(Collectors.toMap(Scenario::scenarioId,s->s));
        Set<UUID> selected=new HashSet<>();int[] count=new int[6];
        for(Scenario s:p.scenarios()){
            if(s==null || !selected.add(s.scenarioId()) || !s.equals(bankRows.get(s.scenarioId())))
                throw SimulationBankException.invalid("Preset requires ten distinct scenarios from the target bank");
            count[s.chapterId()-1]++;
        }
        if(!Arrays.equals(count,new int[]{2,1,2,1,2,2}))
            throw SimulationBankException.invalid("V1 preset must contain chapter quotas 2-1-2-1-2-2");
    }
    @Transactional
    public Draft update(UUID draftId,Update request){
        UUID actor=SimulationAdminAccess.require("simulation-exam-sets","update");
        if(request==null)throw SimulationBankException.invalid("Preset update required");
        Draft draft=load(draftId,true);
        if(!"DRAFT".equals(draft.status()) || draft.revision()!=request.expectedRevision())
            throw SimulationBankException.conflict("Preset draft revision has changed");
        Snapshot b=bank(draft.bankDraftId(),draft.snapshot().bankVersion());
        PresetSnapshot p=draft.snapshot();
        List<Scenario> scenarios=p.scenarios();
        if(request.orderedScenarioIds()!=null){
            Map<UUID,Scenario> byId=b.scenarios().stream().collect(Collectors.toMap(Scenario::scenarioId,s->s));
            List<Scenario> mapped=new ArrayList<>();
            for(UUID id:request.orderedScenarioIds())mapped.add(byId.get(id));
            if(mapped.contains(null))throw SimulationBankException.invalid("Unknown scenario in preset");
            scenarios=List.copyOf(mapped);
        }
        String title=request.title()==null?p.title():request.title().strip();
        if(title==null || title.isBlank() || title.length()>200)throw SimulationBankException.invalid("Invalid preset title");
        PresetSnapshot changed=new PresetSnapshot(p.sourceVersion(),p.sourceSha256(),p.sourceSetId(),p.code(),title,
            p.displayOrder(),b.bankVersion(),b.manifestSha256(),b.scoringVersion(),10,50,35,scenarios);
        validateSnapshot(changed,b);
        int updated=jdbc.update("UPDATE admin_simulation_preset_drafts SET snapshot=?::jsonb,snapshot_sha256=?,revision=revision+1,updated_at=clock_timestamp(),last_edited_by=? WHERE draft_id=? AND revision=? AND status='DRAFT'",
            json(changed),hash(changed),actor,draftId,draft.revision());
        if(updated!=1)throw SimulationBankException.conflict("Preset was edited concurrently");
        Draft saved=load(draftId,false);journal(saved,actor,"UPDATE");return saved;
    }
    @Transactional(readOnly=true)
    public Validation validate(UUID id,String bearer){
        SimulationAdminAccess.require("simulation-exam-sets","read");
        Draft draft=load(id,false);List<String> errors=new ArrayList<>();
        try {Snapshot b=bank(draft.bankDraftId(),draft.snapshot().bankVersion());
             validateSnapshot(draft.snapshot(),b);
             for(Scenario s:draft.snapshot().scenarios()){
                 media.verify(s.videoMediaId(),s.video(),bearer);
                 media.verify(s.thumbnailMediaId(),s.thumbnail(),bearer);
             }}
        catch(RuntimeException ex){errors.add("PRESET_STRUCTURE_OR_MEDIA_NOT_VERIFIED");}
        return new Validation(id,draft.revision(),errors.isEmpty(),List.copyOf(errors),List.of(2,1,2,1,2,2),
            draft.snapshot().bankVersion(),draft.snapshotSha256());
    }
    /** Stage an immutable V8 candidate; only the reviewed release can later activate it. */
    @Transactional
    public Draft stage(UUID id,long revision,String bearer){
        UUID actor=SimulationAdminAccess.require("simulation-exam-sets","update");
        Draft old=load(id,true);
        if("STAGED".equals(old.status()) && old.revision()==revision)return old;
        if(!"DRAFT".equals(old.status()) || old.revision()!=revision)
            throw SimulationBankException.conflict("Preset draft has changed");
        Snapshot b=bank(old.bankDraftId(),old.snapshot().bankVersion());
        validateSnapshot(old.snapshot(),b);
        for(Scenario s:old.snapshot().scenarios()){
            media.verify(s.videoMediaId(),s.video(),bearer);
            media.verify(s.thumbnailMediaId(),s.thumbnail(),bearer);
        }
        // A bank draft must have been staged so that FK references already exist.
        if(banks.find(b.bankVersion()).isEmpty())
            throw SimulationBankException.conflict("Stage the matching bank candidate before staging presets");
        UUID version=UUID.randomUUID();PresetSnapshot p=old.snapshot();
        String contentHash=hash(p);
        jdbc.update("INSERT INTO simulation_preset_versions(preset_version_id,preset_set_id,bank_version,source_sha256,manifest_sha256,title,display_order,snapshot,created_by) VALUES(?,?,?,?,?,?,?,?::jsonb,?)",
            version,old.presetSetId(),p.bankVersion(),p.sourceSha256(),contentHash,p.title(),p.displayOrder(),json(p),actor);
        for(int i=0;i<p.scenarios().size();i++){
            Scenario s=p.scenarios().get(i);
            jdbc.update("INSERT INTO simulation_preset_items(preset_version_id,bank_version,position,scenario_id,scenario_number,chapter_id) VALUES(?,?,?,?,?,?)",
                version,p.bankVersion(),i+1,s.scenarioId(),s.scenarioNumber(),s.chapterId());
        }
        int updated=jdbc.update("UPDATE admin_simulation_preset_drafts SET status='STAGED',staged_at=clock_timestamp(),updated_at=clock_timestamp() WHERE draft_id=? AND revision=? AND status='DRAFT'",
            id,revision);
        if(updated!=1)throw SimulationBankException.conflict("Preset draft changed before staging");
        Draft saved=load(id,false);journal(saved,actor,"STAGE");return saved;
    }
}
