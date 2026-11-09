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
    public List<Version> list(){return jdbc.query("SELECT * FROM simulation_preset_versions ORDER BY display_order,created_at DESC,preset_version_id LIMIT 500",this::row);}
    public Optional<Version> find(UUID id){return jdbc.query("SELECT * FROM simulation_preset_versions WHERE preset_version_id=?",this::row,id).stream().findFirst();}
    public Optional<Version> find(PresetSnapshot snapshot){return jdbc.query("SELECT v.* FROM simulation_preset_versions v JOIN simulation_preset_sets s USING(preset_set_id) WHERE s.set_code=? AND v.manifest_sha256=?",this::row,snapshot.code(),SimulationPresetCatalog.hash(snapshot)).stream().findFirst();}
    public List<Version> current(String bankVersion){return jdbc.query("SELECT v.* FROM simulation_preset_versions v JOIN simulation_banks b ON b.bank_version=v.bank_version WHERE v.status='PUBLISHED' AND v.is_current AND b.status='PUBLISHED' AND b.is_current AND b.bank_version=? ORDER BY v.display_order,v.preset_set_id",this::row,bankVersion);}
    private void currentBank(String bank){if(jdbc.queryForList("SELECT bank_version FROM simulation_banks WHERE bank_version=? AND status='PUBLISHED' AND is_current FOR SHARE",String.class,bank).size()!=1)throw SimulationPresetException.conflict("Current bank changed; prepare a new import/publication");}
    private Version same(Version old,PresetSnapshot snapshot){if(!old.snapshot().equals(snapshot)||!old.manifestSha256().equals(SimulationPresetCatalog.hash(snapshot)))throw SimulationPresetException.conflict("Preset identity has different immutable content");return old;}
    public List<Version> insert(List<PresetSnapshot> snapshots,UUID actor){
        if(snapshots==null||snapshots.size()!=15)throw SimulationPresetException.invalid("A complete15-set source import is required");
        return locked(()->{
            currentBank(snapshots.get(0).bankVersion());List<Version> result=new ArrayList<>();Set<String> codes=new HashSet<>();
            for(var snapshot:snapshots){
                if(!snapshot.bankVersion().equals(snapshots.get(0).bankVersion())||!codes.add(snapshot.code()))throw SimulationPresetException.conflict("Mixed bank or duplicate source set");
                var previous=find(snapshot);if(previous.isPresent()){result.add(same(previous.get(),snapshot));continue;}
                var ids=jdbc.queryForList("SELECT preset_set_id FROM simulation_preset_sets WHERE set_code=?",UUID.class,snapshot.code());
                UUID set=ids.isEmpty()?UUID.randomUUID():ids.get(0),version=UUID.randomUUID();
                if(ids.isEmpty())jdbc.update("INSERT INTO simulation_preset_sets(preset_set_id,set_code,source_set_id) VALUES(?,?,?)",set,snapshot.code(),snapshot.sourceSetId());
                String json;try{json=mapper.writeValueAsString(snapshot);}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("Cannot serialize preset snapshot");}
                jdbc.update("INSERT INTO simulation_preset_versions(preset_version_id,preset_set_id,bank_version,source_sha256,manifest_sha256,title,display_order,snapshot,created_by) VALUES(?,?,?,?,?,?,?,?::jsonb,?)",version,set,snapshot.bankVersion(),snapshot.sourceSha256(),SimulationPresetCatalog.hash(snapshot),snapshot.title(),snapshot.displayOrder(),json,actor);
                for(int i=0;i<snapshot.scenarios().size();i++){var scenario=snapshot.scenarios().get(i);jdbc.update("INSERT INTO simulation_preset_items(preset_version_id,bank_version,position,scenario_id,scenario_number,chapter_id) VALUES(?,?,?,?,?,?)",version,snapshot.bankVersion(),i+1,scenario.scenarioId(),scenario.scenarioNumber(),scenario.chapterId());}
                result.add(find(version).orElseThrow());
            }return List.copyOf(result);
        });
    }
    public Version publish(UUID id,PresetSnapshot verified,UUID actor){return locked(()->{
        Version old=same(find(id).orElseThrow(SimulationPresetException::missing),verified);
        if("PUBLISHED".equals(old.status()))return old;
        if(!"DRAFT".equals(old.status()))throw SimulationPresetException.conflict("Archived preset versions cannot be republished");
        currentBank(old.snapshot().bankVersion());
        jdbc.update("UPDATE simulation_preset_versions SET status='ARCHIVED',is_current=FALSE,archived_by=?,archived_at=CURRENT_TIMESTAMP WHERE preset_set_id=? AND is_current",actor,old.presetSetId());
        jdbc.update("UPDATE simulation_preset_versions SET status='PUBLISHED',is_current=TRUE,published_by=?,published_at=CURRENT_TIMESTAMP WHERE preset_version_id=?",actor,id);
        return find(id).orElseThrow();
    });}
    public Version archive(UUID id,UUID actor){return locked(()->{
        Version old=find(id).orElseThrow(SimulationPresetException::missing);if("ARCHIVED".equals(old.status()))return old;
        if(!"PUBLISHED".equals(old.status()))throw SimulationPresetException.conflict("Only a published version can be archived");
        jdbc.update("UPDATE simulation_preset_versions SET status='ARCHIVED',is_current=FALSE,archived_by=?,archived_at=CURRENT_TIMESTAMP WHERE preset_version_id=?",actor,id);return find(id).orElseThrow();
    });}
}
