package com.dts.content_builder.simulation;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Admin/service content only. Practice controls when learners receive hints and scoring analysis. */
public final class SimulationBankModel {
    private SimulationBankModel() { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Asset(String logicalPath, String fileName, String mimeType, long sizeBytes, String sha256,
                        Integer durationMs, Integer videoTrackDurationMs, String videoCodec) { }
    public record Timeline(int t5StartMs, int t4StartMs, int t3StartMs, int t2StartMs, int t1StartMs, int t0EndMs) { }
    public record Chapter(int chapterId, String name, int totalScenarios) { }
    public record Scenario(UUID scenarioId, int scenarioNumber, int chapterId, String title, int durationMs,
                           UUID videoMediaId, UUID thumbnailMediaId, String hazardSign, String recognitionTip,
                           Timeline scoringTimeline, Asset video, Asset thumbnail) { }
    public record Binding(int scenarioNumber, UUID videoMediaId, UUID thumbnailMediaId) { }
    public record ImportRequest(String bankVersion, List<Binding> bindings) { }
    public record Source(String contentVersion, String assetVersion, String scoringVersion, String sourceSha256,
                         String assetManifestSha256, List<Chapter> chapters, int totalScenarios, int totalAssets) { }
    public record Snapshot(String bankVersion, String contentVersion, String assetVersion, String scoringVersion,
                           String sourceSha256, String assetManifestSha256, String manifestSha256,
                           List<Chapter> chapters, List<Scenario> scenarios) { }
    public record Bank(Snapshot snapshot, String status, boolean current, UUID createdBy, Instant createdAt,
                       UUID publishedBy, Instant publishedAt) { }
    public record DisplayNames(Map<Integer, String> chapters, Map<UUID, String> scenarios) { }
    public record PublishedBank(Snapshot snapshot, String status, boolean current, UUID createdBy, Instant createdAt,
                                UUID publishedBy, Instant publishedAt, DisplayNames displayNames) { }
}
