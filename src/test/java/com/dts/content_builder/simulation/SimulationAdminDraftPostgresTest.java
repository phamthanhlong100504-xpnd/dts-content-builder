package com.dts.content_builder.simulation;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.dao.DataAccessException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class SimulationAdminDraftPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    private JdbcTemplate setup() throws Exception {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        for(String name:java.util.List.of("V6__add_simulation_banks.sql","V8__add_simulation_preset_versions.sql","V17__simulation_admin_content_drafts.sql")) {
            try(var in=getClass().getResourceAsStream("/db/migration/"+name)) {
                assertNotNull(in,name);jdbc.execute(new String(in.readAllBytes(),StandardCharsets.UTF_8));
            }
        }
        return jdbc;
    }
    @Test void migrationAddsSeparateDraftWorkspaceWithoutChangingPublishedTables() throws Exception {
        var jdbc=setup();
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM simulation_banks",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM simulation_preset_versions",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM admin_simulation_bank_drafts",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM admin_simulation_preset_drafts",Long.class));
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO admin_simulation_draft_audit(draft_id,draft_type,actor_id,action,revision,snapshot_sha256) VALUES(?,'BANK',?,'CREATE',1,?)",
            id,UUID.randomUUID(),"a".repeat(64));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM admin_simulation_draft_audit",Long.class));
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE admin_simulation_draft_audit SET action='UPDATE' WHERE draft_id=?",id));
        assertThrows(DataAccessException.class,()->jdbc.update("DELETE FROM admin_simulation_draft_audit WHERE draft_id=?",id));
    }
}
