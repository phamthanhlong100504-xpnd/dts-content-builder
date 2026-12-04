package com.dts.content_builder.api.response;

import java.time.LocalDateTime;

public record BankVersionSummary(
        String bankVersion,
        String status,
        long chapterCount,
        long questionCount,
        LocalDateTime updatedAt
) {
}
