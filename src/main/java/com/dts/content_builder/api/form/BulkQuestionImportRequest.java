package com.dts.content_builder.api.form;

import com.dts.content_builder.application.enums.QuestionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;
import java.util.UUID;

@Data
public class BulkQuestionImportRequest {

    @NotBlank(message = "mode is required (OFFICIAL or CUSTOM)")
    private String mode;

    private String bankVersion;

    private Boolean archivePreviousBankVersion;

    private Boolean publishImmediately;

    private String onDuplicate; // SKIP or REVISE (used for OFFICIAL)

    @NotEmpty(message = "items must not be empty")
    @Valid
    private List<ImportItem> items;

    @Data
    public static class ImportItem {
        private Integer sourceQuestionId;
        private Integer chapterNumber;
        private String content;
        private QuestionType questionType;
        private List<QuestionOptionItemRequest> options;
        private String explanation;
        private Boolean isCritical;
        private List<String> applicableLicenses;
        private List<String> criticalLicenses;
        private UUID mediaFileId;
    }
}
