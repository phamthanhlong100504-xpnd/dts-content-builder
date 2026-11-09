package com.dts.content_builder.adminrelease;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ReleaseModel {
    private ReleaseModel() {}
    public record CreateRelease(String releaseType, UUID approvedVersionId, long expectedRevision) {}
    public record Consumer(String service, String status, String receivedVersion,
                           boolean checksumVerified, Instant lastAttemptAt, String lastErrorCode,
                           Instant syncedAt) {}
    public record Release(UUID releaseId, String releaseType, UUID sourceVersionId,
                          long sourceRevision, String resourceType, String resourceId,
                          String bankVersion, String policyVersion, String sourceChecksum,
                          String manifestChecksum, String validationStatus, String releaseStatus,
                          UUID createdBy, UUID approvedBy, UUID publishedBy,
                          Instant createdAt, Instant publishedAt, Instant activatedAt,
                          String lastErrorCode, List<Consumer> consumers) {}
    public record Audit(UUID auditId, UUID releaseId, UUID actorId,
                        String action, String outcome, String reasonCode,
                        String requestId, Instant occurredAt) {}
}
