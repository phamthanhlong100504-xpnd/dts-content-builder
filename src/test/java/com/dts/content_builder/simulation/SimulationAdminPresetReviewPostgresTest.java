package com.dts.content_builder.simulation;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated PostgreSQL V18 receipt constraints; no user learning/session rows or local migrations. */
@Testcontainers
class SimulationAdminPresetReviewPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    private JdbcTemplate db()throws Exception{
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword()));
        for(String migration:new String[]{"V6__add_simulation_banks.sql","V8__add_simulation_preset_versions.sql",
            "V17__simulation_admin_content_drafts.sql"}){
            try(var in=getClass().getResourceAsStream("/db/migration/"+migration)){
                assertNotNull(in,migration);jdbc.execute(new String(in.readAllBytes(),StandardCharsets.UTF_8));
            }
        }
        // Isolated stub: BE02 release ledger already exists in the real V17 schema.
        jdbc.execute("CREATE TABLE admin_content_releases(release_id UUID PRIMARY KEY)");
        try(var in=getClass().getResourceAsStream("/db/migration/V18__simulation_preset_independent_review.sql")){
            assertNotNull(in);jdbc.execute(new String(in.readAllBytes(),StandardCharsets.UTF_8));
        }
        return jdbc;
    }
    @Test void appendOnlyIndependentReviewCannotBeRewrittenOrCloned()throws Exception{
        JdbcTemplate jdbc=db();UUID bankCreator=UUID.randomUUID(),bankDraft=UUID.randomUUID();
        UUID set=UUID.randomUUID(),version=UUID.randomUUID(),draft=UUID.randomUUID(),release=UUID.randomUUID();
        UUID reviewer=UUID.randomUUID();String sha="a".repeat(64),manifest="b".repeat(64);
        jdbc.update("INSERT INTO simulation_banks(bank_version,manifest_sha256,snapshot,created_by) VALUES('v18-fixture',?,'{}'::jsonb,?)",sha,bankCreator);
        jdbc.update("INSERT INTO simulation_preset_sets(preset_set_id,set_code,source_set_id) VALUES(?,'SIM-SET-01',1)",set);
        jdbc.update("""
            INSERT INTO simulation_preset_versions
              (preset_version_id,preset_set_id,bank_version,source_sha256,manifest_sha256,title,display_order,snapshot,created_by)
            VALUES(?,?,'v18-fixture',?,?,'Fixture',1,'{}'::jsonb,?)
        """,version,set,sha,manifest,bankCreator);
        jdbc.update("INSERT INTO admin_simulation_bank_drafts(draft_id,base_bank_version,target_bank_version,status,snapshot,snapshot_sha256,created_by,last_edited_by,staged_at) VALUES(?,'v18-fixture','v18-new','STAGED','{}'::jsonb,?,?,?,clock_timestamp())",
            bankDraft,sha,bankCreator,bankCreator);
        // Preset draft FK must reference a staged source version; V18 adds no learner writes.
        jdbc.update("""
            INSERT INTO admin_simulation_preset_drafts
              (draft_id,bank_draft_id,preset_set_id,source_version_id,status,snapshot,snapshot_sha256,created_by,last_edited_by,staged_at)
            VALUES(?,?,?,?,'STAGED','{}'::jsonb,?,?,?,clock_timestamp())
        """,draft,bankDraft,set,version,sha,bankCreator,bankCreator);
        jdbc.update("INSERT INTO admin_content_releases(release_id) VALUES(?)",release);
        jdbc.update("""
            INSERT INTO admin_simulation_preset_reviews
              (draft_id,bank_release_id,preset_set_id,candidate_version_id,expected_revision,
               snapshot_sha256,candidate_manifest_sha256,bank_version,decision,video_scoring_attested,review_notes,reviewed_by)
            VALUES(?,?,?,?,1,?,?,'v18-fixture','APPROVED',true,?,?)
        """,draft,release,set,version,sha,manifest,"Independently verified scoring and scenario order.",reviewer);
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM admin_simulation_preset_reviews",Long.class));
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE admin_simulation_preset_reviews SET decision='REJECTED' WHERE draft_id=?",draft));
        assertThrows(DataAccessException.class,()->jdbc.update("DELETE FROM admin_simulation_preset_reviews WHERE draft_id=?",draft));
        assertThrows(DataAccessException.class,()->jdbc.update("""
            INSERT INTO admin_simulation_preset_reviews
              (draft_id,bank_release_id,preset_set_id,candidate_version_id,expected_revision,
               snapshot_sha256,candidate_manifest_sha256,bank_version,decision,video_scoring_attested,review_notes,reviewed_by)
            VALUES(?,?,?,?,1,?,?,'v18-fixture','APPROVED',true,?,?)
        """,draft,release,set,version,sha,manifest,"Independently verified scoring and scenario order.",reviewer));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM simulation_scenarios",Long.class));
    }
}
