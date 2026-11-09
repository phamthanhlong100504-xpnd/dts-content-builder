package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseValidationModel.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * BE02 Stage 5A: persisted, fail-closed validation diagnostics.
 * Reads versioned candidate content. Does not bind source manifest, validate live Media,
 * mark a release READY, synchronize consumers, or activate any learner version.
 */
@Service
public class ReleaseValidationService {
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;
    private final ObjectMapper mapper;
    public ReleaseValidationService(JdbcTemplate jdbc, ReleaseAccess access, ObjectMapper mapper) {
        this.jdbc=jdbc; this.access=access; this.mapper=mapper;
    }
    private record Source(String releaseType,String resourceType,String resourceId,long sourceRevision,
                          String sourceStatus,long revision,String revisionResourceType,
                          String revisionResourceId,UUID approvedBy,String releaseStatus) {}
    private static Source source(ResultSet r,int i) throws SQLException {
        return new Source(r.getString("release_type"),r.getString("resource_type"),r.getString("resource_id"),
            r.getLong("source_revision"),r.getString("source_status"),r.getLong("revision"),
            r.getString("revision_resource_type"),r.getString("revision_resource_id"),
            r.getObject("approved_by",UUID.class),r.getString("release_status"));
    }
    private long count(String sql,String version) {
        Long result=jdbc.queryForObject(sql,Long.class,version);
        return result==null?0:result;
    }
    private void candidate(Source s,List<String> passed,List<String> blocked) {
        String version=s.resourceId();
        switch(s.releaseType()) {
            case "SIMULATION_BANK" -> {
                var banks=jdbc.query("""
                    SELECT b.manifest_sha256,b.snapshot::text AS snapshot,
                           (SELECT count(*) FROM simulation_chapters c WHERE c.bank_version=b.bank_version) AS chapters,
                           (SELECT count(*) FROM simulation_scenarios a WHERE a.bank_version=b.bank_version) AS scenarios,
                           (SELECT count(*) FROM simulation_chapters c WHERE c.bank_version=b.bank_version AND
                             c.total_scenarios<>(SELECT count(*) FROM simulation_scenarios a WHERE a.bank_version=c.bank_version AND a.chapter_id=c.chapter_id)) AS mismatches
                    FROM simulation_banks b WHERE b.bank_version=?
                    """,(r,i)->new String[]{r.getString("manifest_sha256"),r.getString("snapshot"),
                        Long.toString(r.getLong("chapters")),Long.toString(r.getLong("scenarios")),
                        Long.toString(r.getLong("mismatches"))},version);
                if(banks.isEmpty()) {blocked.add("SIMULATION_BANK_VERSION_NOT_FOUND");return;}
                String[] b=banks.get(0);
                try {
                    JsonNode snapshot=mapper.readTree(b[1]);
                    if(ReleaseValidationRules.simulationShape(snapshot,Long.parseLong(b[2]),Long.parseLong(b[3]),
                            Long.parseLong(b[4]),b[0]))
                        passed.add("SIMULATION_SNAPSHOT_120_6_TIMELINES_STRUCTURALLY_CONSISTENT");
                    else blocked.add("SIMULATION_SNAPSHOT_STRUCTURE_INVALID");
                } catch(Exception ex) {blocked.add("SIMULATION_SNAPSHOT_STRUCTURE_INVALID");}
            }
            case "TRAFFIC_SIGN_BANK" -> {
                if(count("SELECT count(*) FROM traffic_signs WHERE content_version=? AND deleted_at IS NULL",version)==221)
                    passed.add("TRAFFIC_SIGN_CANDIDATE_221_PRESENT");
                else blocked.add("TRAFFIC_SIGN_CANDIDATE_221_NOT_VERIFIED");
            }
            case "MEMORY_TIP_BANK" -> {
                if(count("SELECT count(*) FROM memory_tips WHERE content_version=? AND deleted_at IS NULL",version)==12)
                    passed.add("MEMORY_TIP_CANDIDATE_12_PRESENT");
                else blocked.add("MEMORY_TIP_CANDIDATE_12_NOT_VERIFIED");
            }
            case "THEORY_QUESTION_BANK" -> {
                if(count("SELECT count(*) FROM questions WHERE deleted_at IS NULL AND metadata->>'bankVersion'=?",version)==600)
                    passed.add("THEORY_CANDIDATE_600_PRESENT");
                else blocked.add("THEORY_CANDIDATE_600_NOT_VERSION_BOUND");
            }
            case "SIMULATION_EXAM_SETS" -> {
                long groups=count("SELECT count(*) FROM simulation_preset_versions WHERE bank_version=? AND status='PUBLISHED'",version);
                if(groups==15) passed.add("SIMULATION_PRESET_CANDIDATES_15_PRESENT");
                else blocked.add("SIMULATION_PRESET_CANDIDATES_15_NOT_VERIFIED");
            }
            case "PRACTICE_PRESET_BANK" -> blocked.add("PRACTICE_PRESET_VERSIONED_SOURCE_NOT_BOUND");
            case "SIMULATION_GUIDE" -> blocked.add("SIMULATION_GUIDE_VERSIONED_SOURCE_NOT_BOUND");
            default -> blocked.add("UNSUPPORTED_RELEASE_TYPE");
        }
    }
    @Transactional
    public ValidationReport validate(UUID releaseId) {
        // Permission check must occur before any database read, including unknown release IDs.
        UUID actor=access.require("content-releases:update");
        access.require("content-releases:read");
        var sources=jdbc.query("""
            SELECT r.release_type,r.resource_type,r.resource_id,r.source_revision,r.release_status,
                   v.status AS source_status,v.revision,v.resource_type AS revision_resource_type,
                   v.resource_id AS revision_resource_id,v.approved_by
            FROM admin_content_releases r
            JOIN admin_content_revisions v ON v.version_id=r.source_version_id
            WHERE r.release_id=? FOR UPDATE OF r
            """,ReleaseValidationService::source,releaseId);
        if(sources.isEmpty())throw ReleaseException.notFound();
        Source s=sources.get(0);
        if(!"CREATED".equals(s.releaseStatus()) && !"FAILED".equals(s.releaseStatus()))
            throw ReleaseException.incomplete();
        access.require(s.resourceType()+":publish");
        List<String> passed=new ArrayList<>();
        List<String> blocked=new ArrayList<>();
        List<String> warnings=new ArrayList<>();
        if("APPROVED".equals(s.sourceStatus()) && s.sourceRevision()==s.revision() &&
            s.approvedBy()!=null && s.resourceType().equals(s.revisionResourceType()) &&
            s.resourceId().equals(s.revisionResourceId()) &&
            s.resourceType().equals(ResourceMapping.resource(s.releaseType()))) {
            passed.add("APPROVED_SOURCE_REVISION_UNCHANGED");
            candidate(s,passed,blocked);
        } else blocked.add("RELEASE_NOT_APPROVED");
        // Stage 4 only owns approved METADATA. No immutable payload/source checksum binding exists.
        blocked.add("SOURCE_MANIFEST_NOT_BOUND_TO_APPROVED_REVISION");
        if(ReleaseValidationRules.hasBlockingDependencies(s.releaseType()))
            blocked.add("MEDIA_AND_DOWNSTREAM_REFERENCES_NOT_REVERIFIED");
        warnings.add("STRUCTURAL_CHECKS_DO_NOT_CERTIFY_MEDIA_OR_CONSUMER_READINESS");
        jdbc.update("UPDATE admin_content_releases SET validation_status='FAILED',last_error_code='CONTENT_VALIDATION_FAILED' WHERE release_id=?",releaseId);
        String trace=MDC.get("traceId");
        if(trace!=null && trace.length()>128) trace=trace.substring(0,128);
        jdbc.update("INSERT INTO admin_release_audit(release_id,actor_id,action,outcome,reason_code,request_id) " +
            "VALUES (?,?,'VALIDATE','FAILED','CONTENT_VALIDATION_FAILED',?)",releaseId,actor,trace);
        return new ValidationReport(releaseId,s.releaseType(),"FAILED",Instant.now(),List.copyOf(passed),
            List.copyOf(blocked),List.copyOf(warnings),List.copyOf(blocked),false,false,true);
    }
}
