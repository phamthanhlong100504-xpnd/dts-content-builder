package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static com.dts.content_builder.simulation.SimulationAdminDraftModel.*;

/** Complete-bank drafts: published source is never changed by editing a scenario or chapter. */
@Service
public class SimulationAdminDraftService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SimulationBankRepository banks;
    private final SimulationMediaClient media;
    public SimulationAdminDraftService(JdbcTemplate jdbc,ObjectMapper mapper,SimulationBankRepository banks,SimulationMediaClient media){
        this.jdbc=jdbc;this.mapper=mapper;this.banks=banks;this.media=media;
    }
    private static String sha(ObjectMapper mapper,Object o){
        try{return SimulationSourceCatalog.sha(mapper.writeValueAsBytes(o));}
        catch(Exception ex){throw new IllegalStateException("Unable to fingerprint simulation content",ex);}
    }
    private String json(Object value){
        try{return mapper.writeValueAsString(value);}
        catch(Exception ex){throw new IllegalStateException("Cannot serialize simulation draft",ex);}
    }
    private BankDraft row(ResultSet r,int ignored)throws SQLException {
        try {return new BankDraft(r.getObject("draft_id",UUID.class),r.getString("base_bank_version"),
            r.getString("target_bank_version"),r.getLong("revision"),r.getString("status"),
            mapper.readValue(r.getString("snapshot"),Snapshot.class),r.getString("snapshot_sha256"),
            r.getObject("created_by",UUID.class),r.getObject("last_edited_by",UUID.class),
            r.getTimestamp("created_at").toInstant(),r.getTimestamp("updated_at").toInstant(),
            instant(r,"staged_at"),instant(r,"activated_at"));}
        catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new SQLException("Stored simulation draft invalid",ex);}
    }
    private static Instant instant(ResultSet r,String col)throws SQLException {
        var stamp=r.getTimestamp(col);return stamp==null?null:stamp.toInstant();
    }
    private BankDraft load(UUID id,boolean lock){
        if(id==null)throw SimulationBankException.invalid("draftId required");
        return jdbc.query("SELECT * FROM admin_simulation_bank_drafts WHERE draft_id=?"+(lock?" FOR UPDATE":""),this::row,id)
            .stream().findFirst().orElseThrow(()->new SimulationBankException(404,"SIM-404","Draft not found"));
    }
    private void audit(BankDraft draft,UUID actor,String action){
        String trace=MDC.get("traceId");if(trace!=null && trace.length()>128)trace=trace.substring(0,128);
        jdbc.update("INSERT INTO admin_simulation_draft_audit(draft_id,draft_type,actor_id,action,revision,snapshot_sha256,correlation_id) VALUES(?,'BANK',?,?,?,?,?)",
                draft.draftId(),actor,action,draft.revision(),draft.snapshotSha256(),trace);
    }
    @Transactional(readOnly=true)
    public List<BankDraft> list(){
        SimulationAdminAccess.require("simulation-scenarios","read");
        return jdbc.query("SELECT * FROM admin_simulation_bank_drafts ORDER BY updated_at DESC,draft_id DESC LIMIT 100",this::row);
    }
    @Transactional(readOnly=true)
    public BankDraft get(UUID id){SimulationAdminAccess.require("simulation-scenarios","read");return load(id,false);}
    @Transactional
    public BankDraft cloneBank(CloneBank request){
        UUID actor=SimulationAdminAccess.require("simulation-scenarios","create");
        if(request==null || request.targetBankVersion()==null ||
           !request.targetBankVersion().matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,95}"))
            throw SimulationBankException.invalid("Valid target bankVersion required");
        if(Set.of("current","source","imports","resolve-media").contains(request.targetBankVersion()))
            throw SimulationBankException.invalid("Reserved bankVersion");
        var source=request.baseBankVersion()==null || request.baseBankVersion().isBlank()
            ?banks.current():banks.find(request.baseBankVersion());
        Bank bank=source.orElseThrow(()->new SimulationBankException(404,"SIM-404","Source bank not found"));
        if(!"PUBLISHED".equals(bank.status()) || !bank.current())
            throw SimulationBankException.conflict("Only current published bank can be cloned");
        if(request.targetBankVersion().equals(bank.snapshot().bankVersion()) || banks.find(request.targetBankVersion()).isPresent() ||
           !jdbc.query("SELECT draft_id FROM admin_simulation_bank_drafts WHERE target_bank_version=?",
                (r,i)->r.getObject(1,UUID.class),request.targetBankVersion()).isEmpty())
            throw SimulationBankException.conflict("Target bank version is already reserved");
        Snapshot base=bank.snapshot();
        Snapshot copy=SimulationAdminDraftRules.build(mapper,base,request.targetBankVersion(),base.chapters(),base.scenarios());
        SimulationAdminDraftRules.validate(copy);
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO admin_simulation_bank_drafts(draft_id,base_bank_version,target_bank_version,snapshot,snapshot_sha256,created_by,last_edited_by) VALUES(?,?,?,?::jsonb,?,?,?)",
            id,base.bankVersion(),copy.bankVersion(),json(copy),sha(mapper,copy),actor,actor);
        BankDraft result=load(id,false);audit(result,actor,"CREATE");return result;
    }
    private static void editable(BankDraft draft,long revision){
        if(!"DRAFT".equals(draft.status()) || draft.revision()!=revision)
            throw SimulationBankException.conflict("Draft changed or already staged; reload current revision");
    }
    private BankDraft store(BankDraft old,Snapshot update,UUID actor,String action){
        SimulationAdminDraftRules.validate(update);
        int count=jdbc.update("UPDATE admin_simulation_bank_drafts SET snapshot=?::jsonb,snapshot_sha256=?,revision=revision+1,last_edited_by=?,updated_at=clock_timestamp() WHERE draft_id=? AND revision=? AND status='DRAFT'",
            json(update),sha(mapper,update),actor,old.draftId(),old.revision());
        if(count!=1)throw SimulationBankException.conflict("Simulation draft revision conflict");
        BankDraft saved=load(old.draftId(),false);audit(saved,actor,action);return saved;
    }
    @Transactional
    public BankDraft updateScenario(UUID draftId,UUID scenarioId,UpdateScenario change){
        UUID actor=SimulationAdminAccess.require("simulation-scenarios","update");
        if(change==null || scenarioId==null)throw SimulationBankException.invalid("Scenario update required");
        BankDraft old=load(draftId,true);editable(old,change.expectedRevision());Snapshot snapshot=old.snapshot();
        List<Scenario> rows=new ArrayList<>(snapshot.scenarios());int index=-1;
        for(int i=0;i<rows.size();i++)if(scenarioId.equals(rows.get(i).scenarioId())){index=i;break;}
        if(index<0)throw new SimulationBankException(404,"SIM-404","Scenario not found in draft");
        Scenario s=rows.get(index);
        String title=change.title()==null?s.title():change.title().strip();
        String hazard=change.hazardSign()==null?s.hazardSign():change.hazardSign().strip();
        String tip=change.recognitionTip()==null?s.recognitionTip():change.recognitionTip().strip();
        boolean changeVideo=change.videoMediaId()!=null || change.video()!=null;
        boolean changeThumb=change.thumbnailMediaId()!=null || change.thumbnail()!=null;
        if(changeVideo && (change.videoMediaId()==null || change.video()==null) ||
           changeThumb && (change.thumbnailMediaId()==null || change.thumbnail()==null))
            throw SimulationBankException.invalid("Replacing a Media ID requires its complete verified metadata");
        UUID videoId=changeVideo?change.videoMediaId():s.videoMediaId();
        UUID thumbId=changeThumb?change.thumbnailMediaId():s.thumbnailMediaId();
        Asset video=changeVideo?change.video():s.video(),thumb=changeThumb?change.thumbnail():s.thumbnail();
        int duration=change.durationMs()==null?s.durationMs():change.durationMs();
        Timeline timing=change.scoringTimeline()==null?s.scoringTimeline():change.scoringTimeline();
        SimulationAdminDraftRules.timeline(timing,duration);
        if(changeVideo && change.scoringTimeline()==null)
            throw SimulationBankException.conflict("Video replacement requires explicit scoring timeline revalidation");
        Scenario next=new Scenario(s.scenarioId(),s.scenarioNumber(),s.chapterId(),title,duration,videoId,thumbId,hazard,tip,timing,video,thumb);
        rows.set(index,next);
        return store(old,SimulationAdminDraftRules.build(mapper,snapshot,snapshot.bankVersion(),snapshot.chapters(),rows),actor,"EDIT_SCENARIO");
    }
    @Transactional
    public BankDraft updateChapter(UUID draftId,int chapterId,UpdateChapter change){
        UUID actor=SimulationAdminAccess.require("simulation-scenarios","update");
        if(change==null || chapterId<1 || chapterId>6 || change.name()==null || change.name().isBlank())
            throw SimulationBankException.invalid("Valid chapter name required");
        BankDraft old=load(draftId,true);editable(old,change.expectedRevision());
        Snapshot bank=old.snapshot();List<Chapter> chapters=new ArrayList<>(bank.chapters());
        Chapter current=chapters.get(chapterId-1);
        chapters.set(chapterId-1,new Chapter(chapterId,change.name().strip(),current.totalScenarios()));
        return store(old,SimulationAdminDraftRules.build(mapper,bank,bank.bankVersion(),chapters,bank.scenarios()),actor,"EDIT_CHAPTER");
    }
    @Transactional(readOnly=true)
    public Validation validate(UUID id,String bearer){
        SimulationAdminAccess.require("simulation-scenarios","read");
        BankDraft draft=load(id,false);List<String> errors=new ArrayList<>();
        try {SimulationAdminDraftRules.validate(draft.snapshot());media.verify(draft.snapshot(),bearer);}
        catch(RuntimeException ex){errors.add("BANK_STRUCTURE_OR_MEDIA_NOT_VERIFIED");}
        return new Validation(id,draft.revision(),errors.isEmpty(),List.copyOf(errors),draft.targetBankVersion(),draft.snapshotSha256(),errors.isEmpty());
    }
    @Transactional(readOnly=true)
    public ScorePreview scorePreview(UUID id,UUID scenarioId,int mediaTimeMs){
        SimulationAdminAccess.require("simulation-scenarios","read");
        BankDraft draft=load(id,false);
        Scenario scenario=draft.snapshot().scenarios().stream().filter(s->s.scenarioId().equals(scenarioId)).findFirst()
            .orElseThrow(()->new SimulationBankException(404,"SIM-404","Scenario not found"));
        if(mediaTimeMs<0 || mediaTimeMs>scenario.durationMs())throw SimulationBankException.invalid("mediaTimeMs outside the video");
        SimulationAdminDraftRules.timeline(scenario.scoringTimeline(),scenario.durationMs());
        return new ScorePreview(id,scenarioId,mediaTimeMs,SimulationAdminDraftRules.preview(scenario.scoringTimeline(),mediaTimeMs),
            5,draft.snapshot().scoringVersion(),scenario.scoringTimeline());
    }
    /** Immutable V6 candidate is staged before BE01 approval and BE02 release. NOT publication. */
    @Transactional
    public BankDraft stage(UUID id,long expectedRevision,String bearer){
        UUID actor=SimulationAdminAccess.require("simulation-scenarios","update");
        BankDraft draft=load(id,true);
        if("STAGED".equals(draft.status()) && draft.revision()==expectedRevision)return draft;
        editable(draft,expectedRevision);
        SimulationAdminDraftRules.validate(draft.snapshot());
        media.verify(draft.snapshot(),bearer);
        banks.insert(draft.snapshot(),actor);
        int updated=jdbc.update("UPDATE admin_simulation_bank_drafts SET status='STAGED',staged_at=clock_timestamp(),updated_at=clock_timestamp() WHERE draft_id=? AND revision=? AND status='DRAFT'",
            id,expectedRevision);
        if(updated!=1)throw SimulationBankException.conflict("Draft changed before staging");
        BankDraft saved=load(id,false);audit(saved,actor,"STAGE");return saved;
    }
    @Transactional(readOnly=true)
    public List<DraftAudit> audit(UUID id){
        SimulationAdminAccess.require("simulation-scenarios","audit");load(id,false);
        return jdbc.query("SELECT * FROM admin_simulation_draft_audit WHERE draft_type='BANK' AND draft_id=? ORDER BY occurred_at,audit_id LIMIT 500",
            (r,i)->new DraftAudit(r.getObject("audit_id",UUID.class),r.getObject("draft_id",UUID.class),r.getString("draft_type"),
                r.getObject("actor_id",UUID.class),r.getString("action"),r.getLong("revision"),r.getString("snapshot_sha256"),
                r.getString("correlation_id"),r.getTimestamp("occurred_at").toInstant()),id);
    }
}
