package com.dts.content_builder.api.form;

import com.dts.content_builder.application.enums.QuestionType;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReviseQuestionRequest {
    private QuestionType type;
    private String content;
    private Map<String, Object> explanations;
    private List<String> mediaFileIds;
    private Map<String, Object> attachments;
    private Map<String, Object> references;
    private Map<String, Object> metadata;

    @Valid
    private List<QuestionOptionItemRequest> options;

    @Builder.Default
    private Boolean publishImmediately = Boolean.FALSE;
}
