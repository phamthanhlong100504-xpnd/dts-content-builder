package com.dts.content_builder.api.controller;

import com.dts.content_builder.api.response.InternalPracticeQuestionSyncResponse;
import com.dts.content_builder.api.response.InternalQuestionDetailResponse;
import com.dts.content_builder.api.response.InternalQuestionMetadataResponse;
import com.dts.content_builder.api.response.InternalQuestionBankResponse;
import com.dts.content_builder.application.service.ExamQuestionReadService;
import com.dts.content_builder.application.service.TheoryContentKafkaPublisher;
import com.dts.content_builder.config.ExamSourceAccess;
import com.dts.content_builder.config.PracticeSourceAccess;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/content-builder/internal/questions")
public class InternalQuestionController {

    private final ExamQuestionReadService examQuestionReadService;
    private final ExamSourceAccess examSourceAccess;
    private final PracticeSourceAccess practiceSourceAccess;
    private TheoryContentKafkaPublisher theoryContentKafkaPublisher;

    @Autowired(required = false)
    public void setTheoryContentKafkaPublisher(TheoryContentKafkaPublisher theoryContentKafkaPublisher) {
        this.theoryContentKafkaPublisher = theoryContentKafkaPublisher;
    }

    public InternalQuestionController(
            ExamQuestionReadService examQuestionReadService,
            ExamSourceAccess examSourceAccess) {
        this(examQuestionReadService, examSourceAccess, null);
    }

    @Autowired
    public InternalQuestionController(
            ExamQuestionReadService examQuestionReadService,
            ExamSourceAccess examSourceAccess,
            PracticeSourceAccess practiceSourceAccess) {
        this.examQuestionReadService = examQuestionReadService;
        this.examSourceAccess = examSourceAccess;
        this.practiceSourceAccess = practiceSourceAccess;
    }

    @GetMapping("/sync-catalog")
    public ResponseEntity<InternalPracticeQuestionSyncResponse> getPracticeSyncCatalog(
            @RequestParam(value = "bankVersion", required = false, defaultValue = "dts-2026-600-v1") String bankVersion,
            @RequestHeader(value = PracticeSourceAccess.HEADER_NAME, required = false) String serviceToken) {
        if (practiceSourceAccess != null) {
            practiceSourceAccess.requireAccess(serviceToken);
        } else {
            examSourceAccess.requireAccess(serviceToken);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(examQuestionReadService.getSyncCatalog(bankVersion));
    }

    @GetMapping("/bank")
    public ResponseEntity<InternalQuestionBankResponse> getQuestionBank(
            @RequestParam("bankVersion") String bankVersion,
            @RequestParam("licenseClass") String licenseClass,
            @RequestParam(value = "includeArchived", required = false, defaultValue = "false") boolean includeArchived,
            @RequestHeader(value = ExamSourceAccess.HEADER_NAME, required = false) String serviceToken) {
        examSourceAccess.requireAccess(serviceToken);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(examQuestionReadService.getBank(bankVersion, licenseClass, includeArchived));
    }

    @GetMapping("/metadata")
    public ResponseEntity<List<InternalQuestionMetadataResponse>> getQuestionsMetadata(
            @RequestParam("contentId") UUID contentId,
            @RequestParam("contentType") String contentType,
            @RequestParam(value = "licenseClass", required = false) String licenseClass,
            @RequestParam(value = "includeArchived", required = false, defaultValue = "false") boolean includeArchived,
            @RequestHeader(value = ExamSourceAccess.HEADER_NAME, required = false) String serviceToken) {
        examSourceAccess.requireAccess(serviceToken);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(examQuestionReadService.getMetadata(contentId, contentType, licenseClass, includeArchived));
    }

    @PostMapping("/batch")
    public ResponseEntity<List<InternalQuestionDetailResponse>> getQuestionsBatch(
            @RequestBody List<UUID> questionIds,
            @RequestParam(value = "licenseClass", required = false) String licenseClass,
            @RequestParam(value = "includeArchived", required = false, defaultValue = "false") boolean includeArchived,
            @RequestHeader(value = ExamSourceAccess.HEADER_NAME, required = false) String serviceToken) {
        examSourceAccess.requireAccess(serviceToken);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(examQuestionReadService.getBatch(questionIds, licenseClass, includeArchived));
    }

    @PostMapping("/kafka-backfill")
    public ResponseEntity<TheoryContentKafkaPublisher.BackfillReport> backfillKafka(
            @RequestHeader(value = PracticeSourceAccess.HEADER_NAME, required = false) String serviceToken) {
        if (practiceSourceAccess != null) {
            practiceSourceAccess.requireAccess(serviceToken);
        } else {
            examSourceAccess.requireAccess(serviceToken);
        }
        TheoryContentKafkaPublisher.BackfillReport report = theoryContentKafkaPublisher == null
                ? new TheoryContentKafkaPublisher.BackfillReport("disabled", 0, 0, 0)
                : theoryContentKafkaPublisher.backfillAllPublished();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(report);
    }
}
