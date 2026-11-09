package com.dts.content_builder.adminrelease;

import com.dts.content_builder.adminrelease.ReleaseModel.CreateRelease;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReleaseManifestEvidencePostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    UUID actor=UUID.randomUUID();
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String... rights){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(),null,Arrays.stream(rights).map(s->new SimpleGrantedAuthority("PERM_"+s)).toList()));
    }
    @Test void missingCandidateEvidenceCannotBindManifestOrMutateRelease() throws Exception {
        String name="adm02_evidence_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var statement=connection.createStatement()){statement.execute("CREATE DATABASE "+name);}
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name);
        var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());
        var jdbc=new JdbcTemplate(ds);
        // The real Content Builder database was baselined at V1 and has V6-V8 installed.
        // This isolated BE02 fixture deliberately baselines at V8, just like the
        // other release-ledger integration tests. Flyway baselineOnMigrate only
        // baselines NONEMPTY schemas; an empty schema would run earlier migrations.
        jdbc.execute("CREATE TABLE questions (id UUID PRIMARY KEY, content TEXT NOT NULL)");
        // Read-only manifest discovery references existing V6 simulation tables.
        // Seed the minimum V6 shape in this isolated database; do not write to DTS.
        jdbc.execute("""
            CREATE TABLE simulation_banks (
              bank_version VARCHAR(96) PRIMARY KEY,
              manifest_sha256 CHAR(64) NOT NULL,
              snapshot JSONB NOT NULL
            )
            """);
        jdbc.execute("""
            CREATE TABLE simulation_chapters (
              bank_version VARCHAR(96) NOT NULL,
              chapter_id INTEGER NOT NULL,
              total_scenarios INTEGER NOT NULL,
              PRIMARY KEY (bank_version,chapter_id)
            )
            """);
        jdbc.execute("""
            CREATE TABLE simulation_scenarios (
              bank_version VARCHAR(96) NOT NULL,
              chapter_id INTEGER NOT NULL,
              scenario_number INTEGER NOT NULL,
              video_media_id UUID,
              thumbnail_media_id UUID,
              PRIMARY KEY (bank_version,scenario_number)
            )
            """);
        Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("8").baselineOnMigrate(true).target("10")
            .validateOnMigrate(true).cleanDisabled(true).load().migrate();
        assertEquals(1L, jdbc.queryForObject(
            "SELECT count(*) FROM flyway_schema_history WHERE version='10' AND success=true", Long.class));
        login("admin-portal:enter","simulation-scenarios:publish","content-releases:create","content-releases:read");
        UUID approved=UUID.randomUUID();
        jdbc.update("INSERT INTO admin_content_revisions(version_id,resource_type,resource_id,"+
            "version_number,revision,status,change_impact,title,description,created_by,updated_by,approved_by,approved_at)"+
            "VALUES (?,'simulation-scenarios','not-a-real-bank',1,1,'APPROVED','EDITORIAL',"+
            "'Test approval','Metadata only',?,?,?,clock_timestamp())",approved,actor,actor,actor);
        var releases=new ReleaseService(jdbc,new ReleaseAccess());
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var release=tx.execute(s->releases.create(new CreateRelease("SIMULATION_BANK",approved,1)));
        Long before=jdbc.queryForObject("SELECT count(*) FROM admin_release_audit",Long.class);
        var evidence=tx.execute(s->new ReleaseManifestEvidenceService(jdbc,new ReleaseAccess(),new ObjectMapper())
            .inspect(release.releaseId()));
        assertNotNull(evidence);
        assertTrue(evidence.approvedMetadataUnchanged());
        assertFalse(evidence.candidateFound());
        assertFalse(evidence.candidateStructureVerified());
        assertFalse(evidence.mediaLiveVerified());
        assertFalse(evidence.manifestBoundToApproval());
        assertFalse(evidence.canPublish());
        assertNull(evidence.candidateSnapshotSha256());
        assertTrue(evidence.blockingReasons().contains("SOURCE_MANIFEST_NOT_BOUND_TO_APPROVED_REVISION"));
        assertEquals(before,jdbc.queryForObject("SELECT count(*) FROM admin_release_audit",Long.class));
        assertNull(jdbc.queryForObject("SELECT manifest_checksum FROM admin_content_releases WHERE release_id=?",
            String.class,release.releaseId()));
        assertEquals("CREATED",jdbc.queryForObject("SELECT release_status FROM admin_content_releases WHERE release_id=?",
            String.class,release.releaseId()));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
    }
}
