package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Structural evidence from existing immutable snapshots; not a Media or publication certificate. */
final class ReleaseValidationRules {
    private ReleaseValidationRules() {}

    static boolean timeline(JsonNode item) {
        if (item == null || !item.isObject()) return false;
        JsonNode timeline=item.path("scoringTimeline");
        JsonNode video=item.path("video");
        int duration=item.path("durationMs").asInt(-1);
        int assetDuration=video.path("durationMs").asInt(-1);
        int trackDuration=video.path("videoTrackDurationMs").asInt(-1);
        if (duration<=0 || assetDuration<=0 || trackDuration<=0) return false;
        String[] names={"t5StartMs","t4StartMs","t3StartMs","t2StartMs","t1StartMs","t0EndMs"};
        int previous=-1;
        for (String name:names) {
            JsonNode point=timeline.path(name);
            if (!point.isIntegralNumber()) return false;
            int value=point.asInt(-1);
            if (value<=previous) return false;
            previous=value;
        }
        return previous<=duration && previous<=assetDuration && previous<=trackDuration &&
            "video/mp4".equals(video.path("mimeType").asText()) &&
            "avc1".equals(video.path("videoCodec").asText()) &&
            "image/webp".equals(item.path("thumbnail").path("mimeType").asText());
    }
    static boolean simulationShape(JsonNode snapshot, long chapters, long scenarios, long chapterMismatch,
                                   String checksum) {
        if (snapshot==null || !snapshot.isObject() || chapters!=6 || scenarios!=120 || chapterMismatch!=0 ||
            checksum==null || !checksum.matches("[a-f0-9]{64}") ||
            !checksum.equals(snapshot.path("manifestSha256").asText())) return false;
        JsonNode rows=snapshot.path("scenarios"), cols=snapshot.path("chapters");
        if (!rows.isArray() || rows.size()!=120 || !cols.isArray() || cols.size()!=6) return false;
        Set<Integer> numbers=new HashSet<>(); Set<UUID> media=new HashSet<>();
        int[] counts=new int[7];
        for(JsonNode item:rows) {
            int n=item.path("scenarioNumber").asInt(-1);
            int c=item.path("chapterId").asInt(-1);
            if (n<1 || n>120 || c<1 || c>6 || !numbers.add(n) || !timeline(item)) return false;
            try {
                UUID v=UUID.fromString(item.path("videoMediaId").asText());
                UUID t=UUID.fromString(item.path("thumbnailMediaId").asText());
                if (!media.add(v) || !media.add(t)) return false;
            } catch (IllegalArgumentException ex) {return false;}
            counts[c]++;
        }
        Set<Integer> seenChapters=new HashSet<>();
        for(JsonNode col:cols) {
            int c=col.path("chapterId").asInt(-1);
            if(c<1 || c>6 || !seenChapters.add(c) || col.path("totalScenarios").asInt(-1)!=counts[c]) return false;
        }
        return seenChapters.size()==6 && media.size()==240;
    }
    static boolean hasBlockingDependencies(String releaseType) {
        return List.of("THEORY_QUESTION_BANK","TRAFFIC_SIGN_BANK","SIMULATION_BANK","SIMULATION_EXAM_SETS","PRACTICE_PRESET_BANK")
            .contains(releaseType);
    }
}
