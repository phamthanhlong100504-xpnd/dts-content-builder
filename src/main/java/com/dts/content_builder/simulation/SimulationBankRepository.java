package com.dts.content_builder.simulation;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Supplier;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
@Repository
public class SimulationBankRepository {
    private final JdbcTemplate jdbc; private final ObjectMapper mapper; private final TransactionTemplate tx;
    public SimulationBankRepository(JdbcTemplate jdbc,ObjectMapper mapper,PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.mapper = mapper; this.tx = new TransactionTemplate(manager);
    }
    public List<Bank> list() { return jdbc.query("SELECT * FROM simulation_banks ORDER BY created_at DESC,bank_version LIMIT 100",this::row); }
    public Optional<Bank> find(String version) { return jdbc.query("SELECT * FROM simulation_banks WHERE bank_version=?",this::row,version).stream().findFirst(); }
    public Optional<Bank> current() { return jdbc.query("SELECT * FROM simulation_banks WHERE is_current AND status='PUBLISHED'",this::row).stream().findFirst(); }
    public DisplayNames displayNames(String bankVersion) {
        return jdbc.query("""
                SELECT chapter_id, NULL::uuid AS scenario_id, display_name
                FROM simulation_chapter_display_names WHERE bank_version = ?
                UNION ALL
                SELECT NULL::integer, scenario_id, display_name
                FROM simulation_scenario_display_names WHERE bank_version = ?
                """, rs -> {
            Map<Integer, String> chapters = new HashMap<>();
            Map<UUID, String> scenarios = new HashMap<>();
            while (rs.next()) {
                String name = rs.getString("display_name");
                UUID scenario = rs.getObject("scenario_id", UUID.class);
                if (scenario == null) chapters.put(rs.getInt("chapter_id"), name);
                else scenarios.put(scenario, name);
            }
            return new DisplayNames(Map.copyOf(chapters), Map.copyOf(scenarios));
        }, bankVersion, bankVersion);
    }
    public void renameScenario(String bankVersion, UUID scenarioId, String name) {
        updateCurrent(bankVersion, () -> writeScenarioName(bankVersion, scenarioId, name));
    }
    public void renameChapter(String bankVersion, int chapterId, String name) {
        updateCurrent(bankVersion, () -> writeChapterName(bankVersion, chapterId, name));
    }
    public void editNames(String bankVersion, UUID scenarioId, int chapterId, String scenarioName, String chapterName) {
        updateCurrent(bankVersion, () -> {
            if (scenarioName != null) writeScenarioName(bankVersion, scenarioId, scenarioName);
            if (chapterName != null) writeChapterName(bankVersion, chapterId, chapterName);
        });
    }
    private void writeScenarioName(String bankVersion, UUID scenarioId, String name) {
        jdbc.update("""
                INSERT INTO simulation_scenario_display_names (bank_version, scenario_id, display_name)
                VALUES (?, ?, ?)
                ON CONFLICT (bank_version, scenario_id) DO UPDATE SET display_name = EXCLUDED.display_name
                """, bankVersion, scenarioId, name);
    }
    private void writeChapterName(String bankVersion, int chapterId, String name) {
        jdbc.update("""
                INSERT INTO simulation_chapter_display_names (bank_version, chapter_id, display_name)
                VALUES (?, ?, ?)
                ON CONFLICT (bank_version, chapter_id) DO UPDATE SET display_name = EXCLUDED.display_name
                """, bankVersion, chapterId, name);
    }
    private void updateCurrent(String bankVersion, Runnable update) {
        locked(() -> {
            if (current().filter(bank -> bankVersion.equals(bank.snapshot().bankVersion())).isEmpty()) {
                throw SimulationBankException.conflict("Ngân hàng đang dùng đã thay đổi. Hãy tải lại trang.");
            }
            update.run();
            return null;
        });
    }
    private Bank row(ResultSet rs,int index) throws SQLException {
        try {
            var published = rs.getTimestamp("published_at");
            return new Bank(mapper.readValue(rs.getString("snapshot"),Snapshot.class),rs.getString("status"),rs.getBoolean("is_current"),
                    rs.getObject("created_by",UUID.class),rs.getTimestamp("created_at").toInstant(),rs.getObject("published_by",UUID.class),published == null ? null : published.toInstant());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new SQLException("Invalid stored simulation snapshot"); }
    }
    private <T> T locked(Supplier<T> operation) { return tx.execute(status -> { jdbc.execute("SELECT pg_advisory_xact_lock(1146377027,1)"); return operation.get(); }); }
    public Bank insert(Snapshot snapshot,UUID actor) {
        return locked(() -> {
            var old = find(snapshot.bankVersion()); if (old.isPresent()) return same(old.get(),snapshot);
            try { jdbc.update("INSERT INTO simulation_banks(bank_version,manifest_sha256,snapshot,created_by) VALUES (?,?,?::jsonb,?)",snapshot.bankVersion(),snapshot.manifestSha256(),mapper.writeValueAsString(snapshot),actor); }
            catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Invalid simulation snapshot"); }
            for (Chapter c : snapshot.chapters()) jdbc.update("INSERT INTO simulation_chapters(bank_version,chapter_id,name,total_scenarios) VALUES (?,?,?,?)",snapshot.bankVersion(),c.chapterId(),c.name(),c.totalScenarios());
            for (Scenario s : snapshot.scenarios()) jdbc.update("INSERT INTO simulation_scenarios(bank_version,scenario_id,scenario_number,chapter_id,video_media_id,thumbnail_media_id,duration_ms) VALUES (?,?,?,?,?,?,?)",snapshot.bankVersion(),s.scenarioId(),s.scenarioNumber(),s.chapterId(),s.videoMediaId(),s.thumbnailMediaId(),s.durationMs());
            return find(snapshot.bankVersion()).orElseThrow();
        });
    }
    public Bank publish(Snapshot verified,UUID actor) {
        return locked(() -> {
            Bank old = find(verified.bankVersion()).orElseThrow(() -> new SimulationBankException(404,"SIM-404","Bank not found")); same(old,verified);
            if (old.status().equals("PUBLISHED")) return old; // Repeat must not reactivate an older version.
            jdbc.update("UPDATE simulation_banks SET is_current=FALSE WHERE is_current");
            jdbc.update("UPDATE simulation_banks SET status='PUBLISHED',is_current=TRUE,published_at=CURRENT_TIMESTAMP,published_by=? WHERE bank_version=?",actor,verified.bankVersion());
            return find(verified.bankVersion()).orElseThrow();
        });
    }
    private Bank same(Bank old,Snapshot candidate) {
        if (!old.snapshot().manifestSha256().equals(candidate.manifestSha256())) throw SimulationBankException.conflict("Bank version has a different immutable manifest"); return old;
    }
}
