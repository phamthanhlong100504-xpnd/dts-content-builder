package com.dts.content_builder.adminrevision;

import java.time.Instant;
import java.util.UUID;

public final class RevisionModel {
    private RevisionModel() { }
    /** Deliberately typed, editorial staging metadata only. Domain-specific content editing,
     * media and scoring are not enabled until validated adapters in BE03/BE05.
     */
    public record DraftMetadata(String title, String description, String note) { }
    public record CreateRequest(String resourceType, String resourceId, String changeImpact,
                                UUID sourceVersionId, DraftMetadata content) { }
    public record SaveRequest(long expectedRevision, DraftMetadata content) { }
    public record ActionRequest(long expectedRevision, String reason) { }
    public record Revision(UUID versionId, String resourceType, String resourceId,
        long versionNumber, long revision, String status, String changeImpact,
        UUID sourceVersionId, DraftMetadata content, Long validationRevision,
        UUID createdBy, Instant createdAt, UUID updatedBy, Instant updatedAt,
        UUID approvedBy, Instant approvedAt, UUID publishedBy, Instant publishedAt) { }
    public record Validation(UUID versionId, long revision, String status, boolean valid, String checkedAt,
                             java.util.List<String> errors) { }
    public record Audit(UUID auditId, UUID actorId, String action, String resourceType,
        String resourceId, UUID versionId, Instant occurredAt, String reason,
        String requestId, String result) { }
}
