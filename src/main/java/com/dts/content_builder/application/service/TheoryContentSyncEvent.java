package com.dts.content_builder.application.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TheoryContentSyncEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        UUID contentBuilderQuestionId,
        UUID previousQuestionId,
        UUID logicalQuestionId,
        Integer questionVersion,
        String bankVersion,
        Integer sourceQuestionId,
        String questionType,
        String content,
        List<OptionPayload> options,
        String correctAnswer,
        Boolean isCritical,
        List<String> applicableLicenses,
        List<String> criticalLicenses,
        String explanation,
        UUID mediaFileId,
        UUID chapterId,
        Integer chapterNumber,
        String chapterTitle,
        String chapterStatus,
        UUID replacedByQuestionId
) {
    public record OptionPayload(
            String key,
            String text,
            boolean isCorrect,
            int sortOrder
    ) {}
}
