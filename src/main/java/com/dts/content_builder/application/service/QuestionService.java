package com.dts.content_builder.application.service;

import com.dts.content_builder.api.form.CreateQuestionRequest;
import com.dts.content_builder.api.form.QuestionOptionItemRequest;
import com.dts.content_builder.api.form.ReviseQuestionRequest;
import com.dts.content_builder.api.form.UpdateQuestionRequest;
import com.dts.content_builder.api.response.PageResponse;
import com.dts.content_builder.api.response.QuestionResponse;
import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.exception.BusinessValidationException;
import com.dts.content_builder.application.exception.ResourceNotFoundException;
import com.dts.content_builder.application.mapper.QuestionMapper;
import com.dts.content_builder.domain.entity.QuestionBlockEntity;
import com.dts.content_builder.domain.entity.QuestionEntity;
import com.dts.content_builder.domain.entity.QuestionOptionEntity;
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
                QuestionBlockEntity created = QuestionBlockEntity.builder()
                        .id(UUID.randomUUID())
                        .chapterId(chapterId)
                        .questionId(newQuestionId)
                        .sortOrder(sortOrder)
                        .status(ChapterStatus.PUBLISHED)
                        .createdBy(userId)
                        .createdAt(LocalDateTime.now())
                        .build();
                questionBlockRepository.save(created);
            }
        }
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
