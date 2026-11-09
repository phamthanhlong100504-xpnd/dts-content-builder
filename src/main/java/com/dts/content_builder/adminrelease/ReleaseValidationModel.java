package com.dts.content_builder.adminrelease;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Deliberately reports FAILED until a version-bound, independently verified manifest exists. */
public final class ReleaseValidationModel {
    private ReleaseValidationModel() {}
    public record ValidationReport(UUID releaseId, String releaseType, String validationStatus,
            Instant checkedAt, List<String> passedChecks, List<String> failedChecks,
            List<String> warnings, List<String> blockingErrors,
            boolean manifestBound, boolean canPublish, boolean persisted) {}
}
