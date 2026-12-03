package com.dts.content_builder.domain.specification;

import com.dts.content_builder.application.enums.ChapterStatus;
import com.dts.content_builder.application.enums.QuestionType;
import com.dts.content_builder.domain.entity.ChapterEntity;
import com.dts.content_builder.domain.entity.QuestionBlockEntity;
import com.dts.content_builder.domain.entity.QuestionEntity;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

import java.util.UUID;

public class ChapterSpecification {

    public static Specification<ChapterEntity> filter(String keyword, String status, UUID createdBy) {
        return filter(keyword, status, createdBy, false);
    }

    public static Specification<ChapterEntity> filter(String keyword, String status, UUID createdBy, boolean excludeSimulation) {
        return (root, query, criteriaBuilder) -> {
            Specification<ChapterEntity> spec = Specification.where(isNotDeleted());

            if (StringUtils.hasText(keyword)) {
                spec = spec.and((r, q, cb) -> cb.like(cb.lower(r.get("title")), "%" + keyword.toLowerCase() + "%"));
            }

            if (StringUtils.hasText(status)) {
                try {
                    ChapterStatus chapterStatus = ChapterStatus.valueOf(status.toUpperCase());
                    spec = spec.and((r, q, cb) -> cb.equal(r.get("status"), chapterStatus));
                } catch (IllegalArgumentException e) {
                    // Ignore invalid status
                }
            }

            if (createdBy != null) {
                spec = spec.and((r, q, cb) -> cb.equal(r.get("createdBy"), createdBy));
            }

            if (excludeSimulation) {
                spec = spec.and((r, q, cb) -> {
                    Subquery<UUID> simSubquery = q.subquery(UUID.class);
                    Root<QuestionBlockEntity> block = simSubquery.from(QuestionBlockEntity.class);
                    Root<QuestionEntity> question = simSubquery.from(QuestionEntity.class);
                    simSubquery.select(block.get("id"));
                    simSubquery.where(
                            cb.equal(block.get("chapterId"), r.get("id")),
                            cb.isNull(block.get("deletedAt")),
                            cb.equal(question.get("id"), block.get("questionId")),
                            cb.isNull(question.get("deletedAt")),
                            cb.equal(question.get("type"), QuestionType.SIMULATION)
                    );
                    return cb.not(cb.exists(simSubquery));
                });
            }

            return spec.toPredicate(root, query, criteriaBuilder);
        };
    }

    private static Specification<ChapterEntity> isNotDeleted() {
        return (root, query, criteriaBuilder) -> criteriaBuilder.isNull(root.get("deletedAt"));
    }
}
