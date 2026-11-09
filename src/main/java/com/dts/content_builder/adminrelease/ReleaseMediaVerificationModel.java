package com.dts.content_builder.adminrelease;

import java.util.List;
import java.util.UUID;

public final class ReleaseMediaVerificationModel {
    private ReleaseMediaVerificationModel() {}
    /** Proof coverage never equals permission to activate a release. */
    public record Status(UUID releaseId,String snapshotSha256,int expectedMedia,
                         int verifiedMedia,int pendingMedia,boolean mediaStorageVerified,
                         boolean consumerPrepared,boolean canPublish,List<UUID> pendingMediaIds) {}
    public record Batch(UUID releaseId,int attempted,int recorded,int rejected,
                        Status status,List<String> blockingReasons) {}
}
