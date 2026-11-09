package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseReconciliationModel.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only cross-check of metadata approval, frozen simulation snapshot,
 * independent review, Media storage proofs and durable Practice PREPARED ACK.
 * Readiness is NOT an ACTIVE receipt; BE05 re-checks live Practice HMAC ACK
 * immediately before its atomic bank/preset pointer transaction.
 */
@Service
public class ReleaseReconciliationService {
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;
    private final ReleaseMediaProofLedger proofLedger;

    @Autowired
    public ReleaseReconciliationService(JdbcTemplate jdbc, ReleaseAccess access,
                                        ReleaseMediaProofLedger proofLedger) {
        this.jdbc=jdbc; this.access=access; this.proofLedger=proofLedger;
    }
    /** Compatibility for isolated V12 regression fixtures that deliberately have no V13. */
    ReleaseReconciliationService(JdbcTemplate jdbc, ReleaseAccess access) {
        this.jdbc=jdbc; this.access=access; this.proofLedger=null;
    }

    private record Source(
        UUID releaseId, UUID sourceVersionId, long sourceRevision,
        String releaseType, String resourceType, String resourceId,
        String releaseStatus, String sourceChecksum, String manifestChecksum,
        String revisionStatus, long actualRevision, String revisionResourceType,
        String revisionResourceId, UUID metadataApprovedBy,
        UUID evidenceSourceVersionId, Long evidenceRevision, String evidenceBankVersion,
        String frozenDigest, String frozenManifest, String frozenSnapshot,
        Integer frozenMediaCount,
        UUID decisionSourceVersionId, Long decisionRevision, String decisionDigest,
        String decision, Boolean scoringAttested,
        String consumerStatus, String consumerVersion, Boolean consumerVerified
    ) {}

    private static Source mapped(ResultSet r, int i) throws SQLException {
        long eRev=r.getLong("evidence_revision");
        Long evidenceRevision=r.wasNull()?null:eRev;
        long cRev=r.getLong("decision_revision");
        Long decisionRevision=r.wasNull()?null:cRev;
        int count=r.getInt("frozen_media_count");
        Integer frozenCount=r.wasNull()?null:count;
        return new Source(
            r.getObject("release_id",UUID.class),r.getObject("source_version_id",UUID.class),
            r.getLong("source_revision"),r.getString("release_type"),r.getString("resource_type"),
            r.getString("resource_id"),r.getString("release_status"),
            r.getString("source_checksum"),r.getString("manifest_checksum"),
            r.getString("revision_status"),r.getLong("revision_number"),
            r.getString("revision_resource_type"),r.getString("revision_resource_id"),
            r.getObject("metadata_approved_by",UUID.class),
            r.getObject("evidence_version_id",UUID.class),evidenceRevision,
            r.getString("evidence_bank_version"),r.getString("frozen_digest"),
            r.getString("frozen_manifest"),r.getString("frozen_snapshot"),frozenCount,
            r.getObject("decision_version_id",UUID.class),decisionRevision,
            r.getString("decision_digest"),r.getString("decision"),
            r.getObject("scoring_attested",Boolean.class),
            r.getString("consumer_status"),r.getString("consumer_received_version"),
            r.getObject("consumer_checksum_verified",Boolean.class)
        );
    }

    private static void block(List<String> blockers,String code) {
        if(!blockers.contains(code)) blockers.add(code);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Report reconcile(UUID releaseId) {
        // Deny anonymous/learner callers before database access or not-found disclosure.
        access.require("content-releases:read");
        if(releaseId==null) throw ReleaseException.invalid("releaseId required");
        List<Source> rows=jdbc.query("""
            SELECT r.release_id,r.source_version_id,r.source_revision,r.release_type,
                   r.resource_type,r.resource_id,r.release_status,
                   r.source_checksum,r.manifest_checksum,
                   v.status AS revision_status,v.revision AS revision_number,
                   v.resource_type AS revision_resource_type,v.resource_id AS revision_resource_id,
                   v.approved_by AS metadata_approved_by,
                   e.source_version_id AS evidence_version_id,e.source_revision AS evidence_revision,
                   e.bank_version AS evidence_bank_version,e.snapshot_sha256 AS frozen_digest,
                   e.declared_manifest_sha256 AS frozen_manifest,e.snapshot::text AS frozen_snapshot,
                   e.media_reference_count AS frozen_media_count,
                   c.source_version_id AS decision_version_id,c.source_revision AS decision_revision,
                   c.snapshot_sha256 AS decision_digest,c.decision,
                   c.video_scoring_review_attested AS scoring_attested,
                   ack.status AS consumer_status,ack.received_version AS consumer_received_version,
                   ack.checksum_verified AS consumer_checksum_verified
              FROM admin_content_releases r
              JOIN admin_content_revisions v ON v.version_id=r.source_version_id
              LEFT JOIN admin_release_snapshot_evidence e ON e.release_id=r.release_id
              LEFT JOIN admin_release_content_reviews c ON c.release_id=r.release_id
              LEFT JOIN admin_release_consumers ack ON ack.release_id=r.release_id AND ack.consumer='PRACTICE'
             WHERE r.release_id=?
            """,ReleaseReconciliationService::mapped,releaseId);
        if(rows.isEmpty()) throw ReleaseException.notFound();
        Source s=rows.get(0);
        // Subject-specific grant protects the revision, digest and reviewer state.
        access.require(s.resourceType()+":publish");
        List<String> blockers=new ArrayList<>();
        if(!"SIMULATION_BANK".equals(s.releaseType()) ||
           !"simulation-scenarios".equals(s.resourceType())) {
            block(blockers,"CONTENT_TYPE_RECONCILIATION_UNSUPPORTED");
        }
        boolean metadata="APPROVED".equals(s.revisionStatus()) &&
            s.metadataApprovedBy()!=null && s.sourceRevision()==s.actualRevision() &&
            s.resourceType().equals(s.revisionResourceType()) &&
            s.resourceId().equals(s.revisionResourceId());
        if(!metadata) block(blockers,"SOURCE_METADATA_APPROVAL_OR_REVISION_CHANGED");
        // Earlier stages have no prepared ACK and must never become ready by inference.
        // A READY release must instead carry the exact checksum of the frozen bank.
        boolean beforePrepare=("CREATED".equals(s.releaseStatus()) || "FAILED".equals(s.releaseStatus())) &&
            s.sourceChecksum()==null && s.manifestChecksum()==null;
        boolean readyLedger="READY".equals(s.releaseStatus()) && s.frozenDigest()!=null &&
            s.frozenManifest()!=null && s.frozenDigest().equals(s.sourceChecksum()) &&
            s.frozenManifest().equals(s.manifestChecksum());
        if(!beforePrepare && !readyLedger)
            block(blockers,"RELEASE_LEDGER_NOT_IN_PREPUBLICATION_OR_EXACT_READY_STATE");
        boolean frozen=s.frozenDigest()!=null;
        if(!frozen) block(blockers,"FROZEN_SNAPSHOT_MISSING");
        boolean snapshotMatches=false;
        if(frozen && "SIMULATION_BANK".equals(s.releaseType()) && metadata) {
            boolean frozenValid=s.sourceVersionId().equals(s.evidenceSourceVersionId()) &&
                s.evidenceRevision()!=null && s.sourceRevision()==s.evidenceRevision() &&
                s.resourceId().equals(s.evidenceBankVersion()) &&
                s.frozenMediaCount()!=null && s.frozenMediaCount()==240 &&
                s.frozenSnapshot()!=null &&
                s.frozenSnapshot().getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=16*1024*1024 &&
                s.frozenDigest().equals(ReleaseManifestEvidenceRules.sha256(s.frozenSnapshot()));
            if(frozenValid) {
                List<String[]> live=jdbc.query("""
                    SELECT snapshot::text,manifest_sha256 FROM simulation_banks WHERE bank_version=?
                    """,(r,i)->new String[]{r.getString(1),r.getString(2)},s.resourceId());
                snapshotMatches=live.size()==1 && live.get(0)[0]!=null &&
                    s.frozenManifest().equals(live.get(0)[1]) &&
                    s.frozenDigest().equals(ReleaseManifestEvidenceRules.sha256(live.get(0)[0]));
            }
        }
        if(frozen && !snapshotMatches) block(blockers,"SNAPSHOT_DIGEST_OR_SOURCE_DRIFT");
        boolean reviewed=s.decision()!=null;
        if(!reviewed) block(blockers,"INDEPENDENT_CONTENT_REVIEW_MISSING");
        boolean approved=metadata && snapshotMatches && reviewed &&
            "APPROVED".equals(s.decision()) && Boolean.TRUE.equals(s.scoringAttested()) &&
            s.sourceVersionId().equals(s.decisionSourceVersionId()) &&
            s.decisionRevision()!=null && s.sourceRevision()==s.decisionRevision() &&
            s.frozenDigest().equals(s.decisionDigest());
        if(reviewed && !approved) block(blockers,"CONTENT_REVIEW_REJECTED_OR_MISMATCHED");
        // Proof coverage is fresh and derived from the exact approved, immutable snapshot;
        // it never substitutes for Practice ACK or authorizes the public release.
        boolean mediaVerified=false;
        if(approved && proofLedger!=null) {
            try {
                mediaVerified=proofLedger.coverage(s.releaseId(),s.frozenDigest(),s.frozenSnapshot()).complete();
            } catch(RuntimeException ignored) {mediaVerified=false;}
        }
        if(!mediaVerified) block(blockers,"MEDIA_STORAGE_PROOF_NOT_BOUND_TO_RELEASE");
        // Durable PREPARED receipt is not an ACTIVE receipt. The activation service
        // also queries the live Practice gateway, verifying HMAC and both digests.
        boolean consumerPrepared="PREPARED".equals(s.consumerStatus()) &&
            s.resourceId().equals(s.consumerVersion()) &&
            Boolean.TRUE.equals(s.consumerVerified());
        if(!consumerPrepared)block(blockers,"PRACTICE_CONSUMER_NOT_PREPARED_OR_ACKNOWLEDGED");
        boolean canPublish=ReleasePreparedReceiptRules.canActivate(
            "SIMULATION_BANK".equals(s.releaseType()) && "simulation-scenarios".equals(s.resourceType()),
            metadata,approved,snapshotMatches,mediaVerified,readyLedger,consumerPrepared);
        return new Report(s.releaseId(),s.sourceVersionId(),s.sourceRevision(),s.releaseType(),
            s.resourceId(),s.releaseStatus(),metadata,frozen,snapshotMatches,reviewed,
            approved,mediaVerified,consumerPrepared,canPublish,List.copyOf(blockers));
    }
}
