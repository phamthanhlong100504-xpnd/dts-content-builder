package com.dts.content_builder.adminrelease;

import java.time.Instant;
import java.util.UUID;

/** Decision on an exact immutable snapshot, not a Media, sync or publication certificate. */
public final class ReleaseContentReviewModel {
    private ReleaseContentReviewModel() {}

    /** An attestation is a human declaration; the backend does not infer that a video was watched. */
    public record ReviewRequest(long expectedSourceRevision, String expectedSnapshotSha256,
                                String decision, String reviewNotes,
                                boolean videoAndScoringReviewed) {}

    public record Decision(UUID releaseId, UUID sourceVersionId, long sourceRevision,
                           String snapshotSha256, String decision, String reviewNotes,
                           boolean videoAndScoringReviewAttested,
                           UUID reviewedBy, Instant reviewedAt,
                           boolean contentApproved, boolean mediaStorageVerified,
                           boolean canPublish, boolean canRetireMedia) {}
}
