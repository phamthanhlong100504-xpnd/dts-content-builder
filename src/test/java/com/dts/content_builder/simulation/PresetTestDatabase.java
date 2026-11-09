package com.dts.content_builder.simulation;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.*;

record PresetTestDatabase(String name,String url,DriverManagerDataSource ds,JdbcTemplate jdbc,SimulationPresetRepository repository,SimulationBankRepository banks,boolean legacy) {
    static final List<String> BEFORE=List.of("V2__init_question_schema.sql","V3__init_chapter_schema.sql","V4__init_learning_program_schema.sql","V5__add_reference_content_tables.sql","V6__add_simulation_banks.sql","V7__add_simulation_guide.sql");
    static String resource(String name)throws Exception{try(var in=PresetTestDatabase.class.getResourceAsStream("/db/migration/"+name)){return new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8);}}
    static PresetTestDatabase create(PostgreSQLContainer<?> postgres,boolean legacy)throws Exception{
        String name="preset_"+UUID.randomUUID().toString().replace("-","");try(var c=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());var s=c.createStatement()){s.execute("CREATE DATABASE "+name);}
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name);var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());var jdbc=new JdbcTemplate(ds);var tx=new DataSourceTransactionManager(ds);var db=new PresetTestDatabase(name,url,ds,jdbc,new SimulationPresetRepository(jdbc,PresetFixtures.MAPPER,tx),new SimulationBankRepository(jdbc,PresetFixtures.MAPPER,tx),legacy);
        String bootstrap=Files.readString(Path.of("docs/sql/00__bootstrap_trigger_set_updated_at.sql"));
        if(legacy){
            jdbc.execute(resource(BEFORE.get(0)));jdbc.execute(bootstrap.substring(bootstrap.indexOf("CREATE OR REPLACE FUNCTION")));for(String n:BEFORE.subList(1,4))jdbc.execute(resource(n));
            var scope=db.scope(false);try{var flyway=db.scoped(scope,"7");flyway.baseline();flyway.migrate();}finally{delete(scope);}
        }else{db.flyway("2").migrate();jdbc.execute(bootstrap.substring(bootstrap.indexOf("CREATE OR REPLACE FUNCTION")));db.flyway("7").migrate();}
        jdbc.update("INSERT INTO questions(id,type,content,status) VALUES(?,'SINGLE_CHOICE','Card06 preservation fixture','DRAFT')",UUID.randomUUID());
        return db;
    }
    Path scope(boolean includeV8)throws Exception{var dir=Files.createTempDirectory("preset-scope-");for(String n:List.of(BEFORE.get(4),BEFORE.get(5)))Files.writeString(dir.resolve(n),resource(n));if(includeV8)Files.writeString(dir.resolve("V8__add_simulation_preset_versions.sql"),resource("V8__add_simulation_preset_versions.sql"));return dir;}
    static void delete(Path dir)throws Exception{try(var files=Files.list(dir)){for(Path p:files.toList())Files.delete(p);}Files.delete(dir);}
    Flyway scoped(Path dir,String target){return Flyway.configure().dataSource(ds).locations("filesystem:"+dir).target(target).baselineVersion("1").baselineOnMigrate(false).validateOnMigrate(true).cleanDisabled(true).load();}
    Flyway flyway(String target){return Flyway.configure().dataSource(ds).locations("classpath:db/migration").target(target).baselineOnMigrate(false).validateOnMigrate(true).cleanDisabled(true).load();}
    void migrate()throws Exception{if(legacy){var dir=scope(true);try{scoped(dir,"8").migrate();scoped(dir,"8").validate();}finally{delete(dir);}}else{flyway("8").migrate();flyway("8").validate();}}
    SimulationBankModel.Bank publishBank(String version){var snapshot=PresetFixtures.bank(version).snapshot();banks.insert(snapshot,PresetFixtures.ACTOR);return banks.publish(snapshot,PresetFixtures.ACTOR);}
    Map<String,List<String>> preserved(){var out=new TreeMap<String,List<String>>();for(String table:jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname='public' AND tablename NOT LIKE 'simulation_preset_%' ORDER BY tablename",String.class)){if(!table.matches("[a-z_]+"))throw new IllegalStateException("Fixture relation");out.put(table,jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class));}return out;}
}
