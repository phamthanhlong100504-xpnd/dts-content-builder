package com.dts.content_builder.application.service;

import com.dts.content_builder.api.form.ReviseQuestionRequest;
import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.mapper.QuestionMapper;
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
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PerQuestionVersioningAndKafkaSyncTest {

    private QuestionRepository questionRepository;
    private QuestionOptionRepository optionRepository;
    private QuestionBlockRepository blockRepository;
    private ChapterRepository chapterRepository;
    private KafkaTemplate<String, String> kafkaTemplate;
    private TheoryContentKafkaPublisher kafkaPublisher;
    private QuestionService questionService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        questionRepository = mock(QuestionRepository.class);
        optionRepository = mock(QuestionOptionRepository.class);
        blockRepository = mock(QuestionBlockRepository.class);
        chapterRepository = mock(ChapterRepository.class);
        kafkaTemplate = mock(KafkaTemplate.class);

        kafkaPublisher = new TheoryContentKafkaPublisher(
                kafkaTemplate,
                new ObjectMapper().findAndRegisterModules(),
                questionRepository,
                optionRepository,
                blockRepository,
                chapterRepository,
                true,
                "dts.content-builder.theory-sync.v1"
        );

        questionService = new QuestionService(
                questionRepository,
                optionRepository,
                blockRepository,
                new QuestionMapper()
        );
        questionService.setTheoryContentKafkaPublisher(kafkaPublisher);
        questionService.setEditorialPublishGuard(new EditorialPublishGuard(null));
        questionService.setChapterRepository(chapterRepository);
    }

    @Test
    void reviseQuestionArchivesV1CreatesV2AndPublishesKafkaWhenImmediate() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID v1Id = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();

        QuestionEntity v1 = QuestionEntity.builder()
                .id(v1Id)
                .type(QuestionType.SINGLE_CHOICE)
                .content("Câu hỏi gốc")
                .status(QuestionStatus.PUBLISHED)
                .createdBy(userId)
                .metadata(Map.of(
                        "bankVersion", "dts-2026-600-v1",
                        "sourceQuestionId", 15,
                        "applicableLicenses", List.of("A", "B")
                ))
                .build();

        QuestionOptionEntity o1 = QuestionOptionEntity.builder()
                .id(UUID.randomUUID()).questionId(v1Id).content("Đáp án 1").sortOrder(0).isCorrect(false)
                .status(QuestionStatus.PUBLISHED).build();
        QuestionOptionEntity o2 = QuestionOptionEntity.builder()
                .id(UUID.randomUUID()).questionId(v1Id).content("Đáp án 2").sortOrder(1).isCorrect(true)
                .status(QuestionStatus.PUBLISHED).build();
        QuestionBlockEntity block = QuestionBlockEntity.builder()
                .id(UUID.randomUUID()).chapterId(chapterId).questionId(v1Id).status(ChapterStatus.PUBLISHED).sortOrder(0).build();
        ChapterEntity chapter = ChapterEntity.builder()
                .id(chapterId).title("Chương 1").status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceChapterId", 1)).build();

        when(questionRepository.findByIdAndDeletedAtIsNull(v1Id)).thenReturn(Optional.of(v1));
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(any()))
                .thenAnswer(inv -> List.of(o1, o2));
        when(blockRepository.findByQuestionIdAndDeletedAtIsNull(v1Id)).thenReturn(List.of(block));
        when(blockRepository.findByQuestionIdAndDeletedAtIsNull(argThat(id -> id != null && !id.equals(v1Id))))
                .thenReturn(List.of(block));
        when(chapterRepository.findByIdAndDeletedAtIsNull(chapterId)).thenReturn(Optional.of(chapter));

        ReviseQuestionRequest req = ReviseQuestionRequest.builder()
                .content("Câu hỏi đã chỉnh sửa v2")
                .publishImmediately(true)
                .build();

        var v2Resp = questionService.reviseQuestion(v1Id, req, userId);

        assertEquals(QuestionStatus.ARCHIVED, v1.getStatus());
        assertEquals(QuestionStatus.PUBLISHED, v2Resp.getStatus());
        assertEquals("Câu hỏi đã chỉnh sửa v2", v2Resp.getContent());
        assertEquals(2, v2Resp.getMetadata().get("questionVersion"));
        assertEquals(v1Id.toString(), v2Resp.getMetadata().get("previousQuestionId"));
        assertEquals(v2Resp.getId(), block.getQuestionId());

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("dts.content-builder.theory-sync.v1"), eq(v2Resp.getId().toString()), payloadCaptor.capture());
        String json = payloadCaptor.getValue();
        assertTrue(json.contains("\"eventType\":\"QUESTION_PUBLISHED\""));
        assertTrue(json.contains(v1Id.toString()));
        assertTrue(json.contains("Chương 1"));
    }

    @Test
    void backfillAllPublishedExcludesSimulationChaptersAndQuestions() {
        UUID theoryChapterId = UUID.randomUUID();
        UUID simChapterId = UUID.randomUUID();
        UUID theoryQuestionId = UUID.randomUUID();
        UUID simQuestionId = UUID.randomUUID();

        ChapterEntity theoryChapter = ChapterEntity.builder()
                .id(theoryChapterId).title("Chương 1: Khái niệm").status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceChapterId", 1)).build();
        ChapterEntity simChapter = ChapterEntity.builder()
                .id(simChapterId).title("Chương 1: Giao thông đô thị").status(ChapterStatus.PUBLISHED).build();

        when(chapterRepository.findByStatusAndDeletedAtIsNullOrderByCreatedAtAsc(ChapterStatus.PUBLISHED))
                .thenReturn(List.of(theoryChapter, simChapter));
        when(blockRepository.findByChapterIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(simChapterId))
                .thenReturn(List.of(QuestionBlockEntity.builder().chapterId(simChapterId).questionId(simQuestionId).build()));
        when(questionRepository.findByIdInAndDeletedAtIsNull(List.of(simQuestionId)))
                .thenReturn(List.of(QuestionEntity.builder().id(simQuestionId).type(QuestionType.SIMULATION).build()));

        QuestionEntity theoryQuestion = QuestionEntity.builder()
                .id(theoryQuestionId).type(QuestionType.SINGLE_CHOICE).content("Câu lý thuyết")
                .status(QuestionStatus.PUBLISHED).metadata(Map.of("sourceQuestionId", 1)).build();
        when(questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(QuestionStatus.PUBLISHED, QuestionType.SIMULATION))
                .thenReturn(List.of(theoryQuestion));
        when(blockRepository.findByQuestionIdInAndDeletedAtIsNull(List.of(theoryQuestionId)))
                .thenReturn(List.of(QuestionBlockEntity.builder().chapterId(theoryChapterId).questionId(theoryQuestionId).sortOrder(0).build()));
        when(optionRepository.findByQuestionIdInAndDeletedAtIsNull(List.of(theoryQuestionId)))
                .thenReturn(List.of(
                        QuestionOptionEntity.builder().questionId(theoryQuestionId).content("A").isCorrect(true).sortOrder(0).build(),
                        QuestionOptionEntity.builder().questionId(theoryQuestionId).content("B").isCorrect(false).sortOrder(1).build()
                ));

        var report = kafkaPublisher.backfillAllPublished();
        assertEquals(1, report.chaptersSent());
        assertEquals(1, report.questionsSent());
        assertEquals(0, report.skippedInvalidQuestions());
        verify(kafkaTemplate, times(2)).send(eq("dts.content-builder.theory-sync.v1"), anyString(), anyString());
    }

    @Test
    void importBulkOfficialCreatesNewBankVersionArchivesPreviousAndPublishesKafka() {
        UUID userId = UUID.randomUUID();
        ChapterEntity oldCh = ChapterEntity.builder()
                .id(UUID.randomUUID()).title("Chương 1 cũ").status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceChapterId", 1)).build();
        QuestionEntity oldQ = QuestionEntity.builder()
                .id(UUID.randomUUID()).type(QuestionType.SINGLE_CHOICE).content("Câu cũ")
                .status(QuestionStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceQuestionId", 1)).build();

        when(chapterRepository.findAllOfficialBankChapters()).thenReturn(List.of(oldCh));
        when(chapterRepository.findByBankVersionIncludingArchived("dts-2026-600-v2")).thenReturn(List.of());
        when(chapterRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(chapterRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(QuestionStatus.PUBLISHED, QuestionType.SIMULATION))
                .thenReturn(List.of(oldQ));
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(questionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(any()))
                .thenReturn(List.of(
                        com.dts.content_builder.domain.entity.QuestionOptionEntity.builder()
                                .id(UUID.randomUUID()).content("Đáp án 1").isCorrect(true).sortOrder(1).build(),
                        com.dts.content_builder.domain.entity.QuestionOptionEntity.builder()
                                .id(UUID.randomUUID()).content("Đáp án 2").isCorrect(false).sortOrder(2).build()
                ));
        when(blockRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var opt1 = new com.dts.content_builder.api.form.QuestionOptionItemRequest();
        opt1.setContent("Đáp án 1");
        opt1.setIsCorrect(true);
        var opt2 = new com.dts.content_builder.api.form.QuestionOptionItemRequest();
        opt2.setContent("Đáp án 2");
        opt2.setIsCorrect(false);

        var item = new com.dts.content_builder.api.form.BulkQuestionImportRequest.ImportItem();
        item.setChapterNumber(1);
        item.setSourceQuestionId(1);
        item.setContent("Câu hỏi mới v2");
        item.setOptions(List.of(opt1, opt2));
        item.setApplicableLicenses(List.of("A", "B"));

        var req = new com.dts.content_builder.api.form.BulkQuestionImportRequest();
        req.setMode("OFFICIAL");
        req.setBankVersion("dts-2026-600-v2");
        req.setArchivePreviousBankVersion(true);
        req.setPublishImmediately(true);
        req.setItems(List.of(item));

        var resp = questionService.importBulkQuestions(req, userId);

        assertEquals("OFFICIAL", resp.mode());
        assertEquals("dts-2026-600-v2", resp.bankVersion());
        assertEquals(1, resp.createdCount());
        assertEquals(6, resp.chaptersCreatedOrUpdated());
        assertEquals(ChapterStatus.ARCHIVED, oldCh.getStatus());
        assertEquals(QuestionStatus.ARCHIVED, oldQ.getStatus());
        ArgumentCaptor<QuestionBlockEntity> blockCaptor = ArgumentCaptor.forClass(QuestionBlockEntity.class);
        verify(blockRepository).save(blockCaptor.capture());
        QuestionBlockEntity savedBlock = blockCaptor.getValue();
        assertNotNull(savedBlock.getTitle());
        assertFalse(savedBlock.getTitle().isBlank());
        assertTrue(savedBlock.getTitle().length() <= 255);
        assertNotNull(savedBlock.getMetadata());
        assertNotNull(savedBlock.getCreatedAt());
        assertNotNull(savedBlock.getUpdatedAt());
        verify(kafkaTemplate, atLeast(7)).send(eq("dts.content-builder.theory-sync.v1"), anyString(), anyString());
    }

    @Test
    void importBulkCustomHasNoBankVersionAndListsOfficialBankVersions() {
        UUID userId = UUID.randomUUID();
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        var opt1 = new com.dts.content_builder.api.form.QuestionOptionItemRequest();
        opt1.setContent("Đúng");
        opt1.setIsCorrect(true);
        var opt2 = new com.dts.content_builder.api.form.QuestionOptionItemRequest();
        opt2.setContent("Sai");
        opt2.setIsCorrect(false);

        var item = new com.dts.content_builder.api.form.BulkQuestionImportRequest.ImportItem();
        item.setContent("Câu tự biên CSV");
        item.setOptions(List.of(opt1, opt2));

        var req = new com.dts.content_builder.api.form.BulkQuestionImportRequest();
        req.setMode("CUSTOM");
        req.setPublishImmediately(false);
        req.setItems(List.of(item));

        var resp = questionService.importBulkQuestions(req, userId);
        assertEquals("CUSTOM", resp.mode());
        assertNull(resp.bankVersion());
        assertEquals(1, resp.createdCount());

        ChapterEntity ch = ChapterEntity.builder()
                .id(UUID.randomUUID()).status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceChapterId", 1)).build();
        when(chapterRepository.findAllOfficialBankChapters()).thenReturn(List.of(ch));
        var versions = questionService.listBankVersions();
        assertEquals(1, versions.size());
        assertEquals("dts-2026-600-v1", versions.getFirst().bankVersion());
    }

    @Test
    void archivedQuestionCannotBeUpdatedPublishedOrSyncedToPractice() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        PracticeSyncNotifier notifier = mock(PracticeSyncNotifier.class);
        questionService.setPracticeSyncNotifier(notifier);
        QuestionEntity archived = QuestionEntity.builder()
                .id(id)
                .type(QuestionType.SINGLE_CHOICE)
                .content("Câu đã lưu trữ")
                .status(QuestionStatus.ARCHIVED)
                .createdBy(userId)
                .build();
        when(questionRepository.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(archived));

        assertThrows(com.dts.content_builder.application.exception.BusinessValidationException.class,
                () -> questionService.publishQuestion(id, userId));
        var updateReq = new com.dts.content_builder.api.form.UpdateQuestionRequest();
        updateReq.setType(QuestionType.SINGLE_CHOICE);
        updateReq.setContent("Cập nhật");
        updateReq.setStatus(QuestionStatus.DRAFT);
        assertThrows(com.dts.content_builder.application.exception.BusinessValidationException.class,
                () -> questionService.updateQuestion(id, updateReq, userId));

        verifyNoInteractions(kafkaTemplate, notifier);
    }
}
