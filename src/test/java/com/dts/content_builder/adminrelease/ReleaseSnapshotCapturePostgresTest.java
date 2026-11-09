package com.dts.content_builder.adminrelease;

import com.dts.content_builder.adminrelease.ReleaseModel.CreateRelease;
import com.dts.content_builder.adminrelease.ReleaseSnapshotCaptureModel.CaptureRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

/** Uses isolated Postgres V8 baseline + real V9/V10/V11; never touches local DTS. */
@Testcontainers
class ReleaseSnapshotCapturePostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    final UUID actor=UUID.randomUUID();
    final ObjectMapper mapper=new ObjectMapper();
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String... grants){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(),null,Arrays.stream(grants).map(x->new SimpleGrantedAuthority("PERM_"+x)).toList()));
    }
    private record Fixture(JdbcTemplate jdbc,TransactionTemplate tx) {}
    Fixture fixture() throws Exception {
        String db="adm02_review_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var statement=connection.createStatement()){statement.execute("CREATE DATABASE "+db);}
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+db);
        var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());
        var jdbc=new JdbcTemplate(ds);
        // Nonempty V8 fixture is essential: Flyway does not baseline empty schemas.
        jdbc.execute("CREATE TABLE questions(id UUID PRIMARY KEY, content TEXT NOT NULL)");
        jdbc.execute("""
            CREATE TABLE simulation_banks (
              bank_version VARCHAR(96) PRIMARY KEY,
              manifest_sha256 CHAR(64) NOT NULL,
              snapshot JSONB NOT NULL
            )""");
        jdbc.execute("""
            CREATE TABLE simulation_chapters (
              bank_version VARCHAR(96) NOT NULL,
              chapter_id INTEGER NOT NULL,
              total_scenarios INTEGER NOT NULL,
              PRIMARY KEY (bank_version,chapter_id)
            )""");
        jdbc.execute("""
            CREATE TABLE simulation_scenarios (
              bank_version VARCHAR(96) NOT NULL,
              chapter_id INTEGER NOT NULL,
              scenario_number INTEGER NOT NULL,
              video_media_id UUID,
              thumbnail_media_id UUID,
              PRIMARY KEY (bank_version,scenario_number)
            )""");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("8").baselineOnMigrate(true).target("11")
            .validateOnMigrate(true).cleanDisabled(true).load().migrate();
        assertEquals(1L,jdbc.queryForObject("""
            SELECT count(*) FROM flyway_schema_history
             WHERE version='11' AND success=true""",Long.class));
        return new Fixture(jdbc,new TransactionTemplate(new DataSourceTransactionManager(ds)));
    }
    UUID release(Fixture f,String bankVersion) {
        login("admin-portal:enter","simulation-scenarios:publish",
              "content-releases:create","content-releases:read","content-releases:update");
        UUID version=UUID.randomUUID();
        f.jdbc().update("""
            INSERT INTO admin_content_revisions
            (version_id,resource_type,resource_id,version_number,revision,status,
             change_impact,title,created_by,updated_by,approved_by,approved_at)
            VALUES (?,'simulation-scenarios',?,1,2,'APPROVED','SCORING',
                    'review only',?,?,?,clock_timestamp())
            """,version,bankVersion,actor,actor,UUID.randomUUID());
        var service=new ReleaseService(f.jdbc(),new ReleaseAccess());
        return f.tx().execute(x->service.create(new CreateRelease("SIMULATION_BANK",version,2)).releaseId());
    }
    void seedBank(Fixture f,String bankVersion) throws Exception {
        ObjectNode root=mapper.createObjectNode();
        root.put("bankVersion",bankVersion);
        root.put("manifestSha256","a".repeat(64));
        ArrayNode chapters=root.putArray("chapters");
        for(int c=1;c<=6;c++){
            ObjectNode ch=chapters.addObject();ch.put("chapterId",c);ch.put("totalScenarios",20);
            f.jdbc().update("INSERT INTO simulation_chapters(bank_version,chapter_id,total_scenarios) VALUES (?,?,20)",bankVersion,c);
        }
        ArrayNode scenarios=root.putArray("scenarios");
        for(int n=1;n<=120;n++){
            int chapter=(n-1)/20+1;
            UUID video=UUID.randomUUID(),thumbnail=UUID.randomUUID();
            ObjectNode item=scenarios.addObject();
            item.put("scenarioNumber",n);item.put("chapterId",chapter);
            item.put("videoMediaId",video.toString());item.put("thumbnailMediaId",thumbnail.toString());
            item.put("durationMs",10000);
            ObjectNode videoNode=item.putObject("video");videoNode.put("durationMs",10000);
            videoNode.put("videoTrackDurationMs",10000);
            videoNode.put("mimeType","video/mp4");videoNode.put("videoCodec","avc1");
            item.putObject("thumbnail").put("mimeType","image/webp");
            ObjectNode timeline=item.putObject("scoringTimeline");
            timeline.put("t5StartMs",1000);timeline.put("t4StartMs",2000);
            timeline.put("t3StartMs",3000);timeline.put("t2StartMs",4000);
            timeline.put("t1StartMs",5000);timeline.put("t0EndMs",6000);
            f.jdbc().update("""
                INSERT INTO simulation_scenarios
                  (bank_version,chapter_id,scenario_number,video_media_id,thumbnail_media_id)
                VALUES (?,?,?,?,?)
                """,bankVersion,chapter,n,video,thumbnail);
        }
        f.jdbc().update("INSERT INTO simulation_banks(bank_version,manifest_sha256,snapshot) VALUES (?, ?,CAST(? AS JSONB))",
            bankVersion,"a".repeat(64),mapper.writeValueAsString(root));
    }
    @Test void validSourceIsCapturedOnlyForIndependentReviewAndRetryIsIdempotent() throws Exception {
        Fixture f=fixture();String bankVersion="sim-review-test-"+UUID.randomUUID();
        UUID id=release(f,bankVersion);
        seedBank(f,bankVersion);
        var access=new ReleaseAccess();
        var evidence=new ReleaseManifestEvidenceService(f.jdbc(),access,mapper);
        var capture=new ReleaseSnapshotCaptureService(f.jdbc(),access,evidence);
        String hash=f.tx().execute(x->evidence.inspect(id)).candidateSnapshotSha256();
        assertNotNull(hash);
        var first=f.tx().execute(x->capture.capture(id,new CaptureRequest(2,hash)));
        assertEquals(hash,first.snapshotSha256());
        assertEquals("AWAITING_INDEPENDENT_CONTENT_REVIEW",first.reviewState());
        assertFalse(first.contentApproved());assertFalse(first.mediaStorageVerified());
        assertFalse(first.canPublish());assertFalse(first.canRetireMedia());
        assertEquals(240,first.mediaReferenceCount());
        assertEquals(first,f.tx().execute(x->capture.capture(id,new CaptureRequest(2,hash))));
        assertEquals(first,capture.read(id));
        assertEquals(1L,f.jdbc().queryForObject("""
            SELECT count(*) FROM admin_release_snapshot_evidence WHERE release_id=?
            """,Long.class,id));
        assertEquals(1L,f.jdbc().queryForObject("""
            SELECT count(*) FROM admin_release_audit WHERE release_id=? AND action='CAPTURE_EVIDENCE'
            """,Long.class,id));
        String stored=f.jdbc().queryForObject("SELECT snapshot::text FROM admin_release_snapshot_evidence WHERE release_id=?",
            String.class,id);
        assertEquals(hash,ReleaseManifestEvidenceRules.sha256(stored));
        assertThrows(ReleaseException.class,()->f.tx().execute(x->capture.capture(id,
            new CaptureRequest(2,"f".repeat(64)))));
        assertThrows(DataAccessException.class,()->f.jdbc().update("""
            UPDATE admin_release_snapshot_evidence SET snapshot_sha256=? WHERE release_id=?
            ""","f".repeat(64),id));
        assertThrows(DataAccessException.class,()->f.jdbc().update(
            "DELETE FROM admin_release_snapshot_evidence WHERE release_id=?",id));
        assertEquals("CREATED",f.jdbc().queryForObject("SELECT release_status FROM admin_content_releases WHERE release_id=?",
            String.class,id));
        assertNull(f.jdbc().queryForObject("SELECT source_checksum FROM admin_content_releases WHERE release_id=?",
            String.class,id));
        assertNull(f.jdbc().queryForObject("SELECT manifest_checksum FROM admin_content_releases WHERE release_id=?",
            String.class,id));
        assertEquals(0L,f.jdbc().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
    }
    @Test void missingCandidateMustNotCreateReviewEvidence() throws Exception {
        Fixture f=fixture();UUID id=release(f,"missing-bank");
        var access=new ReleaseAccess();
        var capture=new ReleaseSnapshotCaptureService(f.jdbc(),access,
            new ReleaseManifestEvidenceService(f.jdbc(),access,mapper));
        ReleaseException problem=assertThrows(ReleaseException.class,()->f.tx().execute(x->
            capture.capture(id,new CaptureRequest(2,"a".repeat(64)))));
        assertEquals("RELEASE_NOT_READY",problem.code);
        assertEquals(0L,f.jdbc().queryForObject("SELECT count(*) FROM admin_release_snapshot_evidence",Long.class));
    }
}
