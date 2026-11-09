package com.dts.content_builder.adminrelease;

import java.time.Instant;
import java.util.UUID;

/** One server-captured, immutable candidate snapshot. Never a publication certificate. */
public final class ReleaseSnapshotCaptureModel {
    private ReleaseSnapshotCaptureModel() {}

    /** Client values are optimistic concurrency expectations, NOT approval or source payload. */
    public record CaptureRequest(long expectedSourceRevision, String expectedSnapshotSha256) {}

    public record CapturedEvidence(
        UUID releaseId, UUID sourceVersionId, long sourceRevision,
        String releaseType, String bankVersion,
        String snapshotSha256, String declaredManifestSha256,
        int mediaReferenceCount, UUID capturedBy, Instant capturedAt,
        String reviewState, boolean contentApproved, boolean mediaStorageVerified,
        boolean canPublish, boolean canRetireMedia
    ) {}
}
