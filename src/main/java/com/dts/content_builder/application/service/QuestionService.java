package com.dts.content_builder.application.service;

import com.dts.content_builder.api.form.BulkQuestionImportRequest;
import com.dts.content_builder.api.form.CreateQuestionRequest;
import com.dts.content_builder.api.form.QuestionOptionItemRequest;
import com.dts.content_builder.api.form.ReviseQuestionRequest;
import com.dts.content_builder.api.form.UpdateQuestionRequest;
import com.dts.content_builder.api.response.BankVersionSummary;
import com.dts.content_builder.api.response.BulkQuestionImportResponse;
import com.dts.content_builder.api.response.PageResponse;
import com.dts.content_builder.api.response.QuestionResponse;
import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.exception.BusinessValidationException;
import com.dts.content_builder.application.exception.ResourceNotFoundException;
import com.dts.content_builder.application.mapper.QuestionMapper;
import com.dts.content_builder.domain.entity.ChapterEntity;
import com.dts.content_builder.domain.entity.QuestionBlockEntity;
import com.dts.content_builder.domain.entity.QuestionEntity;
import com.dts.content_builder.domain.entity.QuestionOptionEntity;
import com.dts.content_builder.domain.repository.ChapterRepository;
import com.dts.content_builder.domain.repository.QuestionBlockRepository;
import com.dts.content_builder.domain.repository.QuestionOptionRepository;
import com.dts.content_builder.domain.repository.QuestionRepository;
import com.dts.content_builder.domain.specification.QuestionSpecification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Slf4j
@Transactional
public class QuestionService {

    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final QuestionBlockRepository questionBlockRepository;
    private final QuestionMapper questionMapper;
    private PracticeSyncNotifier practiceSyncNotifier;
    private EditorialPublishGuard editorialPublishGuard;
    private TheoryContentKafkaPublisher theoryContentKafkaPublisher;
    private ChapterRepository chapterRepository;

    public QuestionService(
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            QuestionBlockRepository questionBlockRepository,
            QuestionMapper questionMapper) {
        this.questionRepository = questionRepository;
        this.questionOptionRepository = questionOptionRepository;
        this.questionBlockRepository = questionBlockRepository;
        this.questionMapper = questionMapper;
    }

    @Autowired(required = false)
    public void setPracticeSyncNotifier(PracticeSyncNotifier practiceSyncNotifier) {
        this.practiceSyncNotifier = practiceSyncNotifier;
    }

    @Autowired(required = false)
    public void setEditorialPublishGuard(EditorialPublishGuard editorialPublishGuard) {
        this.editorialPublishGuard = editorialPublishGuard;
    }

    @Autowired(required = false)
    public void setTheoryContentKafkaPublisher(TheoryContentKafkaPublisher theoryContentKafkaPublisher) {
        this.theoryContentKafkaPublisher = theoryContentKafkaPublisher;
    }

    @Autowired(required = false)
    public void setChapterRepository(ChapterRepository chapterRepository) {
        this.chapterRepository = chapterRepository;
    }

    public QuestionResponse createQuestion(CreateQuestionRequest request, UUID userId, QuestionStatus status) {
        validateBusinessRules(request, status);
        if (status == QuestionStatus.PUBLISHED) {
            allowEditorialPublish();
        }

        QuestionEntity question = questionMapper.toEntity(request, userId, status);
        question = questionRepository.save(question);

        List<QuestionOptionEntity> savedOptions = new ArrayList<>();
        if (request.getOptions() != null && !request.getOptions().isEmpty()) {
            int sortIndex = 0;
            for (QuestionOptionItemRequest optionReq : request.getOptions()) {
                if (optionReq.getSortOrder() == null) {
                    optionReq.setSortOrder(sortIndex++);
                }
                QuestionOptionEntity optionEntity = questionMapper.toOptionEntity(optionReq, question.getId(), userId, status);
                savedOptions.add(optionEntity);
            }
            savedOptions = questionOptionRepository.saveAll(savedOptions);
        }

        if (status == QuestionStatus.PUBLISHED) {
            if (theoryContentKafkaPublisher != null) {
                theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(question, null);
            }
            if (practiceSyncNotifier != null) {
                practiceSyncNotifier.triggerSyncAfterCommit("question-created-published:" + question.getId());
            }
        }

        return questionMapper.toResponse(question, savedOptions);
    }

    @Transactional(readOnly = true)
    public PageResponse<QuestionResponse> listQuestions(String keyword, QuestionType type, QuestionStatus status, UUID createdBy, Pageable pageable) {
        Page<QuestionEntity> page = questionRepository.findAll(
                QuestionSpecification.filterQuestions(keyword, type, status, createdBy),
                pageable
        );

        Page<QuestionResponse> responsePage = page.map(question -> questionMapper.toResponse(question, null));
        return PageResponse.of(responsePage);
    }

    @Transactional(readOnly = true)
    public QuestionResponse getQuestionDetail(UUID id, boolean includeOptions) {
        QuestionEntity question = questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found with ID: " + id));

        List<QuestionOptionEntity> options = null;
        if (includeOptions) {
            options = questionOptionRepository.findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(id);
        }

        return questionMapper.toResponse(question, options);
    }

    @Transactional
    public QuestionResponse updateQuestion(UUID id, UpdateQuestionRequest request, UUID userId) {
        QuestionEntity question = questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found with ID: " + id));

        if (!isAdmin() && !question.getCreatedBy().equals(userId)) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have permission to update this question.");
        }

        QuestionStatus previousStatus = question.getStatus();

        if (previousStatus == QuestionStatus.ARCHIVED) {
            throw new BusinessValidationException("Câu hỏi đã lưu trữ (ARCHIVED) là bản chỉ xem, không thể chỉnh sửa.");
        }

        if (previousStatus == QuestionStatus.PUBLISHED) {
            if (request.getStatus() != QuestionStatus.ARCHIVED && request.getStatus() != QuestionStatus.HIDDEN) {
                throw new BusinessValidationException("Cannot update a PUBLISHED question. Transition it to ARCHIVED or HIDDEN first.");
            }
            if (!question.getContent().equals(request.getContent()) || question.getType() != request.getType()) {
                throw new BusinessValidationException("Cannot modify the content or type of a PUBLISHED question. Transition it to ARCHIVED/HIDDEN first.");
            }
            if (practiceSyncNotifier != null) {
                practiceSyncNotifier.checkImpact(id).ifPresent(impact -> {
                    if (Boolean.TRUE.equals(impact.get("replacementRequired"))) {
                        log.warn("Question {} transition {} -> {} affects dts-practice presets/quotas: {}",
                                id, previousStatus, request.getStatus(), impact);
                    }
                });
            }
        }

        if (request.getStatus() == QuestionStatus.PUBLISHED && previousStatus != QuestionStatus.PUBLISHED) {
            allowEditorialPublish();
            if (question.getStatus() == QuestionStatus.ARCHIVED) {
            throw new BusinessValidationException("Câu hỏi đã lưu trữ (ARCHIVED) không thể công bố lại hoặc đồng bộ sang Practice.");
        }
        List<QuestionOptionEntity> options = questionOptionRepository.findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(id);
            validatePublishableOptions(request.getType(), options);
            List<QuestionOptionEntity> optionsToPublish = options.stream()
                    .filter(opt -> opt.getStatus() != QuestionStatus.PUBLISHED)
                    .toList();
            if (!optionsToPublish.isEmpty()) {
                optionsToPublish.forEach(opt -> opt.setStatus(QuestionStatus.PUBLISHED));
                questionOptionRepository.saveAll(optionsToPublish);
            }
        }

        questionMapper.updateEntity(question, request, userId);
        question = questionRepository.save(question);

        if (request.getStatus() == QuestionStatus.PUBLISHED && previousStatus != QuestionStatus.PUBLISHED) {
            UUID prevId = parseUuid(question.getMetadata() == null ? null : question.getMetadata().get("previousQuestionId"));
            repointQuestionBlocks(prevId, question.getId(), question.getMetadata(), userId);
            if (theoryContentKafkaPublisher != null) {
                theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(question, prevId);
            }
        } else if (previousStatus == QuestionStatus.PUBLISHED
                && (request.getStatus() == QuestionStatus.ARCHIVED || request.getStatus() == QuestionStatus.HIDDEN)) {
            if (theoryContentKafkaPublisher != null) {
                theoryContentKafkaPublisher.publishQuestionArchivedAfterCommit(question, null);
            }
        }

        if (practiceSyncNotifier != null
                && (previousStatus == QuestionStatus.PUBLISHED || request.getStatus() == QuestionStatus.PUBLISHED)) {
            practiceSyncNotifier.triggerSyncAfterCommit("question-status:" + previousStatus + "->" + request.getStatus() + ":" + id);
        }

        return questionMapper.toResponse(question, null);
    }

    @Transactional
    public QuestionResponse reviseQuestion(UUID id, ReviseQuestionRequest request, UUID userId) {
        QuestionEntity previous = questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found with ID: " + id));
        if (!isAdmin() && !previous.getCreatedBy().equals(userId)) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have permission to revise this question.");
        }
        if (previous.getStatus() != QuestionStatus.PUBLISHED) {
            throw new BusinessValidationException("Chỉ có thể tạo phiên bản mới từ câu hỏi đang ở trạng thái PUBLISHED.");
        }
        if (previous.getType() == QuestionType.SIMULATION) {
            throw new BusinessValidationException("Không áp dụng nhân bản câu hỏi lý thuyết cho tình huống mô phỏng.");
        }

        previous.setStatus(QuestionStatus.ARCHIVED);
        previous.setUpdatedBy(userId);
        previous.setUpdatedAt(LocalDateTime.now());
        previous = questionRepository.save(previous);

        Map<String, Object> newMetadata = new LinkedHashMap<>();
        if (previous.getMetadata() != null) {
            newMetadata.putAll(previous.getMetadata());
        }
        if (request != null && request.getMetadata() != null) {
            newMetadata.putAll(request.getMetadata());
        }
        UUID logicalId = parseUuid(newMetadata.get("logicalQuestionId"));
        if (logicalId == null) {
            logicalId = previous.getId();
        }
        int nextVersion = resolveVersionNumber(previous.getMetadata()) + 1;
        newMetadata.put("previousQuestionId", previous.getId().toString());
        newMetadata.put("logicalQuestionId", logicalId.toString());
        newMetadata.put("questionVersion", nextVersion);

        List<QuestionBlockEntity> previousBlocks = questionBlockRepository.findByQuestionIdAndDeletedAtIsNull(previous.getId());
        if (!previousBlocks.isEmpty() && !newMetadata.containsKey("targetChapterIds")) {
            List<String> targetChapterIds = previousBlocks.stream()
                    .map(QuestionBlockEntity::getChapterId)
                    .distinct()
                    .map(UUID::toString)
                    .toList();
            newMetadata.put("targetChapterIds", targetChapterIds);
        }

        QuestionType newType = request != null && request.getType() != null ? request.getType() : previous.getType();
        String newContent = request != null && request.getContent() != null && !request.getContent().isBlank()
                ? request.getContent()
                : previous.getContent();
        Map<String, Object> newExplanations = request != null && request.getExplanations() != null
                ? request.getExplanations()
                : previous.getExplanations();
        List<String> newMediaIds = request != null && request.getMediaFileIds() != null
                ? request.getMediaFileIds()
                : previous.getMediaFileIds();
        Map<String, Object> newAttachments = request != null && request.getAttachments() != null
                ? request.getAttachments()
                : previous.getAttachments();
        Map<String, Object> newReferences = request != null && request.getReferences() != null
                ? request.getReferences()
                : previous.getReferences();

        QuestionEntity revised = QuestionEntity.builder()
                .id(UUID.randomUUID())
                .type(newType)
                .content(newContent)
                .explanations(newExplanations)
                .mediaFileIds(newMediaIds)
                .attachments(newAttachments)
                .references(newReferences)
                .status(QuestionStatus.DRAFT)
                .metadata(newMetadata)
                .createdBy(userId)
                .createdAt(LocalDateTime.now())
                .build();
        revised = questionRepository.save(revised);

        List<QuestionOptionEntity> savedOptions = buildRevisedOptions(previous.getId(), revised.getId(), request, userId);

        boolean publishImmediately = request != null && Boolean.TRUE.equals(request.getPublishImmediately());
        if (publishImmediately) {
            validatePublishableOptions(revised.getType(), savedOptions);
            allowEditorialPublish();
            savedOptions.forEach(opt -> opt.setStatus(QuestionStatus.PUBLISHED));
            savedOptions = questionOptionRepository.saveAll(savedOptions);
            revised.setStatus(QuestionStatus.PUBLISHED);
            revised.setUpdatedBy(userId);
            revised.setUpdatedAt(LocalDateTime.now());
            revised = questionRepository.save(revised);
            repointQuestionBlocks(previous.getId(), revised.getId(), revised.getMetadata(), userId);

            if (theoryContentKafkaPublisher != null) {
                theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(revised, previous.getId());
            }
            if (practiceSyncNotifier != null) {
                practiceSyncNotifier.triggerSyncAfterCommit("question-revised-published:" + revised.getId());
            }
        } else {
            if (theoryContentKafkaPublisher != null) {
                theoryContentKafkaPublisher.publishQuestionArchivedAfterCommit(previous, revised.getId());
            }
            if (practiceSyncNotifier != null) {
                practiceSyncNotifier.triggerSyncAfterCommit("question-archived-for-revision:" + previous.getId());
            }
        }

        return questionMapper.toResponse(revised, savedOptions);
    }

    @Transactional
    public QuestionResponse publishQuestion(UUID id, UUID userId) {
        QuestionEntity question = questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found with ID: " + id));
        if (!isAdmin() && !question.getCreatedBy().equals(userId)) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have permission to publish this question.");
        }
        if (question.getType() == QuestionType.SIMULATION) {
            throw new BusinessValidationException("Không thể xuất bản câu hỏi mô phỏng qua luồng lý thuyết.");
        }
        if (question.getStatus() == QuestionStatus.ARCHIVED) {
            throw new BusinessValidationException("Câu hỏi đã lưu trữ (ARCHIVED) không thể công bố lại hoặc đồng bộ sang Practice.");
        }
        List<QuestionOptionEntity> options = questionOptionRepository.findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(id);
        if (question.getStatus() == QuestionStatus.PUBLISHED) {
            return questionMapper.toResponse(question, options);
        }

        validatePublishableOptions(question.getType(), options);
        allowEditorialPublish();

        for (QuestionOptionEntity option : options) {
            if (option.getStatus() != QuestionStatus.PUBLISHED) {
                option.setStatus(QuestionStatus.PUBLISHED);
            }
        }
        options = questionOptionRepository.saveAll(options);

        question.setStatus(QuestionStatus.PUBLISHED);
        question.setUpdatedBy(userId);
        question.setUpdatedAt(LocalDateTime.now());
        question = questionRepository.save(question);

        UUID prevId = parseUuid(question.getMetadata() == null ? null : question.getMetadata().get("previousQuestionId"));
        repointQuestionBlocks(prevId, question.getId(), question.getMetadata(), userId);

        if (theoryContentKafkaPublisher != null) {
            theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(question, prevId);
        }
        if (practiceSyncNotifier != null) {
            practiceSyncNotifier.triggerSyncAfterCommit("question-published:" + id);
        }

        return questionMapper.toResponse(question, options);
    }

    @Transactional
    public QuestionResponse archiveQuestion(UUID id, UUID userId) {
        QuestionEntity question = questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found with ID: " + id));
        if (!isAdmin() && !question.getCreatedBy().equals(userId)) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have permission to archive this question.");
        }
        QuestionStatus previousStatus = question.getStatus();
        if (previousStatus == QuestionStatus.ARCHIVED) {
            return questionMapper.toResponse(question, null);
        }
        question.setStatus(QuestionStatus.ARCHIVED);
        question.setUpdatedBy(userId);
        question.setUpdatedAt(LocalDateTime.now());
        question = questionRepository.save(question);

        if (previousStatus == QuestionStatus.PUBLISHED) {
            if (theoryContentKafkaPublisher != null) {
                theoryContentKafkaPublisher.publishQuestionArchivedAfterCommit(question, null);
            }
            if (practiceSyncNotifier != null) {
                practiceSyncNotifier.triggerSyncAfterCommit("question-archived:" + id);
            }
        }
        return questionMapper.toResponse(question, null);
    }

    @Transactional(readOnly = true)
    public List<QuestionResponse> listQuestionVersions(UUID id) {
        QuestionEntity anchor = questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found with ID: " + id));
        UUID logicalId = parseUuid(anchor.getMetadata() == null ? null : anchor.getMetadata().get("logicalQuestionId"));
        if (logicalId == null) {
            logicalId = anchor.getId();
        }

        final UUID resolvedLogicalId = logicalId;
        List<QuestionEntity> candidates = questionRepository.findByTypeNotAndDeletedAtIsNull(QuestionType.SIMULATION);
        Map<UUID, QuestionEntity> matched = new LinkedHashMap<>();
        matched.put(anchor.getId(), anchor);
        for (QuestionEntity item : candidates) {
            if (item.getId().equals(resolvedLogicalId)) {
                matched.put(item.getId(), item);
                continue;
            }
            UUID itemLogical = parseUuid(item.getMetadata() == null ? null : item.getMetadata().get("logicalQuestionId"));
            UUID itemPrev = parseUuid(item.getMetadata() == null ? null : item.getMetadata().get("previousQuestionId"));
            if (resolvedLogicalId.equals(itemLogical) || anchor.getId().equals(itemPrev) || matched.containsKey(itemPrev)) {
                matched.put(item.getId(), item);
            }
        }

        // Walk backwards via previousQuestionId if needed
        UUID cursor = parseUuid(anchor.getMetadata() == null ? null : anchor.getMetadata().get("previousQuestionId"));
        int guard = 0;
        while (cursor != null && guard++ < 50) {
            if (!matched.containsKey(cursor)) {
                QuestionEntity prev = questionRepository.findByIdAndDeletedAtIsNull(cursor).orElse(null);
                if (prev == null) {
                    break;
                }
                matched.put(prev.getId(), prev);
                cursor = parseUuid(prev.getMetadata() == null ? null : prev.getMetadata().get("previousQuestionId"));
            } else {
                cursor = parseUuid(matched.get(cursor).getMetadata() == null ? null : matched.get(cursor).getMetadata().get("previousQuestionId"));
            }
        }

        return matched.values().stream()
                .sorted(Comparator
                        .comparingInt((QuestionEntity q) -> resolveVersionNumber(q.getMetadata())).reversed()
                        .thenComparing(QuestionEntity::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(q -> questionMapper.toResponse(q, null))
                .toList();
    }

    public void deleteQuestion(UUID id, UUID userId) {
        QuestionEntity question = questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found with ID: " + id));

        if (!isAdmin() && !question.getCreatedBy().equals(userId)) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have permission to delete this question.");
        }

        if (question.getStatus() == QuestionStatus.PUBLISHED) {
            throw new BusinessValidationException("Cannot delete a PUBLISHED question. Please deprecate it instead.");
        }

        if (questionBlockRepository.existsByQuestionIdAndDeletedAtIsNull(id)) {
            throw new BusinessValidationException("Cannot delete question as it is currently attached to a chapter structure.");
        }

        questionRepository.softDeleteQuestion(id, userId);
        questionOptionRepository.softDeleteOptionsByQuestionId(id, userId);
    }

    private static final List<String> ALL_LICENSES = List.of(
            "A1", "A", "B1", "B", "C1", "C", "D1", "D2", "D",
            "BE", "C1E", "CE", "D1E", "D2E", "DE"
    );

    private static final Map<Integer, String> DEFAULT_CHAPTER_TITLES = Map.of(
            1, "Chương 1: Quy định chung và quy tắc giao thông đường bộ",
            2, "Chương 2: Văn hóa giao thông, đạo đức người lái xe, kỹ năng PCCC và cứu hộ, cứu nạn",
            3, "Chương 3: Kỹ thuật lái xe",
            4, "Chương 4: Cấu tạo và sửa chữa",
            5, "Chương 5: Báo hiệu đường bộ",
            6, "Chương 6: Giải thế sa hình và kỹ năng xử lý tình huống giao thông"
    );

    @Transactional(readOnly = true)
    public List<BankVersionSummary> listBankVersions() {
        if (chapterRepository == null) {
            return List.of(new BankVersionSummary(TheoryContentKafkaPublisher.DEFAULT_BANK_VERSION, "PUBLISHED", 6, 0, null));
        }
        List<ChapterEntity> chapters = chapterRepository.findAllOfficialBankChapters();
        Map<String, List<ChapterEntity>> byBank = chapters.stream()
                .filter(c -> c.getMetadata() != null && c.getMetadata().get("bankVersion") instanceof String)
                .collect(Collectors.groupingBy(c -> c.getMetadata().get("bankVersion").toString()));

        if (byBank.isEmpty()) {
            return List.of(new BankVersionSummary(TheoryContentKafkaPublisher.DEFAULT_BANK_VERSION, "PUBLISHED", 6, 0, null));
        }

        List<QuestionEntity> theoryQuestions = questionRepository.findByTypeNotAndDeletedAtIsNull(QuestionType.SIMULATION);
        Map<String, Long> countByBank = theoryQuestions.stream()
                .filter(q -> q.getStatus() == QuestionStatus.PUBLISHED || q.getStatus() == QuestionStatus.ARCHIVED)
                .filter(q -> q.getMetadata() != null && q.getMetadata().get("bankVersion") instanceof String)
                .collect(Collectors.groupingBy(q -> q.getMetadata().get("bankVersion").toString(), Collectors.counting()));

        return byBank.entrySet().stream()
                .map(entry -> {
                    String ver = entry.getKey();
                    List<ChapterEntity> chList = entry.getValue();
                    boolean hasPublished = chList.stream().anyMatch(c -> c.getStatus() == ChapterStatus.PUBLISHED);
                    String status = hasPublished ? "PUBLISHED" : "ARCHIVED";
                    LocalDateTime latest = chList.stream()
                            .map(c -> c.getUpdatedAt() != null ? c.getUpdatedAt() : c.getCreatedAt())
                            .filter(java.util.Objects::nonNull)
                            .max(LocalDateTime::compareTo)
                            .orElse(null);
                    return new BankVersionSummary(ver, status, chList.size(), countByBank.getOrDefault(ver, 0L), latest);
                })
                .sorted(Comparator
                        .comparingInt((BankVersionSummary s) -> "PUBLISHED".equals(s.status()) ? 0 : 1)
                        .thenComparing(BankVersionSummary::updatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(BankVersionSummary::bankVersion, Comparator.reverseOrder()))
                .toList();
    }

    @Transactional
    public BulkQuestionImportResponse importBulkQuestions(BulkQuestionImportRequest request, UUID userId) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            throw new BusinessValidationException("Danh sách câu hỏi import không được rỗng.");
        }
        String mode = request.getMode() == null ? "CUSTOM" : request.getMode().trim().toUpperCase(java.util.Locale.ROOT);
        if (!"OFFICIAL".equals(mode) && !"CUSTOM".equals(mode)) {
            throw new BusinessValidationException("mode phải là OFFICIAL hoặc CUSTOM.");
        }

        boolean official = "OFFICIAL".equals(mode);
        boolean publishImmediately = official || Boolean.TRUE.equals(request.getPublishImmediately());
        boolean archivePrev = official && Boolean.TRUE.equals(request.getArchivePreviousBankVersion());
        String duplicatePolicy = request.getOnDuplicate() == null ? "SKIP" : request.getOnDuplicate().trim().toUpperCase(java.util.Locale.ROOT);
        if (!"SKIP".equals(duplicatePolicy) && !"REVISE".equals(duplicatePolicy)) {
            duplicatePolicy = "SKIP";
        }

        String bankVersion = null;
        if (official) {
            if (request.getBankVersion() == null || !request.getBankVersion().trim().matches("[A-Za-z0-9._:-]{1,128}")) {
                throw new BusinessValidationException("Ngân hàng chuẩn bắt buộc có bankVersion hợp lệ (vd: dts-2026-600-v2).");
            }
            bankVersion = request.getBankVersion().trim();
            if (chapterRepository == null) {
                throw new IllegalStateException("ChapterRepository is required for OFFICIAL bulk import");
            }
        }

        // Pre-validate every item before mutating any records
        for (int i = 0; i < request.getItems().size(); i++) {
            int rowNum = i + 1;
            BulkQuestionImportRequest.ImportItem item = request.getItems().get(i);
            if (item == null || item.getContent() == null || item.getContent().isBlank()) {
                throw new BusinessValidationException("Dòng " + rowNum + ": Thiếu nội dung câu hỏi.");
            }
            QuestionType qType = item.getQuestionType() != null ? item.getQuestionType() : QuestionType.SINGLE_CHOICE;
            if (qType == QuestionType.SIMULATION) {
                throw new BusinessValidationException("Dòng " + rowNum + ": Import CSV không áp dụng cho câu hỏi mô phỏng.");
            }
            List<QuestionOptionItemRequest> opts = item.getOptions();
            if (opts == null || opts.size() < 2) {
                throw new BusinessValidationException("Dòng " + rowNum + ": Cần ít nhất 2 đáp án hợp lệ.");
            }
            long correctCount = opts.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count();
            if (correctCount == 0 || (qType == QuestionType.SINGLE_CHOICE && correctCount != 1)) {
                throw new BusinessValidationException("Dòng " + rowNum + ": Phải có đúng 1 đáp án đúng (SINGLE_CHOICE).");
            }
            if (official) {
                Integer chNum = item.getChapterNumber();
                if (chNum == null || chNum < 1 || chNum > 6) {
                    throw new BusinessValidationException("Dòng " + rowNum + ": Ngân hàng chuẩn yêu cầu chapterNumber từ 1 đến 6.");
                }
            }
        }

        if (publishImmediately || archivePrev) {
            allowEditorialPublish();
        }

        Map<Integer, ChapterEntity> officialChapters = new LinkedHashMap<>();
        Map<Integer, QuestionEntity> existingBySourceId = new HashMap<>();
        int maxSourceId = 0;
        int chaptersTouched = 0;
        List<ChapterEntity> chaptersToSync = new ArrayList<>();
        boolean activateBankInPractice = false;

        if (official) {
            final String targetBankVersion = bankVersion;
            boolean hasOtherPublishedBank = chapterRepository.findAllOfficialBankChapters().stream()
                    .filter(c -> c.getStatus() == ChapterStatus.PUBLISHED)
                    .map(c -> c.getMetadata() == null ? null : c.getMetadata().get("bankVersion"))
                    .anyMatch(v -> v instanceof String bv && !bv.isBlank() && !targetBankVersion.equals(bv));
            activateBankInPractice = archivePrev || !hasOtherPublishedBank;

            if (archivePrev) {
                List<ChapterEntity> oldChapters = chapterRepository.findAllOfficialBankChapters().stream()
                        .filter(c -> c.getStatus() == ChapterStatus.PUBLISHED)
                        .filter(c -> !targetBankVersion.equals(c.getMetadata().get("bankVersion")))
                        .toList();
                for (ChapterEntity oldCh : oldChapters) {
                    oldCh.setStatus(ChapterStatus.ARCHIVED);
                    oldCh.setUpdatedBy(userId);
                    oldCh.setUpdatedAt(LocalDateTime.now());
                }
                if (!oldChapters.isEmpty()) {
                    chapterRepository.saveAll(oldChapters);
                }

                List<QuestionEntity> oldQuestions = questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(
                                QuestionStatus.PUBLISHED, QuestionType.SIMULATION).stream()
                        .filter(q -> q.getMetadata() != null && q.getMetadata().get("bankVersion") instanceof String bv
                                && !bv.isBlank() && !targetBankVersion.equals(bv))
                        .toList();
                for (QuestionEntity oldQ : oldQuestions) {
                    oldQ.setStatus(QuestionStatus.ARCHIVED);
                    oldQ.setUpdatedBy(userId);
                    oldQ.setUpdatedAt(LocalDateTime.now());
                }
                if (!oldQuestions.isEmpty()) {
                    questionRepository.saveAll(oldQuestions);
                }
            }

            List<ChapterEntity> existingChapters = chapterRepository.findByBankVersionIncludingArchived(bankVersion);
            for (ChapterEntity ch : existingChapters) {
                Object rawNum = ch.getMetadata() == null ? null : ch.getMetadata().get("sourceChapterId");
                if (rawNum instanceof Number n) {
                    int num = n.intValue();
                    if (num >= 1 && num <= 6) {
                        if (ch.getStatus() != ChapterStatus.PUBLISHED) {
                            ch.setStatus(ChapterStatus.PUBLISHED);
                            ch.setUpdatedBy(userId);
                            ch.setUpdatedAt(LocalDateTime.now());
                            ch = chapterRepository.save(ch);
                        }
                        officialChapters.put(num, ch);
                    }
                }
            }
            for (int num = 1; num <= 6; num++) {
                if (!officialChapters.containsKey(num)) {
                    Map<String, Object> chMeta = new LinkedHashMap<>();
                    chMeta.put("bankVersion", bankVersion);
                    chMeta.put("sourceChapterId", num);
                    ChapterEntity createdCh = ChapterEntity.builder()
                            .id(UUID.randomUUID())
                            .title(DEFAULT_CHAPTER_TITLES.get(num))
                            .status(ChapterStatus.PUBLISHED)
                            .metadata(chMeta)
                            .createdBy(userId)
                            .createdAt(LocalDateTime.now())
                            .updatedBy(userId)
                            .updatedAt(LocalDateTime.now())
                            .build();
                    createdCh = chapterRepository.save(createdCh);
                    officialChapters.put(num, createdCh);
                    chaptersToSync.add(createdCh);
                    chaptersTouched++;
                }
            }

            List<QuestionEntity> publishedSameBank = questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(
                    QuestionStatus.PUBLISHED, QuestionType.SIMULATION);
            for (QuestionEntity q : publishedSameBank) {
                if (q.getMetadata() != null && bankVersion.equals(q.getMetadata().get("bankVersion"))) {
                    Object sid = q.getMetadata().get("sourceQuestionId");
                    if (sid instanceof Number n) {
                        existingBySourceId.put(n.intValue(), q);
                        maxSourceId = Math.max(maxSourceId, n.intValue());
                    }
                }
            }
        }

        int createdCount = 0;
        int revisedCount = 0;
        int skippedCount = 0;
        QuestionStatus targetStatus = publishImmediately ? QuestionStatus.PUBLISHED : QuestionStatus.DRAFT;
        record PendingSync(QuestionEntity question, UUID previousId) {}
        List<PendingSync> pendingQuestionSync = new ArrayList<>();

        for (BulkQuestionImportRequest.ImportItem item : request.getItems()) {
            QuestionType qType = item.getQuestionType() != null ? item.getQuestionType() : QuestionType.SINGLE_CHOICE;
            Map<String, Object> metadata = new LinkedHashMap<>();
            UUID previousQuestionId = null;

            if (official) {
                Integer sourceId = item.getSourceQuestionId();
                if (sourceId == null || sourceId < 1) {
                    sourceId = ++maxSourceId;
                } else {
                    maxSourceId = Math.max(maxSourceId, sourceId);
                }

                QuestionEntity existing = existingBySourceId.get(sourceId);
                if (existing != null) {
                    if ("SKIP".equals(duplicatePolicy)) {
                        skippedCount++;
                        continue;
                    }
                    // REVISE existing published question in place cleanly
                    existing.setStatus(QuestionStatus.ARCHIVED);
                    existing.setUpdatedBy(userId);
                    existing.setUpdatedAt(LocalDateTime.now());
                    questionRepository.save(existing);

                    previousQuestionId = existing.getId();
                    UUID logicalId = parseUuid(existing.getMetadata() == null ? null : existing.getMetadata().get("logicalQuestionId"));
                    if (logicalId == null) {
                        logicalId = existing.getId();
                    }
                    metadata.put("previousQuestionId", existing.getId().toString());
                    metadata.put("logicalQuestionId", logicalId.toString());
                    metadata.put("questionVersion", resolveVersionNumber(existing.getMetadata()) + 1);
                } else {
                    metadata.put("questionVersion", 1);
                }

                ChapterEntity chapter = officialChapters.get(item.getChapterNumber());
                metadata.put("bankVersion", bankVersion);
                metadata.put("sourceQuestionId", sourceId);
                metadata.put("targetChapterIds", List.of(chapter.getId().toString()));

                List<String> applicable = normalizeLicenses(item.getApplicableLicenses());
                if (applicable.isEmpty()) {
                    applicable = ALL_LICENSES;
                }
                List<String> critical = normalizeLicenses(item.getCriticalLicenses()).stream()
                        .filter(applicable::contains)
                        .toList();
                boolean isCrit = Boolean.TRUE.equals(item.getIsCritical()) || !critical.isEmpty();
                metadata.put("applicableLicenses", applicable);
                metadata.put("criticalLicenses", critical);
                metadata.put("isCritical", isCrit);
            } else {
                metadata.put("isCritical", Boolean.TRUE.equals(item.getIsCritical()));
            }

            Map<String, Object> explanations = item.getExplanation() != null && !item.getExplanation().isBlank()
                    ? Map.of("text", item.getExplanation().trim())
                    : Map.of();
            List<String> mediaIds = item.getMediaFileId() != null
                    ? List.of(item.getMediaFileId().toString())
                    : List.of();

            QuestionEntity saved = QuestionEntity.builder()
                    .id(UUID.randomUUID())
                    .type(qType)
                    .content(item.getContent().trim())
                    .explanations(explanations)
                    .mediaFileIds(mediaIds)
                    .status(targetStatus)
                    .metadata(metadata)
                    .createdBy(userId)
                    .createdAt(LocalDateTime.now())
                    .updatedBy(userId)
                    .updatedAt(LocalDateTime.now())
                    .build();
            saved = questionRepository.save(saved);

            List<QuestionOptionEntity> optionsToSave = new ArrayList<>();
            int sortIdx = 0;
            for (QuestionOptionItemRequest optReq : item.getOptions()) {
                optionsToSave.add(QuestionOptionEntity.builder()
                        .id(UUID.randomUUID())
                        .questionId(saved.getId())
                        .content(optReq.getContent().trim())
                        .sortOrder(optReq.getSortOrder() != null ? optReq.getSortOrder() : sortIdx)
                        .isCorrect(Boolean.TRUE.equals(optReq.getIsCorrect()))
                        .status(targetStatus)
                        .createdBy(userId)
                        .createdAt(LocalDateTime.now())
                        .build());
                sortIdx++;
            }
            questionOptionRepository.saveAll(optionsToSave);

            if (official) {
                ChapterEntity chapter = officialChapters.get(item.getChapterNumber());
                if (previousQuestionId != null) {
                    repointQuestionBlocks(previousQuestionId, saved.getId(), metadata, userId);
                    revisedCount++;
                } else {
                    int blockOrder = (int) questionBlockRepository.countByChapterIdAndDeletedAtIsNull(chapter.getId());
                    Integer resolvedSourceId = (Integer) metadata.get("sourceQuestionId");
                    LocalDateTime blockNow = LocalDateTime.now();
                    Map<String, Object> blockMeta = new LinkedHashMap<>();
                    blockMeta.put("bankVersion", bankVersion);
                    blockMeta.put("sourceQuestionId", resolvedSourceId);
                    QuestionBlockEntity block = QuestionBlockEntity.builder()
                            .id(UUID.randomUUID())
                            .chapterId(chapter.getId())
                            .questionId(saved.getId())
                            .title(resolveQuestionBlockTitle(saved.getContent(), resolvedSourceId))
                            .sortOrder(blockOrder)
                            .status(ChapterStatus.PUBLISHED)
                            .metadata(blockMeta)
                            .createdBy(userId)
                            .createdAt(blockNow)
                            .updatedBy(userId)
                            .updatedAt(blockNow)
                            .build();
                    questionBlockRepository.save(block);
                    createdCount++;
                }
                existingBySourceId.put((Integer) metadata.get("sourceQuestionId"), saved);
            } else {
                createdCount++;
            }

            if (targetStatus == QuestionStatus.PUBLISHED) {
                pendingQuestionSync.add(new PendingSync(saved, previousQuestionId));
            }
        }

        List<String> syncedTopics = new ArrayList<>();
        if (theoryContentKafkaPublisher != null) {
            for (ChapterEntity ch : chaptersToSync) {
                theoryContentKafkaPublisher.publishChapterEventAfterCommit(ch, "CHAPTER_PUBLISHED", activateBankInPractice);
            }
            for (PendingSync p : pendingQuestionSync) {
                theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(p.question(), p.previousId(), official ? activateBankInPractice : null);
            }
            if (!chaptersToSync.isEmpty() || !pendingQuestionSync.isEmpty()) {
                syncedTopics.add("dts.content-builder.theory-sync.v1");
            }
        }

        return new BulkQuestionImportResponse(
                mode,
                bankVersion,
                request.getItems().size(),
                createdCount,
                revisedCount,
                skippedCount,
                chaptersTouched,
                List.copyOf(syncedTopics)
        );
    }

    @Transactional
    public void deleteBankVersion(String bankVersion, UUID userId) {
        String trimmedBank = validateBankVersionParam(bankVersion);
        if (TheoryContentKafkaPublisher.DEFAULT_BANK_VERSION.equalsIgnoreCase(trimmedBank)
                || "legacy-v1".equalsIgnoreCase(trimmedBank)) {
            throw new BusinessValidationException(
                    "Không thể xóa phiên bản ngân hàng mặc định " + trimmedBank + "."
            );
        }
        if (chapterRepository == null) {
            throw new IllegalStateException("ChapterRepository is required");
        }

        List<ChapterEntity> targetChapters = chapterRepository.findByBankVersionIncludingArchived(trimmedBank);
        List<QuestionEntity> allTheory = questionRepository.findByTypeNotAndDeletedAtIsNull(QuestionType.SIMULATION);
        List<QuestionEntity> targetQuestions = allTheory.stream()
                .filter(q -> q.getMetadata() != null && trimmedBank.equals(q.getMetadata().get("bankVersion")))
                .toList();

        if (targetChapters.isEmpty() && targetQuestions.isEmpty()) {
            throw new ResourceNotFoundException("Không tìm thấy phiên bản ngân hàng: " + trimmedBank);
        }

        List<ChapterEntity> allOfficialChapters = chapterRepository.findAllOfficialBankChapters();
        long otherBankCount = allOfficialChapters.stream()
                .map(c -> c.getMetadata() == null ? null : c.getMetadata().get("bankVersion"))
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(bv -> !bv.isBlank() && !trimmedBank.equals(bv))
                .distinct()
                .count();
        if (otherBankCount == 0) {
            throw new BusinessValidationException("Phải giữ lại ít nhất 1 phiên bản ngân hàng trong hệ thống.");
        }

        allowEditorialPublish();
        LocalDateTime now = LocalDateTime.now();

        List<UUID> chapterIds = targetChapters.stream().map(ChapterEntity::getId).toList();
        if (!chapterIds.isEmpty()) {
            List<QuestionBlockEntity> blocks = questionBlockRepository.findByChapterIdInAndDeletedAtIsNull(chapterIds);
            for (QuestionBlockEntity block : blocks) {
                block.setDeletedAt(now);
                block.setUpdatedBy(userId);
                block.setUpdatedAt(now);
            }
            if (!blocks.isEmpty()) {
                questionBlockRepository.saveAll(blocks);
            }
        }

        List<UUID> questionIds = targetQuestions.stream().map(QuestionEntity::getId).toList();
        if (!questionIds.isEmpty()) {
            List<QuestionOptionEntity> options = questionOptionRepository.findByQuestionIdInAndDeletedAtIsNull(questionIds);
            for (QuestionOptionEntity opt : options) {
                opt.setDeletedAt(now);
                opt.setUpdatedBy(userId);
                opt.setUpdatedAt(now);
            }
            if (!options.isEmpty()) {
                questionOptionRepository.saveAll(options);
            }
            for (QuestionEntity q : targetQuestions) {
                q.setDeletedAt(now);
                q.setUpdatedBy(userId);
                q.setUpdatedAt(now);
            }
            questionRepository.saveAll(targetQuestions);
        }

        for (ChapterEntity ch : targetChapters) {
            ch.setDeletedAt(now);
            ch.setUpdatedBy(userId);
            ch.setUpdatedAt(now);
        }
        if (!targetChapters.isEmpty()) {
            chapterRepository.saveAll(targetChapters);
        }

        // If deleting this bank leaves no PUBLISHED bank remaining, restore default or newest bank to PUBLISHED
        boolean anyOtherPublished = allOfficialChapters.stream()
                .filter(c -> c.getStatus() == ChapterStatus.PUBLISHED)
                .map(c -> c.getMetadata() == null ? null : c.getMetadata().get("bankVersion"))
                .anyMatch(v -> v instanceof String bv && !bv.isBlank() && !trimmedBank.equals(bv));
        if (!anyOtherPublished) {
            String fallbackBank = allOfficialChapters.stream()
                    .map(c -> c.getMetadata() == null ? null : c.getMetadata().get("bankVersion"))
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .filter(bv -> !bv.isBlank() && !trimmedBank.equals(bv))
                    .sorted((a, b) -> {
                        if (TheoryContentKafkaPublisher.DEFAULT_BANK_VERSION.equals(a)) return -1;
                        if (TheoryContentKafkaPublisher.DEFAULT_BANK_VERSION.equals(b)) return 1;
                        return b.compareTo(a);
                    })
                    .findFirst()
                    .orElse(null);
            if (fallbackBank != null) {
                promoteBankToPublished(fallbackBank, allOfficialChapters, allTheory, userId, now);
            }
        }

        if (theoryContentKafkaPublisher != null) {
            theoryContentKafkaPublisher.publishBankLifecycleEventAfterCommit("BANK_DELETED", trimmedBank, false);
        }
    }

    @Transactional
    public BankVersionSummary activateBankVersion(String bankVersion, UUID userId) {
        String trimmedBank = validateBankVersionParam(bankVersion);
        if (chapterRepository == null) {
            throw new IllegalStateException("ChapterRepository is required");
        }

        List<ChapterEntity> targetChapters = chapterRepository.findByBankVersionIncludingArchived(trimmedBank);
        if (targetChapters.isEmpty()) {
            throw new ResourceNotFoundException("Không tìm thấy phiên bản ngân hàng: " + trimmedBank);
        }

        allowEditorialPublish();
        LocalDateTime now = LocalDateTime.now();
        List<ChapterEntity> allOfficialChapters = chapterRepository.findAllOfficialBankChapters();
        List<QuestionEntity> allTheory = questionRepository.findByTypeNotAndDeletedAtIsNull(QuestionType.SIMULATION);

        // Archive all other OFFICIAL banks
        List<ChapterEntity> toArchiveChapters = allOfficialChapters.stream()
                .filter(c -> c.getStatus() == ChapterStatus.PUBLISHED)
                .filter(c -> !trimmedBank.equals(c.getMetadata() == null ? null : c.getMetadata().get("bankVersion")))
                .toList();
        for (ChapterEntity ch : toArchiveChapters) {
            ch.setStatus(ChapterStatus.ARCHIVED);
            ch.setUpdatedBy(userId);
            ch.setUpdatedAt(now);
        }
        if (!toArchiveChapters.isEmpty()) {
            chapterRepository.saveAll(toArchiveChapters);
        }

        List<QuestionEntity> toArchiveQuestions = allTheory.stream()
                .filter(q -> q.getStatus() == QuestionStatus.PUBLISHED)
                .filter(q -> q.getMetadata() != null && q.getMetadata().get("bankVersion") instanceof String bv
                        && !bv.isBlank() && !trimmedBank.equals(bv))
                .toList();
        for (QuestionEntity q : toArchiveQuestions) {
            q.setStatus(QuestionStatus.ARCHIVED);
            q.setUpdatedBy(userId);
            q.setUpdatedAt(now);
        }
        if (!toArchiveQuestions.isEmpty()) {
            questionRepository.saveAll(toArchiveQuestions);
        }

        List<QuestionEntity> promotedQuestions = promoteBankToPublished(trimmedBank, targetChapters, allTheory, userId, now);

        if (theoryContentKafkaPublisher != null) {
            theoryContentKafkaPublisher.publishBankLifecycleEventAfterCommit("BANK_ACTIVATED", trimmedBank, true);
            for (ChapterEntity ch : targetChapters) {
                theoryContentKafkaPublisher.publishChapterEventAfterCommit(ch, "CHAPTER_PUBLISHED", true);
            }
            for (QuestionEntity q : promotedQuestions) {
                UUID prevId = parseUuid(q.getMetadata() == null ? null : q.getMetadata().get("previousQuestionId"));
                theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(q, prevId, true);
            }
        }

        long activeQuestionCount = allTheory.stream()
                .filter(q -> q.getMetadata() != null && trimmedBank.equals(q.getMetadata().get("bankVersion")))
                .filter(q -> q.getStatus() == QuestionStatus.PUBLISHED || q.getStatus() == QuestionStatus.ARCHIVED)
                .count();
        return new BankVersionSummary(trimmedBank, "PUBLISHED", targetChapters.size(), activeQuestionCount, now);
    }

    private List<QuestionEntity> promoteBankToPublished(
            String bankVersion,
            List<ChapterEntity> chaptersScope,
            List<QuestionEntity> allTheory,
            UUID userId,
            LocalDateTime now
    ) {
        List<ChapterEntity> targetChapters = chaptersScope.stream()
                .filter(c -> c.getMetadata() != null && bankVersion.equals(c.getMetadata().get("bankVersion")))
                .toList();
        List<ChapterEntity> changedChapters = new ArrayList<>();
        for (ChapterEntity ch : targetChapters) {
            if (ch.getStatus() != ChapterStatus.PUBLISHED) {
                ch.setStatus(ChapterStatus.PUBLISHED);
                ch.setUpdatedBy(userId);
                ch.setUpdatedAt(now);
                changedChapters.add(ch);
            }
        }
        if (!changedChapters.isEmpty()) {
            chapterRepository.saveAll(changedChapters);
        }

        // Only publish the latest version per logical question within this bankVersion
        Map<UUID, QuestionEntity> latestByLogical = new LinkedHashMap<>();
        for (QuestionEntity q : allTheory) {
            if (q.getDeletedAt() != null || q.getMetadata() == null || !bankVersion.equals(q.getMetadata().get("bankVersion"))) {
                continue;
            }
            if (q.getStatus() != QuestionStatus.PUBLISHED && q.getStatus() != QuestionStatus.ARCHIVED) {
                continue;
            }
            UUID logicalId = parseUuid(q.getMetadata().get("logicalQuestionId"));
            if (logicalId == null) {
                logicalId = q.getId();
            }
            QuestionEntity cur = latestByLogical.get(logicalId);
            if (cur == null || resolveVersionNumber(q.getMetadata()) >= resolveVersionNumber(cur.getMetadata())) {
                latestByLogical.put(logicalId, q);
            }
        }

        List<QuestionEntity> promotedQuestions = new ArrayList<>(latestByLogical.values());
        List<QuestionEntity> dirtyQuestions = new ArrayList<>();
        List<UUID> dirtyQuestionIds = new ArrayList<>();
        for (QuestionEntity q : promotedQuestions) {
            if (q.getStatus() != QuestionStatus.PUBLISHED) {
                q.setStatus(QuestionStatus.PUBLISHED);
                q.setUpdatedBy(userId);
                q.setUpdatedAt(now);
                dirtyQuestions.add(q);
                dirtyQuestionIds.add(q.getId());
            }
        }
        if (!dirtyQuestions.isEmpty()) {
            questionRepository.saveAll(dirtyQuestions);
            List<QuestionOptionEntity> options = questionOptionRepository.findByQuestionIdInAndDeletedAtIsNull(dirtyQuestionIds);
            for (QuestionOptionEntity opt : options) {
                if (opt.getStatus() != QuestionStatus.PUBLISHED) {
                    opt.setStatus(QuestionStatus.PUBLISHED);
                    opt.setUpdatedBy(userId);
                    opt.setUpdatedAt(now);
                }
            }
            if (!options.isEmpty()) {
                questionOptionRepository.saveAll(options);
            }
        }
        return promotedQuestions;
    }

    private static String validateBankVersionParam(String bankVersion) {
        if (bankVersion == null || !bankVersion.trim().matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new BusinessValidationException("Mã phiên bản ngân hàng (bankVersion) không hợp lệ.");
        }
        return bankVersion.trim();
    }

    private List<String> normalizeLicenses(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(java.util.Objects::nonNull)
                .map(s -> s.trim().toUpperCase(java.util.Locale.ROOT))
                .filter(ALL_LICENSES::contains)
                .distinct()
                .toList();
    }

    private void validateBusinessRules(CreateQuestionRequest request, QuestionStatus status) {
        List<QuestionOptionItemRequest> options = request.getOptions();
        
        if (status == QuestionStatus.PUBLISHED) {
            if (options == null || options.size() < 2) {
                throw new BusinessValidationException("Cannot publish question without at least 2 valid options.");
            }
            
            long correctCount = options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count();
            if (correctCount == 0) {
                throw new BusinessValidationException("Cannot publish question without at least one correct answer.");
            }
            
            if (request.getType() == QuestionType.SINGLE_CHOICE && correctCount > 1) {
                throw new BusinessValidationException("SINGLE_CHOICE question can only have exactly 1 correct answer.");
            }
            
            if (request.getType() == QuestionType.TRUE_FALSE) {
                if (options.size() != 2) {
                    throw new BusinessValidationException("TRUE_FALSE question must have exactly 2 options.");
                }
                if (correctCount != 1) {
                    throw new BusinessValidationException("TRUE_FALSE question must have exactly 1 correct answer.");
                }
            }
        } else if (status == QuestionStatus.DRAFT) {
            if (options != null && !options.isEmpty()) {
                long correctCount = options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count();
                if (request.getType() == QuestionType.SINGLE_CHOICE && correctCount > 1) {
                    throw new BusinessValidationException("SINGLE_CHOICE question can only have at most 1 correct answer in DRAFT.");
                }
                if (request.getType() == QuestionType.TRUE_FALSE && options.size() > 2) {
                    throw new BusinessValidationException("TRUE_FALSE question cannot have more than 2 options.");
                }
            }
        }
    }

    @Transactional(readOnly = true)
    public List<com.dts.content_builder.api.response.InternalQuestionDetailResponse> getQuestionsBatch(List<UUID> questionIds) {
        if (questionIds == null || questionIds.isEmpty()) {
            return Collections.emptyList();
        }

        List<QuestionEntity> questions = questionRepository.findByIdInAndDeletedAtIsNull(questionIds);
        List<QuestionOptionEntity> allOptions = questionOptionRepository.findByQuestionIdInAndDeletedAtIsNull(questionIds);
        
        Map<UUID, List<com.dts.content_builder.api.response.InternalQuestionOptionResponse>> optionsMap = allOptions.stream()
                .collect(Collectors.groupingBy(
                        QuestionOptionEntity::getQuestionId,
                        Collectors.mapping(
                                opt -> com.dts.content_builder.api.response.InternalQuestionOptionResponse.builder()
                                        .id(opt.getId())
                                        .content(opt.getContent())
                                        .sortOrder(opt.getSortOrder())
                                        .isCorrect(opt.getIsCorrect())
                                        .build(),
                                Collectors.toList()
                        )
                ));

        return questions.stream()
                .map(q -> com.dts.content_builder.api.response.InternalQuestionDetailResponse.builder()
                        .id(q.getId())
                        .content(q.getContent())
                        .type(q.getType().name())
                        .isCritical(q.getMetadata() != null && Boolean.TRUE.equals(q.getMetadata().get("isCritical")))
                        .mediaFileIds(q.getMediaFileIds())
                        .options(optionsMap.getOrDefault(q.getId(), Collections.emptyList()))
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<com.dts.content_builder.api.response.InternalQuestionDetailResponse>
    getQuestionsBatchForLicense(List<UUID> questionIds, String licenseClass) {
        if (licenseClass == null || licenseClass.isBlank()) {
            return getQuestionsBatch(questionIds);
        }

        String normalizedClass = licenseClass.trim()
                .toUpperCase(java.util.Locale.ROOT);

        if (!java.util.Set.of(
                "A1", "A", "B1", "B", "C1", "C", "D1", "D2", "D",
                "BE", "C1E", "CE", "D1E", "D2E", "DE"
        ).contains(normalizedClass)) {
            throw new BusinessValidationException(
                    "Invalid license class: " + licenseClass
            );
        }

        List<com.dts.content_builder.api.response.InternalQuestionDetailResponse>
                details = getQuestionsBatch(questionIds);

        if (details.isEmpty()) {
            return details;
        }

        Map<UUID, QuestionEntity> entities = questionRepository
                .findByIdInAndDeletedAtIsNull(questionIds)
                .stream()
                .collect(Collectors.toMap(
                        QuestionEntity::getId,
                        question -> question
                ));

        for (com.dts.content_builder.api.response.InternalQuestionDetailResponse
                detail : details) {
            QuestionEntity entity = entities.get(detail.getId());
            Map<String, Object> metadata = entity.getMetadata();

            // Bộ câu hỏi cũ tiếp tục dùng cách chấm cũ.
            if (metadata == null
                    || !"dts-2026-600-v1".equals(metadata.get("bankVersion"))) {
                continue;
            }

            Object applicable = metadata.get("applicableLicenses");
            Object critical = metadata.get("criticalLicenses");

            if (!(applicable instanceof List<?> applicableLicenses)
                    || !(critical instanceof List<?> criticalLicenses)) {
                throw new BusinessValidationException(
                        "Missing license rules for question: " + detail.getId()
                );
            }

            if (!applicableLicenses.contains(normalizedClass)) {
                throw new BusinessValidationException(
                        "Question is not applicable to license "
                                + normalizedClass + ": " + detail.getId()
                );
            }

            detail.setIsCritical(
                    criticalLicenses.contains(normalizedClass)
            );
        }

        return details;
    }

    private void allowEditorialPublish() {
        if (editorialPublishGuard != null) {
            editorialPublishGuard.allowPublishInTransaction();
        }
    }

    private void validatePublishableOptions(QuestionType type, List<QuestionOptionEntity> options) {
        if (options == null || options.size() < 2) {
            throw new BusinessValidationException("Cannot publish question without at least 2 valid options.");
        }
        long correctCount = options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count();
        if (correctCount == 0) {
            throw new BusinessValidationException("Cannot publish question without at least one correct answer.");
        }
        if (type == QuestionType.SINGLE_CHOICE && correctCount > 1) {
            throw new BusinessValidationException("SINGLE_CHOICE question can only have exactly 1 correct answer.");
        }
        if (type == QuestionType.TRUE_FALSE) {
            if (options.size() != 2) {
                throw new BusinessValidationException("TRUE_FALSE question must have exactly 2 options.");
            }
            if (correctCount != 1) {
                throw new BusinessValidationException("TRUE_FALSE question must have exactly 1 correct answer.");
            }
        }
    }

    private List<QuestionOptionEntity> buildRevisedOptions(
            UUID previousQuestionId,
            UUID newQuestionId,
            ReviseQuestionRequest request,
            UUID userId
    ) {
        List<QuestionOptionEntity> toSave = new ArrayList<>();
        if (request != null && request.getOptions() != null && !request.getOptions().isEmpty()) {
            int sortIndex = 0;
            for (QuestionOptionItemRequest optionReq : request.getOptions()) {
                if (optionReq.getSortOrder() == null) {
                    optionReq.setSortOrder(sortIndex);
                }
                sortIndex++;
                toSave.add(questionMapper.toOptionEntity(optionReq, newQuestionId, userId, QuestionStatus.DRAFT));
            }
        } else {
            List<QuestionOptionEntity> existingOptions = questionOptionRepository
                    .findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(previousQuestionId);
            for (QuestionOptionEntity src : existingOptions) {
                toSave.add(QuestionOptionEntity.builder()
                        .id(UUID.randomUUID())
                        .questionId(newQuestionId)
                        .content(src.getContent())
                        .sortOrder(src.getSortOrder())
                        .isCorrect(src.getIsCorrect())
                        .status(QuestionStatus.DRAFT)
                        .metadata(src.getMetadata() == null ? null : new HashMap<>(src.getMetadata()))
                        .createdBy(userId)
                        .createdAt(LocalDateTime.now())
                        .build());
            }
        }
        return toSave.isEmpty() ? List.of() : questionOptionRepository.saveAll(toSave);
    }

    private void repointQuestionBlocks(
            UUID previousQuestionId,
            UUID newQuestionId,
            Map<String, Object> metadata,
            UUID userId
    ) {
        List<QuestionBlockEntity> moved = new ArrayList<>();
        if (previousQuestionId != null) {
            List<QuestionBlockEntity> oldBlocks = questionBlockRepository.findByQuestionIdAndDeletedAtIsNull(previousQuestionId);
            for (QuestionBlockEntity block : oldBlocks) {
                block.setQuestionId(newQuestionId);
                block.setStatus(ChapterStatus.PUBLISHED);
                block.setUpdatedBy(userId);
                block.setUpdatedAt(LocalDateTime.now());
                moved.add(block);
            }
        }
        if (!moved.isEmpty()) {
            questionBlockRepository.saveAll(moved);
            return;
        }
        if (metadata != null && metadata.get("targetChapterIds") instanceof List<?> chapterIdsRaw
                && questionBlockRepository.findByQuestionIdAndDeletedAtIsNull(newQuestionId).isEmpty()) {
            for (Object rawChapterId : chapterIdsRaw) {
                UUID chapterId = parseUuid(rawChapterId);
                if (chapterId == null) {
                    continue;
                }
                int sortOrder = (int) questionBlockRepository.countByChapterIdAndDeletedAtIsNull(chapterId);
                LocalDateTime blockNow = LocalDateTime.now();
                Integer sourceId = metadata.get("sourceQuestionId") instanceof Number n ? n.intValue() : null;
                QuestionBlockEntity created = QuestionBlockEntity.builder()
                        .id(UUID.randomUUID())
                        .chapterId(chapterId)
                        .questionId(newQuestionId)
                        .title(resolveQuestionBlockTitle(null, sourceId))
                        .sortOrder(sortOrder)
                        .status(ChapterStatus.PUBLISHED)
                        .metadata(Map.of())
                        .createdBy(userId)
                        .createdAt(blockNow)
                        .updatedBy(userId)
                        .updatedAt(blockNow)
                        .build();
                questionBlockRepository.save(created);
            }
        }
    }

    private static String resolveQuestionBlockTitle(String content, Integer sourceQuestionId) {
        if (content != null && !content.isBlank()) {
            String normalized = content.trim().replaceAll("\\s+", " ");
            return normalized.length() > 255 ? normalized.substring(0, 252) + "..." : normalized;
        }
        return sourceQuestionId != null ? "Câu hỏi #" + sourceQuestionId : "Câu hỏi";
    }

    private static int resolveVersionNumber(Map<String, Object> metadata) {
        if (metadata == null) {
            return 1;
        }
        Object raw = metadata.get("questionVersion");
        if (raw instanceof Number n && n.intValue() > 0) {
            return n.intValue();
        }
        if (raw instanceof String s && s.trim().matches("\\d+")) {
            int parsed = Integer.parseInt(s.trim());
            return parsed > 0 ? parsed : 1;
        }
        return 1;
    }

    private static UUID parseUuid(Object value) {
        if (value instanceof UUID u) {
            return u;
        }
        if (value instanceof String str && !str.isBlank()) {
            try {
                return UUID.fromString(str.trim());
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    private boolean isAdmin() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }
}
