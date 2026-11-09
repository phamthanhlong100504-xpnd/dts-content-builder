package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Isolated Flyway V9..V13 database, NEVER a DTS production/local database. */
@Testcontainers
class ReleaseMediaProofPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private record Fixture(JdbcTemplate db, UUID release, String digest, String snapshot,
                           UUID mediaId, String bankVersion) {}

    Fixture setup() throws Exception {
        String dbName="adm02_media_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var statement=connection.createStatement()) {
            statement.execute("CREATE DATABASE "+dbName);
        }
        var ds=new DriverManagerDataSource(postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+dbName),
            postgres.getUsername(),postgres.getPassword());
        JdbcTemplate db=new JdbcTemplate(ds);
        db.execute("CREATE TABLE questions(id UUID PRIMARY KEY, content TEXT NOT NULL)");
        db.execute("CREATE TABLE simulation_banks(bank_version VARCHAR(96) PRIMARY KEY, manifest_sha256 CHAR(64) NOT NULL, snapshot JSONB NOT NULL)");
        db.execute("CREATE TABLE simulation_chapters(bank_version VARCHAR(96),chapter_id INT,total_scenarios INT)");
        db.execute("CREATE TABLE simulation_scenarios(bank_version VARCHAR(96),chapter_id INT,scenario_number INT,video_media_id UUID,thumbnail_media_id UUID)");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("8").baselineOnMigrate(true).target("13")
            .validateOnMigrate(true).cleanDisabled(true).load().migrate();
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='13' AND success",Long.class));
        UUID version=UUID.randomUUID(),release=UUID.randomUUID();
        UUID creator=UUID.randomUUID(),approver=UUID.randomUUID(),capturer=UUID.randomUUID(),reviewer=UUID.randomUUID();
        String bank="bank-"+UUID.randomUUID();
        String manifest="a".repeat(64);
        StringBuilder json=new StringBuilder("{\"bankVersion\":\"").append(bank)
            .append("\",\"manifestSha256\":\"").append(manifest)
            .append("\",\"scenarios\":[");
        UUID first=null;
        for(int i=1;i<=120;i++) {
            UUID video=UUID.randomUUID(),thumb=UUID.randomUUID();
            if(first==null)first=video;
            if(i>1)json.append(',');
            json.append("{\"scenarioNumber\":").append(i)
                .append(",\"videoMediaId\":\"").append(video)
                .append("\",\"thumbnailMediaId\":\"").append(thumb).append("\"}");
        }
        json.append("]}");
        db.update("INSERT INTO simulation_banks(bank_version,manifest_sha256,snapshot) VALUES (?,?,CAST(? AS JSONB))",bank,manifest,json.toString());
        String frozen=db.queryForObject("SELECT snapshot::text FROM simulation_banks WHERE bank_version=?",String.class,bank);
        String digest=ReleaseManifestEvidenceRules.sha256(frozen);
        db.update("""
            INSERT INTO admin_content_revisions(version_id,resource_type,resource_id,version_number,revision,
              status,change_impact,title,created_by,updated_by,approved_by,approved_at)
            VALUES (?,'simulation-scenarios',?,1,2,'APPROVED','SCORING','Approved snapshot',?,?,?,clock_timestamp())
            """,version,bank,creator,creator,approver);
        db.update("""
            INSERT INTO admin_content_releases(release_id,release_type,source_version_id,source_revision,
              resource_type,resource_id,bank_version,created_by,approved_by)
            VALUES (?,'SIMULATION_BANK',?,2,'simulation-scenarios',?,?,?,?)
            """,release,version,bank,bank,creator,approver);
        db.update("""
            INSERT INTO admin_release_snapshot_evidence(release_id,source_version_id,source_revision,
              release_type,bank_version,snapshot_sha256,declared_manifest_sha256,
              snapshot,media_reference_count,captured_by)
            VALUES (?, ?,2,'SIMULATION_BANK',?,?,?,CAST(? AS JSONB),240,?)
            """,release,version,bank,digest,manifest,frozen,capturer);
        db.update("""
            INSERT INTO admin_release_content_reviews(release_id,source_version_id,source_revision,
              snapshot_sha256,decision,review_notes,video_scoring_review_attested,reviewed_by)
            VALUES (?,?,2,?,'APPROVED',?,true,?)
            """,release,version,digest,"Reviewed the complete frozen scoring video candidate.",reviewer);
        return new Fixture(db,release,digest,frozen,first,bank);
    }
    private static void login() {
        var grants=Arrays.asList("admin-portal:enter","content-releases:read","simulation-scenarios:publish");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,grants.stream().map(g->new SimpleGrantedAuthority("PERM_"+g)).toList()));
    }
    @Test void approvedSnapshotBindsOnlyExactAssetAndProofIsImmutable() throws Exception {
        Fixture f=setup();
        ReleaseMediaProofLedger ledger=new ReleaseMediaProofLedger(f.db(),new ObjectMapper());
        Map<UUID,String> expected=ledger.inventory(f.snapshot());
        assertEquals(240,expected.size());
        assertEquals(240,ledger.coverage(f.release(),f.digest(),f.snapshot()).pending());
        UUID first=f.mediaId();
        f.db().update("""
            INSERT INTO admin_release_media_object_proofs
            (release_id,media_id,media_usage,snapshot_sha256,verified_sha256,
             verified_size_bytes,object_verified_at,checked_by) VALUES (?,?,?,?,?,100,clock_timestamp(),?)
            """,f.release(),first,"SIMULATION_VIDEO",f.digest(),"b".repeat(64),UUID.randomUUID());
        assertEquals(1,ledger.coverage(f.release(),f.digest(),f.snapshot()).verified());
        UUID proof=f.db().queryForObject("SELECT proof_id FROM admin_release_media_object_proofs",UUID.class);
        assertThrows(Exception.class,()->f.db().update("DELETE FROM admin_release_media_object_proofs WHERE proof_id=?",proof));
        assertThrows(Exception.class,()->f.db().update("UPDATE admin_release_media_object_proofs SET verified_sha256=? WHERE proof_id=?","c".repeat(64),proof));
        assertThrows(Exception.class,()->f.db().update("""
            INSERT INTO admin_release_media_object_proofs
            (release_id,media_id,media_usage,snapshot_sha256,verified_sha256,
             verified_size_bytes,object_verified_at,checked_by) VALUES (?,?,?,?,?,100,clock_timestamp(),?)
            """,f.release(),UUID.randomUUID(),"SIMULATION_VIDEO",f.digest(),"b".repeat(64),UUID.randomUUID()));
        assertEquals(0L,f.db().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
    }
    @Test void fullRealByteProofCoverageStillCannotActivateWithoutConsumerAck() throws Exception {
        Fixture f=setup();
        ReleaseMediaProofLedger ledger=new ReleaseMediaProofLedger(f.db(),new ObjectMapper());
        for(var media:ledger.inventory(f.snapshot()).entrySet()) {
            f.db().update("""
                INSERT INTO admin_release_media_object_proofs
                (release_id,media_id,media_usage,snapshot_sha256,verified_sha256,
                 verified_size_bytes,object_verified_at,checked_by)
                VALUES (?,?,?,?,?,100,clock_timestamp(),?)
                """,f.release(),media.getKey(),media.getValue(),f.digest(),"b".repeat(64),UUID.randomUUID());
        }
        assertTrue(ledger.coverage(f.release(),f.digest(),f.snapshot()).complete());
        login();
        var report=new ReleaseReconciliationService(f.db(),new ReleaseAccess(),ledger).reconcile(f.release());
        assertTrue(report.contentApproved());
        assertTrue(report.mediaStorageVerified());
        assertFalse(report.consumerPrepared());
        assertFalse(report.canPublish());
        assertTrue(report.blockingReasons().contains("PRACTICE_CONSUMER_NOT_PREPARED_OR_ACKNOWLEDGED"));
        assertEquals(0L,f.db().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
    }
}
