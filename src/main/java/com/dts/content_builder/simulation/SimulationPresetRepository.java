package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

@Repository
public class SimulationPresetRepository {
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;private final TransactionTemplate tx;
    public SimulationPresetRepository(JdbcTemplate jdbc,ObjectMapper mapper,PlatformTransactionManager manager){this.jdbc=jdbc;this.mapper=mapper;tx=new TransactionTemplate(manager);}
    private <T>T locked(Supplier<T> work){return tx.execute(status->{jdbc.execute("SELECT pg_advisory_xact_lock(1146377027,8)");return work.get();});}
    private Instant time(ResultSet rs,String name)throws SQLException{var value=rs.getTimestamp(name);return value==null?null:value.toInstant();}
    private Version row(ResultSet rs,int index)throws SQLException{
        try{return new Version(rs.getObject("preset_set_id",UUID.class),rs.getObject("preset_version_id",UUID.class),mapper.readValue(rs.getString("snapshot"),PresetSnapshot.class),rs.getString("manifest_sha256"),rs.getString("status"),rs.getBoolean("is_current"),rs.getObject("created_by",UUID.class),time(rs,"created_at"),rs.getObject("published_by",UUID.class),time(rs,"published_at"),rs.getObject("archived_by",UUID.class),time(rs,"archived_at"));}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new SQLException("Invalid stored preset snapshot");}
    }
    public List<Version> list(){return jdbc.query("SELECT * FROM simulation_presets ORDER BY display_order,created_at DESC,preset_version_id LIMIT 500",this::row);}
    public Page<Version> search(String bankVersion, String status, String query, Pageable page) {
        String filter = """
            FROM simulation_presets
            WHERE (CAST(? AS text) IS NULL OR bank_version = ?)
              AND (CAST(? AS text) IS NULL OR status = ?)
              AND (strpos(lower(title), lower(?)) > 0 OR strpos(lower(set_code), lower(?)) > 0 OR ? = '')
            """;
        Object[] criteria = {bankVersion, bankVersion, status, status, query, query, query};
        long total = jdbc.queryForObject("SELECT count(*) " + filter, Long.class, criteria);
        var rows = jdbc.query("SELECT * " + filter + " ORDER BY created_at DESC, preset_version_id LIMIT ? OFFSET ?",
                this::row, bankVersion, bankVersion, status, status, query, query, query, page.getPageSize(), page.getOffset());
        return new PageImpl<>(rows, page, total);
    }
    public Optional<Version> find(UUID id){return jdbc.query("SELECT * FROM simulation_presets WHERE preset_version_id=?",this::row,id).stream().findFirst();}
    public Optional<Version> find(PresetSnapshot snapshot){return jdbc.query("SELECT * FROM simulation_presets WHERE set_code=? AND manifest_sha256=?",this::row,snapshot.code(),SimulationPresetCatalog.hash(snapshot)).stream().findFirst();}
    public List<Version> current(String bankVersion){return jdbc.query("SELECT v.* FROM simulation_presets v JOIN simulation_banks b ON b.bank_version=v.bank_version WHERE v.status='PUBLISHED' AND v.is_current AND b.status='PUBLISHED' AND b.is_current AND b.bank_version=? ORDER BY v.display_order,v.preset_set_id",this::row,bankVersion);}
    private void currentBank(String bank){if(jdbc.queryForList("SELECT bank_version FROM simulation_banks WHERE bank_version=? AND status='PUBLISHED' AND is_current FOR SHARE",String.class,bank).size()!=1)throw SimulationPresetException.conflict("Current bank changed; prepare a new import/publication");}
    private Version same(Version old,PresetSnapshot snapshot){if(!old.snapshot().equals(snapshot)||!old.manifestSha256().equals(SimulationPresetCatalog.hash(snapshot)))throw SimulationPresetException.conflict("Preset identity has different immutable content");return old;}

    public Version createManaged(String bank, UUID actor, IntFunction<PresetSnapshot> snapshot) {
        return locked(() -> {
            currentBank(bank);
            int number = jdbc.queryForObject("SELECT GREATEST(COALESCE(MAX(source_set_id), 0), 15) + 1 FROM simulation_presets", Integer.class);
            var candidate = snapshot.apply(number);
            assertUniqueTitle(bank, candidate.title(), null);
            return insertDraft(UUID.randomUUID(), candidate, actor);
        });
    }

    public Version reviseManaged(UUID id, String bank, UUID actor, UnaryOperator<PresetSnapshot> snapshot) {
        return locked(() -> {
            currentBank(bank);
            var published = find(id).orElseThrow(SimulationPresetException::missing);
            if (!published.current() || !"PUBLISHED".equals(published.status()) || !bank.equals(published.snapshot().bankVersion())) {
                throw SimulationPresetException.conflict("Chỉ có thể biên tập đề đang áp dụng trong ngân hàng hiện hành.");
            }
            var draft = jdbc.query("""
                SELECT * FROM simulation_presets
                WHERE preset_set_id=? AND bank_version=? AND status='DRAFT'
                ORDER BY created_at DESC, preset_version_id LIMIT 1
                """, this::row, published.presetSetId(), bank);
            return draft.isEmpty() ? insertDraft(published.presetSetId(), snapshot.apply(published.snapshot()), actor) : draft.getFirst();
        });
    }

    public Version saveManaged(UUID id, String expected, String bank, UnaryOperator<PresetSnapshot> edit) {
        return locked(() -> {
            currentBank(bank);
            var old = find(id).orElseThrow(SimulationPresetException::missing);
            if (!"DRAFT".equals(old.status()) || !old.manifestSha256().equals(expected)
                    || !bank.equals(old.snapshot().bankVersion())) {
                throw SimulationPresetException.conflict("Bản nháp đã thay đổi. Tải lại trước khi lưu.");
            }
            var next = edit.apply(old.snapshot());
            assertUniqueTitle(bank, next.title(), old.presetSetId());
            jdbc.update("""
                UPDATE simulation_presets SET source_sha256=?, manifest_sha256=?, title=?, snapshot=?::jsonb
                WHERE preset_version_id=?
                """, next.sourceSha256(), SimulationPresetCatalog.hash(next), next.title(), json(next), id);
            return find(id).orElseThrow();
        });
    }

    public void deleteDraft(UUID id) {
        locked(() -> {
            var old = find(id).orElseThrow(SimulationPresetException::missing);
            if (!"DRAFT".equals(old.status()) || old.current()) {
                throw SimulationPresetException.conflict("Chỉ có thể xóa đề thi mô phỏng ở trạng thái Bản nháp.");
            }
            int removed = jdbc.update(
                    "DELETE FROM simulation_presets WHERE preset_version_id = ? AND status = 'DRAFT' AND NOT is_current",
                    id
            );
            if (removed == 0) {
                throw SimulationPresetException.conflict("Chỉ có thể xóa đề thi mô phỏng ở trạng thái Bản nháp.");
            }
            return null;
        });
    }

    private void assertUniqueTitle(String bankVersion, String title, UUID excludePresetSetId) {
        if (title == null || title.isBlank()) {
            return;
        }
        Long duplicateCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM simulation_presets
                WHERE bank_version = ?
                  AND status IN ('DRAFT', 'PUBLISHED')
                  AND (CAST(? AS uuid) IS NULL OR preset_set_id <> ?)
                  AND lower(btrim(title)) = lower(btrim(?))
                """, Long.class, bankVersion, excludePresetSetId, excludePresetSetId, title);
        if (duplicateCount != null && duplicateCount > 0L) {
            throw SimulationPresetException.conflict("Tên đề thi mô phỏng đã tồn tại. Vui lòng chọn tên khác.");
        }
    }

    private Version insertDraft(UUID set, PresetSnapshot snapshot, UUID actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO simulation_presets(preset_version_id,preset_set_id,set_code,source_set_id,bank_version,
                source_sha256,manifest_sha256,title,display_order,snapshot,created_by)
            VALUES(?,?,?,?,?,?,?,?,?,?::jsonb,?)
            """, id, set, snapshot.code(), snapshot.sourceSetId(), snapshot.bankVersion(), snapshot.sourceSha256(),
                SimulationPresetCatalog.hash(snapshot), snapshot.title(), snapshot.displayOrder(), json(snapshot), actor);
        return find(id).orElseThrow();
    }

    private String json(PresetSnapshot snapshot) {
        try {
            return mapper.writeValueAsString(snapshot);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize preset snapshot", e);
        }
    }
    public List<Version> insert(List<PresetSnapshot> snapshots,UUID actor){
        if(snapshots==null||snapshots.size()!=15)throw SimulationPresetException.invalid("A complete15-set source import is required");
        return locked(()->{
            currentBank(snapshots.get(0).bankVersion());List<Version> result=new ArrayList<>();Set<String> codes=new HashSet<>();
            for(var snapshot:snapshots){
                if(!snapshot.bankVersion().equals(snapshots.get(0).bankVersion())||!codes.add(snapshot.code()))throw SimulationPresetException.conflict("Mixed bank or duplicate source set");
                var previous=find(snapshot);if(previous.isPresent()){result.add(same(previous.get(),snapshot));continue;}
                var ids=jdbc.queryForList("SELECT preset_set_id FROM simulation_presets WHERE set_code=?",UUID.class,snapshot.code());
                UUID set=ids.isEmpty()?UUID.randomUUID():ids.getFirst();
                result.add(insertDraft(set, snapshot, actor));
            }return List.copyOf(result);
        });
    }
    public Version publish(UUID id,PresetSnapshot verified,UUID actor){return locked(()->{
        Version old=same(find(id).orElseThrow(SimulationPresetException::missing),verified);
        if("PUBLISHED".equals(old.status()))return old;
        if(!"DRAFT".equals(old.status()))throw SimulationPresetException.conflict("Archived preset versions cannot be republished");
        currentBank(old.snapshot().bankVersion());
        jdbc.update("UPDATE simulation_presets SET status='ARCHIVED',is_current=FALSE,archived_by=?,archived_at=CURRENT_TIMESTAMP WHERE preset_set_id=? AND is_current",actor,old.presetSetId());
        jdbc.update("UPDATE simulation_presets SET status='PUBLISHED',is_current=TRUE,published_by=?,published_at=CURRENT_TIMESTAMP WHERE preset_version_id=?",actor,id);
        return find(id).orElseThrow();
    });}
    public Version archive(UUID id,UUID actor){return locked(()->{
        Version old=find(id).orElseThrow(SimulationPresetException::missing);if("ARCHIVED".equals(old.status()))return old;
        if(!"PUBLISHED".equals(old.status()))throw SimulationPresetException.conflict("Only a published version can be archived");
        jdbc.update("UPDATE simulation_presets SET status='ARCHIVED',is_current=FALSE,archived_by=?,archived_at=CURRENT_TIMESTAMP WHERE preset_version_id=?",actor,id);return find(id).orElseThrow();
    });}
}
