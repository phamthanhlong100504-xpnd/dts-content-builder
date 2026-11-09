package com.dts.content_builder.admincontent;

import java.util.List;
import java.util.UUID;

/** Admin-only NEW proposal; never inserts source or learner rows. */
public final class AdminSourceCreationModel {
    private AdminSourceCreationModel() {}
    public record Option(String content, boolean isCorrect) {}
    public record Request(String title, String code, String description, String contentType,
                          List<Option> options, String bankVersion, Integer sourceNumber,
                          Integer sortOrder, String quickRule, String explanation,
                          String category, String categoryName, String meaning, String quickTip,
                          String imageFilename, UUID mediaFileId, List<String> applicableLicenses,
                          String proposedVersion) {}
    public record Created(UUID draftId, String kind, String state) {}
}
