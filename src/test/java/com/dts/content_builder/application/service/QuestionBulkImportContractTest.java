package com.dts.content_builder.application.service;

import com.dts.content_builder.api.form.BulkQuestionImportRequest;
import com.dts.content_builder.api.form.QuestionOptionItemRequest;
import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.exception.BusinessValidationException;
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

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionBulkImportContractTest {

    private QuestionRepository questionRepository;
    private QuestionOptionRepository optionRepository;
    private QuestionBlockRepository blockRepository;
    private ChapterRepository chapterRepository;
    private QuestionService questionService;

    @BeforeEach
    void setUp() {
        questionRepository = mock(QuestionRepository.class);
        optionRepository = mock(QuestionOptionRepository.class);
        blockRepository = mock(QuestionBlockRepository.class);
        chapterRepository = mock(ChapterRepository.class);
        questionService = new QuestionService(
                questionRepository,
                optionRepository,
                blockRepository,
                new QuestionMapper()
        );
        questionService.setChapterRepository(chapterRepository);
        questionService.setEditorialPublishGuard(new EditorialPublishGuard(null));
    }

    @Test
    void importBulkOfficialTruncatesLongBlockTitleAndPopulatesAllNotNullColumns() {
        UUID userId = UUID.randomUUID();
        when(chapterRepository.findByBankVersionIncludingArchived("dts-2026-test-30")).thenReturn(List.of());
        when(chapterRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(QuestionStatus.PUBLISHED, QuestionType.SIMULATION))
                .thenReturn(List.of());
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(blockRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        String longContent = "Câu hỏi tình huống giao thông rất dài ".repeat(15).trim();
        var item1 = buildItem(null, 1, longContent);
        var item2 = buildItem(19, 6, "Câu hỏi ngắn chương 6");

        var req = new BulkQuestionImportRequest();
        req.setMode("OFFICIAL");
        req.setBankVersion("dts-2026-test-30");
        req.setArchivePreviousBankVersion(false);
        req.setPublishImmediately(true);
        req.setOnDuplicate("REVISE");
        req.setItems(List.of(item1, item2));

        var resp = questionService.importBulkQuestions(req, userId);
        assertEquals(2, resp.createdCount());
        assertEquals(6, resp.chaptersCreatedOrUpdated());

        ArgumentCaptor<ChapterEntity> chapterCaptor = ArgumentCaptor.forClass(ChapterEntity.class);
        verify(chapterRepository, atLeastOnce()).save(chapterCaptor.capture());
        for (ChapterEntity ch : chapterCaptor.getAllValues()) {
            assertNotNull(ch.getTitle());
            assertTrue(ch.getTitle().length() <= 255);
            assertNotNull(ch.getMetadata());
            assertNotNull(ch.getCreatedBy());
            assertNotNull(ch.getCreatedAt());
            assertNotNull(ch.getUpdatedAt());
        }

        ArgumentCaptor<QuestionBlockEntity> blockCaptor = ArgumentCaptor.forClass(QuestionBlockEntity.class);
        verify(blockRepository, atLeastOnce()).save(blockCaptor.capture());
        assertEquals(2, blockCaptor.getAllValues().size());
        for (QuestionBlockEntity block : blockCaptor.getAllValues()) {
            assertNotNull(block.getId());
            assertNotNull(block.getChapterId());
            assertNotNull(block.getQuestionId());
            assertNotNull(block.getTitle());
            assertFalse(block.getTitle().isBlank());
            assertTrue(block.getTitle().length() <= 255, "question_blocks.title exceeds VARCHAR(255)");
            assertNotNull(block.getSortOrder());
            assertTrue(block.getSortOrder() >= 0);
            assertEquals(ChapterStatus.PUBLISHED, block.getStatus());
            assertNotNull(block.getMetadata());
            assertNotNull(block.getCreatedBy());
            assertNotNull(block.getCreatedAt());
            assertNotNull(block.getUpdatedAt());
        }
    }

    @Test
    void importBulkReviseFallbackCreatesValidBlockWhenOldQuestionHadNoBlocks() {
        UUID userId = UUID.randomUUID();
        UUID oldQId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        ChapterEntity existingCh = ChapterEntity.builder()
                .id(chapterId)
                .title("Chương 1")
                .status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v2", "sourceChapterId", 1))
                .build();
        QuestionEntity existingQ = QuestionEntity.builder()
                .id(oldQId)
                .type(QuestionType.SINGLE_CHOICE)
                .content("Câu cũ chưa có block")
                .status(QuestionStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v2", "sourceQuestionId", 1))
                .build();

        when(chapterRepository.findByBankVersionIncludingArchived("dts-2026-600-v2")).thenReturn(List.of(existingCh));
        when(chapterRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(QuestionStatus.PUBLISHED, QuestionType.SIMULATION))
                .thenReturn(List.of(existingQ));
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(blockRepository.findByQuestionIdAndDeletedAtIsNull(any())).thenReturn(List.of());
        when(blockRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var req = new BulkQuestionImportRequest();
        req.setMode("OFFICIAL");
        req.setBankVersion("dts-2026-600-v2");
        req.setArchivePreviousBankVersion(false);
        req.setPublishImmediately(true);
        req.setOnDuplicate("REVISE");
        req.setItems(List.of(buildItem(1, 1, "Câu mới cập nhật")));

        var resp = questionService.importBulkQuestions(req, userId);
        assertEquals(0, resp.createdCount());
        assertEquals(1, resp.revisedCount());

        ArgumentCaptor<QuestionBlockEntity> blockCaptor = ArgumentCaptor.forClass(QuestionBlockEntity.class);
        verify(blockRepository).save(blockCaptor.capture());
        QuestionBlockEntity fallbackBlock = blockCaptor.getValue();
        assertNotNull(fallbackBlock.getTitle());
        assertFalse(fallbackBlock.getTitle().isBlank());
        assertNotNull(fallbackBlock.getMetadata());
        assertNotNull(fallbackBlock.getCreatedAt());
        assertNotNull(fallbackBlock.getUpdatedAt());
    }

    @Test
    void questionBlockPrePersistAndPreUpdateNormalizeMissingAndOversizedFields() throws Exception {
        QuestionBlockEntity entity = QuestionBlockEntity.builder()
                .id(UUID.randomUUID())
                .chapterId(UUID.randomUUID())
                .questionId(UUID.randomUUID())
                .title("x".repeat(400))
                .createdBy(UUID.randomUUID())
                .build();

        Method prePersist = QuestionBlockEntity.class.getDeclaredMethod("ensureNotNullDefaultsOnPersist");
        prePersist.setAccessible(true);
        prePersist.invoke(entity);

        assertEquals(255, entity.getTitle().length());
        assertNotNull(entity.getMetadata());
        assertNotNull(entity.getSortOrder());
        assertNotNull(entity.getStatus());
        assertNotNull(entity.getCreatedAt());
        assertNotNull(entity.getUpdatedAt());

        entity.setTitle("   ");
        entity.setMetadata(null);
        entity.setUpdatedAt(null);
        Method preUpdate = QuestionBlockEntity.class.getDeclaredMethod("ensureNotNullDefaultsOnUpdate");
        preUpdate.setAccessible(true);
        preUpdate.invoke(entity);

        assertEquals("Câu hỏi", entity.getTitle());
        assertNotNull(entity.getMetadata());
        assertNotNull(entity.getUpdatedAt());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteAndActivateBankVersionManageLifecycleAndKafkaSignals() {
        UUID userId = UUID.randomUUID();
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        TheoryContentKafkaPublisher publisher = new TheoryContentKafkaPublisher(
                kafkaTemplate,
                new ObjectMapper().findAndRegisterModules(),
                questionRepository,
                optionRepository,
                blockRepository,
                chapterRepository,
                true,
                "dts.content-builder.theory-sync.v1"
        );
        questionService.setTheoryContentKafkaPublisher(publisher);

        assertThrows(BusinessValidationException.class,
                () -> questionService.deleteBankVersion("dts-2026-600-v1", userId));

        UUID ch1Id = UUID.randomUUID();
        UUID ch2Id = UUID.randomUUID();
        UUID q1Id = UUID.randomUUID();
        UUID q2Id = UUID.randomUUID();

        ChapterEntity chV1 = ChapterEntity.builder()
                .id(ch1Id).title("Ch1 v1").status(ChapterStatus.ARCHIVED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceChapterId", 1)).build();
        ChapterEntity chV2 = ChapterEntity.builder()
                .id(ch2Id).title("Ch1 v2").status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v2", "sourceChapterId", 1)).build();
        QuestionEntity qV1 = QuestionEntity.builder()
                .id(q1Id).type(QuestionType.SINGLE_CHOICE).content("Q v1").status(ChapterStatus.ARCHIVED == ChapterStatus.ARCHIVED ? QuestionStatus.ARCHIVED : QuestionStatus.DRAFT)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceQuestionId", 1)).build();
        QuestionEntity qV2 = QuestionEntity.builder()
                .id(q2Id).type(QuestionType.SINGLE_CHOICE).content("Q v2").status(QuestionStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v2", "sourceQuestionId", 1)).build();
        QuestionBlockEntity bV2 = QuestionBlockEntity.builder()
                .id(UUID.randomUUID()).chapterId(ch2Id).questionId(q2Id).title("Q v2").sortOrder(0).status(ChapterStatus.PUBLISHED).build();
        QuestionOptionEntity optV2 = QuestionOptionEntity.builder()
                .id(UUID.randomUUID()).questionId(q2Id).content("Opt").isCorrect(true).sortOrder(1).status(QuestionStatus.PUBLISHED).build();

        when(chapterRepository.findByBankVersionIncludingArchived("dts-2026-600-v2")).thenReturn(List.of(chV2));
        when(chapterRepository.findAllOfficialBankChapters()).thenReturn(List.of(chV1, chV2));
        when(questionRepository.findByTypeNotAndDeletedAtIsNull(QuestionType.SIMULATION)).thenReturn(List.of(qV1, qV2));
        when(blockRepository.findByChapterIdInAndDeletedAtIsNull(List.of(ch2Id))).thenReturn(List.of(bV2));
        when(optionRepository.findByQuestionIdInAndDeletedAtIsNull(any())).thenReturn(List.of(optV2));

        questionService.deleteBankVersion("dts-2026-600-v2", userId);

        assertNotNull(chV2.getDeletedAt());
        assertNotNull(bV2.getDeletedAt());
        assertNotNull(qV2.getDeletedAt());
        assertNotNull(optV2.getDeletedAt());
        assertEquals(ChapterStatus.PUBLISHED, chV1.getStatus());
        assertEquals(QuestionStatus.PUBLISHED, qV1.getStatus());

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("dts.content-builder.theory-sync.v1"), eq("dts-2026-600-v2"), payloadCaptor.capture());
        assertTrue(payloadCaptor.getValue().contains("\"eventType\":\"BANK_DELETED\""));

        // Activate v1 back when v1 is ARCHIVED
        chV1.setStatus(ChapterStatus.ARCHIVED);
        qV1.setStatus(QuestionStatus.ARCHIVED);
        when(chapterRepository.findByBankVersionIncludingArchived("dts-2026-600-v1")).thenReturn(List.of(chV1));
        when(chapterRepository.findAllOfficialBankChapters()).thenReturn(List.of(chV1));
        when(questionRepository.findByTypeNotAndDeletedAtIsNull(QuestionType.SIMULATION)).thenReturn(List.of(qV1));
        when(optionRepository.findByQuestionIdInAndDeletedAtIsNull(any())).thenReturn(List.of());

        var summary = questionService.activateBankVersion("dts-2026-600-v1", userId);
        assertEquals("PUBLISHED", summary.status());
        assertEquals(ChapterStatus.PUBLISHED, chV1.getStatus());
        assertEquals(QuestionStatus.PUBLISHED, qV1.getStatus());
        verify(kafkaTemplate, atLeastOnce()).send(eq("dts.content-builder.theory-sync.v1"), anyString(), payloadCaptor.capture());
        assertTrue(payloadCaptor.getAllValues().stream().anyMatch(p -> p.contains("\"eventType\":\"BANK_ACTIVATED\"")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void importBulkWithoutArchivingKeepsActivateBankFalseWhenAnotherBankIsPublished() {
        UUID userId = UUID.randomUUID();
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        TheoryContentKafkaPublisher publisher = new TheoryContentKafkaPublisher(
                kafkaTemplate,
                new ObjectMapper().findAndRegisterModules(),
                questionRepository,
                optionRepository,
                blockRepository,
                chapterRepository,
                true,
                "dts.content-builder.theory-sync.v1"
        );
        questionService.setTheoryContentKafkaPublisher(publisher);

        ChapterEntity publishedV1 = ChapterEntity.builder()
                .id(UUID.randomUUID()).title("Ch1 v1").status(ChapterStatus.PUBLISHED)
                .metadata(Map.of("bankVersion", "dts-2026-600-v1", "sourceChapterId", 1)).build();
        when(chapterRepository.findAllOfficialBankChapters()).thenReturn(List.of(publishedV1));
        when(chapterRepository.findByBankVersionIncludingArchived("dts-2026-test-30")).thenReturn(List.of());
        when(chapterRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(QuestionStatus.PUBLISHED, QuestionType.SIMULATION))
                .thenReturn(List.of());
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(optionRepository.findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(any()))
                .thenReturn(List.of(
                        QuestionOptionEntity.builder().content("A").isCorrect(true).sortOrder(1).build(),
                        QuestionOptionEntity.builder().content("B").isCorrect(false).sortOrder(2).build()
                ));
        when(blockRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var req = new BulkQuestionImportRequest();
        req.setMode("OFFICIAL");
        req.setBankVersion("dts-2026-test-30");
        req.setArchivePreviousBankVersion(false);
        req.setPublishImmediately(true);
        req.setItems(List.of(buildItem(1, 1, "Câu test không thay bản chính")));

        questionService.importBulkQuestions(req, userId);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate, atLeastOnce()).send(eq("dts.content-builder.theory-sync.v1"), anyString(), payloadCaptor.capture());
        assertTrue(payloadCaptor.getAllValues().stream().allMatch(p -> p.contains("\"activateBank\":false")));
    }

    private static BulkQuestionImportRequest.ImportItem buildItem(Integer sourceId, int chapterNumber, String content) {
        var opt1 = new QuestionOptionItemRequest();
        opt1.setContent("Đáp án 1");
        opt1.setIsCorrect(true);
        opt1.setSortOrder(1);

        var opt2 = new QuestionOptionItemRequest();
        opt2.setContent("Đáp án 2");
        opt2.setIsCorrect(false);
        opt2.setSortOrder(2);

        var item = new BulkQuestionImportRequest.ImportItem();
        item.setSourceQuestionId(sourceId);
        item.setChapterNumber(chapterNumber);
        item.setContent(content);
        item.setOptions(List.of(opt1, opt2));
        return item;
    }
}
