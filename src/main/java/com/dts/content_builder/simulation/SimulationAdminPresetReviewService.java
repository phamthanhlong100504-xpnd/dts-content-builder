package com.dts.content_builder.simulation;

import com.dts.content_builder.adminrelease.ReleaseReconciliationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

/** BE05: one immutable, independent decision per edited preset and exact bank release. */
@Service
public class SimulationAdminPresetReviewService {
    public record Request(UUID bankReleaseId,long expectedRevision,String expectedSnapshotSha256,
                          String decision,boolean videoAndScoringReviewed,String reviewNotes) {}
    public record Review(UUID draftId,UUID bankReleaseId,UUID presetSetId,UUID candidateVersionId,
                         long expectedRevision,String snapshotSha256,String candidateManifestSha256,
                         String bankVersion,String decision,boolean videoAndScoringAttested,
                         String reviewNotes,UUID reviewedBy,Instant reviewedAt) {}
    private record Candidate(UUID draftId,UUID bankDraftId,UUID presetSetId,long revision,String status,
                             String digest,String rawSnapshot,UUID creator,UUID lastEditor,
                             String targetBank,String bankStatus,String releaseStatus,String releaseVersion,
                             String releaseType,String releaseResourceType,
                             UUID releaseCreator,UUID releaseApprover,UUID contentReviewer,UUID snapshotCapturer,
                             UUID versionId,String versionStatus,String versionManifest) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ReleaseReconciliationService reconciliation;
    public SimulationAdminPresetReviewService(JdbcTemplate jdbc,ObjectMapper json,
                                              ReleaseReconciliationService reconciliation) {
        this.jdbc=jdbc;this.json=json;this.reconciliation=reconciliation;
    }
    private static Review map(ResultSet r,int i)throws SQLException {
        return new Review(r.getObject("draft_id",UUID.class),r.getObject("bank_release_id",UUID.class),
            r.getObject("preset_set_id",UUID.class),r.getObject("candidate_version_id",UUID.class),
            r.getLong("expected_revision"),r.getString("snapshot_sha256"),r.getString("candidate_manifest_sha256"),
            r.getString("bank_version"),r.getString("decision"),r.getBoolean("video_scoring_attested"),
            r.getString("review_notes"),r.getObject("reviewed_by",UUID.class),r.getTimestamp("reviewed_at").toInstant());
    }
    private Review existing(UUID draftId) {
        return jdbc.query("SELECT * FROM admin_simulation_preset_reviews WHERE draft_id=?",SimulationAdminPresetReviewService::map,draftId)
            .stream().findFirst().orElse(null);
    }
    private static Candidate candidate(ResultSet r,int i)throws SQLException {
        return new Candidate(r.getObject("draft_id",UUID.class),r.getObject("bank_draft_id",UUID.class),
            r.getObject("preset_set_id",UUID.class),r.getLong("revision"),r.getString("status"),
            r.getString("snapshot_sha256"),r.getString("snapshot"),
            r.getObject("created_by",UUID.class),r.getObject("last_edited_by",UUID.class),
            r.getString("target_bank_version"),r.getString("bank_status"),r.getString("release_status"),
            r.getString("resource_id"),r.getString("release_type"),r.getString("resource_type"),
            r.getObject("release_creator",UUID.class),r.getObject("release_approver",UUID.class),
            r.getObject("content_reviewer",UUID.class),r.getObject("snapshot_capturer",UUID.class),r.getObject("preset_version_id",UUID.class),
            r.getString("version_status"),r.getString("version_manifest"));
    }
    @Transactional(readOnly=true)
    public Review read(UUID draftId) {
        SimulationAdminAccess.require("simulation-exam-sets","read");
        SimulationAdminAccess.require("content-releases","read");
        if(draftId==null)throw SimulationBankException.invalid("draftId required");
        Review previous=existing(draftId);
        if(previous==null)throw new SimulationBankException(404,"SIM-404","Preset review not found");
        return previous;
    }
    @Transactional
    public Review review(UUID draftId,Request request) {
        UUID actor=SimulationAdminAccess.require("simulation-exam-sets","approve");
        SimulationAdminAccess.require("content-releases","approve");
        SimulationAdminAccess.require("content-releases","read");
        if(draftId==null || request==null || request.bankReleaseId()==null || request.expectedRevision()<1 ||
           !SimulationAdminDraftRules.digest(request.expectedSnapshotSha256()))
            throw SimulationBankException.invalid("Exact draft revision, SHA256 and bank release required");
        String notes=request.reviewNotes()==null?"":request.reviewNotes().strip();
        if(!("APPROVED".equals(request.decision()) || "REJECTED".equals(request.decision())) || notes.length()<20 ||
           notes.length()>1000 || ("APPROVED".equals(request.decision()) && !request.videoAndScoringReviewed()))
            throw SimulationBankException.invalid("Explicit decision, detailed notes and scoring attestation required");
        // Lock release first; the edit/review remains immutable and cannot replace a previous decision.
        var candidates=jdbc.query("""
            SELECT d.draft_id,d.bank_draft_id,d.preset_set_id,d.revision,d.status,d.snapshot_sha256,
                   d.snapshot::text AS snapshot,d.created_by,d.last_edited_by,
                   b.target_bank_version,b.status AS bank_status,
                   r.release_status,r.resource_id,r.release_type,r.resource_type,
                   r.created_by AS release_creator,r.approved_by AS release_approver,
                   cr.reviewed_by AS content_reviewer,e.captured_by AS snapshot_capturer,
                   v.preset_version_id,v.status AS version_status,v.manifest_sha256 AS version_manifest
              FROM admin_content_releases r
              JOIN admin_simulation_bank_drafts b ON b.target_bank_version=r.resource_id
              JOIN admin_simulation_preset_drafts d ON d.bank_draft_id=b.draft_id
              JOIN simulation_preset_versions v ON v.preset_set_id=d.preset_set_id
                    AND v.bank_version=b.target_bank_version
                    AND v.snapshot=d.snapshot
              JOIN admin_release_content_reviews cr ON cr.release_id=r.release_id
              JOIN admin_release_snapshot_evidence e ON e.release_id=r.release_id
             WHERE r.release_id=? AND d.draft_id=?
             FOR UPDATE OF r,d
        """,SimulationAdminPresetReviewService::candidate,request.bankReleaseId(),draftId);
        if(candidates.size()!=1)throw SimulationBankException.conflict("Exact staged preset candidate not available");
        Candidate c=candidates.get(0);
        if(!"STAGED".equals(c.status()) || !"STAGED".equals(c.bankStatus()) ||
           !"DRAFT".equals(c.versionStatus()) || !"READY".equals(c.releaseStatus()) ||
           !"SIMULATION_BANK".equals(c.releaseType()) ||
           !"simulation-scenarios".equals(c.releaseResourceType()) ||
           !Objects.equals(c.releaseVersion(),c.targetBank()) ||
           !c.digest().equals(request.expectedSnapshotSha256()) || c.revision()!=request.expectedRevision())
            throw SimulationBankException.conflict("Staged preset/release identity or revision has changed");
        PresetSnapshot snapshot;
        try{snapshot=json.readValue(c.rawSnapshot(),PresetSnapshot.class);}
        catch(Exception ex){throw SimulationBankException.conflict("Staged preset snapshot cannot be decoded");}
        if(!SimulationPresetCatalog.hash(snapshot).equals(c.versionManifest()) ||
           !snapshot.bankVersion().equals(c.targetBank()) ||
           !SimulationAdminDraftRules.digest(c.digest()))
            throw SimulationBankException.conflict("Staged preset checksum differs from immutable candidate");
        if(actor.equals(c.creator()) || actor.equals(c.lastEditor()) || actor.equals(c.releaseCreator()) ||
           actor.equals(c.releaseApprover()) || actor.equals(c.contentReviewer()) ||
           actor.equals(c.snapshotCapturer()))
            throw SimulationBankException.conflict("Independent reviewer cannot approve own/editors' content");
        Integer authorship=jdbc.queryForObject("""
            SELECT count(*) FROM admin_simulation_draft_audit
             WHERE draft_type='PRESET' AND draft_id=? AND actor_id=?
               AND action NOT LIKE 'REVIEW_%'
        """,Integer.class,draftId,actor);
        if(authorship==null || authorship>0)
            throw SimulationBankException.conflict("An author/editor cannot independently review the same preset");
        Review previous=existing(draftId);
        if(previous!=null){
            if(previous.reviewedBy().equals(actor) && previous.bankReleaseId().equals(request.bankReleaseId()) &&
               previous.expectedRevision()==request.expectedRevision() && previous.snapshotSha256().equals(c.digest()) &&
               previous.decision().equals(request.decision()) && previous.videoAndScoringAttested()==request.videoAndScoringReviewed() &&
               previous.reviewNotes().equals(notes))return previous;
            throw SimulationBankException.conflict("Immutable preset decision already exists");
        }
        var report=reconciliation.reconcile(request.bankReleaseId());
        if(!report.canPublish() || !report.contentApproved() || !report.mediaStorageVerified() || !report.consumerPrepared())
            throw SimulationBankException.conflict("Approved bank, Media proof and Practice ACK are required for preset review");
        jdbc.update("""
            INSERT INTO admin_simulation_preset_reviews
              (draft_id,bank_release_id,preset_set_id,candidate_version_id,expected_revision,
               snapshot_sha256,candidate_manifest_sha256,bank_version,decision,video_scoring_attested,review_notes,reviewed_by)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
        """,draftId,request.bankReleaseId(),c.presetSetId(),c.versionId(),c.revision(),c.digest(),
           c.versionManifest(),c.targetBank(),request.decision(),request.videoAndScoringReviewed(),notes,actor);
        String trace=MDC.get("traceId");if(trace!=null && trace.length()>128)trace=trace.substring(0,128);
        jdbc.update("INSERT INTO admin_simulation_draft_audit(draft_id,draft_type,actor_id,action,revision,snapshot_sha256,correlation_id) VALUES(?,'PRESET',?,?,?,?,?)",
            draftId,actor,"REVIEW_"+request.decision(),c.revision(),c.digest(),trace);
        return existing(draftId);
    }
}
