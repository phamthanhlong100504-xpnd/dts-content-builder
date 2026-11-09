package com.dts.content_builder.adminworkflow;

import java.util.List;
import java.util.UUID;

public final class ReviewBridgeModel {
    private ReviewBridgeModel(){}
    public record Submit(long expectedRevision,String title,String description,String reason){}
    public record ReviewStatus(String kind,UUID draftId,UUID revisionId,long frozenDraftRevision,
        String revisionStatus,String resourceType,String resourceId,String frozenSha256,
        boolean sourceIntegrityVerified,boolean approvedMetadata,boolean canPublish,
        List<String> blockers){}
}
