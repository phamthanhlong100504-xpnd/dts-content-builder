package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseContentReviewModel.*;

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
 * BE02 5B3B: independently record an explicit human decision on a frozen SIMULATION_BANK.
 * A human attestation is NOT a Media storage check. No READY/publish/consumer mutation.
 * One append-only decision per release; a rejected candidate needs a new release/version.
 */
@Service
public class ReleaseContentReviewService {
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;

    public ReleaseContentReviewService(JdbcTemplate jdbc, ReleaseAccess access) {
        this.jdbc=jdbc; this.access=access;
    }

    private record Candidate(UUID releaseId, UUID versionId, long releaseRevision,
             String releaseType, String releaseStatus, String resourceType, String resourceId,
             String bankVersion, String releaseSourceChecksum, String releaseManifestChecksum,
             UUID releaseCreator, UUID metadataApprover,
             String revisionStatus, long revision, String revisionResourceType,
             String revisionResourceId, UUID revisionCreator, UUID revisionEditor,
             UUID revisionApprover, UUID evidenceVersion, long evidenceRevision,
             String evidenceBankVersion, String frozenDigest, String frozenManifest,
             int mediaCount, UUID capturedBy, String frozenText) {}

    private static Candidate candidate(ResultSet r,int i) throws SQLException {
        return new Candidate(
            r.getObject("release_id",UUID.class),r.getObject("source_version_id",UUID.class),
            r.getLong("source_revision"),r.getString("release_type"),r.getString("release_status"),
            r.getString("resource_type"),r.getString("resource_id"),r.getString("bank_version"),
            r.getString("source_checksum"),r.getString("manifest_checksum"),
            r.getObject("release_created_by",UUID.class),r.getObject("release_approved_by",UUID.class),
            r.getString("revision_status"),r.getLong("revision"),r.getString("revision_resource_type"),
            r.getString("revision_resource_id"),r.getObject("revision_created_by",UUID.class),
            r.getObject("revision_updated_by",UUID.class),r.getObject("revision_approved_by",UUID.class),
            r.getObject("evidence_version",UUID.class),r.getLong("evidence_revision"),
            r.getString("evidence_bank_version"),r.getString("snapshot_sha256"),
            r.getString("declared_manifest_sha256"),r.getInt("media_reference_count"),
            r.getObject("captured_by",UUID.class),r.getString("frozen_snapshot_text"));
    }

    private static Decision mapped(ResultSet r,int i) throws SQLException {
        Timestamp at=r.getTimestamp("reviewed_at");
        boolean approved="APPROVED".equals(r.getString("decision"));
        return new Decision(r.getObject("release_id",UUID.class),r.getObject("source_version_id",UUID.class),
            r.getLong("source_revision"),r.getString("snapshot_sha256"),r.getString("decision"),
            r.getString("review_notes"),r.getBoolean("video_scoring_review_attested"),
            r.getObject("reviewed_by",UUID.class),at.toInstant(),approved,false,false,false);
    }

    private Decision existing(UUID releaseId) {
        return jdbc.query("SELECT * FROM admin_release_content_reviews WHERE release_id=?",
            ReleaseContentReviewService::mapped,releaseId).stream().findFirst().orElse(null);
    }

    /** Sensitive reviewer and decision data require release read + subject approval grants. */
    @Transactional(readOnly=true)
    public Decision read(UUID releaseId) {
        access.require("content-releases:read");
        access.require("simulation-scenarios:approve");
        if(releaseId==null) throw ReleaseException.invalid("releaseId required");
        Decision decision=existing(releaseId);
        if(decision==null) throw ReleaseException.notFound();
        return decision;
    }

    @Transactional
    public Decision review(UUID releaseId, ReviewRequest request) {
        // No JDBC reads, validation or existence leakage before server-side authorization.
        UUID actor=access.require("content-releases:approve");
        access.require("content-releases:read");
        access.require("simulation-scenarios:approve");
        if(releaseId==null || request==null || request.expectedSourceRevision()<1 ||
           request.expectedSnapshotSha256()==null ||
           !request.expectedSnapshotSha256().matches("[0-9a-f]{64}"))
            throw ReleaseException.invalid("Expected source revision and snapshot SHA256 required");
        String decision=request.decision();
        String notes=request.reviewNotes()==null?"":request.reviewNotes().strip();
        if(!("APPROVED".equals(decision) || "REJECTED".equals(decision)) ||
           notes.length()<20 || notes.length()>1000 ||
           ("APPROVED".equals(decision) && !request.videoAndScoringReviewed()))
            throw ReleaseException.invalid("Explicit decision, detailed review notes and approval attestation required");

        // Lock the release to serialize independent decisions; the DB primary key is a final guard.
        List<Candidate> candidates=jdbc.query("""
            SELECT r.release_id,r.source_version_id,r.source_revision,r.release_type,
                   r.release_status,r.resource_type,r.resource_id,r.bank_version,
                   r.source_checksum,r.manifest_checksum,r.created_by AS release_created_by,
                   r.approved_by AS release_approved_by,
                   v.status AS revision_status,v.revision,v.resource_type AS revision_resource_type,
                   v.resource_id AS revision_resource_id,v.created_by AS revision_created_by,
                   v.updated_by AS revision_updated_by,v.approved_by AS revision_approved_by,
                   e.source_version_id AS evidence_version,e.source_revision AS evidence_revision,
                   e.bank_version AS evidence_bank_version,e.snapshot_sha256,
                   e.declared_manifest_sha256,e.media_reference_count,e.captured_by,
                   e.snapshot::text AS frozen_snapshot_text
              FROM admin_content_releases r
              JOIN admin_content_revisions v ON v.version_id=r.source_version_id
              JOIN admin_release_snapshot_evidence e ON e.release_id=r.release_id
             WHERE r.release_id=? FOR UPDATE OF r FOR SHARE OF v,e
            """,ReleaseContentReviewService::candidate,releaseId);
        if(candidates.isEmpty()) throw ReleaseException.notFound();
        Candidate c=candidates.get(0);
        if(!"SIMULATION_BANK".equals(c.releaseType()) ||
           !("CREATED".equals(c.releaseStatus()) || "FAILED".equals(c.releaseStatus())) ||
           c.releaseSourceChecksum()!=null || c.releaseManifestChecksum()!=null ||
           !"APPROVED".equals(c.revisionStatus()) || c.revisionApprover()==null ||
           c.releaseRevision()!=c.revision() || c.revision()!=c.evidenceRevision() ||
           !c.versionId().equals(c.evidenceVersion()) ||
           !"simulation-scenarios".equals(c.resourceType()) ||
           !"simulation-scenarios".equals(c.revisionResourceType()) ||
           !c.resourceId().equals(c.revisionResourceId()) ||
           !c.resourceId().equals(c.evidenceBankVersion()) ||
           c.mediaCount()!=240)
            throw ReleaseException.notApproved();
        if(c.revision()!=request.expectedSourceRevision() ||
           !c.frozenDigest().equals(request.expectedSnapshotSha256()))
            throw ReleaseException.versionConflict();

        // Do not allow the creator/editor/submitter/metadata approver or snapshot capturer
        // to become the independent CONTENT reviewer, including after the metadata status changed.
        if(actor.equals(c.releaseCreator()) || actor.equals(c.metadataApprover()) ||
           actor.equals(c.revisionCreator()) || actor.equals(c.revisionEditor()) ||
           actor.equals(c.revisionApprover()) || actor.equals(c.capturedBy()))
            throw ReleaseException.denied();
        Integer authored=jdbc.queryForObject("""
            SELECT COUNT(*) FROM admin_revision_audit
             WHERE version_id=? AND actor_id=? AND action IN ('CREATE','UPDATE','SUBMIT','APPROVE')
            """,Integer.class,c.versionId(),actor);
        if(authored==null || authored>0) throw ReleaseException.denied();

        // An exact same-actor retry is idempotent, but no decision can ever be revised.
        Decision previous=existing(releaseId);
        if(previous!=null) {
            if(previous.reviewedBy().equals(actor) && previous.sourceRevision()==request.expectedSourceRevision() &&
               previous.snapshotSha256().equals(request.expectedSnapshotSha256()) &&
               previous.decision().equals(decision) && previous.reviewNotes().equals(notes) &&
               previous.videoAndScoringReviewAttested()==request.videoAndScoringReviewed()) return previous;
            throw ReleaseException.versionConflict();
        }

        if(c.frozenText()==null || c.frozenText().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>16*1024*1024 ||
           !ReleaseManifestEvidenceRules.sha256(c.frozenText()).equals(c.frozenDigest()))
            throw ReleaseException.versionConflict();
        // The source bank and frozen evidence must still match; a metadata approval alone never suffices.
        List<String> live=jdbc.query("""
            SELECT snapshot::text FROM simulation_banks
             WHERE bank_version=? AND manifest_sha256=? FOR SHARE
            """,(r,i)->r.getString(1),c.resourceId(),c.frozenManifest());
        if(live.size()!=1 || live.get(0)==null ||
           !ReleaseManifestEvidenceRules.sha256(live.get(0)).equals(c.frozenDigest()))
            throw ReleaseException.versionConflict();
        jdbc.update("""
            INSERT INTO admin_release_content_reviews
              (release_id,source_version_id,source_revision,snapshot_sha256,decision,
               review_notes,video_scoring_review_attested,reviewed_by)
            VALUES (?,?,?,?,?,?,?,?)
            """,releaseId,c.versionId(),c.revision(),c.frozenDigest(),decision,
            notes,request.videoAndScoringReviewed(),actor);
        String trace=MDC.get("traceId");
        if(trace!=null && trace.length()>128) trace=trace.substring(0,128);
        jdbc.update("""
            INSERT INTO admin_release_audit(release_id,actor_id,action,outcome,reason_code,request_id)
            VALUES (?,?,'CONTENT_REVIEW','SUCCESS',?,?)
            """,releaseId,actor,"APPROVED".equals(decision)?"CONTENT_REVIEW_APPROVED":"CONTENT_REVIEW_REJECTED",trace);
        Decision saved=existing(releaseId);
        if(saved==null) throw new IllegalStateException("Content decision not found after insert");
        return saved; // even APPROVED has mediaStorageVerified=false and canPublish=false.
    }
}
