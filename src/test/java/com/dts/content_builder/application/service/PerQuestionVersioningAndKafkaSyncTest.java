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
}
