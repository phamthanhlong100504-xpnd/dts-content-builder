package com.dts.content_builder.simulation;

import com.dts.content_builder.adminrelease.ReleasePracticeGateway;
import com.dts.content_builder.adminrelease.ReleaseReconciliationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

/**
 * BE05 activation of an independently approved bank and the EXACT fifteen preset versions.
 * Practice is a stateless reader of Content Builder's CURRENT pointer, so it must durably
 * PREPARE/ACK the frozen bank before this single Content Builder database transaction.
 * PREPARED is never falsely recorded as an ACTIVE acknowledgement from Practice.
 */
@Service
public final class SimulationAdminActivationService {
    public record Result(UUID releaseId,String bankVersion,String status,int activePresets,
                         boolean consumerPrepared,boolean oldVersionsRetained) {}
    private record ReleaseState(UUID releaseId,String resourceId,String status,String manifest,String digest,
                                String consumerStatus,String consumerVersion,boolean checksumVerified) {}
    private record BankDraft(UUID draftId,String baseVersion,String version,String status,String snapshotJson) {}
    private record CurrentPreset(UUID setId,PresetSnapshot snapshot,String bankVersion) {}
    private record Edited(UUID draftId,UUID setId,long revision,String digest,String json,
                          UUID creator,UUID editor,String bankVersion,UUID candidateId,
                          String candidateManifest,String reviewDecision,UUID reviewReleaseId,
                          long reviewRevision,String reviewDigest,String reviewManifest,
                          UUID reviewVersion,String reviewBankVersion) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SimulationBankRepository banks;
    private final SimulationPresetRepository presets;
    private final ReleaseReconciliationService reconciliation;
    private final ReleasePracticeGateway practice;
    private final TransactionTemplate tx;
    public SimulationAdminActivationService(JdbcTemplate jdbc,ObjectMapper mapper,SimulationBankRepository banks,
          SimulationPresetRepository presets,ReleaseReconciliationService reconciliation,
          ReleasePracticeGateway practice,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.mapper=mapper;this.banks=banks;this.presets=presets;
        this.reconciliation=reconciliation;this.practice=practice;this.tx=new TransactionTemplate(manager);
    }
    private String encode(Object o){
        try{return mapper.writeValueAsString(o);}
        catch(Exception e){throw SimulationBankException.conflict("Cannot encode immutable preset");}
    }
    private <T>T decode(String raw,Class<T> cls){
        try{return mapper.readValue(raw,cls);}
        catch(Exception e){throw SimulationBankException.conflict("Invalid stored immutable simulation snapshot");}
    }
    private ReleaseState release(UUID id){
        var rows=jdbc.query("""
            SELECT r.release_id,r.resource_id,r.release_status,r.manifest_checksum,r.source_checksum,
                   c.status AS consumer_status,c.received_version,c.checksum_verified
              FROM admin_content_releases r JOIN admin_release_consumers c
                ON c.release_id=r.release_id AND c.consumer='PRACTICE'
             WHERE r.release_id=? AND r.release_type='SIMULATION_BANK'
               AND r.resource_type='simulation-scenarios'
             FOR UPDATE OF r,c
        """,(r,i)->new ReleaseState(r.getObject(1,UUID.class),r.getString(2),r.getString(3),
            r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getBoolean(8)),id);
        if(rows.size()!=1)throw new SimulationBankException(404,"SIM-404","Approved bank release not found");
        return rows.get(0);
    }
    private BankDraft draft(UUID id){
        var rows=jdbc.query("""
            SELECT draft_id,base_bank_version,target_bank_version,status,snapshot::text
              FROM admin_simulation_bank_drafts WHERE draft_id=? FOR UPDATE
        """,(r,i)->new BankDraft(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getString(4),r.getString(5)),id);
        if(rows.size()!=1)throw new SimulationBankException(404,"SIM-404","Bank draft not found");
        return rows.get(0);
    }
    /** Pure identity guard, shared by activation and contract regression. */
    static boolean exactAck(ReleasePracticeGateway.Ack ack,UUID releaseId,String bank,
                            String digest,String manifest){
        return ack!=null && releaseId.equals(ack.releaseId()) && bank.equals(ack.bankVersion()) &&
            digest.equals(ack.snapshotSha256()) && manifest.equals(ack.manifestSha256()) &&
            "PREPARED".equals(ack.status()) && ack.checksumVerified();
    }
    private static void checkAck(ReleasePracticeGateway.Ack ack,ReleaseState release,String digest){
        if(!exactAck(ack,release.releaseId(),release.resourceId(),digest,release.manifest()))
            throw SimulationBankException.conflict("Live Practice ACK differs from approved bank checksum");
    }
    static void validatePreset(PresetSnapshot p,Snapshot bank,UUID requiredSet,UUID actualSet){
        if(p==null || bank==null || !Objects.equals(requiredSet,actualSet) ||
           !bank.bankVersion().equals(p.bankVersion()) ||
           !bank.manifestSha256().equals(p.bankManifestSha256()) ||
           !bank.scoringVersion().equals(p.scoringVersion()) ||
           p.totalScenarios()!=10 || p.maxTotalScore()!=50 || p.passingScore()!=35 ||
           p.scenarios()==null || p.scenarios().size()!=10 ||
           p.sourceSetId()<1 || p.sourceSetId()>15 || p.displayOrder()!=p.sourceSetId() ||
           !String.format(Locale.ROOT,"SIM-SET-%02d",p.sourceSetId()).equals(p.code()) ||
           p.title()==null || p.title().isBlank() || p.title().length()>200)
            throw SimulationBankException.conflict("Preset does not match current V1 ten-scenario policy");
        Map<UUID,Scenario> bankScenarios=bank.scenarios().stream().collect(Collectors.toMap(Scenario::scenarioId,s->s));
        Set<UUID> ids=new HashSet<>();int[] chapters=new int[6];
        for(Scenario s:p.scenarios()){
            if(s==null || !ids.add(s.scenarioId()) || !s.equals(bankScenarios.get(s.scenarioId())) ||
               s.chapterId()<1 || s.chapterId()>6)
                throw SimulationBankException.conflict("Preset scenarios do not match frozen bank");
            chapters[s.chapterId()-1]++;
        }
        if(!Arrays.equals(chapters,new int[]{2,1,2,1,2,2}))
            throw SimulationBankException.conflict("Preset chapter quota differs from V1");
    }
    private static String sha(ObjectMapper mapper,Object data){
        return SimulationSourceCatalog.sha(mapper.valueToTree(data).toString().getBytes(StandardCharsets.UTF_8));
    }
    private PresetSnapshot rebind(CurrentPreset old,Snapshot bank){
        Map<UUID,Scenario> index=bank.scenarios().stream().collect(Collectors.toMap(Scenario::scenarioId,s->s));
        List<Scenario> selected=new ArrayList<>();
        for(Scenario s:old.snapshot().scenarios()){
            Scenario now=index.get(s.scenarioId());
            if(now==null)throw SimulationBankException.conflict("Existing preset no longer matches target bank");
            selected.add(now);
        }
        PresetSnapshot source=old.snapshot();
        String digest=sha(mapper,List.of(source.code(),source.title(),
            selected.stream().map(Scenario::scenarioId).toList(),bank.scoringVersion()));
        PresetSnapshot target=new PresetSnapshot("admin-"+bank.bankVersion(),digest,
            source.sourceSetId(),source.code(),source.title(),source.displayOrder(),
            bank.bankVersion(),bank.manifestSha256(),bank.scoringVersion(),10,50,35,List.copyOf(selected));
        validatePreset(target,bank,old.setId(),old.setId());
        return target;
    }
    private UUID candidate(PresetSnapshot value,UUID setId,UUID actor){
        String checksum=SimulationPresetCatalog.hash(value);
        var existing=jdbc.query("""
            SELECT preset_version_id,status,snapshot::text FROM simulation_preset_versions
             WHERE preset_set_id=? AND manifest_sha256=?
        """,(r,i)->new Object[]{r.getObject(1,UUID.class),r.getString(2),r.getString(3)},setId,checksum);
        if(existing.size()>1)throw SimulationBankException.conflict("Ambiguous preset candidate");
        if(!existing.isEmpty()){
            Object[] row=existing.get(0);
            if(!"DRAFT".equals(row[1]) || !value.equals(decode((String)row[2],PresetSnapshot.class)))
                throw SimulationBankException.conflict("Previous preset candidate changed or was published");
            return (UUID)row[0];
        }
        UUID id=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO simulation_preset_versions
              (preset_version_id,preset_set_id,bank_version,source_sha256,manifest_sha256,
               title,display_order,snapshot,created_by)
            VALUES(?,?,?,?,?,?,?,?::jsonb,?)
        """,id,setId,value.bankVersion(),value.sourceSha256(),checksum,value.title(),
            value.displayOrder(),encode(value),actor);
        for(int i=0;i<value.scenarios().size();i++){
            Scenario s=value.scenarios().get(i);
            jdbc.update("""
                INSERT INTO simulation_preset_items
                  (preset_version_id,bank_version,position,scenario_id,scenario_number,chapter_id)
                VALUES(?,?,?,?,?,?)
            """,id,value.bankVersion(),i+1,s.scenarioId(),s.scenarioNumber(),s.chapterId());
        }
        return id;
    }
    private Map<UUID,Edited> edits(UUID bankDraftId,String version,UUID releaseId){
        var entries=jdbc.query("""
            SELECT d.draft_id,d.preset_set_id,d.revision,d.snapshot_sha256,d.snapshot::text,
                   d.created_by,d.last_edited_by,v.bank_version,v.preset_version_id,v.manifest_sha256,
                   r.decision,r.bank_release_id,r.expected_revision,r.snapshot_sha256 AS review_sha,
                   r.candidate_manifest_sha256,r.candidate_version_id,r.bank_version AS review_bank
              FROM admin_simulation_preset_drafts d
              JOIN simulation_preset_versions v ON v.preset_set_id=d.preset_set_id
                    AND v.bank_version=? AND v.snapshot=d.snapshot AND v.status='DRAFT'
              LEFT JOIN admin_simulation_preset_reviews r ON r.draft_id=d.draft_id
             WHERE d.bank_draft_id=? AND d.status='STAGED'
             ORDER BY d.preset_set_id
        """,(r,i)->new Edited(r.getObject("draft_id",UUID.class),r.getObject("preset_set_id",UUID.class),
            r.getLong("revision"),r.getString("snapshot_sha256"),r.getString("snapshot"),
            r.getObject("created_by",UUID.class),r.getObject("last_edited_by",UUID.class),
            r.getString("bank_version"),r.getObject("preset_version_id",UUID.class),r.getString("manifest_sha256"),
            r.getString("decision"),r.getObject("bank_release_id",UUID.class),r.getLong("expected_revision"),
            r.getString("review_sha"),r.getString("candidate_manifest_sha256"),
            r.getObject("candidate_version_id",UUID.class),r.getString("review_bank")),version,bankDraftId);
        Integer draftCount=jdbc.queryForObject("""
            SELECT count(*) FROM admin_simulation_preset_drafts WHERE bank_draft_id=?
        """,Integer.class,bankDraftId);
        if(draftCount==null || draftCount!=entries.size() || entries.size()>15)
            throw SimulationBankException.conflict("All edited presets must be uniquely staged and independently reviewed");
        Map<UUID,Edited> selected=new HashMap<>();
        for(Edited e:entries){
            if(selected.putIfAbsent(e.setId(),e)!=null || !"APPROVED".equals(e.reviewDecision()) ||
               !releaseId.equals(e.reviewReleaseId()) || !version.equals(e.reviewBankVersion()) ||
               !e.bankVersion().equals(version) || e.reviewRevision()!=e.revision() ||
               !e.digest().equals(e.reviewDigest()) || !e.candidateManifest().equals(e.reviewManifest()) ||
               !e.candidateId().equals(e.reviewVersion()))
                throw SimulationBankException.conflict("Edited preset has no matching independent review");
        }
        return selected;
    }
    private List<CurrentPreset> currents(){
        return jdbc.query("""
            SELECT v.preset_set_id,v.snapshot::text,v.bank_version
              FROM simulation_preset_versions v JOIN simulation_preset_sets s USING(preset_set_id)
             WHERE v.is_current AND v.status='PUBLISHED'
             ORDER BY s.source_set_id
        """,(r,i)->new CurrentPreset(r.getObject(1,UUID.class),decode(r.getString(2),PresetSnapshot.class),r.getString(3)));
    }
    private int exactActive(String version){
        Integer n=jdbc.queryForObject("""
            SELECT count(*) FROM simulation_preset_versions
             WHERE bank_version=? AND status='PUBLISHED' AND is_current
        """,Integer.class,version);
        return n==null?0:n;
    }
    private void audit(UUID releaseId,UUID actor){
        String trace=MDC.get("traceId");if(trace!=null && trace.length()>128)trace=trace.substring(0,128);
        jdbc.update("""
            INSERT INTO admin_release_audit(release_id,actor_id,action,outcome,request_id)
            VALUES(?,?,'ACTIVATE','SUCCESS',?)
        """,releaseId,actor,trace);
    }
    public Result activate(UUID draftId,UUID releaseId){
        UUID actor=SimulationAdminAccess.require("simulation-scenarios","publish");
        SimulationAdminAccess.require("simulation-exam-sets","publish");
        SimulationAdminAccess.require("content-releases","publish");
        SimulationAdminAccess.require("content-releases","read");
        if(draftId==null || releaseId==null)throw SimulationBankException.invalid("draftId and releaseId are required");
        // The service token/HMAC is mandatory. Live ACK is checked BEFORE the DB transaction.
        // No remote call or media bytes are ever sent while a published pointer is being changed.
        ReleasePracticeGateway.Ack live;
        try {live=practice.status(releaseId);}
        catch(RuntimeException unavailable){throw new SimulationBankException(503,"SIM-SYNC-503","Practice release status unavailable; no activation occurred");}
        return tx.execute(t->{
            jdbc.execute("SELECT pg_advisory_xact_lock(1146377027,1)");
            jdbc.execute("SELECT pg_advisory_xact_lock(1146377027,8)");
            ReleaseState r=release(releaseId);
            BankDraft draft=draft(draftId);
            if(!draft.version().equals(r.resourceId()))
                throw SimulationBankException.conflict("Release is not bound to this exact staged bank version");
            if("ACTIVE".equals(r.status()) && "ACTIVATED".equals(draft.status())){
                UUID active=jdbc.query("SELECT release_id FROM admin_active_content_releases WHERE release_type='SIMULATION_BANK'",
                    (rs,i)->rs.getObject(1,UUID.class)).stream().findFirst().orElse(null);
                if(!releaseId.equals(active) || !banks.current().map(b->b.snapshot().bankVersion()).orElse("").equals(draft.version()) ||
                   exactActive(draft.version())!=15)
                    throw SimulationBankException.conflict("Previously active release no longer matches live pointers");
                return new Result(releaseId,draft.version(),"ACTIVE",15,true,true);
            }
            if(!"STAGED".equals(draft.status()) || !"READY".equals(r.status()) ||
               !"PREPARED".equals(r.consumerStatus()) || !r.checksumVerified() ||
               !draft.version().equals(r.consumerVersion()))
                throw SimulationBankException.conflict("Bank release is not READY with the exact Practice PREPARED ACK");
            String digest=jdbc.query("SELECT snapshot_sha256 FROM admin_release_snapshot_evidence WHERE release_id=?",
                (rs,i)->rs.getString(1),releaseId).stream().findFirst().orElse(null);
            if(digest==null || !digest.equals(r.digest()))
                throw SimulationBankException.conflict("Frozen release digest differs from ledger");
            checkAck(live,r,digest);
            Bank bank=banks.find(draft.version()).orElseThrow(()->SimulationBankException.conflict("Staged bank candidate missing"));
            if(!"DRAFT".equals(bank.status()) || !bank.snapshot().equals(decode(draft.snapshotJson(),Snapshot.class)) ||
               !r.manifest().equals(bank.snapshot().manifestSha256()))
                throw SimulationBankException.conflict("Staged source changed after approval");
            SimulationAdminDraftRules.validate(bank.snapshot());
            var check=reconciliation.reconcile(releaseId);
            if(!check.canPublish() || !check.contentApproved() || !check.mediaStorageVerified() ||
               !check.consumerPrepared())
                throw SimulationBankException.conflict("Independent approval/Media proof/Practice ACK incomplete");
            String existingBank=banks.current().map(b->b.snapshot().bankVersion()).orElse(null);
            if(!draft.baseVersion().equals(existingBank))
                throw SimulationBankException.conflict("Base bank changed since draft was created");
            List<CurrentPreset> before=currents();
            if(before.stream().anyMatch(x->!draft.baseVersion().equals(x.bankVersion())))
                throw SimulationBankException.conflict("Current presets do not belong to the base bank");
            if(before.size()!=15)throw SimulationBankException.conflict("Expected fifteen current presets before bank switch");
            Map<UUID,Edited> reviewed=edits(draftId,draft.version(),releaseId);
            List<UUID> candidates=new ArrayList<>();
            Set<UUID> logicalSets=new HashSet<>();Set<Integer> sourceIds=new HashSet<>();
            for(CurrentPreset item:before){
                if(!logicalSets.add(item.setId()) || !sourceIds.add(item.snapshot().sourceSetId()))
                    throw SimulationBankException.conflict("Duplicate old preset identities");
                Edited edited=reviewed.remove(item.setId());
                if(edited!=null){
                    PresetSnapshot approved=decode(edited.json(),PresetSnapshot.class);
                    if(approved.sourceSetId()!=item.snapshot().sourceSetId() ||
                       !approved.code().equals(item.snapshot().code()) ||
                       approved.displayOrder()!=item.snapshot().displayOrder())
                        throw SimulationBankException.conflict("Reviewed preset cannot change its logical set identity");
                    validatePreset(approved,bank.snapshot(),item.setId(),item.setId());
                    if(!SimulationPresetCatalog.hash(approved).equals(edited.candidateManifest()))
                        throw SimulationBankException.conflict("Independently reviewed preset checksum changed");
                    candidates.add(edited.candidateId());
                }else{
                    PresetSnapshot rebound=rebind(item,bank.snapshot());
                    candidates.add(candidate(rebound,item.setId(),actor));
                }
            }
            if(!reviewed.isEmpty() || sourceIds.size()!=15)
                throw SimulationBankException.conflict("Edited presets do not match all fifteen V1 logical sets");
            // All changes below are local to one PostgreSQL transaction. Either *all* fifteen
            // sets plus bank and release pointer commit, or none does; retry is idempotent.
            banks.publish(bank.snapshot(),actor);
            for(UUID versionId:candidates){
                Version current=presets.find(versionId).orElseThrow();
                presets.publish(versionId,current.snapshot(),actor);
            }
            if(exactActive(draft.version())!=15)
                throw SimulationBankException.conflict("New bank is not accompanied by fifteen published presets");
            if(jdbc.update("""
                UPDATE admin_simulation_bank_drafts SET status='ACTIVATED',activated_at=clock_timestamp()
                 WHERE draft_id=? AND status='STAGED'
            """,draftId)!=1)throw SimulationBankException.conflict("Bank draft status changed concurrently");
            jdbc.update("""
                UPDATE admin_simulation_preset_drafts SET status='ACTIVATED',activated_at=clock_timestamp()
                 WHERE bank_draft_id=? AND status='STAGED'
            """,draftId);
            if(jdbc.update("""
                UPDATE admin_content_releases SET release_status='ACTIVE',published_by=?,
                    published_at=clock_timestamp(),activated_at=clock_timestamp()
                 WHERE release_id=? AND release_status='READY'
            """,actor,releaseId)!=1)throw SimulationBankException.conflict("Release changed before activation");
            jdbc.update("""
                INSERT INTO admin_active_content_releases(release_type,release_id)
                VALUES('SIMULATION_BANK',?) ON CONFLICT (release_type)
                DO UPDATE SET release_id=EXCLUDED.release_id,activated_at=clock_timestamp()
            """,releaseId);
            audit(releaseId,actor);
            // A PREPARED consumer is not fraudulently marked ACTIVE: Practice always reads the
            // published Content Builder CURRENT pointer and keeps old session snapshots.
            return new Result(releaseId,draft.version(),"ACTIVE",15,true,true);
        });
    }
}
