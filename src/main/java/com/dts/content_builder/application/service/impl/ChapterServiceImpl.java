package com.dts.content_builder.application.service.impl;

import com.dts.content_builder.api.form.CreateDraftChapterRequest;
import com.dts.content_builder.api.form.CreatePublishedChapterRequest;
import com.dts.content_builder.api.form.QuestionBlockItemRequest;
import com.dts.content_builder.api.form.UpdateChapterRequest;
import com.dts.content_builder.api.response.ChapterDetailResponse;
import com.dts.content_builder.api.response.ChapterResponse;
import com.dts.content_builder.api.response.PageResponse;
import com.dts.content_builder.api.response.QuestionBlockResponse;
import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.exception.BusinessValidationException;
import com.dts.content_builder.application.exception.ResourceNotFoundException;
import com.dts.content_builder.application.mapper.ChapterMapper;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.service.ChapterService;
import com.dts.content_builder.application.service.EditorialPublishGuard;
import com.dts.content_builder.application.service.TheoryContentKafkaPublisher;
import com.dts.content_builder.domain.entity.ChapterEntity;
import com.dts.content_builder.domain.entity.QuestionBlockEntity;
import com.dts.content_builder.domain.entity.QuestionEntity;
import com.dts.content_builder.domain.repository.ChapterRepository;
import com.dts.content_builder.domain.repository.QuestionBlockRepository;
import com.dts.content_builder.domain.repository.QuestionRepository;
import com.dts.content_builder.domain.specification.ChapterSpecification;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@Transactional
public class ChapterServiceImpl implements ChapterService {

    private final ChapterRepository chapterRepository;
    private final QuestionBlockRepository questionBlockRepository;
    private final QuestionRepository questionRepository;
    private final ChapterMapper chapterMapper;
    private EditorialPublishGuard editorialPublishGuard;
    private TheoryContentKafkaPublisher theoryContentKafkaPublisher;

    @Autowired
    public ChapterServiceImpl(
            ChapterRepository chapterRepository,
            QuestionBlockRepository questionBlockRepository,
            QuestionRepository questionRepository,
            ChapterMapper chapterMapper) {
        this.chapterRepository = chapterRepository;
        this.questionBlockRepository = questionBlockRepository;
        this.questionRepository = questionRepository;
        this.chapterMapper = chapterMapper;
    }

    @Autowired(required = false)
    public void setEditorialPublishGuard(EditorialPublishGuard editorialPublishGuard) {
        this.editorialPublishGuard = editorialPublishGuard;
    }

    @Autowired(required = false)
    public void setTheoryContentKafkaPublisher(TheoryContentKafkaPublisher theoryContentKafkaPublisher) {
        this.theoryContentKafkaPublisher = theoryContentKafkaPublisher;
    }

    @Override
    public ChapterResponse createDraftChapter(CreateDraftChapterRequest request, UUID userId) {
        ChapterEntity chapter = chapterMapper.toEntity(request);
        chapter.setId(UUID.randomUUID());
        chapter.setStatus(ChapterStatus.DRAFT);
        chapter.setCreatedBy(userId);
        chapter.setCreatedAt(LocalDateTime.now());

        chapter = chapterRepository.save(chapter);

        return chapterMapper.toResponse(chapter);
    }

    @Override
    public ChapterDetailResponse createPublishedChapter(CreatePublishedChapterRequest request, UUID userId) {
        if (request.getQuestionBlocks() == null || request.getQuestionBlocks().isEmpty()) {
            throw new BusinessValidationException("Cannot publish chapter without valid question blocks.");
        }

        ChapterEntity chapter = chapterMapper.toEntity(request);
        chapter.setId(UUID.randomUUID());
        chapter.setStatus(ChapterStatus.PUBLISHED);
        chapter.setCreatedBy(userId);
        chapter.setCreatedAt(LocalDateTime.now());

        chapter = chapterRepository.save(chapter);

        List<QuestionBlockEntity> savedBlocks = new ArrayList<>();
        int sortIndex = 0;
        
        for (QuestionBlockItemRequest blockReq : request.getQuestionBlocks()) {
            if (blockReq.getQuestionId() != null) {
                // Verify question exists
                questionRepository.findByIdAndDeletedAtIsNull(blockReq.getQuestionId())
                        .orElseThrow(() -> new BusinessValidationException("Question not found with ID: " + blockReq.getQuestionId()));
            }

            QuestionBlockEntity blockEntity = chapterMapper.toEntity(blockReq);
            blockEntity.setId(UUID.randomUUID());
            blockEntity.setChapterId(chapter.getId());
            blockEntity.setStatus(ChapterStatus.PUBLISHED);
            if (blockEntity.getSortOrder() == null) {
                blockEntity.setSortOrder(sortIndex++);
            }
            blockEntity.setCreatedBy(userId);
            blockEntity.setCreatedAt(LocalDateTime.now());
            
            savedBlocks.add(blockEntity);
        }
        
        savedBlocks = questionBlockRepository.saveAll(savedBlocks);

        ChapterDetailResponse response = chapterMapper.toDetailResponse(chapter);
        response.setQuestionBlocks(chapterMapper.toResponseList(savedBlocks));
        return response;
    }

    @Override
    public ChapterResponse updateChapter(UUID id, UpdateChapterRequest request, UUID userId) {
        ChapterEntity chapter = chapterRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found with ID: " + id));
        ChapterStatus previousStatus = chapter.getStatus();

        // Check if changing to PUBLISHED
        if (request.getStatus() == ChapterStatus.PUBLISHED && previousStatus != ChapterStatus.PUBLISHED) {
            long blockCount = questionBlockRepository.countByChapterIdAndDeletedAtIsNull(id);
            if (blockCount == 0) {
                throw new BusinessValidationException("Cannot publish chapter without at least 1 question block.");
            }
            allowPublish();
        } else if (previousStatus == ChapterStatus.PUBLISHED && request.getStatus() == ChapterStatus.PUBLISHED) {
            allowPublish();
        }

        chapterMapper.updateEntity(chapter, request);
        chapter.setUpdatedBy(userId);
        chapter.setUpdatedAt(LocalDateTime.now());

        chapter = chapterRepository.save(chapter);
        if (theoryContentKafkaPublisher != null && (chapter.getStatus() == ChapterStatus.PUBLISHED || previousStatus == ChapterStatus.PUBLISHED)) {
            theoryContentKafkaPublisher.publishChapterEventAfterCommit(
                    chapter,
                    chapter.getStatus() == ChapterStatus.PUBLISHED ? "CHAPTER_PUBLISHED" : "CHAPTER_ARCHIVED"
            );
        }

        return chapterMapper.toResponse(chapter);
    }

    @Override
    public ChapterResponse publishChapter(UUID id, UUID userId) {
        ChapterEntity chapter = chapterRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found with ID: " + id));
        allowPublish();

        chapter.setStatus(ChapterStatus.PUBLISHED);
        chapter.setUpdatedBy(userId);
        chapter.setUpdatedAt(LocalDateTime.now());
        chapter = chapterRepository.save(chapter);

        List<QuestionBlockEntity> blocks = questionBlockRepository.findByChapterIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(id);
        for (QuestionBlockEntity block : blocks) {
            if (block.getStatus() != ChapterStatus.PUBLISHED) {
                block.setStatus(ChapterStatus.PUBLISHED);
                block.setUpdatedBy(userId);
                block.setUpdatedAt(LocalDateTime.now());
            }
        }
        if (!blocks.isEmpty()) {
            questionBlockRepository.saveAll(blocks);
        }

        if (theoryContentKafkaPublisher != null) {
            theoryContentKafkaPublisher.publishChapterEventAfterCommit(chapter, "CHAPTER_PUBLISHED");
            List<UUID> qIds = blocks.stream().map(QuestionBlockEntity::getQuestionId).filter(Objects::nonNull).distinct().toList();
            if (!qIds.isEmpty()) {
                for (QuestionEntity q : questionRepository.findByIdInAndDeletedAtIsNull(qIds)) {
                    if (q.getStatus() == QuestionStatus.PUBLISHED && q.getType() != QuestionType.SIMULATION) {
                        theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(q, null);
                    }
                }
            }
        }

        return chapterMapper.toResponse(chapter);
    }

    @Override
    public ChapterResponse archiveChapter(UUID id, UUID userId) {
        ChapterEntity chapter = chapterRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found with ID: " + id));
        ChapterStatus previousStatus = chapter.getStatus();
        if (previousStatus == ChapterStatus.ARCHIVED) {
            return chapterMapper.toResponse(chapter);
        }
        chapter.setStatus(ChapterStatus.ARCHIVED);
        chapter.setUpdatedBy(userId);
        chapter.setUpdatedAt(LocalDateTime.now());
        chapter = chapterRepository.save(chapter);

        if (theoryContentKafkaPublisher != null && previousStatus == ChapterStatus.PUBLISHED) {
            theoryContentKafkaPublisher.publishChapterEventAfterCommit(chapter, "CHAPTER_ARCHIVED");
        }
        return chapterMapper.toResponse(chapter);
    }

    @Override
    @Transactional(readOnly = true)
    public ChapterDetailResponse getChapterDetail(UUID id) {
        ChapterEntity chapter = chapterRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found with ID: " + id));

        List<QuestionBlockEntity> blocks = questionBlockRepository.findByChapterIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(id);

        ChapterDetailResponse response = chapterMapper.toDetailResponse(chapter);
        response.setQuestionBlocks(chapterMapper.toResponseList(blocks));
        
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ChapterResponse> listChapters(String keyword, String status, UUID createdBy, int page, int size) {
        return listChapters(keyword, status, createdBy, page, size, false);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ChapterResponse> listChapters(String keyword, String status, UUID createdBy, int page, int size, boolean excludeSimulation) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        
        Page<ChapterEntity> chapterPage = chapterRepository.findAll(
                ChapterSpecification.filter(keyword, status, createdBy, excludeSimulation),
                pageable
        );

        Page<ChapterResponse> responsePage = chapterPage.map(chapterMapper::toResponse);
        return PageResponse.of(responsePage);
    }

    @Override
    public void deleteChapter(UUID id, UUID userId) {
        ChapterEntity chapter = chapterRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found with ID: " + id));

        if (chapter.getStatus() != ChapterStatus.DRAFT) {
            throw new BusinessValidationException("Only DRAFT chapters can be soft-deleted. Archive it instead.");
        }

        // Soft delete chapter
        chapterRepository.softDeleteChapter(id, userId);
        
        // Cascade soft delete to question blocks
        questionBlockRepository.softDeleteByChapterId(id, userId);
    }

    @Override
    public com.dts.content_builder.api.response.QuestionBlockResponse addQuestionBlock(UUID chapterId, com.dts.content_builder.api.form.CreateQuestionBlockRequest request, UUID userId) {
        ChapterEntity chapter = chapterRepository.findByIdAndDeletedAtIsNull(chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Chapter not found with ID: " + chapterId));
        if (chapter.getStatus() == ChapterStatus.PUBLISHED) {
            allowPublish();
        }

        QuestionEntity attachedQuestion = null;
        if (request.getQuestionId() != null) {
            attachedQuestion = questionRepository.findByIdAndDeletedAtIsNull(request.getQuestionId())
                    .orElseThrow(() -> new BusinessValidationException("Question not found with ID: " + request.getQuestionId()));
        }

        int sortOrder = request.getSortOrder() != null ? request.getSortOrder() : 
                (int) questionBlockRepository.countByChapterIdAndDeletedAtIsNull(chapterId);

        LocalDateTime now = LocalDateTime.now();
        String normalizedTitle = request.getTitle() != null && !request.getTitle().isBlank()
                ? request.getTitle().trim()
                : (attachedQuestion != null && attachedQuestion.getContent() != null && !attachedQuestion.getContent().isBlank()
                        ? attachedQuestion.getContent().trim()
                        : "Câu hỏi");
        if (normalizedTitle.length() > 255) {
            normalizedTitle = normalizedTitle.substring(0, 255);
        }

        QuestionBlockEntity blockEntity = QuestionBlockEntity.builder()
                .id(UUID.randomUUID())
                .chapterId(chapterId)
                .parentId(request.getParentId())
                .questionId(request.getQuestionId())
                .title(normalizedTitle)
                .sortOrder(sortOrder)
                .status(request.getStatus() != null ? request.getStatus() : (chapter.getStatus() == ChapterStatus.PUBLISHED ? ChapterStatus.PUBLISHED : ChapterStatus.DRAFT))
                .metadata(request.getMetadata() != null ? request.getMetadata() : Map.of())
                .build();
        
        blockEntity.setCreatedBy(userId);
        blockEntity.setCreatedAt(now);
        blockEntity.setUpdatedBy(userId);
        blockEntity.setUpdatedAt(now);

        blockEntity = questionBlockRepository.save(blockEntity);
        if (theoryContentKafkaPublisher != null
                && chapter.getStatus() == ChapterStatus.PUBLISHED
                && attachedQuestion != null
                && attachedQuestion.getStatus() == QuestionStatus.PUBLISHED
                && attachedQuestion.getType() != QuestionType.SIMULATION) {
            theoryContentKafkaPublisher.publishQuestionPublishedAfterCommit(attachedQuestion, null);
        }
        return chapterMapper.toResponse(blockEntity);
    }

    @Override
    public com.dts.content_builder.api.response.QuestionBlockResponse updateQuestionBlock(UUID chapterId, UUID blockId, com.dts.content_builder.api.form.UpdateQuestionBlockRequest request, UUID userId) {
        QuestionBlockEntity blockEntity = questionBlockRepository.findByIdAndChapterIdAndDeletedAtIsNull(blockId, chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Question Block not found with ID: " + blockId));

        if (request.getQuestionId() != null && !request.getQuestionId().equals(blockEntity.getQuestionId())) {
            questionRepository.findByIdAndDeletedAtIsNull(request.getQuestionId())
                    .orElseThrow(() -> new BusinessValidationException("Question not found with ID: " + request.getQuestionId()));
            blockEntity.setQuestionId(request.getQuestionId());
        }

        if (request.getTitle() != null) {
            blockEntity.setTitle(request.getTitle());
        }
        if (request.getStatus() != null) {
            blockEntity.setStatus(request.getStatus());
        }
        if (request.getMetadata() != null) {
            blockEntity.setMetadata(request.getMetadata());
        }

        blockEntity.setUpdatedBy(userId);
        blockEntity.setUpdatedAt(java.time.LocalDateTime.now());

        blockEntity = questionBlockRepository.save(blockEntity);
        return chapterMapper.toResponse(blockEntity);
    }

    @Override
    public void deleteQuestionBlock(UUID chapterId, UUID blockId, UUID userId) {
        QuestionBlockEntity blockEntity = questionBlockRepository.findByIdAndChapterIdAndDeletedAtIsNull(blockId, chapterId)
                .orElseThrow(() -> new ResourceNotFoundException("Question Block not found with ID: " + blockId));

        blockEntity.setDeletedAt(java.time.LocalDateTime.now());
        blockEntity.setUpdatedBy(userId);
        questionBlockRepository.save(blockEntity);
    }

    @Override
    public java.util.List<com.dts.content_builder.api.response.QuestionBlockResponse> reorderQuestionBlocks(UUID chapterId, java.util.List<com.dts.content_builder.api.form.ReorderItem> request, UUID userId) {
        java.util.List<QuestionBlockEntity> blocks = questionBlockRepository.findByChapterIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(chapterId);
        java.util.Map<UUID, QuestionBlockEntity> blockMap = blocks.stream().collect(java.util.stream.Collectors.toMap(QuestionBlockEntity::getId, b -> b));
        
        java.util.List<QuestionBlockEntity> updatedBlocks = new java.util.ArrayList<>();
        for (com.dts.content_builder.api.form.ReorderItem item : request) {
            QuestionBlockEntity block = blockMap.get(item.getId());
            if (block != null) {
                block.setSortOrder(item.getSortOrder());
                block.setUpdatedBy(userId);
                block.setUpdatedAt(java.time.LocalDateTime.now());
                updatedBlocks.add(block);
            }
        }
        questionBlockRepository.saveAll(updatedBlocks);
        
        blocks = questionBlockRepository.findByChapterIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(chapterId);
        return chapterMapper.toResponseList(blocks);
    }

    private void allowPublish() {
        if (editorialPublishGuard != null) {
            editorialPublishGuard.allowPublishInTransaction();
        }
    }
}
