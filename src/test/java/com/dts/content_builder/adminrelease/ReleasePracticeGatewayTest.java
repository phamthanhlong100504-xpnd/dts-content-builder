package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ReleasePracticeGatewayTest {
    private final ObjectMapper mapper=new ObjectMapper();
    @Test void releaseGatewayRejectsUntrustedOrigin() {
        assertThrows(IllegalArgumentException.class,()->new ReleasePracticeGateway("http://localhost:8087@evil.example", "a".repeat(40),mapper));
        assertThrows(IllegalArgumentException.class,()->new ReleasePracticeGateway("http://localhost:8087/evil", "a".repeat(40),mapper));
        assertThrows(IllegalArgumentException.class,()->new ReleasePracticeGateway("file:///etc", "a".repeat(40),mapper));
    }
    @Test void releaseGatewayUsesBodyAndPathBoundHmac() {
        byte[] secret="test-only-release-key-with-at-least-32-characters".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var first=ReleasePracticeGateway.sign(secret,"POST","/prepare","1700000000","{}");
        var same=ReleasePracticeGateway.sign(secret,"POST","/prepare","1700000000","{}");
        var different=ReleasePracticeGateway.sign(secret,"POST","/prepare","1700000000","{ }");
        assertEquals(first,same);assertNotEquals(first,different);assertEquals(64,first.length());
    }
}
