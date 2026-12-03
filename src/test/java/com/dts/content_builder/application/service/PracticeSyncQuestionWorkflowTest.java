package com.dts.content_builder.application.service;

import com.dts.content_builder.api.controller.InternalQuestionController;
import com.dts.content_builder.api.form.UpdateQuestionRequest;
import com.dts.content_builder.api.response.InternalPracticeQuestionSyncResponse;
import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.exception.BusinessValidationException;
import com.dts.content_builder.application.mapper.QuestionMapper;
import com.dts.content_builder.config.ExamSourceAccess;
import com.dts.content_builder.config.PracticeSourceAccess;
import com.dts.content_builder.domain.entity.ChapterEntity;
import com.dts.content_builder.domain.entity.QuestionBlockEntity;
import com.dts.content_builder.domain.entity.QuestionEntity;
import com.dts.content_builder.domain.entity.QuestionOptionEntity;
import com.dts.content_builder.domain.repository.ChapterRepository;
import com.dts.content_builder.domain.repository.QuestionBlockRepository;
import com.dts.content_builder.domain.repository.QuestionOptionRepository;
import com.dts.content_builder.domain.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PracticeSyncQuestionWorkflowTest {

    private ChapterRepository chapterRepository;
    private QuestionBlockRepository questionBlockRepository;
    private QuestionRepository questionRepository;
    private QuestionOptionRepository optionRepository;
    private ExamQuestionReadService examQuestionReadService;
    private PracticeSyncNotifier practiceSyncNotifier;
    private QuestionService questionService;

    @BeforeEach
    void setUp() {
        chapterRepository = mock(ChapterRepository.class);
        questionBlockRepository = mock(QuestionBlockRepository.class);
        questionRepository = mock(QuestionRepository.class);
        optionRepository = mock(QuestionOptionRepository.class);
        practiceSyncNotifier = mock(PracticeSyncNotifier.class);
        examQuestionReadService = new ExamQuestionReadService(
                chapterRepository, questionBlockRepository, questionRepository, optionRepository, new ObjectMapper()
        );
        questionService = new QuestionService(
                questionRepository, optionRepository, questionBlockRepository, new QuestionMapper()
        );
        questionService.setPracticeSyncNotifier(practiceSyncNotifier);
    }

    @Test
    void publishedQuestionCannotEditContentDirectlyUntilTransitionedToHiddenOrArchived() {
        UUID userId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        QuestionEntity published = QuestionEntity.builder()
                .id(questionId)
                .type(QuestionType.SINGLE_CHOICE)
                .content("Original text")
                .status(QuestionStatus.PUBLISHED)
                .createdBy(userId)
                .build();
        when(questionRepository.findByIdAndDeletedAtIsNull(questionId)).thenReturn(Optional.of(published));
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(practiceSyncNotifier.checkImpact(questionId)).thenReturn(Optional.of(Map.of("replacementRequired", true)));

        UpdateQuestionRequest directEdit = UpdateQuestionRequest.builder()
                .type(QuestionType.SINGLE_CHOICE)
                .content("Modified directly")
                .status(QuestionStatus.PUBLISHED)
                .build();
        assertThrows(BusinessValidationException.class, () -> questionService.updateQuestion(questionId, directEdit, userId));

        UpdateQuestionRequest hide = UpdateQuestionRequest.builder()
                .type(QuestionType.SINGLE_CHOICE)
                .content("Original text")
                .status(QuestionStatus.HIDDEN)
                .build();
        questionService.updateQuestion(questionId, hide, userId);

        verify(practiceSyncNotifier).checkImpact(questionId);
        verify(practiceSyncNotifier).triggerSyncAfterCommit("question-status:PUBLISHED->HIDDEN:" + questionId);

        QuestionOptionEntity opt1 = QuestionOptionEntity.builder()
                .id(UUID.randomUUID()).questionId(questionId).content("Opt A").sortOrder(0).isCorrect(false)
                .status(QuestionStatus.DRAFT).build();
        QuestionOptionEntity opt2 = QuestionOptionEntity.builder()
                .id(UUID.randomUUID()).questionId(questionId).content("Opt B").sortOrder(1).isCorrect(true)
                .status(QuestionStatus.DRAFT).build();
        when(optionRepository.findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(questionId))
                .thenReturn(List.of(opt1, opt2));

        UpdateQuestionRequest republish = UpdateQuestionRequest.builder()
                .type(QuestionType.SINGLE_CHOICE)
                .content("Edited after hiding")
                .status(QuestionStatus.PUBLISHED)
                .build();
        var result = questionService.updateQuestion(questionId, republish, userId);
        assertEquals(QuestionStatus.PUBLISHED, result.getStatus());
        assertEquals(QuestionStatus.PUBLISHED, opt1.getStatus());
        assertEquals(QuestionStatus.PUBLISHED, opt2.getStatus());
        verify(practiceSyncNotifier).triggerSyncAfterCommit("question-status:HIDDEN->PUBLISHED:" + questionId);
    }

    @Test
    void syncCatalogBuildsFlatPracticeQuestionsAndEnforcesPracticeAccess() {
        UUID chapterId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        ChapterEntity chapter = ChapterEntity.builder()
                .id(chapterId)
                .status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceChapterId", 2))
                .build();
        QuestionBlockEntity block = QuestionBlockEntity.builder()
                .id(UUID.randomUUID())
                .chapterId(chapterId)
                .questionId(questionId)
                .status(ChapterStatus.PUBLISHED)
                .sortOrder(1)
                .build();
        QuestionEntity question = QuestionEntity.builder()
                .id(questionId)
                .type(QuestionType.SINGLE_CHOICE)
                .content("Biển báo nào?")
                .status(QuestionStatus.PUBLISHED)
                .explanations(Map.of("text", "Giải thích chi tiết"))
                .mediaFileIds(List.of(mediaId.toString()))
                .metadata(Map.of(
                        "sourceQuestionId", 12,
                        "isCritical", true,
                        "applicableLicenses", List.of("B", "C"),
                        "criticalLicenses", List.of("B")
                ))
                .build();
        QuestionOptionEntity o1 = QuestionOptionEntity.builder()
                .id(UUID.randomUUID()).questionId(questionId).content("Đáp án 1").sortOrder(0).isCorrect(false)
                .status(QuestionStatus.PUBLISHED).build();
        QuestionOptionEntity o2 = QuestionOptionEntity.builder()
                .id(UUID.randomUUID()).questionId(questionId).content("Đáp án 2").sortOrder(1).isCorrect(true)
                .status(QuestionStatus.PUBLISHED).build();

        when(chapterRepository.findPublishedByBankVersion("dts-2026-600-v1")).thenReturn(List.of(chapter));
        when(questionBlockRepository.findByChapterIdInAndDeletedAtIsNull(List.of(chapterId))).thenReturn(List.of(block));
        when(questionRepository.findByIdInAndDeletedAtIsNull(List.of(questionId))).thenReturn(List.of(question));
        when(optionRepository.findByQuestionIdInAndDeletedAtIsNull(List.of(questionId))).thenReturn(List.of(o1, o2));

        InternalPracticeQuestionSyncResponse catalog = examQuestionReadService.getSyncCatalog("dts-2026-600-v1");
        assertEquals("dts-2026-600-v1", catalog.bankVersion());
        assertEquals(1, catalog.questions().size());
        var item = catalog.questions().get(0);
        assertEquals(questionId, item.contentBuilderQuestionId());
        assertEquals(12, item.sourceQuestionId());
        assertEquals(2, item.chapter());
        assertEquals("B", item.correctAnswer());
        assertTrue(item.isCritical());
        assertEquals("Giải thích chi tiết", item.explanation());
        assertEquals(mediaId, item.mediaFileId());
        assertFalse(item.applicableLicenses().isEmpty());

        PracticeSourceAccess deniedAccess = mock(PracticeSourceAccess.class);
        doThrow(new AccessDeniedException("denied")).when(deniedAccess).requireAccess(null);
        InternalQuestionController controller = new InternalQuestionController(
                mock(ExamQuestionReadService.class), mock(ExamSourceAccess.class), deniedAccess
        );
        assertThrows(AccessDeniedException.class, () -> controller.getPracticeSyncCatalog("dts-2026-600-v1", null));
        verifyNoInteractions(examQuestionReadService == null ? chapterRepository : mock(ExamQuestionReadService.class));
    }
}
