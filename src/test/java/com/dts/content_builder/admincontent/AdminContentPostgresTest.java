package com.dts.content_builder.admincontent;

import java.sql.DriverManager;
import java.util.Arrays;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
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

@Testcontainers
class AdminContentPostgresTest {
 @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
 final UUID actor=UUID.randomUUID();
 final ObjectMapper mapper=new ObjectMapper();
 @AfterEach void clear(){SecurityContextHolder.clearContext();}
 void admin(String... rights){
   var grants=java.util.stream.Stream.concat(java.util.stream.Stream.of("admin-portal:enter"),Arrays.stream(rights))
      .map(x->new SimpleGrantedAuthority("PERM_"+x)).toList();
   SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor.toString(),null,grants));
 }
 record Fixture(JdbcTemplate db,TransactionTemplate tx,AdminContentService service){}
 Fixture fixture() throws Exception {
   String name="adm03_editor_"+UUID.randomUUID().toString().replace("-","");
   try(var conn=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());
       var stmt=conn.createStatement()){stmt.execute("CREATE DATABASE "+name);}
   var ds=new DriverManagerDataSource(postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name),
       postgres.getUsername(),postgres.getPassword());
   var db=new JdbcTemplate(ds);
   // Real Flyway V15 on a nonempty isolated baseline V14, never development DB.
   db.execute("CREATE TABLE questions(id UUID PRIMARY KEY,type VARCHAR(50),content TEXT,explanations JSONB,media_file_ids JSONB,metadata JSONB,status VARCHAR(50),deleted_at TIMESTAMP)");
   db.execute("CREATE TABLE question_options(id UUID PRIMARY KEY,question_id UUID,content TEXT,sort_order INTEGER,is_correct BOOLEAN,status VARCHAR(50),deleted_at TIMESTAMP)");
   db.execute("CREATE TABLE chapters(id UUID PRIMARY KEY,title TEXT,status VARCHAR(30),metadata JSONB,deleted_at TIMESTAMP)");
   db.execute("CREATE TABLE question_blocks(id UUID PRIMARY KEY,chapter_id UUID,question_id UUID,parent_id UUID,sort_order INT,title TEXT,status VARCHAR(30),deleted_at TIMESTAMP)");
   db.execute("CREATE TABLE learning_programs(id UUID PRIMARY KEY,title TEXT,code TEXT,description TEXT,status VARCHAR(30),metadata JSONB,deleted_at TIMESTAMP)");
   db.execute("CREATE TABLE chapter_blocks(id UUID PRIMARY KEY,learning_program_id UUID,chapter_id UUID,parent_id UUID,sort_order INT,title TEXT,status VARCHAR(30),deleted_at TIMESTAMP)");
   db.execute("CREATE TABLE traffic_signs(id UUID PRIMARY KEY,source_id INT,content_version TEXT,code TEXT,name TEXT,category TEXT,category_name TEXT,meaning TEXT,quick_tip TEXT,image_filename TEXT,media_file_id UUID,applicable_licenses JSONB,status VARCHAR(30),deleted_at TIMESTAMP)");
   db.execute("CREATE TABLE memory_tips(id UUID PRIMARY KEY,source_id INT,content_version TEXT,sort_order INT,title TEXT,quick_rule TEXT,explanation TEXT,status VARCHAR(30),deleted_at TIMESTAMP)");
   Flyway.configure().dataSource(ds).locations("classpath:db/migration").baselineVersion("14")
       .baselineOnMigrate(true).target("15").cleanDisabled(true).validateOnMigrate(true).load().migrate();
   assertEquals(Long.valueOf(1),db.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='15' AND success",Long.class));
   return new Fixture(db,new TransactionTemplate(new DataSourceTransactionManager(ds)),new AdminContentService(db,mapper,new AdminContentAccess()));
 }
 @Test void publishedSignCanBeClonedEditedValidatedWithoutChangingLearnerTable() throws Exception {
   var f=fixture();UUID id=UUID.randomUUID();
   f.db.update("INSERT INTO traffic_signs(id,source_id,content_version,code,name,category,category_name,meaning,quick_tip,image_filename,media_file_id,applicable_licenses,status) VALUES (?,1,'dts-traffic-signs-v1','P.101','Old','cam','Bien cam','Meaning','Tip','P101.webp',?, '[\"B\"]'::jsonb,'PUBLISHED')",id,UUID.randomUUID());
   admin("traffic-signs:read","traffic-signs:create","traffic-signs:update");
   var draft=f.tx.execute(t->f.service.cloneDraft("TRAFFIC_SIGN",id,new AdminContentModel.Clone("dts-traffic-signs-v2")));
   assertEquals(1,draft.revision());
   var edit=mapper.readTree("{\"name\":\"Changed\"}");
   var stale=mapper.readTree("{\"name\":\"Too old\"}");
   var next=f.tx.execute(t->f.service.patch("TRAFFIC_SIGN",draft.draftId(),
       new AdminContentModel.Patch(1,edit,"Corrected spelling")));
   assertEquals(2,next.revision());assertEquals("Changed",next.payload().path("name").asText());
   assertEquals("Old",f.db.queryForObject("SELECT name FROM traffic_signs WHERE id=?",String.class,id));
   assertThrows(AdminContentException.class,()->f.tx.execute(t->f.service.patch("TRAFFIC_SIGN",draft.draftId(),
       new AdminContentModel.Patch(1,stale,"Stale"))));
   var validation=f.tx.execute(t->f.service.validate("TRAFFIC_SIGN",draft.draftId(),new AdminContentModel.Validate(2)));
   assertTrue(validation.structurallyValid());assertFalse(validation.canPublish());
   assertThrows(Exception.class,()->f.db.update("UPDATE traffic_signs SET name='tamper' WHERE id=?",id));
   assertThrows(Exception.class,()->f.db.update("DELETE FROM admin_editor_audit WHERE draft_id=?",draft.draftId()));
   assertEquals(3,f.service.audit("TRAFFIC_SIGN",draft.draftId()).size());
 }
 @Test void signTipAndChapterPublishedRelationshipsAreImmutable() throws Exception {
   var f=fixture();UUID tip=UUID.randomUUID(),ch=UUID.randomUUID(),block=UUID.randomUUID();
   f.db.update("INSERT INTO memory_tips(id,source_id,content_version,sort_order,title,quick_rule,explanation,status) VALUES (?,1,'dts-2026-600-v1',1,'T','R','E','PUBLISHED')",tip);
   f.db.update("INSERT INTO chapters(id,title,status,metadata) VALUES (?,'Published chapter','PUBLISHED','{}'::jsonb)",ch);
   assertThrows(Exception.class,()->f.db.update("UPDATE memory_tips SET sort_order=2 WHERE id=?",tip));
   assertThrows(Exception.class,()->f.db.update("INSERT INTO question_blocks(id,chapter_id,sort_order,title,status) VALUES (?, ?, 1,'Block','PUBLISHED')",block,ch));
   assertThrows(Exception.class,()->f.db.update("DELETE FROM chapters WHERE id=?",ch));
 }
 @Test void onlyCustomQuestionsCanEnterGenericEditor() throws Exception {
   var f=fixture();UUID official=UUID.randomUUID(),custom=UUID.randomUUID();
   f.db.update("INSERT INTO questions(id,type,content,metadata,status) VALUES (?,'SINGLE_CHOICE','Official','{\"bankVersion\":\"dts-2026-600-v1\"}'::jsonb,'PUBLISHED')",official);
   f.db.update("INSERT INTO questions(id,type,content,metadata,status) VALUES (?,'SINGLE_CHOICE','Custom','{}'::jsonb,'DRAFT')",custom);
   admin("questions:read","questions:create");
   assertThrows(AdminContentException.class,()->f.service.source("CUSTOM_QUESTION",official));
   assertEquals(custom,f.service.source("CUSTOM_QUESTION",custom).id());
   var draft=f.tx.execute(t->f.service.cloneDraft("CUSTOM_QUESTION",custom,new AdminContentModel.Clone("custom-v2")));
   assertTrue(draft.draftId()!=null);
 }
}
