package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.DriverManager;
import java.util.Arrays;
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

/** Isolated PostgreSQL. Real Flyway V9–V12; does not connect to local DTS. */
@Testcontainers
class ReleaseReconciliationPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    @AfterEach void clear() {SecurityContextHolder.clearContext();}
    void login() {
        var grants=Arrays.asList("admin-portal:enter","content-releases:read","simulation-scenarios:publish");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,grants.stream().map(g->new SimpleGrantedAuthority("PERM_"+g)).toList()));
    }
    private record Fixture(JdbcTemplate db,UUID release,UUID version,String digest,String versionName) {}

    Fixture fixture(boolean decision) throws Exception {
        String name="adm02_reconcile_"+UUID.randomUUID().toString().replace("-","");
        try(var cn=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var st=cn.createStatement()) { st.execute("CREATE DATABASE "+name); }
        var ds=new DriverManagerDataSource(postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name),
            postgres.getUsername(),postgres.getPassword());
        JdbcTemplate db=new JdbcTemplate(ds);
        // Non-empty baseline V8, matching existing BE02 isolated fixtures.
        db.execute("CREATE TABLE questions(id UUID PRIMARY KEY, content TEXT NOT NULL)");
        db.execute("CREATE TABLE simulation_banks(bank_version VARCHAR(96) PRIMARY KEY, manifest_sha256 CHAR(64) NOT NULL, snapshot JSONB NOT NULL)");
        db.execute("CREATE TABLE simulation_chapters(bank_version VARCHAR(96),chapter_id INT,total_scenarios INT)");
        db.execute("CREATE TABLE simulation_scenarios(bank_version VARCHAR(96),chapter_id INT,scenario_number INT,video_media_id UUID,thumbnail_media_id UUID)");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("8").baselineOnMigrate(true).target("12")
            .validateOnMigrate(true).cleanDisabled(true).load().migrate();
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='12' AND success",Long.class));
        UUID version=UUID.randomUUID(),release=UUID.randomUUID();
        UUID creator=UUID.randomUUID(),approver=UUID.randomUUID(),capturer=UUID.randomUUID(),reviewer=UUID.randomUUID();
        String bank="reconcile-"+UUID.randomUUID();
        String manifest="a".repeat(64);
        String json="{\"bankVersion\":\""+bank+"\",\"manifestSha256\":\""+manifest+"\"}";
        db.update("INSERT INTO simulation_banks(bank_version,manifest_sha256,snapshot) VALUES (?,?,CAST(? AS JSONB))",bank,manifest,json);
        String text=db.queryForObject("SELECT snapshot::text FROM simulation_banks WHERE bank_version=?",String.class,bank);
        String digest=ReleaseManifestEvidenceRules.sha256(text);
        db.update("""
            INSERT INTO admin_content_revisions(version_id,resource_type,resource_id,version_number,revision,
              status,change_impact,title,created_by,updated_by,approved_by,approved_at)
            VALUES (?,'simulation-scenarios',?,1,2,'APPROVED','SCORING','Approved candidate',?,?,?,clock_timestamp())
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
            """,release,version,bank,digest,manifest,json,capturer);
        if(decision) db.update("""
            INSERT INTO admin_release_content_reviews(release_id,source_version_id,source_revision,
              snapshot_sha256,decision,review_notes,video_scoring_review_attested,reviewed_by)
            VALUES (?,?,2,?,'APPROVED',?,true,?)
            """,release,version,digest,"Reviewed the complete frozen scoring video candidate.",reviewer);
        return new Fixture(db,release,version,digest,bank);
    }

    @Test void approvedContentStillCannotPublishWithoutMediaAndPracticeProof() throws Exception {
        Fixture f=fixture(true); login();
        ReleaseReconciliationService service=new ReleaseReconciliationService(f.db(),new ReleaseAccess());
        var report=service.reconcile(f.release());
        assertTrue(report.approvedMetadataUnchanged());
        assertTrue(report.frozenSnapshotPresent());
        assertTrue(report.frozenSnapshotMatchesCurrent());
        assertTrue(report.independentContentReviewPresent());
        assertTrue(report.contentApproved());
        assertFalse(report.mediaStorageVerified());
        assertFalse(report.consumerPrepared());
        assertFalse(report.canPublish());
        assertTrue(report.blockingReasons().contains("MEDIA_STORAGE_PROOF_NOT_BOUND_TO_RELEASE"));
        assertTrue(report.blockingReasons().contains("PRACTICE_CONSUMER_NOT_PREPARED_OR_ACKNOWLEDGED"));
        assertEquals(0L,f.db().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
        assertNull(f.db().queryForObject("SELECT source_checksum FROM admin_content_releases WHERE release_id=?",String.class,f.release()));
    }

    @Test void missingIndependentReviewIsExplicitlyBlocked() throws Exception {
        Fixture f=fixture(false); login();
        var report=new ReleaseReconciliationService(f.db(),new ReleaseAccess()).reconcile(f.release());
        assertFalse(report.independentContentReviewPresent());
        assertFalse(report.contentApproved());
        assertTrue(report.blockingReasons().contains("INDEPENDENT_CONTENT_REVIEW_MISSING"));
        assertFalse(report.canPublish());
    }

    @Test void sourceBankChecksumDriftInvalidatesContentApproval() throws Exception {
        Fixture f=fixture(true); login();
        f.db().update("UPDATE simulation_banks SET snapshot=CAST(? AS JSONB) WHERE bank_version=?",
            "{\"changed\":true}",f.versionName());
        var report=new ReleaseReconciliationService(f.db(),new ReleaseAccess()).reconcile(f.release());
        assertFalse(report.frozenSnapshotMatchesCurrent());
        assertFalse(report.contentApproved());
        assertFalse(report.canPublish());
        assertTrue(report.blockingReasons().contains("SNAPSHOT_DIGEST_OR_SOURCE_DRIFT"));
    }

    @Test void sourceRevisionDriftInvalidatesEvidence() throws Exception {
        Fixture f=fixture(true); login();
        f.db().update("UPDATE admin_content_revisions SET revision=revision+1 WHERE version_id=?",f.version());
        var report=new ReleaseReconciliationService(f.db(),new ReleaseAccess()).reconcile(f.release());
        assertFalse(report.approvedMetadataUnchanged());
        assertFalse(report.contentApproved());
        assertFalse(report.canPublish());
        assertTrue(report.blockingReasons().contains("SOURCE_METADATA_APPROVAL_OR_REVISION_CHANGED"));
    }
}
