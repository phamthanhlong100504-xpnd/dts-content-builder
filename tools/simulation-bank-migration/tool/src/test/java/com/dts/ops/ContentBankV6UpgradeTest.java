package com.dts.ops;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class ContentBankV6UpgradeTest {
    @Container static final PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:16-alpine");
    record Db(String name,ContentBankV6Upgrade.ConnectionSource read,ContentBankV6Upgrade.ConnectionSource write,Path files) { }
    String resource(String name)throws Exception {
        try(var in=getClass().getResourceAsStream("/fixtures/"+name)){return new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
    }
    Db db(boolean baseline)throws Exception {
        String name="legacy_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DriverManager.getConnection(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());var s=c.createStatement()){s.execute("CREATE DATABASE "+name);}
        String url=pg.getJdbcUrl().replace("/"+pg.getDatabaseName(),"/"+name);
        var read=new ContentBankV6Upgrade.ConnectionSource(url,pg.getUsername(),pg.getPassword(),true);
        var write=new ContentBankV6Upgrade.ConnectionSource(url,pg.getUsername(),pg.getPassword(),false);
        try(var c=write.getConnection();var s=c.createStatement()) {
            s.execute(resource("V2__init_question_schema.sql"));
            s.execute("CREATE FUNCTION trigger_set_updated_at() RETURNS TRIGGER AS $$ BEGIN NEW.updated_at = CURRENT_TIMESTAMP; RETURN NEW; END; $$ LANGUAGE plpgsql");
            for(String n:List.of("V3__init_chapter_schema.sql","V4__init_learning_program_schema.sql","V5__add_reference_content_tables.sql"))s.execute(resource(n));
            try(var insert=c.prepareStatement("INSERT INTO questions(id,type,content,status) VALUES (?,'SINGLE_CHOICE','Existing theory row','DRAFT')")){insert.setObject(1,UUID.randomUUID());insert.executeUpdate();}
        }
        Path files=Files.createTempDirectory("v6-only-");Files.writeString(files.resolve(ContentBankV6Upgrade.SCRIPT),resource(ContentBankV6Upgrade.SCRIPT));
        if(baseline)Flyway.configure().dataSource(write).schemas("public").defaultSchema("public").locations("filesystem:"+files).baselineVersion("1").load().baseline();
        return new Db(name,read,write,files);
    }
    Map<String,Object> run(Db db,String mode)throws Exception{return ContentBankV6Upgrade.execute(mode,db.name(),db.files(),db.read(),db.write());}
    long count(Db db,String sql)throws Exception{try(var c=db.read().getConnection();var s=c.createStatement();var r=s.executeQuery(sql)){r.next();return r.getLong(1);}}
    @Test void checkIsReadOnlyAndDoesNotCreateNewSchemaOrHistory()throws Exception {
        Db d=db(true);var before=ContentBankV6Upgrade.inspect(d.read(),d.name());var result=run(d,"check");
        assertEquals(true,result.get("Passed"));assertEquals(false,result.get("Version6Recorded"));assertEquals(before,ContentBankV6Upgrade.inspect(d.read(),d.name()));
        try(var c=d.read().getConnection();var s=c.createStatement()){assertThrows(SQLException.class,()->s.execute("CREATE TABLE must_not_exist(id int)"));}
    }
    @Test void migrateAddsOnlyV6KeepsBaselineAndTheoryRowsAndSchema()throws Exception {
        Db d=db(true);var before=ContentBankV6Upgrade.inspect(d.read(),d.name());var result=run(d,"migrate");var after=ContentBankV6Upgrade.inspect(d.read(),d.name());
        assertEquals(true,result.get("Passed"));assertEquals(1,result.get("MigrationsExecuted"));assertEquals(true,result.get("TheoryRowsAndSchemaUnchanged"));
        assertEquals(before.legacy(),after.legacy());assertEquals(List.of("1","6"),after.history().stream().map(ContentBankV6Upgrade.History::version).toList());
        assertTrue(after.historyRows().containsAll(before.historyRows()));assertEquals(0,count(d,"SELECT count(*) FROM flyway_schema_history WHERE version IN ('2','3','4','5')"));
        assertEquals(3,count(d,"SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name IN ('simulation_banks','simulation_chapters','simulation_scenarios')"));
    }
    @Test void repeatedUpgradePreservesBankRowsAndHistory()throws Exception {
        Db d=db(true);run(d,"migrate");
        try(var c=d.write().getConnection();var s=c.prepareStatement("INSERT INTO simulation_banks(bank_version,manifest_sha256,snapshot,created_by) VALUES('fixture',?,'{}'::jsonb,?)")){s.setString(1,"a".repeat(64));s.setObject(2,UUID.randomUUID());s.executeUpdate();}
        var before=ContentBankV6Upgrade.inspect(d.read(),d.name());var again=run(d,"migrate");assertEquals(0,again.get("MigrationsExecuted"));assertEquals(before,ContentBankV6Upgrade.inspect(d.read(),d.name()));assertEquals(1,count(d,"SELECT count(*) FROM simulation_banks"));
    }
    @Test void wrongDatabaseNameRejectedBeforeChanges()throws Exception {
        Db d=db(true);assertThrows(IllegalStateException.class,()->ContentBankV6Upgrade.execute("migrate","different",d.files(),d.read(),d.write()));assertEquals(1,count(d,"SELECT count(*) FROM flyway_schema_history"));
    }
    @Test void missingBaselineRejectedWithoutCreatingHistory()throws Exception {
        Db d=db(false);assertThrows(IllegalStateException.class,()->run(d,"migrate"));try(var c=d.read().getConnection()){assertFalse(ContentBankV6Upgrade.exists(c,"flyway_schema_history"));}
    }
    @Test void partialUntrackedSchemaIsNotRepaired()throws Exception {
        Db d=db(true);try(var c=d.write().getConnection();var s=c.createStatement()){s.execute("CREATE TABLE simulation_banks(id int)");}
        assertThrows(IllegalStateException.class,()->run(d,"migrate"));assertEquals(1,count(d,"SELECT count(*) FROM flyway_schema_history"));
    }
    @Test void unexpectedAdditionalHistoryRejected()throws Exception {
        Db d=db(true);try(var c=d.write().getConnection();var s=c.createStatement()) {s.execute("INSERT INTO flyway_schema_history(installed_rank,version,description,type,script,checksum,installed_by,execution_time,success) VALUES(2,'5','Unexpected','BASELINE','fixture',NULL,current_user,0,true)");}
        assertThrows(IllegalStateException.class,()->run(d,"migrate"));try(var c=d.read().getConnection()){assertFalse(ContentBankV6Upgrade.exists(c,"simulation_banks"));}
    }
    @Test void alteredOrExtraMigrationFileRejectedBeforeExecution()throws Exception {
        Db d=db(true);Path v6=d.files().resolve(ContentBankV6Upgrade.SCRIPT);String sql=Files.readString(v6);Files.writeString(v6,sql+"\n-- edit\n");
        assertThrows(IllegalStateException.class,()->run(d,"migrate"));Files.writeString(v6,sql);Files.writeString(d.files().resolve("V2__must_not_execute.sql"),"DROP TABLE questions");
        assertThrows(IllegalStateException.class,()->run(d,"migrate"));assertEquals(1,count(d,"SELECT count(*) FROM questions"));
    }
    @Test void failedDdlRollsBackNewTablesAndFlywayHistory()throws Exception {
        Db d=db(true);
        try(var c=d.write().getConnection();var s=c.createStatement()) {
            s.execute("CREATE FUNCTION fixture_fail_ddl() RETURNS event_trigger LANGUAGE plpgsql AS $$ BEGIN IF to_regclass('public.simulation_chapters') IS NOT NULL THEN RAISE EXCEPTION 'fixture failure'; END IF; END $$");
            s.execute("CREATE EVENT TRIGGER fixture_fail_upgrade ON ddl_command_end EXECUTE FUNCTION fixture_fail_ddl()");
        }
        var before=ContentBankV6Upgrade.inspect(d.read(),d.name());assertThrows(RuntimeException.class,()->run(d,"migrate"));
        assertEquals(before,ContentBankV6Upgrade.inspect(d.read(),d.name()));assertEquals(1,count(d,"SELECT count(*) FROM flyway_schema_history"));
    }
    @Test void concurrentUpgradesRecordV6ExactlyOnce()throws Exception {
        Db d=db(true);var pool=Executors.newFixedThreadPool(2);var go=new CountDownLatch(1);
        try {var a=pool.submit(()->{go.await();return run(d,"migrate");});var b=pool.submit(()->{go.await();return run(d,"migrate");});go.countDown();assertEquals(true,a.get(60,TimeUnit.SECONDS).get("Passed"));assertEquals(true,b.get(60,TimeUnit.SECONDS).get("Passed"));}
        finally{pool.shutdownNow();}
        assertEquals(1,count(d,"SELECT count(*) FROM flyway_schema_history WHERE version='6'"));
    }
}
