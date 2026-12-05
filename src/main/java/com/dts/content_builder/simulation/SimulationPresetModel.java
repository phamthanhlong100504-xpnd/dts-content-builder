package com.dts.content_builder.simulation;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Admin/service DTOs only. Learner list/preparation is projected by Practice. */
public final class SimulationPresetModel {
    private SimulationPresetModel() { }
    public record SourceSet(int sourceSetId,String code,String title,int displayOrder,List<Integer> scenarioIds,List<Integer> scenarioNumbers) { }
    public record Source(String sourceVersion,String sourceSha256,int totalSets,int scenariosPerSet,List<Integer> chapterQuota,List<SourceSet> items) { }
    public record PresetSnapshot(String sourceVersion,String sourceSha256,int sourceSetId,String code,String title,int displayOrder,
                                 String bankVersion,String bankManifestSha256,String scoringVersion,int totalScenarios,int maxTotalScore,
                                 int passingScore,List<SimulationBankModel.Scenario> scenarios,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> chapterQuota) {
        public PresetSnapshot(String sourceVersion,String sourceSha256,int sourceSetId,String code,String title,int displayOrder,
                              String bankVersion,String bankManifestSha256,String scoringVersion,int totalScenarios,int maxTotalScore,
                              int passingScore,List<SimulationBankModel.Scenario> scenarios) {
            this(sourceVersion,sourceSha256,sourceSetId,code,title,displayOrder,bankVersion,bankManifestSha256,
                    scoringVersion,totalScenarios,maxTotalScore,passingScore,scenarios,null);
        }
    }
    public record Version(UUID presetSetId,UUID presetVersionId,PresetSnapshot snapshot,String manifestSha256,String status,boolean current,
                          UUID createdBy,Instant createdAt,UUID publishedBy,Instant publishedAt,UUID archivedBy,Instant archivedAt) { }
    public record Catalog(String bankVersion,String bankManifestSha256,List<Version> items) { }
    public record ImportRequest(String bankVersion,String sourceSha256) { }
}
