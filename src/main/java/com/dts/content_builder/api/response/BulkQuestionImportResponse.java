package com.dts.content_builder.api.response;

import java.util.List;

public record BulkQuestionImportResponse(
        String mode,
        String bankVersion,
        int totalReceived,
        int createdCount,
        int revisedCount,
        int skippedCount,
        int chaptersCreatedOrUpdated,
        List<String> kafkaTopicsTriggered
) {
}
