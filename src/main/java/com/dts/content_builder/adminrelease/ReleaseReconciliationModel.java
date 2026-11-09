package com.dts.content_builder.adminrelease;

import java.util.List;
import java.util.UUID;

/** Diagnostics, never a release readiness certificate. */
public final class ReleaseReconciliationModel {
    private ReleaseReconciliationModel() {}

    public record Report(
        UUID releaseId, UUID sourceVersionId, long sourceRevision,
        String releaseType, String bankVersion, String releaseStatus,
        boolean approvedMetadataUnchanged,
        boolean frozenSnapshotPresent, boolean frozenSnapshotMatchesCurrent,
        boolean independentContentReviewPresent, boolean contentApproved,
        boolean mediaStorageVerified, boolean consumerPrepared,
        boolean canPublish, List<String> blockingReasons
    ) {}
}
