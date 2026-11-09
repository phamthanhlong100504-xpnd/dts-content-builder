package com.dts.content_builder.admincontent;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.time.Instant;
import java.util.UUID;

public final class AdminContentModel {
    private AdminContentModel() {}
    public record Item(UUID id,String kind,String status,JsonNode payload) {}
    public record Page(List<Item> content,int page,int size,long total) {}
    /** A resumable draft listing does not expose the source or edited payload. */
    public record DraftSummary(UUID draftId,String kind,UUID sourceId,String proposedVersion,
                               String state,long revision,Instant updatedAt) {}
    public record DraftPage(List<DraftSummary> content,int page,int size,long total) {}
    public record Clone(String proposedVersion) {}
    public record Patch(long expectedRevision,JsonNode changes,String reason) {}
    public record Validate(long expectedRevision) {}
    public record Draft(UUID draftId,String kind,UUID sourceId,String sourceStatus,
         String proposedVersion,String state,long revision,JsonNode payload,boolean canPublish,List<String> blockers) {}
    public record Validation(UUID draftId,long revision,boolean structurallyValid,boolean canPublish,List<String> errors,List<String> blockers) {}
    public record BankCheck(String kind,String bankVersion,long publishedCount,boolean structurallyValid,boolean canPublish,List<String> errors,List<String> blockers) {}
    public record Audit(UUID id,String action,long revision,String message) {}
}
