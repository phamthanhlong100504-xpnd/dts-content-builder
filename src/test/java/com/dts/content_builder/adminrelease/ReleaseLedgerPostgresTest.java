package com.dts.content_builder.adminrelease;

import com.dts.content_builder.adminrelease.ReleaseModel.CreateRelease;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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

/** Uses only a Testcontainers PostgreSQL database. Never touches local DTS databases. */
@Testcontainers
class ReleaseLedgerPostgresTest {
    @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    UUID actor=UUID.randomUUID();
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String... rights){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(),null,Arrays.stream(rights).map(s->new SimpleGrantedAuthority("PERM_"+s)).toList()));
    }
    record Db(JdbcTemplate jdbc,TransactionTemplate tx,Flyway flyway) {}
    Db isolated() throws Exception {
        String name="adm02_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var s=c.createStatement()){s.execute("CREATE DATABASE "+name);}
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name);
        var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());
        var jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE questions (id UUID PRIMARY KEY, content TEXT NOT NULL)");
        UUID fixture=UUID.randomUUID();
        jdbc.update("INSERT INTO questions(id,content) VALUES (?,?)",fixture,"Existing published bank must remain immutable");
        var flyway=Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("8").baselineOnMigrate(true).target("10")
            .validateOnMigrate(true).cleanDisabled(true).load();
        flyway.migrate();flyway.validate();
        return new Db(jdbc,new TransactionTemplate(new DataSourceTransactionManager(ds)),flyway);
    }
    @Test void approvedRevisionCreatesOnlyOneUnpublishedLedgerAndPreservesBank() throws Exception {
        Db d=isolated();
        var releases=new ReleaseService(d.jdbc(),new ReleaseAccess());
        login("admin-portal:enter","questions:publish","content-releases:create",
              "content-releases:read","content-releases:audit");
        var before=d.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q",String.class);
        UUID approved=UUID.randomUUID();
        d.jdbc().update("INSERT INTO admin_content_revisions(version_id,resource_type,resource_id,"+
            "version_number,revision,status,change_impact,title,description,created_by,updated_by,approved_by,approved_at) "+
            "VALUES (?,'questions','release-fixture',1,2,'APPROVED','EDITORIAL','Metadata only',"+
            "'Not a verified bank manifest',?,?,?,clock_timestamp())",approved,actor,actor,actor);
        var item=d.tx().execute(s->releases.create(new CreateRelease("THEORY_QUESTION_BANK",approved,2)));
        assertEquals("CREATED",item.releaseStatus());
        assertEquals("NOT_STARTED",item.validationStatus());
        assertNull(item.manifestChecksum());
        assertEquals(1,item.consumers().size());
        assertEquals("PENDING",item.consumers().get(0).status());
        var repeat=d.tx().execute(s->releases.create(new CreateRelease("THEORY_QUESTION_BANK",approved,2)));
        assertEquals(item.releaseId(),repeat.releaseId());
        assertEquals(1L,d.jdbc().queryForObject("SELECT count(*) FROM admin_content_releases",Long.class));
        assertEquals(1L,d.jdbc().queryForObject("SELECT count(*) FROM admin_release_audit",Long.class));
        assertEquals(0L,d.jdbc().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
        assertEquals(before,d.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q",String.class));
        assertThrows(Exception.class,()->d.jdbc().update("DELETE FROM admin_release_audit"));
    }
    @Test void draftAndMismatchedRevisionCannotCreateRelease()throws Exception{
        Db d=isolated();
        var releases=new ReleaseService(d.jdbc(),new ReleaseAccess());
        login("admin-portal:enter","questions:create","questions:read","questions:publish","content-releases:create");
        UUID draft=UUID.randomUUID();
        d.jdbc().update("INSERT INTO admin_content_revisions(version_id,resource_type,resource_id,"+
            "version_number,revision,status,change_impact,title,created_by,updated_by) "+
            "VALUES (?,'questions','draft-fixture',1,1,'DRAFT','EDITORIAL','Not approved',?,?)",
            draft,actor,actor);
        assertEquals(409,assertThrows(ReleaseException.class,()->d.tx().execute(s->releases.create(
            new CreateRelease("THEORY_QUESTION_BANK",draft,1)))).status.value());
        assertEquals(409,assertThrows(ReleaseException.class,()->d.tx().execute(s->releases.create(
            new CreateRelease("THEORY_QUESTION_BANK",draft,2)))).status.value());
        assertEquals(0L,d.jdbc().queryForObject("SELECT count(*) FROM admin_content_releases",Long.class));
    }
}
