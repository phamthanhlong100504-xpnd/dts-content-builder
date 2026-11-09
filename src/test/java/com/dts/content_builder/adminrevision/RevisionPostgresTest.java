package com.dts.content_builder.adminrevision;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.sql.DriverManager;
import com.dts.content_builder.adminrevision.RevisionModel.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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
class RevisionPostgresTest {
    @Container static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    final UUID editor=UUID.randomUUID(), reviewer=UUID.randomUUID();
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    void login(UUID actor, String... rights) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(), null, List.of(rights).stream().map(v -> new SimpleGrantedAuthority("PERM_"+v)).toList()));
    }
    record Db(DriverManagerDataSource ds,JdbcTemplate jdbc,Flyway flyway) { }
    Db database() throws Exception {
        String name = "adm01_"+UUID.randomUUID().toString().replace("-", "");
        try(var c=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var st=c.createStatement()) { st.execute("CREATE DATABASE "+name); }
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name);
        var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());
        var jdbc=new JdbcTemplate(ds);
        // Mimic existing user/content table; migration V9 must not rewrite it.
        jdbc.execute("CREATE TABLE questions(id UUID PRIMARY KEY, content TEXT NOT NULL)");
        jdbc.update("INSERT INTO questions(id,content) VALUES (?,?)",UUID.randomUUID(),"Published fixture unchanged");
        var flyway=Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("8").baselineOnMigrate(true).target("9").validateOnMigrate(true)
            .cleanDisabled(true).load();
        flyway.migrate();flyway.validate();
        return new Db(ds,jdbc,flyway);
    }
    @Test void draftRevisionConflictSeparateApproverAuditAndPublishedUnchanged() throws Exception {
        // Isolated Testcontainers database, no local/production PostgreSQL touched.
        Db db=database();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(db.ds()));
        var service = new RevisionService(db.jdbc(),new RevisionAccess());
        String userRights[] = {"questions:create","questions:read","questions:update","questions:submit","questions:approve","admin-audit:read","admin-portal:enter"};
        login(editor,userRights);
        var untouched=db.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q ORDER BY id",String.class);
        Revision created=tx.execute(s -> service.create(new CreateRequest("questions","fixture-only","SCORING",null,
            new DraftMetadata("Metadata fixture","Only foundation text",""))));
        assertEquals("DRAFT",created.status());assertEquals(1,created.revision());
        Revision saved=tx.execute(s -> service.save(created.versionId(),new SaveRequest(1,
            new DraftMetadata("Edited","No scoring data", ""))));
        assertEquals(2,saved.revision());
        assertEquals(409,assertThrows(RevisionException.class,()->tx.execute(s->service.save(created.versionId(),
            new SaveRequest(1,new DraftMetadata("Stale","", ""))))).status.value());
        assertTrue(tx.execute(s -> service.validate(created.versionId(),2)).valid());
        Revision submitted=tx.execute(s -> service.submit(created.versionId(),new ActionRequest(2,"review")));
        assertEquals("IN_REVIEW",submitted.status());
        assertEquals(403,assertThrows(RevisionException.class,()->tx.execute(s->service.approve(
            created.versionId(),new ActionRequest(2,"self approve")))).status.value());
        login(reviewer,userRights);
        Revision approved=tx.execute(s -> service.approve(created.versionId(),new ActionRequest(2,"reviewed")));
        assertEquals("APPROVED",approved.status());
        assertEquals(409,assertThrows(RevisionException.class,()->tx.execute(s->service.save(approved.versionId(),
            new SaveRequest(2,new DraftMetadata("Unsafe","", ""))))).status.value());
        assertEquals(untouched,db.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q ORDER BY id",String.class));
        assertEquals(0L,db.jdbc().queryForObject("SELECT count(*) FROM admin_content_revisions WHERE status='PUBLISHED'",Long.class));
        assertEquals(5L,db.jdbc().queryForObject("SELECT count(*) FROM admin_revision_audit",Long.class));
        assertThrows(Exception.class,()->db.jdbc().update("DELETE FROM admin_revision_audit"));
        db.flyway().migrate();assertEquals(5L,db.jdbc().queryForObject("SELECT count(*) FROM admin_revision_audit",Long.class));
    }
    @Test void rejectReopensDraftOnlyWithReasonAndInvalidatesValidation()throws Exception{
        Db db=database();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(db.ds()));
        var service = new RevisionService(db.jdbc(),new RevisionAccess());
        login(editor,"chapters:read","chapters:create","chapters:update","chapters:submit","chapters:approve","admin-portal:enter");
        var rev=tx.execute(s->service.create(new CreateRequest("chapters","fixture-only","EDITORIAL",null,
            new DraftMetadata("Draft","", ""))));
        tx.execute(s->service.validate(rev.versionId(),1));
        tx.execute(s->service.submit(rev.versionId(),new ActionRequest(1,"")));
        var reopened=tx.execute(s->service.reject(rev.versionId(),new ActionRequest(1,"not ready")));
        assertEquals("DRAFT",reopened.status());assertEquals(2,reopened.revision());assertNull(reopened.validationRevision());
        assertEquals(409,assertThrows(RevisionException.class,()->tx.execute(s->service.submit(
            rev.versionId(),new ActionRequest(2,"")))).status.value());
    }
}
