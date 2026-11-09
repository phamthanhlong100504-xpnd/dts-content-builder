package com.dts.content_builder.guide;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;

public final class GuideModel {
    private GuideModel() { }
    public static final String PAGE_KEY = "SIMULATION_GUIDE";
    public static final List<String> SECTIONS = List.of("OVERVIEW", "PRACTICE_STEPS", "SCORING", "RECOGNITION", "MODE_COMPARISON", "PRACTICE_NOTES", "CTA");
    public record Revision(String pageKey, int schemaVersion, long revision, String status, JsonNode content,
                           Instant updatedAt, String updatedBy, Instant publishedAt, String publishedBy,
                           List<String> sectionOrder) { }
    public record State(Revision draft, Revision published) { }
    public record MockExam(boolean available, String notice) { }
    public record BankInfo(String bankVersion, int chapterCount, int scenarioCount, List<String> scoringLabels, MockExam mockExam) { }
    public record Scope(String userId, String licenseClass, String bankVersion) { }
    public record Current(Scope scope, Revision document, BankInfo bank, String contentPolicy) { }
    public record Admin(String actorId, long revision, Revision draft, Revision published, JsonNode template,
                        BankInfo bank, Revision preview, String contentPolicy) { }
    public record History(String actorId, List<Revision> versions) { }
    public record Save(long expectedRevision, JsonNode content) { }
}
