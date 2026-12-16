package com.dts.content_builder.api.controller;

import com.dts.content_builder.api.form.BulkQuestionImportRequest;
import com.dts.content_builder.api.form.CreateQuestionRequest;
import com.dts.content_builder.api.form.ReviseQuestionRequest;
import com.dts.content_builder.api.form.UpdateQuestionRequest;
import com.dts.content_builder.api.response.BankVersionSummary;
import com.dts.content_builder.api.response.BulkQuestionImportResponse;
import com.dts.content_builder.api.response.PageResponse;
import com.dts.content_builder.api.response.QuestionResponse;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.service.QuestionService;
import com.dts.content_builder.application.service.TheoryContentKafkaPublisher;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/content-builder/questions")
public class QuestionController {

    private final QuestionService questionService;
    private TheoryContentKafkaPublisher theoryContentKafkaPublisher;

    @Autowired
    public QuestionController(QuestionService questionService) {
        this.questionService = questionService;
    }

    @Autowired(required = false)
    public void setTheoryContentKafkaPublisher(TheoryContentKafkaPublisher theoryContentKafkaPublisher) {
        this.theoryContentKafkaPublisher = theoryContentKafkaPublisher;
    }

    @PostMapping("/draft")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_questions:create')")
    public QuestionResponse createDraftQuestion(
            @Valid @RequestBody CreateQuestionRequest request,
            @AuthenticationPrincipal UUID userId) {
        
        return questionService.createQuestion(request, userId, QuestionStatus.DRAFT);
    }

    @PostMapping("/published")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("denyAll()")
    public QuestionResponse createPublishedQuestion(
            @Valid @RequestBody CreateQuestionRequest request,
            @AuthenticationPrincipal UUID userId) {
        
        return questionService.createQuestion(request, userId, QuestionStatus.PUBLISHED);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_questions:read')")
    public PageResponse<QuestionResponse> listQuestions(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) QuestionType type,
            @RequestParam(required = false) QuestionStatus status,
            @RequestParam(required = false) UUID createdBy,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return questionService.listQuestions(keyword, type, status, createdBy, pageable);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_questions:read')")
    public QuestionResponse getQuestionDetail(
            @PathVariable UUID id,
            @RequestParam(required = false, defaultValue = "false") boolean includeOptions) {
        return questionService.getQuestionDetail(id, includeOptions);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_questions:update')")
    public QuestionResponse updateQuestion(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateQuestionRequest request,
            @AuthenticationPrincipal UUID userId) {
        return questionService.updateQuestion(id, request, userId);
    }

    @PostMapping("/{id}/revise")
    @PreAuthorize("hasAuthority('PERM_questions:update')")
    public QuestionResponse reviseQuestion(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) ReviseQuestionRequest request,
            @AuthenticationPrincipal UUID userId) {
        return questionService.reviseQuestion(id, request, userId);
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize("hasAuthority('PERM_questions:update')")
    public QuestionResponse publishQuestion(
            @PathVariable UUID id,
            @AuthenticationPrincipal UUID userId) {
        return questionService.publishQuestion(id, userId);
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize("hasAuthority('PERM_questions:update')")
    public QuestionResponse archiveQuestion(
            @PathVariable UUID id,
            @AuthenticationPrincipal UUID userId) {
        return questionService.archiveQuestion(id, userId);
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize("hasAuthority('PERM_questions:read')")
    public List<QuestionResponse> listQuestionVersions(@PathVariable UUID id) {
        return questionService.listQuestionVersions(id);
    }

    @GetMapping("/bank-versions")
    @PreAuthorize("hasAuthority('PERM_questions:read')")
    public List<BankVersionSummary> listBankVersions() {
        return questionService.listBankVersions();
    }

    @PostMapping("/bank-versions/{bankVersion}/activate")
    @PreAuthorize("hasAuthority('PERM_questions:update')")
    public BankVersionSummary activateBankVersion(
            @PathVariable String bankVersion,
            @AuthenticationPrincipal UUID userId) {
        return questionService.activateBankVersion(bankVersion, userId);
    }

    @DeleteMapping("/bank-versions/{bankVersion}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_questions:delete')")
    public void deleteBankVersion(
            @PathVariable String bankVersion,
            @AuthenticationPrincipal UUID userId) {
        questionService.deleteBankVersion(bankVersion, userId);
    }

    @PostMapping("/import-bulk")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_questions:create')")
    public BulkQuestionImportResponse importBulkQuestions(
            @Valid @RequestBody BulkQuestionImportRequest request,
            @AuthenticationPrincipal UUID userId) {
        return questionService.importBulkQuestions(request, userId);
    }

    @PostMapping("/kafka-backfill")
    @PreAuthorize("hasAuthority('PERM_questions:update')")
    public TheoryContentKafkaPublisher.BackfillReport triggerKafkaBackfill() {
        if (theoryContentKafkaPublisher == null) {
            return new TheoryContentKafkaPublisher.BackfillReport("disabled", 0, 0, 0);
        }
        return theoryContentKafkaPublisher.backfillAllPublished();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_questions:delete')")
    public void deleteQuestion(
            @PathVariable UUID id,
            @AuthenticationPrincipal UUID userId) {
        questionService.deleteQuestion(id, userId);
    }
}
