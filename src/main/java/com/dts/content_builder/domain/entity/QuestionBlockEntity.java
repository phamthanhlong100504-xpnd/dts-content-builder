package com.dts.content_builder.domain.entity;

import com.dts.content_builder.application.enums.ChapterStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "question_blocks")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QuestionBlockEntity {

    @Id
    private UUID id;

    @Column(name = "chapter_id", nullable = false)
    private UUID chapterId;

    @Column(name = "question_id")
    private UUID questionId;

    @Column(name = "parent_id")
    private UUID parentId;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private ChapterStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> metadata;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @PrePersist
    void ensureNotNullDefaultsOnPersist() {
        LocalDateTime now = LocalDateTime.now();
        normalizeBlockTitle();
        if (sortOrder == null || sortOrder < 0) {
            sortOrder = 0;
        }
        if (status == null) {
            status = ChapterStatus.DRAFT;
        }
        if (metadata == null) {
            metadata = Map.of();
        }
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void ensureNotNullDefaultsOnUpdate() {
        normalizeBlockTitle();
        if (metadata == null) {
            metadata = Map.of();
        }
        if (updatedAt == null) {
            updatedAt = LocalDateTime.now();
        }
    }

    private void normalizeBlockTitle() {
        if (title == null || title.isBlank()) {
            title = "Câu hỏi";
            return;
        }
        String normalized = title.trim();
        title = normalized.length() > 255 ? normalized.substring(0, 255) : normalized;
    }
}
