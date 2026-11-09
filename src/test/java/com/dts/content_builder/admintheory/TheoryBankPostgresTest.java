package com.dts.content_builder.admintheory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.List;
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

/** Real V14 migrations in isolated PostgreSQL; NO connection to DTS development databases. */
@Testcontainers
class TheoryBankPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    final ObjectMapper mapper=new ObjectMapper();
    final UUID actor=UUID.randomUUID();
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void admin(String... rights){
        var grants=java.util.stream.Stream.concat(java.util.stream.Stream.of("admin-portal:enter"),
            Arrays.stream(rights)).map(x->new SimpleGrantedAuthority("PERM_"+x)).toList();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(),null,grants));
    }
    private record Fixture(JdbcTemplate db,TransactionTemplate tx,TheoryBankService service) {}
    Fixture fixture(boolean seeded) throws Exception {
        String name="adm03_theory_"+UUID.randomUUID().toString().replace("-","");
        try(var conn=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
            var stmt=conn.createStatement()){stmt.execute("CREATE DATABASE "+name);}
        var ds=new DriverManagerDataSource(postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name),
            postgres.getUsername(),postgres.getPassword());
        JdbcTemplate db=new JdbcTemplate(ds);
        // Nonempty schema required for Flyway baseline; exactly the legacy columns used by this read-only source.
        db.execute("""
            CREATE TABLE questions(id UUID PRIMARY KEY,content TEXT NOT NULL,type VARCHAR(50) NOT NULL,
               explanations JSONB, media_file_ids JSONB,metadata JSONB,status VARCHAR(50) NOT NULL,
               deleted_at TIMESTAMP)
            """);
        db.execute("""
            CREATE TABLE question_options(id UUID PRIMARY KEY,question_id UUID NOT NULL REFERENCES questions(id),
               content TEXT NOT NULL,sort_order INTEGER,is_correct BOOLEAN NOT NULL,
               status VARCHAR(50) NOT NULL,deleted_at TIMESTAMP)
            """);
        db.execute("CREATE TABLE admin_active_content_releases(release_type VARCHAR(40) PRIMARY KEY)");
        Fixture f=new Fixture(db,new TransactionTemplate(new DataSourceTransactionManager(ds)),
            new TheoryBankService(db,mapper,new TheoryBankAccess()));
        if(seeded)seed(f);
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").baselineVersion("13")
            .baselineOnMigrate(true).target("14").cleanDisabled(true).validateOnMigrate(true).load().migrate();
        assertEquals(Long.valueOf(1),db.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='14' AND success",Long.class));
        return f;
    }
    void seed(Fixture f) throws Exception {
        String[] license={"A1","A","B1","B","C1","C","D1","D2","D","BE","C1E","CE","D1E","D2E","DE"};
        int[] limits={0,180,205,263,300,485,600};
        for(int n=1;n<=600;n++){
            int chapter=1;while(n>limits[chapter])chapter++;
            ObjectNode metadata=mapper.createObjectNode();metadata.put("bankVersion",TheoryBankRules.V1);
            metadata.put("sourceQuestionId",n);metadata.put("chapterId",chapter);
            metadata.put("isCritical",n<=60);
            var a=metadata.putArray("applicableLicenses");var c=metadata.putArray("criticalLicenses");
            for(String l:license){
                boolean applies=!(l.equals("A1")||l.equals("A"))||n<=250;
                if(l.equals("B1"))applies=n<=300;
                if(applies)a.add(l);
                boolean isCritical=n<=60 && (!(l.equals("A1")||l.equals("A"))||n<=20);
                if(l.equals("B1"))isCritical=n<=30;
                if(isCritical)c.add(l);
            }
            UUID question=UUID.randomUUID();
            String media=n<=318?"[\""+UUID.randomUUID()+"\"]":"[]";
            f.db().update("""
                INSERT INTO questions(id,content,type,explanations,media_file_ids,metadata,status)
                VALUES (?,'Question ' || ?,'SINGLE_CHOICE','{"text":"explanation"}'::jsonb,
                        ?::jsonb,?::jsonb,'PUBLISHED')
                """,question,n,media,metadata.toString());
            for(int opt=0;opt<3;opt++)f.db().update("""
                INSERT INTO question_options(id,question_id,content,sort_order,is_correct,status)
                VALUES (?,?,?, ?, ?,'PUBLISHED')
                """,UUID.randomUUID(),question,"Option "+opt,opt,opt==1);
        }
    }
    @Test void completeV1CanBeClonedEditedValidatedWithoutMutatingLearnerBank() throws Exception {
        Fixture f=fixture(true);
        admin("questions:read","questions:create","questions:update");
        long publishedBefore=f.db().queryForObject("SELECT count(*) FROM questions WHERE status='PUBLISHED'",Long.class);
        var draft=f.tx().execute(t->f.service().cloneDraft(TheoryBankRules.V1,
            new TheoryBankModel.CreateDraft(TheoryBankRules.V1,"dts-2026-600-v2")));
        assertEquals(1,draft.revision());
        assertEquals(Long.valueOf(600),f.db().queryForObject("SELECT count(*) FROM admin_theory_bank_draft_questions WHERE draft_id=?",Long.class,draft.draftId()));
        assertEquals(600L,publishedBefore);
        assertEquals(600L,f.service().list("dts-2026-600-v2",null,null,null,null,null,0,100).totalElements());
        var current=f.service().detail("dts-2026-600-v2",1);
        ObjectNode changes=mapper.createObjectNode();changes.put("questionText","Updated draft question");
        var updated=f.tx().execute(t->f.service().patch(draft.draftId(),1,new TheoryBankModel.EditQuestion(1,changes)));
        assertEquals(2,updated.bankRevision());assertEquals(2,updated.rowRevision());
        assertEquals("Updated draft question",updated.payload().path("questionText").asText());
        assertEquals("Question 1",f.service().detail(TheoryBankRules.V1,1).payload().path("questionText").asText());
        assertThrows(TheoryBankException.class,()->f.tx().execute(t->f.service().patch(draft.draftId(),1,
            new TheoryBankModel.EditQuestion(1,changes))));
        assertEquals(1,f.service().changes(draft.draftId()).size());
        var valid=f.tx().execute(t->f.service().validate(draft.draftId(),new TheoryBankModel.CheckRequest(2)));
        assertTrue(valid.structurallyValid(),()->String.valueOf(valid.errors()));
        assertFalse(valid.canPublish());
        assertThrows(Exception.class,()->f.db().update("UPDATE questions SET content='tamper' WHERE status='PUBLISHED'"));
        assertThrows(Exception.class,()->f.db().update("DELETE FROM admin_theory_bank_draft_questions WHERE draft_id=?",draft.draftId()));
        assertThrows(Exception.class,()->f.db().update("DELETE FROM admin_theory_bank_draft_audit WHERE draft_id=?",draft.draftId()));
        assertEquals(Long.valueOf(publishedBefore),f.db().queryForObject("SELECT count(*) FROM questions WHERE status='PUBLISHED'",Long.class));
        assertEquals(Long.valueOf(0),f.db().queryForObject("SELECT count(*) FROM admin_active_content_releases",Long.class));
    }
    @Test void invalidOfficialSourceIsNotCloned() throws Exception {
        Fixture f=fixture(false);admin("questions:create");
        assertThrows(TheoryBankException.class,()->f.tx().execute(t->f.service().cloneDraft(TheoryBankRules.V1,
            new TheoryBankModel.CreateDraft(TheoryBankRules.V1,"dts-2026-600-v2"))));
        assertEquals(Long.valueOf(0),f.db().queryForObject("SELECT count(*) FROM admin_theory_bank_drafts",Long.class));
    }
}
