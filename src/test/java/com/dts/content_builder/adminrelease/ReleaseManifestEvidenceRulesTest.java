package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseManifestEvidenceRulesTest {
    private final ObjectMapper mapper=new ObjectMapper();
    @Test void hashIsStableOverExactStoredJsonText() {
        assertEquals("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
            ReleaseManifestEvidenceRules.sha256("test"));
    }
    @Test void noHashOfEmptyData() {
        assertThrows(IllegalArgumentException.class,()->ReleaseManifestEvidenceRules.sha256(""));
    }
    @Test void candidateMustMatchVersionAndDeclaredManifest() throws Exception {
        var node=mapper.readTree("{\"bankVersion\":\"bank-v2\",\"manifestSha256\":\""+"a".repeat(64)+"\"}");
        assertTrue(ReleaseManifestEvidenceRules.sameSnapshot(node,"bank-v2","a".repeat(64)));
        assertFalse(ReleaseManifestEvidenceRules.sameSnapshot(node,"bank-v1","a".repeat(64)));
        assertFalse(ReleaseManifestEvidenceRules.sameSnapshot(node,"bank-v2","b".repeat(64)));
        assertFalse(ReleaseManifestEvidenceRules.sameSnapshot(node,"bank-v2",null));
    }
    @Test void evidenceHasNoPromotionMethod() {
        var methods=java.util.Arrays.stream(ReleaseController.class.getDeclaredMethods())
            .map(java.lang.reflect.Method::getName).toList();
        assertTrue(methods.contains("manifestEvidence"));
        assertFalse(methods.contains("publish"));
        assertFalse(methods.contains("activate"));
        assertFalse(methods.contains("attest"));
    }
}
