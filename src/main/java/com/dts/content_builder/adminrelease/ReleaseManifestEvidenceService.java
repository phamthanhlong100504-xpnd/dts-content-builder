package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseManifestEvidenceModel.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stage 5B1: a read-only inventory of real candidate provenance.
 * The approved Admin 01 revision covers metadata, not content bytes. This API
 * therefore never signs, binds, marks READY, distributes, or activates content.
 */
@Service
public class ReleaseManifestEvidenceService {
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;
    private final ObjectMapper mapper;
    public ReleaseManifestEvidenceService(JdbcTemplate jdbc,ReleaseAccess access,ObjectMapper mapper) {
        this.jdbc=jdbc;this.access=access;this.mapper=mapper;
    }
    private record Source(UUID releaseId,UUID versionId,long releaseRevision,
        String releaseType,String resourceType,String resourceId,String sourceStatus,
        long actualRevision,String actualResourceType,String actualResourceId,UUID approvedBy) {
        boolean matched() {
            return "APPROVED".equals(sourceStatus) && approvedBy!=null &&
                releaseRevision==actualRevision && resourceType.equals(actualResourceType) &&
                resourceId.equals(actualResourceId) &&
                resourceType.equals(ResourceMapping.resource(releaseType));
        }
    }
    private record Bank(String json,String manifest,long chapters,long scenarios,long mismatches) {}
    private record Ref(UUID video, UUID thumbnail) {}
    @Transactional(readOnly=true)
    public Evidence inspect(UUID releaseId) {
        // Guard is BEFORE the first DB query, including not-found IDs.
        access.require("content-releases:read");
        List<Source> sources=jdbc.query("""
            SELECT r.release_id,r.source_version_id,r.source_revision,r.release_type,
                   r.resource_type,r.resource_id,v.status,v.revision,
                   v.resource_type AS revision_resource_type,
                   v.resource_id AS revision_resource_id,v.approved_by
              FROM admin_content_releases r
              JOIN admin_content_revisions v ON v.version_id=r.source_version_id
             WHERE r.release_id=?
            """,(rs,i)->new Source(rs.getObject("release_id",UUID.class),
            rs.getObject("source_version_id",UUID.class),rs.getLong("source_revision"),
            rs.getString("release_type"),rs.getString("resource_type"),rs.getString("resource_id"),
            rs.getString("status"),rs.getLong("revision"),rs.getString("revision_resource_type"),
            rs.getString("revision_resource_id"),rs.getObject("approved_by",UUID.class)),releaseId);
        if(sources.isEmpty())throw ReleaseException.notFound();
        Source s=sources.get(0);
        // Do not expose resource-specific candidate evidence without its publish permission.
        access.require(s.resourceType()+":publish");
        List<String> blocked=new ArrayList<>();
        boolean approved=s.matched();
        if(!approved)blocked.add("SOURCE_REVISION_NOT_APPROVED_OR_CHANGED");
        boolean found=false,valid=false;
        int mediaRefs=0;
        String snapshotHash=null,declaredHash=null;
        if(approved && "SIMULATION_BANK".equals(s.releaseType())) {
            List<Bank> banks=jdbc.query("""
                SELECT b.snapshot::text AS snapshot,b.manifest_sha256,
                   (SELECT count(*) FROM simulation_chapters c WHERE c.bank_version=b.bank_version) chapters,
                   (SELECT count(*) FROM simulation_scenarios a WHERE a.bank_version=b.bank_version) scenarios,
                   (SELECT count(*) FROM simulation_chapters c WHERE c.bank_version=b.bank_version AND
                      c.total_scenarios<>(SELECT count(*) FROM simulation_scenarios a
                        WHERE a.bank_version=c.bank_version AND a.chapter_id=c.chapter_id)) mismatches
                  FROM simulation_banks b WHERE b.bank_version=?
                """,(rs,i)->new Bank(rs.getString("snapshot"),rs.getString("manifest_sha256"),
                    rs.getLong("chapters"),rs.getLong("scenarios"),rs.getLong("mismatches")),s.resourceId());
            if(banks.size()==1) {
                found=true;
                Bank b=banks.get(0);
                try {
                    JsonNode snap=mapper.readTree(b.json());
                    if(ReleaseManifestEvidenceRules.sameSnapshot(snap,s.resourceId(),b.manifest()) &&
                       ReleaseValidationRules.simulationShape(snap,b.chapters(),b.scenarios(),b.mismatches(),b.manifest()) &&
                       scenarioIdsMatchDatabase(s.resourceId(),snap)) {
                        valid=true;
                        snapshotHash=ReleaseManifestEvidenceRules.sha256(b.json());
                        declaredHash=b.manifest();
                        mediaRefs=240;
                    }
                } catch(Exception e) { /* Evidence remains invalid, no public error details. */ }
            }
            if(!found)blocked.add("CANDIDATE_SIMULATION_SNAPSHOT_MISSING");
            else if(!valid)blocked.add("CANDIDATE_SIMULATION_SNAPSHOT_MISMATCH");
        } else if(approved) {
            blocked.add("IMMUTABLE_CANDIDATE_EVIDENCE_NOT_IMPLEMENTED_FOR_TYPE");
        }
        // Even a well-formed snapshot has no link to *approved payload bytes* from BE01.
        // Media live status / object checks and consumer readiness are also not verified.
        blocked.add("SOURCE_MANIFEST_NOT_BOUND_TO_APPROVED_REVISION");
        blocked.add("MEDIA_AND_DOWNSTREAM_REFERENCES_NOT_REVERIFIED");
        return new Evidence(s.releaseId(),s.versionId(),s.releaseRevision(),s.releaseType(),
            s.resourceId(),approved,found,valid,snapshotHash,declaredHash,mediaRefs,
            false,false,false,List.copyOf(blocked));
    }
    private boolean scenarioIdsMatchDatabase(String bankVersion,JsonNode snapshot) {
        Map<Integer,Ref> expected=new HashMap<>();
        for(JsonNode scenario:snapshot.path("scenarios")) {
            try {
                int number=scenario.path("scenarioNumber").asInt(-1);
                if(number<1 || number>120 || expected.put(number,new Ref(
                    UUID.fromString(scenario.path("videoMediaId").asText()),
                    UUID.fromString(scenario.path("thumbnailMediaId").asText())))!=null) return false;
            } catch(IllegalArgumentException ex) {return false;}
        }
        if(expected.size()!=120)return false;
        List<Map.Entry<Integer,Ref>> actual=jdbc.query("""
            SELECT scenario_number,video_media_id,thumbnail_media_id FROM simulation_scenarios
            WHERE bank_version=? ORDER BY scenario_number
            """,(r,i)->Map.entry(r.getInt("scenario_number"),new Ref(
                r.getObject("video_media_id",UUID.class),r.getObject("thumbnail_media_id",UUID.class))),bankVersion);
        if(actual.size()!=120)return false;
        for(var row:actual)if(!row.getValue().equals(expected.remove(row.getKey())))return false;
        return expected.isEmpty();
    }
}
