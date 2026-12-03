package com.dts.content_builder.api.response;

import java.util.List;
import java.util.UUID;

/** Published question catalog payload consumed by dts-practice HTTP sync. */
public record InternalPracticeQuestionSyncResponse(
        String bankVersion,
        List<SyncedQuestion> questions
) {
    public record SyncedQuestion(
            UUID contentBuilderQuestionId,
            Integer sourceQuestionId,
            int chapter,
            String questionText,
            List<SyncedOption> options,
            String correctAnswer,
            boolean isCritical,
            List<String> applicableLicenses,
            List<String> criticalLicenses,
            String explanation,
            UUID mediaFileId
    ) {}

    public record SyncedOption(
            String label,
            String text
    ) {}
}
