package com.dts.content_builder.simulation;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.dao.DataAccessException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.sql.DriverManager;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
@Testcontainers
class SimulationBankPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    final ObjectMapper mapper=new ObjectMapper();final SimulationSourceCatalog catalog=new SimulationSourceCatalog(mapper);final UUID actor=UUID.randomUUID();
    record Database(String url,JdbcTemplate jdbc,SimulationBankRepository repository) {
        Flyway flyway(String target) { return Flyway.configure().dataSource(url,postgres.getUsername(),postgres.getPassword()).locations("classpath:db/migration").target(target).baselineOnMigrate(false).validateOnMigrate(true).cleanDisabled(true).load(); }
    }
    Database database(boolean upgrade)throws Exception {
        String name="simulation_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());var st=c.createStatement()) { st.execute("CREATE DATABASE "+name); }
        String url=postgres.getJdbcUrl().replace("/"+postgres.getDatabaseName(),"/"+name);var ds=new DriverManagerDataSource(url,postgres.getUsername(),postgres.getPassword());var jdbc=new JdbcTemplate(ds);
        Database d=new Database(url,jdbc,new SimulationBankRepository(jdbc,mapper,new DataSourceTransactionManager(ds)));
        if(upgrade) {
            d.flyway("2").migrate();
            // Use the existing bootstrap function before legacy V3, in this new isolated test database only.
            String bootstrap=Files.readString(Path.of("docs/sql/00__bootstrap_trigger_set_updated_at.sql"));jdbc.execute(bootstrap.substring(bootstrap.indexOf("CREATE OR REPLACE FUNCTION")));d.flyway("5").migrate();
        } else { try(var in=getClass().getResourceAsStream("/db/migration/V6__add_simulation_banks.sql")) { jdbc.execute(new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)); } }
        return d;
    }
    Snapshot snapshot(String version) { return catalog.snapshot(SimulationSourceCatalogTest.request(version)); }
    @Test void isolatedMigrationAndImportCreateSixChaptersAnd120Scenarios()throws Exception {
        var d=database(false);var b=d.repository().insert(snapshot("first"),actor);assertEquals("DRAFT",b.status());assertFalse(b.current());
        assertEquals(6L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_chapters",Long.class));assertEquals(120L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_scenarios",Long.class));assertTrue(d.repository().current().isEmpty());
    }
    @Test void upgradeV5PreservesTheoryRowsAndOldFlywayHistory()throws Exception {
        var d=database(true);d.jdbc().update("INSERT INTO questions(id,type,content,status) VALUES (?,'SINGLE_CHOICE','Theory fixture','DRAFT')",UUID.randomUUID());
        var rows=d.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q ORDER BY id",String.class);var history=d.jdbc().queryForList("SELECT version || ':' || checksum FROM flyway_schema_history ORDER BY installed_rank",String.class);
        d.flyway("6").migrate();d.flyway("6").validate();var b=d.repository().insert(snapshot("upgrade"),actor);d.repository().publish(b.snapshot(),actor);
        assertEquals(rows,d.jdbc().queryForList("SELECT to_jsonb(q)::text FROM questions q ORDER BY id",String.class));assertTrue(d.jdbc().queryForList("SELECT version || ':' || checksum FROM flyway_schema_history ORDER BY installed_rank",String.class).containsAll(history));
        assertEquals(1L,d.jdbc().queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version='6' AND success",Long.class));d.flyway("6").migrate();assertEquals(120L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_scenarios",Long.class));
    }
    @Test void importIdempotencyAndConflict()throws Exception {
        var d=database(false);var s=snapshot("same");var first=d.repository().insert(s,actor);assertEquals(first,d.repository().insert(s,UUID.randomUUID()));
        assertEquals(409,assertThrows(SimulationBankException.class,() -> d.repository().insert(snapshot("same"),actor)).status());assertEquals(1L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_banks",Long.class));
    }
    @Test void childFailureRollsBackEntireImport()throws Exception {
        var d=database(false);var s=snapshot("invalid");var rows=new ArrayList<>(s.scenarios());rows.add(rows.get(0));var invalid=new Snapshot(s.bankVersion(),s.contentVersion(),s.assetVersion(),s.scoringVersion(),s.sourceSha256(),s.assetManifestSha256(),s.manifestSha256(),s.chapters(),rows);
        assertThrows(DataAccessException.class,() -> d.repository().insert(invalid,actor));assertEquals(0L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_banks",Long.class));assertEquals(0L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_scenarios",Long.class));
    }
    @Test void publicationImmutableAndIdempotentWithoutReactivation()throws Exception {
        var d=database(false);var one=snapshot("one");var two=snapshot("two");d.repository().insert(one,actor);d.repository().insert(two,actor);assertTrue(d.repository().publish(one,actor).current());d.repository().publish(two,actor);
        assertFalse(d.repository().publish(one,actor).current());assertEquals("two",d.repository().current().orElseThrow().snapshot().bankVersion());
        for(String sql:List.of("UPDATE simulation_scenarios SET duration_ms=1 WHERE bank_version='one'","UPDATE simulation_banks SET snapshot='{}'::jsonb WHERE bank_version='one'","DELETE FROM simulation_chapters WHERE bank_version='one'","DELETE FROM simulation_banks WHERE bank_version='one'")) assertThrows(DataAccessException.class,() -> d.jdbc().update(sql));
    }
    @Test void incompletePublicationKeepsPreviousCurrentBank()throws Exception {
        var d=database(false);var one=snapshot("one");var two=snapshot("two");d.repository().insert(one,actor);d.repository().publish(one,actor);d.repository().insert(two,actor);d.jdbc().update("DELETE FROM simulation_scenarios WHERE bank_version='two' AND scenario_number=1");
        assertThrows(DataAccessException.class,() -> d.repository().publish(two,actor));assertEquals("one",d.repository().current().orElseThrow().snapshot().bankVersion());assertEquals("DRAFT",d.repository().find("two").orElseThrow().status());
    }
    @Test void editsPresentationWithoutChangingPublishedScoringData() throws Exception {
        var database = database(false);
        try (var sql = getClass().getResourceAsStream("/db/migration/V23__simulation_display_names.sql")) {
            database.jdbc().execute(new String(Objects.requireNonNull(sql).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        var repository = database.repository();
        var snapshot = snapshot("renames");
        var original = snapshot.scenarios().getFirst();
        repository.insert(snapshot, actor);
        repository.publish(snapshot, actor);
        try (var sql = getClass().getResourceAsStream("/db/migration/V24__inline_simulation_display_names.sql")) {
            database.jdbc().execute(new String(Objects.requireNonNull(sql).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        assertNull(database.jdbc().queryForObject("SELECT to_regclass('public.simulation_chapter_display_names')", String.class));
        assertNull(database.jdbc().queryForObject("SELECT to_regclass('public.simulation_scenario_display_names')", String.class));
        var service = new SimulationAdminReadService(repository, null);
        var request = new SimulationAdminReadService.RenameRequest("  Người sang đường  ", snapshot.bankVersion());
        try {
            authenticate("PERM_simulation-scenarios:read");
            assertThrows(AccessDeniedException.class, () -> service.renameScenario(original.scenarioId(), request));
            assertThrows(AccessDeniedException.class, () -> service.renameChapter(original.chapterId(), request));
            authenticate("PERM_simulation-scenarios:read", "PERM_simulation-scenarios:update");
            assertEquals(400, assertThrows(SimulationBankException.class, () -> service.renameChapter(
                    original.chapterId(), new SimulationAdminReadService.RenameRequest(" ", null))).status());
            assertEquals("Người sang đường", service.renameScenario(original.scenarioId(), request).name());
            service.renameChapter(original.chapterId(), new SimulationAdminReadService.RenameRequest("Tên chương mới", null));
            var item = service.scenarios(null, original.chapterId(), "Người sang đường", null, 0, 20).getContent().getFirst();
            assertEquals(original.scenarioId(), item.scenarioId());
            assertEquals("Tên chương mới", item.chapterName());
            assertEquals(original.durationMs(), item.durationMs());
            assertEquals(original.scoringTimeline(), item.scoringTimeline());
            assertEquals("Tên chương mới", service.chapters(null).getFirst().name());
            assertEquals(snapshot, repository.current().orElseThrow().snapshot());
            var published = new SimulationBankService(null, repository, null).publishedWithDisplayNames(null);
            assertEquals(snapshot, published.snapshot());
            assertEquals("Người sang đường", published.displayNames().scenarios().get(original.scenarioId()));
            var successor = snapshot("successor");
            repository.insert(successor, actor);
            repository.publish(successor, actor);
            assertEquals(409, assertThrows(SimulationBankException.class,
                    () -> service.renameScenario(original.scenarioId(), request)).status());
            assertEquals("Người sang đường", service.scenario(original.scenarioId(), snapshot.bankVersion()).title());
            assertEquals(original.title(), service.scenario(original.scenarioId(), null).title());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
    private void authenticate(String... permissions) {
        var authorities = new ArrayList<SimpleGrantedAuthority>();
        authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
        for (String permission : permissions) authorities.add(new SimpleGrantedAuthority(permission));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor.toString(), "", authorities));
    }
    @Test void concurrentPublicationHasOneCompleteCurrentBank()throws Exception {
        var d=database(false);var one=snapshot("one");var two=snapshot("two");d.repository().insert(one,actor);d.repository().insert(two,actor);var pool=Executors.newFixedThreadPool(2);var go=new CountDownLatch(1);
        try { var a=pool.submit(() -> { go.await();return d.repository().publish(one,actor); });var b=pool.submit(() -> { go.await();return d.repository().publish(two,actor); });go.countDown();a.get(30,TimeUnit.SECONDS);b.get(30,TimeUnit.SECONDS); }
        finally { pool.shutdownNow(); }
        assertEquals(1L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_banks WHERE is_current",Long.class));assertEquals(2L,d.jdbc().queryForObject("SELECT count(*) FROM simulation_banks WHERE status='PUBLISHED'",Long.class));assertEquals(120,d.repository().current().orElseThrow().snapshot().scenarios().size());
    }
}
