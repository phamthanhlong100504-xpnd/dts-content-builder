package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Hash over PostgreSQL JSONB textual representation; evidence only, not approved-source signature. */
final class ReleaseManifestEvidenceRules {
    private ReleaseManifestEvidenceRules() {}
    static String sha256(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Missing snapshot");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 missing",e); }
    }
    static boolean sameSnapshot(JsonNode snapshot,String bankVersion,String declaredManifest) {
        return snapshot != null && snapshot.isObject() && bankVersion != null &&
            bankVersion.equals(snapshot.path("bankVersion").asText()) &&
            declaredManifest != null && declaredManifest.matches("[a-f0-9]{64}") &&
            declaredManifest.equals(snapshot.path("manifestSha256").asText());
    }
}
