package com.dts.content_builder.adminrelease;

import com.dts.content_builder.adminrelease.ReleaseModel.CreateRelease;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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

/** Dedicated Testcontainers databases, never the local DTS PostgreSQL. */
@Testcontainers
class ReleaseValidationPostgresTest {
    @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    final UUID actor=UUID.randomUUID();
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String... rights){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(),null,Arrays.stream(rights).map(s->new SimpleGrantedAuthority("PERM_"+s)).toList()));
    }
    record Db(JdbcTemplate jdbc,TransactionTemplate tx) {}
    Db isolated() throws Exception {
        String name="adm02_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var s=c.createStatement()){s.execute("CREATE DATABASE "+name);}
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name);
        var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());
        var jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE questions (id UUID PRIMARY KEY, content TEXT NOT NULL)");
        jdbc.update("INSERT INTO questions(id,content) VALUES (?,?)",UUID.randomUUID(),"immutable learning bank");
        var flyway=Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("8").baselineOnMigrate(true).target("10")
            .validateOnMigrate(true).cleanDisabled(true).load();
        flyway.migrate(); flyway.validate();
        return new Db(jdbc,new TransactionTemplate(new DataSourceTransactionManager(ds)));
    }
    @Test void approvedMetadataCannotPromoteUnboundPayloadOrModifyLearnerBank() throws Exception {
        Db d=isolated();
        var releases=new ReleaseService(d.jdbc(),new ReleaseAccess());
        var validation=new ReleaseValidationService(d.jdbc(),new ReleaseAccess(),new ObjectMapper());
        login("admin-portal:enter","practice-exam-sets:publish","content-releases:create",
            "content-releases:read","content-releases:update","content-releases:audit");
        UUID source=UUID.randomUUID();
        d.jdbc().update("INSERT INTO admin_content_revisions(version_id,resource_type,resource_id,"+
            "version_number,revision,status,change_impact,title,description,created_by,updated_by,approved_by,approved_at) "+
            "VALUES (?,'practice-exam-sets','metadata-only',1,2,'APPROVED','EDITORIAL','Approved metadata',"+
            "'Not a bank payload',?,?,?,clock_timestamp())",source,actor,actor,actor);
        var before=d.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q",String.class);
        var release=d.tx().execute(s->releases.create(new CreateRelease("PRACTICE_PRESET_BANK",source,2)));
        var report=d.tx().execute(s->validation.validate(release.releaseId()));
        assertEquals("FAILED",report.validationStatus());
        assertTrue(report.persisted());
        assertFalse(report.canPublish());
        assertFalse(report.manifestBound());
        assertTrue(report.blockingErrors().contains("SOURCE_MANIFEST_NOT_BOUND_TO_APPROVED_REVISION"));
        assertEquals("FAILED",d.jdbc().queryForObject("SELECT validation_status FROM admin_content_releases WHERE release_id=?",String.class,release.releaseId()));
        assertEquals("CREATED",d.jdbc().queryForObject("SELECT release_status FROM admin_content_releases WHERE release_id=?",String.class,release.releaseId()));
        assertNull(d.jdbc().queryForObject("SELECT manifest_checksum FROM admin_content_releases WHERE release_id=?",String.class,release.releaseId()));
        assertEquals(0L,d.jdbc().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
        assertEquals(1L,d.jdbc().queryForObject("SELECT count(*) FROM admin_release_audit WHERE action='VALIDATE' AND outcome='FAILED'",Long.class));
        assertEquals(before,d.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q",String.class));
        var again=d.tx().execute(s->validation.validate(release.releaseId()));
        assertEquals("FAILED",again.validationStatus());
        assertEquals(0L,d.jdbc().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
    }
    @Test void invalidPrivilegeCannotReadOrMutateReleaseLedger() throws Exception {
        Db d=isolated();
        var validator=new ReleaseValidationService(d.jdbc(),new ReleaseAccess(),new ObjectMapper());
        login("admin-portal:enter","content-releases:read");
        assertEquals(403,assertThrows(ReleaseException.class,()->validator.validate(UUID.randomUUID())).status.value());
        assertEquals(0L,d.jdbc().queryForObject("SELECT count(*) FROM admin_release_audit",Long.class));
    }
}
