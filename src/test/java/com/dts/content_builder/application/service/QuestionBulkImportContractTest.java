package com.dts.content_builder.application.service;

import com.dts.content_builder.api.form.BulkQuestionImportRequest;
import com.dts.content_builder.api.form.QuestionOptionItemRequest;
import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.application.mapper.QuestionMapper;
import com.dts.content_builder.domain.entity.ChapterEntity;
import com.dts.content_builder.domain.entity.QuestionBlockEntity;
import com.dts.content_builder.domain.entity.QuestionEntity;
import com.dts.content_builder.domain.repository.ChapterRepository;
import com.dts.content_builder.domain.repository.QuestionBlockRepository;
import com.dts.content_builder.domain.repository.QuestionOptionRepository;
import com.dts.content_builder.domain.repository.QuestionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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
