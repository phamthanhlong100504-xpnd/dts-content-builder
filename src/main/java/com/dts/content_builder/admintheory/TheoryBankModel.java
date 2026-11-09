package com.dts.content_builder.admintheory;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

public final class TheoryBankModel {
    private TheoryBankModel() {}
    public record CreateDraft(String sourceBankVersion, String targetBankVersion) {}
    public record EditQuestion(long expectedRevision, JsonNode changes) {}
    public record CheckRequest(long expectedRevision) {}
    public record Version(String bankVersion, String status, UUID draftId, String sourceBankVersion,
                          long revision, long totalQuestions, boolean learnerVisible) {}
    public record Item(int sourceQuestionId, UUID questionId, String bankVersion, String status,
                       int chapterId, String questionText, boolean isCritical,
                       boolean hasMedia, List<String> applicableLicenses, long revision,
                       String contentOrigin) {}
    public record Page<T>(List<T> content, int page, int size, long totalElements) {}
    public record Detail(int sourceQuestionId, UUID questionId, String bankVersion, String status,
                         JsonNode payload, long rowRevision, long bankRevision,
                         String changeImpact, String contentOrigin) {}
    public record Draft(UUID draftId, String sourceBankVersion, String targetBankVersion,
                        String status, long revision, String sourceSha256) {}
    public record Change(int sourceQuestionId, String impact, List<String> fields) {}
    public record Validation(UUID draftId, long revision, boolean structurallyValid,
                             boolean canPublish, int totalQuestions, int totalCritical,
                             int withMedia, List<String> errors, List<String> blockers) {}
}
