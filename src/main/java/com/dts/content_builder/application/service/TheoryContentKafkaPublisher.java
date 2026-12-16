package com.dts.content_builder.application.service;

import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.domain.entity.ChapterEntity;
import com.dts.content_builder.domain.entity.QuestionBlockEntity;
import com.dts.content_builder.domain.entity.QuestionEntity;
import com.dts.content_builder.domain.entity.QuestionOptionEntity;
import com.dts.content_builder.domain.repository.ChapterRepository;
import com.dts.content_builder.domain.repository.QuestionBlockRepository;
import com.dts.content_builder.domain.repository.QuestionOptionRepository;
import com.dts.content_builder.domain.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@Slf4j
public class TheoryContentKafkaPublisher {

    public static final String DEFAULT_BANK_VERSION = "dts-2026-600-v1";
    private static final Set<String> LICENSE_CLASSES = Set.of(
            "A1", "A", "B1", "B", "C1", "C", "D1", "D2", "D",
            "BE", "C1E", "CE", "D1E", "D2E", "DE");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final QuestionBlockRepository questionBlockRepository;
    private final ChapterRepository chapterRepository;
    private final boolean enabled;
    private final String topic;

    public TheoryContentKafkaPublisher(
            @Autowired(required = false) KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            QuestionBlockRepository questionBlockRepository,
            ChapterRepository chapterRepository,
            @Value("${content-builder.kafka.enabled:true}") boolean enabled,
            @Value("${content-builder.kafka.theory-sync-topic:dts.content-builder.theory-sync.v1}") String topic
    ) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.questionRepository = questionRepository;
        this.questionOptionRepository = questionOptionRepository;
        this.questionBlockRepository = questionBlockRepository;
        this.chapterRepository = chapterRepository;
        this.enabled = enabled;
        this.topic = topic;
    }

    public void publishQuestionPublishedAfterCommit(QuestionEntity question, UUID previousQuestionId) {
        publishQuestionPublishedAfterCommit(question, previousQuestionId, null);
    }

    public void publishQuestionPublishedAfterCommit(QuestionEntity question, UUID previousQuestionId, Boolean activateBank) {
        if (question == null || question.getType() == QuestionType.SIMULATION) {
            return;
        }
        List<QuestionOptionEntity> options = questionOptionRepository
                .findByQuestionIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(question.getId());
        ChapterBinding binding = resolveChapterBinding(question.getId());
        TheoryContentSyncEvent event = toQuestionEvent(
                "QUESTION_PUBLISHED",
                question,
                previousQuestionId,
                null,
                options,
                binding,
                activateBank
        );
        if (event != null) {
            sendAfterCommit(question.getId().toString(), event);
        }
    }

    public void publishQuestionArchivedAfterCommit(QuestionEntity question, UUID replacedByQuestionId) {
        if (question == null || question.getType() == QuestionType.SIMULATION) {
            return;
        }
        ChapterBinding binding = resolveChapterBinding(question.getId());
        TheoryContentSyncEvent event = new TheoryContentSyncEvent(
                UUID.randomUUID(),
                "QUESTION_ARCHIVED",
                Instant.now(),
                question.getId(),
                parseUuid(meta(question.getMetadata(), "previousQuestionId")),
                firstNonNull(parseUuid(meta(question.getMetadata(), "logicalQuestionId")), question.getId()),
                parsePositiveInt(meta(question.getMetadata(), "questionVersion"), 1),
                resolveBankVersion(question.getMetadata()),
                parsePositiveInt(meta(question.getMetadata(), "sourceQuestionId"), null),
                question.getType() == null ? null : question.getType().name(),
                question.getContent(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                binding.chapterId(),
                binding.chapterNumber(),
                binding.chapterTitle(),
                binding.chapterStatus(),
                replacedByQuestionId
        );
        sendAfterCommit(question.getId().toString(), event);
    }

    public void publishChapterEventAfterCommit(ChapterEntity chapter, String eventType) {
        publishChapterEventAfterCommit(chapter, eventType, null);
    }

    public void publishChapterEventAfterCommit(ChapterEntity chapter, String eventType, Boolean activateBank) {
        if (chapter == null || isSimulationChapter(chapter)) {
            return;
        }
        Integer chapterNumber = parseChapterNumber(chapter);
        TheoryContentSyncEvent event = new TheoryContentSyncEvent(
                UUID.randomUUID(),
                eventType,
                Instant.now(),
                null,
                null,
                null,
                null,
                resolveBankVersion(chapter.getMetadata()),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                chapter.getId(),
                chapterNumber,
                chapter.getTitle(),
                chapter.getStatus() == null ? null : chapter.getStatus().name(),
                null,
                activateBank
        );
        sendAfterCommit(chapter.getId().toString(), event);
    }

    public void publishBankLifecycleEventAfterCommit(String eventType, String bankVersion, Boolean activateBank) {
        if (bankVersion == null || bankVersion.isBlank() || eventType == null || eventType.isBlank()) {
            return;
        }
        String trimmedBank = bankVersion.trim();
        TheoryContentSyncEvent event = new TheoryContentSyncEvent(
                UUID.randomUUID(),
                eventType,
                Instant.now(),
                null,
                null,
                null,
                null,
                trimmedBank,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                activateBank
        );
        sendAfterCommit(trimmedBank, event);
    }

    @Transactional(readOnly = true)
    public BackfillReport backfillAllPublished() {
        List<ChapterEntity> chapters = chapterRepository.findByStatusAndDeletedAtIsNullOrderByCreatedAtAsc(ChapterStatus.PUBLISHED);
        Map<UUID, ChapterEntity> chapterMap = new HashMap<>();
        int chaptersSent = 0;
        for (ChapterEntity ch : chapters) {
            if (isSimulationChapter(ch)) {
                continue;
            }
            chapterMap.put(ch.getId(), ch);
            TheoryContentSyncEvent event = new TheoryContentSyncEvent(
                    UUID.randomUUID(),
                    "CHAPTER_PUBLISHED",
                    Instant.now(),
                    null,
                    null,
                    null,
                    null,
                    resolveBankVersion(ch.getMetadata()),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    ch.getId(),
                    parseChapterNumber(ch),
                    ch.getTitle(),
                    ch.getStatus().name(),
                    null
            );
            sendNow(ch.getId().toString(), event);
            chaptersSent++;
        }

        List<QuestionEntity> questions = questionRepository.findByStatusAndTypeNotAndDeletedAtIsNull(
                QuestionStatus.PUBLISHED,
                QuestionType.SIMULATION
        );
        List<UUID> questionIds = questions.stream().map(QuestionEntity::getId).toList();
        Map<UUID, ChapterBinding> bindingsByQuestion = new HashMap<>();
        if (!questionIds.isEmpty()) {
            List<QuestionBlockEntity> blocks = new ArrayList<>(questionBlockRepository.findByQuestionIdInAndDeletedAtIsNull(questionIds));
            blocks.sort(Comparator.comparing(QuestionBlockEntity::getSortOrder, Comparator.nullsLast(Comparator.naturalOrder())));
            for (QuestionBlockEntity block : blocks) {
                if (bindingsByQuestion.containsKey(block.getQuestionId())) {
                    continue;
                }
                ChapterEntity ch = chapterMap.get(block.getChapterId());
                if (ch == null) {
                    ch = chapterRepository.findByIdAndDeletedAtIsNull(block.getChapterId()).orElse(null);
                }
                if (ch != null && !isSimulationChapter(ch)) {
                    bindingsByQuestion.put(
                            block.getQuestionId(),
                            new ChapterBinding(ch.getId(), parseChapterNumber(ch), ch.getTitle(), ch.getStatus().name())
                    );
                }
            }
        }

        Map<UUID, List<QuestionOptionEntity>> optionsByQuestion = new HashMap<>();
        if (!questionIds.isEmpty()) {
            for (QuestionOptionEntity opt : questionOptionRepository.findByQuestionIdInAndDeletedAtIsNull(questionIds)) {
                optionsByQuestion.computeIfAbsent(opt.getQuestionId(), ignored -> new ArrayList<>()).add(opt);
            }
            optionsByQuestion.values().forEach(list ->
                    list.sort(Comparator.comparing(QuestionOptionEntity::getSortOrder, Comparator.nullsLast(Comparator.naturalOrder()))));
        }

        int questionsSent = 0;
        int skippedInvalid = 0;
        for (QuestionEntity q : questions) {
            ChapterBinding binding = bindingsByQuestion.getOrDefault(q.getId(), ChapterBinding.EMPTY);
            TheoryContentSyncEvent event = toQuestionEvent(
                    "QUESTION_PUBLISHED",
                    q,
                    parseUuid(meta(q.getMetadata(), "previousQuestionId")),
                    null,
                    optionsByQuestion.getOrDefault(q.getId(), List.of()),
                    binding
            );
            if (event == null) {
                skippedInvalid++;
                continue;
            }
            sendNow(q.getId().toString(), event);
            questionsSent++;
        }

        log.info("Kafka backfill completed: chaptersSent={}, questionsSent={}, skippedInvalid={}",
                chaptersSent, questionsSent, skippedInvalid);
        return new BackfillReport(topic, chaptersSent, questionsSent, skippedInvalid);
    }

    public boolean isSimulationChapter(ChapterEntity chapter) {
        if (chapter == null) {
            return false;
        }
        Map<String, Object> metadata = chapter.getMetadata();
        if (metadata != null) {
            Object contentType = metadata.get("contentType");
            if (contentType instanceof String str && "SIMULATION".equalsIgnoreCase(str)) {
                return true;
            }
            Object bankVersion = metadata.get("bankVersion");
            if (bankVersion instanceof String bv && bv.toLowerCase(Locale.ROOT).contains("simulation")) {
                return true;
            }
            if (Boolean.TRUE.equals(metadata.get("isSimulation"))) {
                return true;
            }
            if (metadata.get("sourceChapterId") != null || metadata.get("chapterNumber") != null) {
                return false;
            }
        }
        List<QuestionBlockEntity> blocks = questionBlockRepository
                .findByChapterIdAndDeletedAtIsNullOrderBySortOrderAscCreatedAtAsc(chapter.getId());
        if (blocks.isEmpty()) {
            return false;
        }
        List<UUID> qIds = blocks.stream()
                .map(QuestionBlockEntity::getQuestionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (qIds.isEmpty()) {
            return false;
        }
        List<QuestionEntity> qs = questionRepository.findByIdInAndDeletedAtIsNull(qIds);
        return !qs.isEmpty() && qs.stream().allMatch(q -> q.getType() == QuestionType.SIMULATION);
    }

    private TheoryContentSyncEvent toQuestionEvent(
            String eventType,
            QuestionEntity question,
            UUID previousQuestionId,
            UUID replacedByQuestionId,
            List<QuestionOptionEntity> rawOptions,
            ChapterBinding binding
    ) {
        return toQuestionEvent(eventType, question, previousQuestionId, replacedByQuestionId, rawOptions, binding, null);
    }

    private TheoryContentSyncEvent toQuestionEvent(
            String eventType,
            QuestionEntity question,
            UUID previousQuestionId,
            UUID replacedByQuestionId,
            List<QuestionOptionEntity> rawOptions,
            ChapterBinding binding,
            Boolean activateBank
    ) {
        if (rawOptions == null || rawOptions.size() < 2) {
            return null;
        }
        List<TheoryContentSyncEvent.OptionPayload> options = new ArrayList<>();
        String correctLabel = null;
        for (int i = 0; i < rawOptions.size() && i < 4; i++) {
            QuestionOptionEntity opt = rawOptions.get(i);
            String label = String.valueOf((char) ('A' + i));
            boolean correct = Boolean.TRUE.equals(opt.getIsCorrect());
            if (correct && correctLabel == null) {
                correctLabel = label;
            }
            options.add(new TheoryContentSyncEvent.OptionPayload(label, opt.getContent(), correct, i));
        }
        if (correctLabel == null || options.size() < 2) {
            return null;
        }

        Map<String, Object> metadata = question.getMetadata() == null ? Map.of() : question.getMetadata();
        List<String> applicable = extractLicenseList(metadata.get("applicableLicenses"));
        if (applicable.isEmpty()) {
            applicable = LICENSE_CLASSES.stream().sorted().toList();
        }
        List<String> critical = extractLicenseList(metadata.get("criticalLicenses"));
        boolean isCritical = Boolean.TRUE.equals(metadata.get("isCritical")) || !critical.isEmpty();
        UUID mediaFileId = extractFirstMediaId(question.getMediaFileIds());
        String explanation = extractExplanation(question.getExplanations());

        return new TheoryContentSyncEvent(
                UUID.randomUUID(),
                eventType,
                Instant.now(),
                question.getId(),
                firstNonNull(previousQuestionId, parseUuid(metadata.get("previousQuestionId"))),
                firstNonNull(parseUuid(metadata.get("logicalQuestionId")), question.getId()),
                parsePositiveInt(metadata.get("questionVersion"), 1),
                resolveBankVersion(metadata),
                parsePositiveInt(metadata.get("sourceQuestionId"), null),
                question.getType() == null ? QuestionType.SINGLE_CHOICE.name() : question.getType().name(),
                question.getContent(),
                List.copyOf(options),
                correctLabel,
                isCritical,
                applicable,
                critical,
                explanation,
                mediaFileId,
                binding.chapterId(),
                binding.chapterNumber(),
                binding.chapterTitle(),
                binding.chapterStatus(),
                replacedByQuestionId,
                activateBank
        );
    }

    private ChapterBinding resolveChapterBinding(UUID questionId) {
        List<QuestionBlockEntity> blocks = questionBlockRepository.findByQuestionIdAndDeletedAtIsNull(questionId);
        for (QuestionBlockEntity block : blocks) {
            ChapterEntity chapter = chapterRepository.findByIdAndDeletedAtIsNull(block.getChapterId()).orElse(null);
            if (chapter != null && !isSimulationChapter(chapter)) {
                return new ChapterBinding(
                        chapter.getId(),
                        parseChapterNumber(chapter),
                        chapter.getTitle(),
                        chapter.getStatus() == null ? null : chapter.getStatus().name()
                );
            }
        }
        return ChapterBinding.EMPTY;
    }

    private void sendAfterCommit(String key, TheoryContentSyncEvent event) {
        if (!enabled || kafkaTemplate == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sendNow(key, event);
                }
            });
        } else {
            sendNow(key, event);
        }
    }

    private void sendNow(String key, TheoryContentSyncEvent event) {
        if (!enabled || kafkaTemplate == null) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(topic, key, json);
        } catch (Exception ex) {
            log.warn("Failed to publish {} event to Kafka topic {}: {}",
                    event.eventType(), topic, ex.getMessage());
        }
    }

    private static Integer parseChapterNumber(ChapterEntity chapter) {
        Map<String, Object> metadata = chapter.getMetadata();
        Integer fromMeta = firstNonNull(
                parsePositiveInt(meta(metadata, "sourceChapterId"), null),
                parsePositiveInt(meta(metadata, "chapterNumber"), null),
                parsePositiveInt(meta(metadata, "sortOrder"), null)
        );
        return fromMeta != null ? fromMeta : 0;
    }

    private static String resolveBankVersion(Map<String, Object> metadata) {
        Object val = meta(metadata, "bankVersion");
        if (val instanceof String str && !str.isBlank()) {
            return str.trim();
        }
        return null;
    }

    private static Object meta(Map<String, Object> metadata, String key) {
        return metadata == null ? null : metadata.get(key);
    }

    private static UUID parseUuid(Object value) {
        if (value instanceof UUID u) {
            return u;
        }
        if (value instanceof String str && UUID_PATTERN.matcher(str.trim()).matches()) {
            return UUID.fromString(str.trim());
        }
        return null;
    }

    private static Integer parsePositiveInt(Object value, Integer fallback) {
        if (value instanceof Number num) {
            int parsed = num.intValue();
            return parsed > 0 ? parsed : fallback;
        }
        if (value instanceof String str && str.trim().matches("\\d+")) {
            int parsed = Integer.parseInt(str.trim());
            return parsed > 0 ? parsed : fallback;
        }
        return fallback;
    }

    private static UUID extractFirstMediaId(List<String> mediaFileIds) {
        if (mediaFileIds == null) {
            return null;
        }
        for (String id : mediaFileIds) {
            UUID parsed = parseUuid(id);
            if (parsed != null) {
                return parsed;
            }
        }
        return null;
    }

    private static String extractExplanation(Map<String, Object> explanations) {
        if (explanations == null || explanations.isEmpty()) {
            return null;
        }
        Object text = explanations.get("text");
        if (text instanceof String str && !str.isBlank()) {
            return str.trim();
        }
        Object reason = explanations.get("reason");
        if (reason instanceof String str && !str.isBlank()) {
            return str.trim();
        }
        for (Object val : explanations.values()) {
            if (val instanceof String str && !str.isBlank()) {
                return str.trim();
            }
        }
        return null;
    }

    private static List<String> extractLicenseList(Object value) {
        if (!(value instanceof List<?> values)) {
            return List.of();
        }
        return values.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(LICENSE_CLASSES::contains)
                .distinct()
                .sorted()
                .toList();
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T v : values) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private record ChapterBinding(UUID chapterId, Integer chapterNumber, String chapterTitle, String chapterStatus) {
        static final ChapterBinding EMPTY = new ChapterBinding(null, 0, null, null);
    }

    public record BackfillReport(
            String topic,
            int chaptersSent,
            int questionsSent,
            int skippedInvalidQuestions
    ) {}
}
