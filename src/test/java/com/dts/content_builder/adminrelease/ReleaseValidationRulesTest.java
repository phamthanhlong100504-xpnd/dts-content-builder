package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseValidationRulesTest {
    final ObjectMapper mapper=new ObjectMapper();
    JsonNode read(String json) throws Exception{return mapper.readTree(json);}
    @Test void malformedSnapshotCanNeverPassStructuralValidation() throws Exception {
        assertFalse(ReleaseValidationRules.simulationShape(read("{}"),6,120,0,"a".repeat(64)));
        assertFalse(ReleaseValidationRules.simulationShape(read("{}"),0,120,0,"a".repeat(64)));
        assertFalse(ReleaseValidationRules.simulationShape(read("{}"),6,120,0,"wrong"));
    }
    @Test void invalidTimelineMustBlock() throws Exception {
        JsonNode scenario=read("""
            {"durationMs":12000,"video":{"durationMs":12000,"videoTrackDurationMs":12000,
             "mimeType":"video/mp4","videoCodec":"avc1"},"thumbnail":{"mimeType":"image/webp"},
             "scoringTimeline":{"t5StartMs":0,"t4StartMs":1000,"t3StartMs":2000,
             "t2StartMs":3000,"t1StartMs":4000,"t0EndMs":12000}}
            """);
        assertTrue(ReleaseValidationRules.timeline(scenario));
        ((com.fasterxml.jackson.databind.node.ObjectNode)scenario.path("scoringTimeline")).put("t0EndMs",12001);
        assertFalse(ReleaseValidationRules.timeline(scenario));
    }
    @Test void mediaBearingContentNeedsDownstreamVerification() {
        assertTrue(ReleaseValidationRules.hasBlockingDependencies("THEORY_QUESTION_BANK"));
        assertTrue(ReleaseValidationRules.hasBlockingDependencies("SIMULATION_BANK"));
        assertTrue(ReleaseValidationRules.hasBlockingDependencies("SIMULATION_EXAM_SETS"));
        assertFalse(ReleaseValidationRules.hasBlockingDependencies("MEMORY_TIP_BANK"));
    }
    /** Validation and PREPARE retry are allowed; neither can publish or activate. */
    @Test void validationEndpointStillCannotPublishOrActivateAfterPrepareRetryWasAdded() throws Exception {
        var methods=java.util.Arrays.stream(ReleaseController.class.getDeclaredMethods())
            .map(java.lang.reflect.Method::getName).toList();
        assertTrue(methods.contains("validate"));
        assertTrue(methods.contains("retry"));
        assertFalse(methods.contains("publish"));
        assertFalse(methods.contains("activate"));
        var retry=ReleaseController.class.getDeclaredMethod("retry",java.util.UUID.class);
        var route=retry.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class);
        assertNotNull(route);
        assertArrayEquals(new String[]{"/{releaseId}/retry"},route.value());
    }
}
