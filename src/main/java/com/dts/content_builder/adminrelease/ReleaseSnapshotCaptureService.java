package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseSnapshotCaptureModel.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stage 5B3A - immutable server-side snapshot capture for a separate content-review workflow.
 * Capturing is NOT reviewing or approving the content; live MinIO proof is NOT persisted here.
 * No V10 release checksum, validationStatus, READY, publishing or consumer state is modified.
 */
@Service
public class ReleaseSnapshotCaptureService {
    private static final int MAX_SNAPSHOT_TEXT_BYTES = 16 * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;
    private final ReleaseManifestEvidenceService evidence;

    public ReleaseSnapshotCaptureService(JdbcTemplate jdbc, ReleaseAccess access,
                                         ReleaseManifestEvidenceService evidence) {
        this.jdbc=jdbc;this.access=access;this.evidence=evidence;
    }

    private record Source(UUID versionId,long revision,String releaseType,String bankVersion,
                          String releaseStatus,String revisionStatus,long actualRevision,
                          String revisionResourceType,String revisionResourceId,UUID metadataApprover) {
        boolean matches(){
            return "SIMULATION_BANK".equals(releaseType) &&
                ("CREATED".equals(releaseStatus) || "FAILED".equals(releaseStatus)) &&
                "APPROVED".equals(revisionStatus) && metadataApprover!=null &&
                revision==actualRevision && "simulation-scenarios".equals(revisionResourceType) &&
                bankVersion.equals(revisionResourceId);
        }
    }

    private record Frozen(UUID releaseId,UUID versionId,long revision,String releaseType,String bankVersion,
                          String digest,String manifest,int mediaCount,UUID actor,Instant time) {
        CapturedEvidence response(){
            return new CapturedEvidence(releaseId,versionId,revision,releaseType,bankVersion,
                digest,manifest,mediaCount,actor,time,"AWAITING_INDEPENDENT_CONTENT_REVIEW",
                false,false,false,false);
        }
    }

    private static Source source(ResultSet r,int i) throws SQLException {
        return new Source(r.getObject("source_version_id",UUID.class),r.getLong("source_revision"),
            r.getString("release_type"),r.getString("resource_id"),r.getString("release_status"),
            r.getString("revision_status"),r.getLong("revision"),r.getString("revision_resource_type"),
            r.getString("revision_resource_id"),r.getObject("approved_by",UUID.class));
    }
    private static Frozen frozen(ResultSet r,int i) throws SQLException {
        Timestamp captured=r.getTimestamp("captured_at");
        return new Frozen(r.getObject("release_id",UUID.class),r.getObject("source_version_id",UUID.class),
            r.getLong("source_revision"),r.getString("release_type"),r.getString("bank_version"),
            r.getString("snapshot_sha256"),r.getString("declared_manifest_sha256"),
            r.getInt("media_reference_count"),r.getObject("captured_by",UUID.class),captured.toInstant());
    }

    private Frozen stored(UUID releaseId) {
        return jdbc.query("SELECT * FROM admin_release_snapshot_evidence WHERE release_id=?",
            ReleaseSnapshotCaptureService::frozen,releaseId).stream().findFirst().orElse(null);
    }

    /** Only a digest and metadata leave this API; raw snapshot content stays on the server. */
    @Transactional(readOnly=true)
    public CapturedEvidence read(UUID releaseId) {
        access.require("content-releases:read");
        access.require("simulation-scenarios:publish");
        Frozen row=stored(releaseId);
        if(row==null) throw ReleaseException.notFound();
        return row.response();
    }

    @Transactional
    public CapturedEvidence capture(UUID releaseId,CaptureRequest request) {
        // Check grants first, even for missing or malformed IDs; never trust caller-supplied content.
        UUID actor=access.require("content-releases:update");
        access.require("content-releases:read");
        access.require("simulation-scenarios:publish");
        if(releaseId==null || request==null || request.expectedSourceRevision()<1 ||
           request.expectedSnapshotSha256()==null ||
           !request.expectedSnapshotSha256().matches("[0-9a-f]{64}"))
            throw ReleaseException.invalid("Expected source revision and snapshot SHA256 required");
        // Serialize parallel capture requests for one release. Lock the approval row as well.
        List<Source> sources=jdbc.query("""
            SELECT r.source_version_id,r.source_revision,r.release_type,r.resource_id,r.release_status,
                   v.status AS revision_status,v.revision,v.resource_type AS revision_resource_type,
                   v.resource_id AS revision_resource_id,v.approved_by
              FROM admin_content_releases r
              JOIN admin_content_revisions v ON v.version_id=r.source_version_id
             WHERE r.release_id=? FOR UPDATE OF r FOR SHARE OF v
            """, ReleaseSnapshotCaptureService::source,releaseId);
        if(sources.isEmpty()) throw ReleaseException.notFound();
        Source src=sources.get(0);
        if(!src.matches()) throw ReleaseException.notApproved();
        if(src.revision()!=request.expectedSourceRevision()) throw ReleaseException.versionConflict();

        Frozen previous=stored(releaseId);
        if(previous!=null) {
            if(previous.revision()!=src.revision() || !previous.versionId().equals(src.versionId()) ||
               !previous.digest().equals(request.expectedSnapshotSha256()))
                throw ReleaseException.versionConflict();
            return previous.response(); // exact idempotent retry, no duplicate audit
        }

        // Trust Stage 5B1's server-only snapshot/child-row structural verification,
        // not a client-submitted manifest, media checksum, or a metadata approval alone.
        var checked=evidence.inspect(releaseId);
        if(!checked.approvedMetadataUnchanged() || !checked.candidateFound() ||
           !checked.candidateStructureVerified() || checked.observedMediaReferences()!=240 ||
           checked.candidateSnapshotSha256()==null || checked.declaredBankManifestSha256()==null)
            throw ReleaseException.incomplete();
        if(!checked.candidateSnapshotSha256().equals(request.expectedSnapshotSha256()))
            throw ReleaseException.versionConflict();
        // V6 protects published snapshots and disallows changes to their JSON/manifest.
        // Lock the source bank row and recheck the hash inside the same DB transaction.
        List<String> snapshots=jdbc.query("""
            SELECT snapshot::text FROM simulation_banks
             WHERE bank_version=? AND manifest_sha256=? FOR SHARE
            """,(r,i)->r.getString(1),src.bankVersion(),checked.declaredBankManifestSha256());
        if(snapshots.size()!=1 || snapshots.get(0)==null ||
           snapshots.get(0).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>MAX_SNAPSHOT_TEXT_BYTES)
            throw ReleaseException.incomplete();
        String snapshot=snapshots.get(0);
        if(!ReleaseManifestEvidenceRules.sha256(snapshot).equals(checked.candidateSnapshotSha256()))
            throw ReleaseException.versionConflict();

        jdbc.update("""
            INSERT INTO admin_release_snapshot_evidence
             (release_id,source_version_id,source_revision,release_type,bank_version,
              snapshot_sha256,declared_manifest_sha256,snapshot,media_reference_count,captured_by)
            VALUES (?, ?, ?, 'SIMULATION_BANK', ?, ?, ?, CAST(? AS JSONB), 240, ?)
            """,releaseId,src.versionId(),src.revision(),src.bankVersion(),
            checked.candidateSnapshotSha256(),checked.declaredBankManifestSha256(),snapshot,actor);
        String trace=MDC.get("traceId");
        if(trace!=null && trace.length()>128) trace=trace.substring(0,128);
        jdbc.update("""
            INSERT INTO admin_release_audit(release_id,actor_id,action,outcome,reason_code,request_id)
            VALUES (?,?,'CAPTURE_EVIDENCE','SUCCESS','PENDING_CONTENT_REVIEW',?)
            """,releaseId,actor,trace);
        Frozen saved=stored(releaseId);
        if(saved==null) throw new IllegalStateException("Captured evidence cannot be read");
        return saved.response();
    }
}
