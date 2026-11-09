package com.dts.content_builder.adminrelease;

import java.util.List;
import java.util.UUID;

/** Read-only evidence of one candidate, NOT a release certificate. */
public final class ReleaseManifestEvidenceModel {
    private ReleaseManifestEvidenceModel() {}
    public record Evidence(UUID releaseId, UUID sourceVersionId, long sourceRevision,
        String releaseType, String resourceId, boolean approvedMetadataUnchanged,
        boolean candidateFound, boolean candidateStructureVerified,
        String candidateSnapshotSha256, String declaredBankManifestSha256,
        int observedMediaReferences, boolean mediaLiveVerified,
        boolean manifestBoundToApproval, boolean canPublish,
        List<String> blockingReasons) {}
}
