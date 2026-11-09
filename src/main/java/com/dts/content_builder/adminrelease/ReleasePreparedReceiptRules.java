package com.dts.content_builder.adminrelease;

/** Strict additional readiness gate. Never treats PREPARED as ACTIVE. */
public final class ReleasePreparedReceiptRules {
    private ReleasePreparedReceiptRules() {}
    public static boolean canActivate(boolean supportedType,boolean metadataApproved,
        boolean independentReviewApproved,boolean frozenSnapshotMatches,
        boolean mediaCoverageComplete,boolean exactReadyLedger,boolean consumerPrepared) {
        return supportedType && metadataApproved && independentReviewApproved &&
            frozenSnapshotMatches && mediaCoverageComplete && exactReadyLedger && consumerPrepared;
    }
}
