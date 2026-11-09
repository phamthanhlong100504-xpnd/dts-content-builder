package com.dts.content_builder.adminrevision;

import com.dts.content_builder.adminworkflow.ReviewBridgeAccess;
import com.dts.content_builder.admincontent.AdminContentReviewValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dts.content_builder.adminworkflow.ReviewBridgeModel;
import com.dts.content_builder.adminworkflow.ReviewBridgeService;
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

/** Isolated PG16 V16 test. Uses no DTS databases and never publishes learner content. */
@Testcontainers
class ReviewBridgePostgresTest {
    @Container static final PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:16-alpine");
    UUID actor=UUID.randomUUID();
    @AfterEach void clean(){SecurityContextHolder.clearContext();}
    void admin(UUID user,String... rights){
        var grants=java.util.stream.Stream.concat(java.util.stream.Stream.of("admin-portal:enter"),Arrays.stream(rights))
            .map(s->new SimpleGrantedAuthority("PERM_"+s)).toList();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user.toString(),null,grants));
    }
    record Fixture(JdbcTemplate db,TransactionTemplate tx,ReviewBridgeService bridge,RevisionService revisions){}
    Fixture fixture() throws Exception {
        String database="adm03review"+UUID.randomUUID().toString().replace("-","");
        try(var conn=DriverManager.getConnection(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
            var s=conn.createStatement()){s.execute("CREATE DATABASE "+database);}
        var ds=new DriverManagerDataSource(pg.getJdbcUrl().replace("/"+pg.getDatabaseName(),"/"+database),pg.getUsername(),pg.getPassword());
        var db=new JdbcTemplate(ds);
        // Existing V9, V10, V14 and V15 tables are supplied as baseline fixtures.
        db.execute("""
          CREATE TABLE admin_content_revisions (
             version_id UUID PRIMARY KEY, resource_type VARCHAR(64),resource_id VARCHAR(128),
             version_number BIGINT,revision BIGINT DEFAULT 1,status VARCHAR(16) DEFAULT 'DRAFT',
             change_impact VARCHAR(16),source_version_id UUID,title VARCHAR(200),
             description TEXT DEFAULT '',note TEXT DEFAULT '',validation_revision BIGINT,
             created_by UUID,created_at TIMESTAMPTZ DEFAULT clock_timestamp(),
             updated_by UUID,updated_at TIMESTAMPTZ DEFAULT clock_timestamp(),
             approved_by UUID,approved_at TIMESTAMPTZ,published_by UUID,published_at TIMESTAMPTZ,
             UNIQUE(resource_type,resource_id,version_number))
        """);
        db.execute("""
          CREATE TABLE admin_revision_audit (
            audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),actor_id UUID,action VARCHAR(32),
            resource_type VARCHAR(64),resource_id VARCHAR(128),version_id UUID,
            occurred_at TIMESTAMPTZ DEFAULT clock_timestamp(),reason VARCHAR(500),request_id VARCHAR(128),
            result VARCHAR(16))
        """);
        db.execute("""
          CREATE TABLE admin_theory_bank_drafts (
            draft_id UUID PRIMARY KEY,source_bank_version VARCHAR(128),target_bank_version VARCHAR(128),
            source_sha256 CHAR(64),status VARCHAR(16),revision BIGINT,validated_revision BIGINT,
            created_by UUID,created_at TIMESTAMPTZ DEFAULT clock_timestamp(),
            updated_by UUID,updated_at TIMESTAMPTZ DEFAULT clock_timestamp())
        """);
        db.execute("""
          CREATE TABLE admin_theory_bank_draft_questions (
            draft_id UUID,source_question_id INTEGER,payload JSONB,change_impact VARCHAR(16))
        """);
        db.execute("""
          CREATE TABLE admin_editor_drafts (
            draft_id UUID PRIMARY KEY,content_kind VARCHAR(32),source_id UUID,
            state VARCHAR(16),revision BIGINT,last_validated_revision BIGINT,
            draft_payload JSONB,source_payload JSONB,updated_by UUID,
            updated_at TIMESTAMPTZ DEFAULT clock_timestamp())
        """);
        db.execute("""
          CREATE TABLE admin_content_releases (
             release_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
             release_type VARCHAR(40),release_status VARCHAR(20),source_version_id UUID,
             source_revision BIGINT,resource_type VARCHAR(64),resource_id VARCHAR(128),
             activated_at TIMESTAMPTZ,published_at TIMESTAMPTZ,
             source_checksum VARCHAR(64),manifest_checksum VARCHAR(64))
        """);
        Flyway.configure().dataSource(ds).locations("classpath:db/migration")
            .baselineVersion("15").baselineOnMigrate(true).target("16")
            .validateOnMigrate(true).cleanDisabled(true).load().migrate();
        assertEquals(Long.valueOf(1),db.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='16' AND success",Long.class));
        var revisions=new RevisionService(db,new RevisionAccess());
        return new Fixture(db,new TransactionTemplate(new DataSourceTransactionManager(ds)),
            new ReviewBridgeService(db,revisions,new ReviewBridgeAccess(),
                new AdminContentReviewValidator(new ObjectMapper())),revisions);
    }
    @Test void approvedTheorySnapshotHasBindingAndReadyIsBlocked() throws Exception {
        Fixture f=fixture();UUID draftId=UUID.randomUUID();
        f.db.update("INSERT INTO admin_theory_bank_drafts(draft_id,target_bank_version,status,revision,validated_revision,updated_by) VALUES (?,'dts-2026-600-v2','DRAFT',5,5,?)",draftId,actor);
        f.db.update("""
           INSERT INTO admin_theory_bank_draft_questions(draft_id,source_question_id,payload,change_impact)
           SELECT ?,g,jsonb_build_object('sourceQuestionId',g,'chapterId',1,'questionText','Test content'),
                CASE WHEN g=1 THEN 'POLICY' ELSE 'NONE' END
             FROM generate_series(1,600) AS g
           """,draftId);
        admin(actor,"questions:read","questions:create","questions:update","questions:submit");
        var submitted=f.tx.execute(t->f.bridge.submit("OFFICIAL_BANK",draftId,new ReviewBridgeModel.Submit(5,"Edited 600 bank","Review","Changes verified")));
        assertEquals("IN_REVIEW",submitted.revisionStatus());
        assertTrue(submitted.sourceIntegrityVerified());
        assertFalse(submitted.canPublish());
        assertEquals(64,submitted.frozenSha256().length());
        assertEquals("IN_REVIEW",f.db.queryForObject("SELECT status FROM admin_theory_bank_drafts WHERE draft_id=?",String.class,draftId));
        assertThrows(Exception.class,()->f.db.update("UPDATE admin03_review_bindings SET source_revision=99 WHERE draft_id=?",draftId));
        assertThrows(Exception.class,()->f.db.update("UPDATE admin_theory_bank_drafts SET status='DRAFT' WHERE draft_id=?",draftId));
        assertThrows(Exception.class,()->f.db.update("INSERT INTO admin_theory_bank_draft_questions(draft_id,source_question_id,payload,change_impact) VALUES (?,601,'{}'::jsonb,'EDITORIAL')",draftId));
        assertThrows(Exception.class,()->f.db.update("DELETE FROM admin03_workflow_audit"));
        UUID reviewer=UUID.randomUUID();
        admin(reviewer,"questions:read","questions:approve");
        f.tx.execute(t->f.revisions.approve(submitted.revisionId(),new RevisionModel.ActionRequest(1,"Independent review")));
        var after=f.bridge.status("OFFICIAL_BANK",draftId);
        assertTrue(after.approvedMetadata());
        assertFalse(after.canPublish());
        f.db.update("INSERT INTO admin_content_releases(release_type,release_status,source_version_id,source_revision,resource_type,resource_id) "+
            "VALUES ('THEORY_QUESTION_BANK','CREATED',?,1,'questions','dts-2026-600-v2')",submitted.revisionId());
        assertThrows(Exception.class,()->f.db.update("UPDATE admin_content_releases SET release_status='READY'"));
        assertThrows(Exception.class,()->f.db.update("UPDATE admin_content_releases SET release_status='ACTIVE',activated_at=now()"));
        assertEquals(Long.valueOf(0),f.db.queryForObject("SELECT count(*) FROM admin_content_releases WHERE release_status='ACTIVE'",Long.class));
    }
    @Test void memoryTipEditorialReviewFreezesButCannotPublishWholeBank() throws Exception {
        Fixture f=fixture();UUID draft=UUID.randomUUID(),source=UUID.randomUUID();
        f.db.update("INSERT INTO admin_editor_drafts(draft_id,content_kind,source_id,state,revision,last_validated_revision,draft_payload,source_payload,updated_by) "+
            "VALUES (?,'MEMORY_TIP',?,'DRAFT',3,3,'{\"title\":\"Edited tip\",\"quickRule\":\"Rule\",\"explanation\":\"Explain\",\"sortOrder\":1}'::jsonb,'{\"title\":\"Original tip\"}'::jsonb,?)",
            draft,source,actor);
        admin(actor,"memory-tips:read","memory-tips:create","memory-tips:update","memory-tips:submit");
        var review=f.tx.execute(t->f.bridge.submit("MEMORY_TIP",draft,
            new ReviewBridgeModel.Submit(3,"Tip editorial review","Preserve source","Explain edit")));
        assertEquals(4L,review.frozenDraftRevision());
        assertFalse(review.canPublish());
        assertTrue(review.blockers().contains("FULL_12_TIP_BANK_MANIFEST_NOT_PREPARED"));
        assertEquals("IN_REVIEW",f.db.queryForObject("SELECT state FROM admin_editor_drafts WHERE draft_id=?",String.class,draft));
        assertThrows(Exception.class,()->f.db.update("INSERT INTO admin_content_releases(release_type,release_status,source_version_id,source_revision,resource_type,resource_id) "+
            "VALUES ('MEMORY_TIP_BANK','CREATED',?,1,'memory-tips',?)",review.revisionId(),source.toString()));
    }
    @Test void invalidEditorCannotSubmitEvenWhenG2ValidationRevisionMatches() throws Exception {
        Fixture f=fixture();UUID draft=UUID.randomUUID(),source=UUID.randomUUID();
        f.db.update("INSERT INTO admin_editor_drafts(draft_id,content_kind,source_id,state,revision,last_validated_revision,draft_payload,source_payload,updated_by) "+
            "VALUES (?,'MEMORY_TIP',?,'DRAFT',3,3,'{\"title\":\"Changed without mandatory fields\"}'::jsonb,'{\"title\":\"Old\"}'::jsonb,?)",
            draft,source,actor);
        admin(actor,"memory-tips:read","memory-tips:create","memory-tips:update","memory-tips:submit");
        assertThrows(Exception.class,()->f.tx.execute(t->f.bridge.submit("MEMORY_TIP",draft,
            new ReviewBridgeModel.Submit(3,"Invalid tip","","Should not pass"))));
        assertEquals("DRAFT",f.db.queryForObject("SELECT state FROM admin_editor_drafts WHERE draft_id=?",String.class,draft));
        assertEquals(Long.valueOf(0),f.db.queryForObject("SELECT count(*) FROM admin03_review_bindings",Long.class));
    }
    @Test void learnerDeniedBeforeDraftLookup() throws Exception {
        Fixture f=fixture();
        SecurityContextHolder.clearContext();
        assertThrows(Exception.class,()->f.bridge.submit("OFFICIAL_BANK",UUID.randomUUID(),
            new ReviewBridgeModel.Submit(1,"Title","Desc","Reason")));
        assertEquals(Long.valueOf(0),f.db.queryForObject("SELECT count(*) FROM admin_content_revisions",Long.class));
    }
    @Test void unboundTheoryAndIncompleteSignTipBankCannotRelease() throws Exception {
        Fixture f=fixture();UUID v=UUID.randomUUID();
        assertThrows(Exception.class,()->f.db.update("INSERT INTO admin_content_releases(release_type,release_status,source_version_id,source_revision,resource_type,resource_id) "+
            "VALUES ('THEORY_QUESTION_BANK','CREATED',?,1,'questions','fake-v2')",v));
        assertThrows(Exception.class,()->f.db.update("INSERT INTO admin_content_releases(release_type,release_status,source_version_id,source_revision,resource_type,resource_id) "+
            "VALUES ('TRAFFIC_SIGN_BANK','CREATED',?,1,'traffic-signs','v2')",v));
        assertThrows(Exception.class,()->f.db.update("INSERT INTO admin_content_releases(release_type,release_status,source_version_id,source_revision,resource_type,resource_id) "+
            "VALUES ('MEMORY_TIP_BANK','CREATED',?,1,'memory-tips','v2')",v));
    }
    @Test void staleOrUnvalidatedDraftIsRejectedWithoutRevision() throws Exception {
        Fixture f=fixture();UUID draft=UUID.randomUUID();
        f.db.update("INSERT INTO admin_theory_bank_drafts(draft_id,target_bank_version,status,revision,validated_revision,updated_by) VALUES (?,'v2','DRAFT',2,1,?)",draft,actor);
        f.db.update("INSERT INTO admin_theory_bank_draft_questions(draft_id,source_question_id,payload,change_impact) "+
            "SELECT ?,g,'{}'::jsonb,CASE WHEN g=1 THEN 'EDITORIAL' ELSE 'NONE' END FROM generate_series(1,600) g",draft);
        admin(actor,"questions:read","questions:create","questions:update","questions:submit");
        assertThrows(Exception.class,()->f.tx.execute(t->f.bridge.submit("OFFICIAL_BANK",draft,
            new ReviewBridgeModel.Submit(2,"Bank","","Reason"))));
        assertEquals(Long.valueOf(0),f.db.queryForObject("SELECT count(*) FROM admin_content_revisions",Long.class));
    }
}
