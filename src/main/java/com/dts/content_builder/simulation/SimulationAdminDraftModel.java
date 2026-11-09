package com.dts.content_builder.simulation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static com.dts.content_builder.simulation.SimulationBankModel.*;

public final class SimulationAdminDraftModel {
    private SimulationAdminDraftModel() {}
    public record CloneBank(String baseBankVersion,String targetBankVersion) {}
    public record BankDraft(UUID draftId,String baseBankVersion,String targetBankVersion,long revision,
          String status,Snapshot snapshot,String snapshotSha256,UUID createdBy,UUID lastEditedBy,
          Instant createdAt,Instant updatedAt,Instant stagedAt,Instant activatedAt) {}
    public record UpdateScenario(long expectedRevision,String title,String hazardSign,String recognitionTip,
          Integer durationMs,UUID videoMediaId,UUID thumbnailMediaId,Asset video,Asset thumbnail,Timeline scoringTimeline) {}
    public record UpdateChapter(long expectedRevision,String name) {}
    public record Validation(UUID draftId,long revision,boolean passed,List<String> blockingErrors,
          String bankVersion,String snapshotSha256,boolean mediaChecked) {}
    public record ScorePreview(UUID draftId,UUID scenarioId,int mediaTimeMs,int score,int maxScore,
          String scoringVersion,Timeline scoringTimeline) {}
    public record DraftAudit(UUID auditId,UUID draftId,String draftType,UUID actorId,String action,
          long revision,String snapshotSha256,String correlationId,Instant occurredAt) {}
}
