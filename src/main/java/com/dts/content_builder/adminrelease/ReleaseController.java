package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseModel.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Stage 4 only: release ledger APIs. No workflow actions are exposed yet. */
@RestController
@RequestMapping("/api/v1/content-builder/admin/releases")
public class ReleaseController {
    private final ReleaseService service;
    private final ReleaseValidationService validation;
    private final ReleaseManifestEvidenceService evidence;
    private final ReleaseSnapshotCaptureService snapshotCapture;
    private final ReleaseContentReviewService contentReview;
    private final ReleaseReconciliationService reconciliation;
    private final ReleaseMediaVerificationService mediaVerification;
    private final ReleasePracticeSyncService practiceSync;
    public ReleaseController(ReleaseService service,ReleaseValidationService validation,
                             ReleaseManifestEvidenceService evidence, ReleaseSnapshotCaptureService snapshotCapture,
                             ReleaseContentReviewService contentReview, ReleaseReconciliationService reconciliation,
                             ReleaseMediaVerificationService mediaVerification,ReleasePracticeSyncService practiceSync){
        this.service=service; this.validation=validation; this.evidence=evidence; this.snapshotCapture=snapshotCapture; this.contentReview=contentReview; this.reconciliation=reconciliation; this.mediaVerification=mediaVerification;this.practiceSync=practiceSync;
    }
    private <T> ResponseEntity<T> ok(T response){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);}
    @GetMapping public ResponseEntity<List<Release>> list(@RequestParam(defaultValue="20") int limit) {
        return ok(service.list(limit));
    }
    @PostMapping public ResponseEntity<Release> create(@RequestBody CreateRelease request) {
        return ok(service.create(request));
    }
    @GetMapping("/{releaseId}") public ResponseEntity<Release> detail(@PathVariable UUID releaseId) {
        return ok(service.detail(releaseId));
    }
    /** Stage 5A: records fail-closed diagnostics; NOT a publish or READY action. */
    @PostMapping("/{releaseId}/validate")
    public ResponseEntity<ReleaseValidationModel.ValidationReport> validate(@PathVariable UUID releaseId) {
        return ok(validation.validate(releaseId));
    }
    /** Stage 5B1: provenance inspection only. Never binds or promotes a release. */
    @GetMapping("/{releaseId}/manifest-evidence")
    public ResponseEntity<ReleaseManifestEvidenceModel.Evidence> manifestEvidence(@PathVariable UUID releaseId) {
        return ok(evidence.inspect(releaseId));
    }
    /** Stage 5B3A: freeze server-owned candidate evidence for independent content review.
     * This is NOT content approval, Media certification, READY, publish or activation.
     */
    @PostMapping("/{releaseId}/capture-review-evidence")
    public ResponseEntity<ReleaseSnapshotCaptureModel.CapturedEvidence> captureReviewEvidence(
            @PathVariable UUID releaseId,
            @RequestBody ReleaseSnapshotCaptureModel.CaptureRequest request) {
        return ok(snapshotCapture.capture(releaseId,request));
    }
    @GetMapping("/{releaseId}/review-evidence")
    public ResponseEntity<ReleaseSnapshotCaptureModel.CapturedEvidence> reviewEvidence(
            @PathVariable UUID releaseId) {
        return ok(snapshotCapture.read(releaseId));
    }
    /** Stage 5B3B: independent human attestation bound to immutable SHA256.
     * Content review does not verify Media storage or authorize release publication.
     */
    @PostMapping("/{releaseId}/content-review")
    public ResponseEntity<ReleaseContentReviewModel.Decision> contentReview(
            @PathVariable UUID releaseId,
            @RequestBody ReleaseContentReviewModel.ReviewRequest request) {
        return ok(contentReview.review(releaseId,request));
    }
    @GetMapping("/{releaseId}/content-review")
    public ResponseEntity<ReleaseContentReviewModel.Decision> readContentReview(@PathVariable UUID releaseId) {
        return ok(contentReview.read(releaseId));
    }
    /** Stage 5B4A: read-only approval/snapshot reconciliation; NOT a release certificate. */
    @GetMapping("/{releaseId}/approval-reconciliation")
    public ResponseEntity<ReleaseReconciliationModel.Report> approvalReconciliation(@PathVariable UUID releaseId) {
        return ok(reconciliation.reconcile(releaseId));
    }
    /** Grouped BE02 verification: four frozen-snapshot objects per request, server-to-server.
     * Caller JWT is revalidated by Media. Never accepts client Media IDs or hashes.
     */
    @PostMapping("/{releaseId}/verify-media")
    public ResponseEntity<ReleaseMediaVerificationModel.Batch> verifyMedia(
            @PathVariable UUID releaseId,
            @RequestParam(defaultValue="4") int limit,
            @RequestHeader(org.springframework.http.HttpHeaders.AUTHORIZATION) String authorization) {
        return ok(mediaVerification.verifyBatch(releaseId,limit,authorization));
    }
    @GetMapping("/{releaseId}/media-verification")
    public ResponseEntity<ReleaseMediaVerificationModel.Status> mediaVerification(@PathVariable UUID releaseId) {
        return ok(mediaVerification.inspect(releaseId));
    }
    /** Bundled BE02: stage exact reviewed snapshot in Practice; never activate. */
    @PostMapping("/{releaseId}/prepare")
    public ResponseEntity<ReleasePracticeSyncService.SyncStatus> prepare(@PathVariable UUID releaseId) {
        return ok(practiceSync.prepare(releaseId));
    }
    @GetMapping("/{releaseId}/sync-status")
    public ResponseEntity<ReleasePracticeSyncService.SyncStatus> syncStatus(@PathVariable UUID releaseId) {
        return ok(practiceSync.status(releaseId));
    }
    /** Retry is identical to idempotent prepare, never a bypass around proof validation. */
    @PostMapping("/{releaseId}/retry")
    public ResponseEntity<ReleasePracticeSyncService.SyncStatus> retry(@PathVariable UUID releaseId) {
        return ok(practiceSync.prepare(releaseId));
    }
    @GetMapping("/{releaseId}/audit") public ResponseEntity<List<Audit>> audit(@PathVariable UUID releaseId) {
        return ok(service.audit(releaseId));
    }
}
