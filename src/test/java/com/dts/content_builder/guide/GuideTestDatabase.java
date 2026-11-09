package com.dts.content_builder.guide;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.*;

record GuideTestDatabase(String name,String url,DriverManagerDataSource ds,JdbcTemplate jdbc,GuideRepository repository) {
    static final ObjectMapper MAPPER=new ObjectMapper();
    static final List<String> OLD_SCRIPTS=List.of("V2__init_question_schema.sql","V3__init_chapter_schema.sql","V4__init_learning_program_schema.sql","V5__add_reference_content_tables.sql","V6__add_simulation_banks.sql");
    static String resource(String name)throws Exception {try(var in=GuideTestDatabase.class.getResourceAsStream("/db/migration/"+name)){return new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8);}}
    static GuideTestDatabase create(PostgreSQLContainer<?> postgres,boolean legacy)throws Exception {
        String name="guide_"+UUID.randomUUID().toString().replace("-","");try(var c=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());var s=c.createStatement()){s.execute("CREATE DATABASE "+name);}
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name);var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());var jdbc=new JdbcTemplate(ds);var db=new GuideTestDatabase(name,url,ds,jdbc,new GuideRepository(jdbc,MAPPER,new DataSourceTransactionManager(ds)));
        String bootstrap=Files.readString(Path.of("docs/sql/00__bootstrap_trigger_set_updated_at.sql"));
        if(legacy) {
            jdbc.execute(resource(OLD_SCRIPTS.get(0)));jdbc.execute(bootstrap.substring(bootstrap.indexOf("CREATE OR REPLACE FUNCTION")));
            for(String script:OLD_SCRIPTS.subList(1,4))jdbc.execute(resource(script));
            var dir=Files.createTempDirectory("guide-test-v6-");Files.writeString(dir.resolve(OLD_SCRIPTS.get(4)),resource(OLD_SCRIPTS.get(4)));
            try {var flyway=Flyway.configure().dataSource(ds).locations("filesystem:"+dir).baselineVersion("1").baselineOnMigrate(false).target("6").cleanDisabled(true).load();flyway.baseline();flyway.migrate();}
            finally {Files.deleteIfExists(dir.resolve(OLD_SCRIPTS.get(4)));Files.deleteIfExists(dir);}
        } else {db.flyway("2").migrate();jdbc.execute(bootstrap.substring(bootstrap.indexOf("CREATE OR REPLACE FUNCTION")));db.flyway("6").migrate();}
        jdbc.update("INSERT INTO questions(id,type,content,status) VALUES (?,'SINGLE_CHOICE','Card04 theory preservation fixture','DRAFT')",UUID.randomUUID());
        return db;
    }
    Flyway flyway(String target) {return Flyway.configure().dataSource(ds).locations("classpath:db/migration").target(target).baselineOnMigrate(false).validateOnMigrate(true).cleanDisabled(true).load();}
    void guide()throws Exception {jdbc.execute(resource("V7__add_simulation_guide.sql"));}
    Map<String,List<String>> preserved() {var result=new TreeMap<String,List<String>>();for(String table:jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname='public' AND tablename NOT LIKE 'simulation_guide_%' ORDER BY tablename",String.class)){if(!table.matches("[a-z_]+"))throw new IllegalStateException("Fixture table");result.put(table,jdbc.queryForList("SELECT to_jsonb(t)::text FROM "+table+" t ORDER BY to_jsonb(t)::text",String.class));}return result;}
}
