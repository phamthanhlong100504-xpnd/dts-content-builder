package com.dts.content_builder.simulation;

import com.dts.content_builder.adminrelease.ReleasePracticeGateway;
import com.dts.content_builder.adminrelease.ReleaseReconciliationModel;
import com.dts.content_builder.adminrelease.ReleaseReconciliationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Isolated real PostgreSQL: publication is exactly one transaction and retry is idempotent. */
@Testcontainers
class SimulationAdminActivationPostgresTest {
    @Container final PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:16-alpine");
    private final ObjectMapper mapper=new ObjectMapper();
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    record Setup(JdbcTemplate jdbc,SimulationAdminActivationService service,UUID releaseId,UUID draftId,
                 String baseVersion,String targetVersion,UUID actor,Snapshot target,UUID originalSet,UUID originalVersion){}
    private static String sha(String s)throws Exception{
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(s.getBytes(StandardCharsets.UTF_8)));
    }
    private void login(UUID actor){
        List<String> rights=List.of("ROLE_ADMIN","PERM_simulation-scenarios:publish",
            "PERM_simulation-exam-sets:publish","PERM_content-releases:publish","PERM_content-releases:read");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(),"",rights.stream().map(SimpleGrantedAuthority::new).toList()));
    }
    Setup setup()throws Exception{
        var ds=new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
        var jdbc=new JdbcTemplate(ds);var manager=new DataSourceTransactionManager(ds);
        for(String migration:List.of("V6__add_simulation_banks.sql","V8__add_simulation_preset_versions.sql",
            "V17__simulation_admin_content_drafts.sql")){
            try(var in=getClass().getResourceAsStream("/db/migration/"+migration)){
                assertNotNull(in,migration);jdbc.execute(new String(in.readAllBytes(),StandardCharsets.UTF_8));
            }
        }
        // Only BE02 tables required by this isolated transaction test. The full BE02 schema,
        // review attestation and Media proof are regression-tested in their owning suites.
        jdbc.execute("""
            CREATE TABLE admin_content_releases(
                release_id UUID PRIMARY KEY,release_type TEXT,resource_type TEXT,resource_id TEXT,
                release_status TEXT,manifest_checksum CHAR(64),source_checksum CHAR(64),
                published_by UUID,published_at TIMESTAMPTZ,activated_at TIMESTAMPTZ)
        """);
        jdbc.execute("""
            CREATE TABLE admin_release_consumers(
                release_id UUID,consumer TEXT,status TEXT,received_version TEXT,
                checksum_verified BOOLEAN,PRIMARY KEY(release_id,consumer))
        """);
        jdbc.execute("CREATE TABLE admin_release_snapshot_evidence(release_id UUID,snapshot_sha256 CHAR(64))");
        jdbc.execute("""
            CREATE TABLE admin_active_content_releases(
                release_type TEXT PRIMARY KEY,release_id UUID,activated_at TIMESTAMPTZ DEFAULT clock_timestamp())
        """);
        jdbc.execute("""
            CREATE TABLE admin_release_audit(
                release_id UUID,actor_id UUID,action TEXT,outcome TEXT,request_id TEXT,
                occurred_at TIMESTAMPTZ DEFAULT clock_timestamp())
        """);
        try(var in=getClass().getResourceAsStream("/db/migration/V18__simulation_preset_independent_review.sql")){
            assertNotNull(in);jdbc.execute(new String(in.readAllBytes(),StandardCharsets.UTF_8));
        }
        var bankRepo=new SimulationBankRepository(jdbc,mapper,manager);
        var presetRepo=new SimulationPresetRepository(jdbc,mapper,manager);
        var source=new SimulationSourceCatalog(mapper);
        String base="old-v18-"+UUID.randomUUID().toString().substring(0,8);
        String next="new-v18-"+UUID.randomUUID().toString().substring(0,8);
        UUID actor=UUID.randomUUID(),original=UUID.randomUUID(),bankDraft=UUID.randomUUID(),releaseId=UUID.randomUUID();
        Snapshot initial=source.snapshot(SimulationSourceCatalogTest.request(base));
        bankRepo.insert(initial,actor);
        bankRepo.publish(initial,actor);
        var presetSource=new SimulationPresetCatalog(mapper,source);
        List<Version> old= presetRepo.insert(presetSource.snapshots(bankRepo.current().orElseThrow()),actor);
        for(Version preset:old)presetRepo.publish(preset.presetVersionId(),preset.snapshot(),actor);
        UUID set=old.get(0).presetSetId(),oldVersion=old.get(0).presetVersionId();
        Snapshot target=SimulationAdminDraftRules.build(mapper,initial,next,initial.chapters(),initial.scenarios());
        SimulationAdminDraftRules.validate(target);
        bankRepo.insert(target,actor);
        String targetJson=mapper.writeValueAsString(target);
        jdbc.update("""
            INSERT INTO admin_simulation_bank_drafts
                (draft_id,base_bank_version,target_bank_version,status,snapshot,snapshot_sha256,
                 created_by,last_edited_by,staged_at)
            VALUES(?,?,?,'STAGED',?::jsonb,?,?,?,clock_timestamp())
        """,bankDraft,base,next,targetJson,sha(targetJson),actor,actor);
        String frozen=jdbc.queryForObject("SELECT snapshot::text FROM simulation_banks WHERE bank_version=?",String.class,next);
        String digest=sha(frozen);
        jdbc.update("""
            INSERT INTO admin_content_releases
               (release_id,release_type,resource_type,resource_id,release_status,manifest_checksum,source_checksum)
            VALUES(?,'SIMULATION_BANK','simulation-scenarios',?,'READY',?,?)
        """,releaseId,next,target.manifestSha256(),digest);
        jdbc.update("""
            INSERT INTO admin_release_consumers(release_id,consumer,status,received_version,checksum_verified)
            VALUES(?,'PRACTICE','PREPARED',?,true)
        """,releaseId,next);
        jdbc.update("INSERT INTO admin_release_snapshot_evidence(release_id,snapshot_sha256) VALUES(?,?)",releaseId,digest);
        var releases=mock(ReleaseReconciliationService.class);
        when(releases.reconcile(releaseId)).thenReturn(new ReleaseReconciliationModel.Report(
            releaseId,UUID.randomUUID(),2,"SIMULATION_BANK",next,"READY",true,true,true,true,
            true,true,true,true,List.of()));
        var practice=mock(ReleasePracticeGateway.class);
        when(practice.status(releaseId)).thenReturn(new ReleasePracticeGateway.Ack(
            releaseId,next,digest,target.manifestSha256(),"PREPARED",true));
        var service=new SimulationAdminActivationService(jdbc,mapper,bankRepo,presetRepo,releases,practice,manager);
        login(actor);
        return new Setup(jdbc,service,releaseId,bankDraft,base,next,actor,target,set,oldVersion);
    }
    @Test void atomicallySwitchesFifteenPresetsAndPreservesPublishedHistory()throws Exception{
        Setup s=setup();
        var result=s.service().activate(s.draftId(),s.releaseId());
        assertEquals("ACTIVE",result.status());assertEquals(15,result.activePresets());
        assertEquals(s.targetVersion(),result.bankVersion());
        assertEquals(1L,s.jdbc().queryForObject("SELECT count(*) FROM simulation_banks WHERE is_current AND bank_version=?",Long.class,s.targetVersion()));
        assertEquals(15L,s.jdbc().queryForObject("SELECT count(*) FROM simulation_preset_versions WHERE bank_version=? AND is_current AND status='PUBLISHED'",Long.class,s.targetVersion()));
        assertEquals(15L,s.jdbc().queryForObject("SELECT count(*) FROM simulation_preset_versions WHERE bank_version=? AND status='ARCHIVED'",Long.class,s.baseVersion()));
        assertEquals("ARCHIVED",s.jdbc().queryForObject("SELECT status FROM simulation_preset_versions WHERE preset_version_id=?",String.class,s.originalVersion()));
        assertEquals("PREPARED",s.jdbc().queryForObject("SELECT status FROM admin_release_consumers WHERE release_id=?",String.class,s.releaseId()));
        assertEquals(1L,s.jdbc().queryForObject("SELECT count(*) FROM admin_release_audit",Long.class));
        var retry=s.service().activate(s.draftId(),s.releaseId());
        assertEquals("ACTIVE",retry.status());
        assertEquals(1L,s.jdbc().queryForObject("SELECT count(*) FROM admin_release_audit",Long.class));
    }
    @Test void unreviewedEditedPresetRollsBackEntireBankSwitch()throws Exception{
        Setup s=setup();JdbcTemplate jdbc=s.jdbc();
        // Stage an alternate preset without its independently approved V18 receipt.
        String oldJson=jdbc.queryForObject("SELECT snapshot::text FROM simulation_preset_versions WHERE preset_version_id=?",String.class,s.originalVersion());
        PresetSnapshot old=mapper.readValue(oldJson,PresetSnapshot.class);
        Map<UUID,Scenario> byId=new HashMap<>();for(Scenario item:s.target().scenarios())byId.put(item.scenarioId(),item);
        var targetRows=old.scenarios().stream().map(x->byId.get(x.scenarioId())).toList();
        var change=new PresetSnapshot("edited-"+s.targetVersion(),"c".repeat(64),old.sourceSetId(),old.code(),
            old.title(),old.displayOrder(),s.targetVersion(),s.target().manifestSha256(),s.target().scoringVersion(),
            10,50,35,targetRows);
        UUID candidate=UUID.randomUUID(),edited=UUID.randomUUID();String text=mapper.writeValueAsString(change);
        jdbc.update("""
            INSERT INTO simulation_preset_versions
              (preset_version_id,preset_set_id,bank_version,source_sha256,manifest_sha256,title,display_order,snapshot,created_by)
            VALUES(?,?,?,?,?,?,?,?::jsonb,?)
        """,candidate,s.originalSet(),s.targetVersion(),change.sourceSha256(),SimulationPresetCatalog.hash(change),
            change.title(),change.displayOrder(),text,s.actor());
        jdbc.update("""
            INSERT INTO admin_simulation_preset_drafts
              (draft_id,bank_draft_id,preset_set_id,source_version_id,status,snapshot,snapshot_sha256,
               created_by,last_edited_by,staged_at)
            VALUES(?,?,?,?,'STAGED',?::jsonb,?,?,?,clock_timestamp())
        """,edited,s.draftId(),s.originalSet(),s.originalVersion(),text,sha(text),s.actor(),s.actor());
        assertEquals(409,assertThrows(SimulationBankException.class,
            ()->s.service().activate(s.draftId(),s.releaseId())).status());
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM simulation_banks WHERE bank_version=? AND is_current",Long.class,s.baseVersion()));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM simulation_banks WHERE bank_version=? AND is_current",Long.class,s.targetVersion()));
        assertEquals(15L,jdbc.queryForObject("SELECT count(*) FROM simulation_preset_versions WHERE bank_version=? AND is_current",Long.class,s.baseVersion()));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM admin_release_audit",Long.class));
    }
}
