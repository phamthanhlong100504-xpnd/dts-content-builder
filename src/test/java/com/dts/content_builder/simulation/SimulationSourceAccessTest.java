package com.dts.content_builder.simulation;
import com.dts.content_builder.config.JwtProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import static com.dts.content_builder.config.ContentJwtTestTokens.SECRET;
import static org.junit.jupiter.api.Assertions.*;
class SimulationSourceAccessTest {
    final JwtProperties properties=new JwtProperties();SimulationSourceAccess access;
    @BeforeEach void setup() { properties.setSecret(SECRET);access=new SimulationSourceAccess(properties);SecurityContextHolder.clearContext(); }
    String serviceToken(String context,Map<String,Object> overrides) throws Exception {
        var claims=new HashMap<String,Object>();var now=Instant.now();claims.put("iss","dts-practice");claims.put("sub","simulation-bank-reader");claims.put("aud",List.of("dts-content-builder"));
        claims.put("purpose","SIMULATION_SOURCE_READ");claims.put("iat",Date.from(now.minusSeconds(1)));claims.put("exp",Date.from(now.plusSeconds(55)));claims.put("jti",UUID.randomUUID().toString());claims.putAll(overrides);
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(Decoders.BASE64.decode(SECRET),"HmacSHA256"));
        return Jwts.builder().header().type("dts-service+jwt").and().claims(claims).signWith(new SecretKeySpec(mac.doFinal(context.getBytes(StandardCharsets.UTF_8)),"HmacSHA256"),Jwts.SIG.HS256).compact();
    }
    @Test void dedicatedPracticeTokenAccepted() { assertDoesNotThrow(() -> access.requireAccess(serviceToken("dts:content-builder:simulation-source:v1",Map.of()))); }
    @Test void wrongPurposeIssuerAudienceLifetimeFutureAndMissingIdDenied() throws Exception {
        for(Map<String,Object> change:List.<Map<String,Object>>of(Map.of("purpose","EXAM_SOURCE_READ"),Map.of("iss","dts-examination"),Map.of("sub","wrong"),
                Map.of("aud",List.of("dts-content-builder","extra")),Map.of("exp",Date.from(Instant.now().plusSeconds(121))),Map.of("iat",Date.from(Instant.now().plusSeconds(30))),Map.of("jti",""))) {
            String jwt=serviceToken("dts:content-builder:simulation-source:v1",change);assertThrows(AccessDeniedException.class,() -> access.requireAccess(jwt));
        }
    }
    @Test void nativeJwtAndExamDerivedKeyCannotImpersonatePractice() throws Exception {
        String nativeJwt=com.dts.content_builder.config.ContentJwtTestTokens.token("ROLE_ADMIN","simulation-scenarios:read");assertThrows(AccessDeniedException.class,() -> access.requireAccess(nativeJwt));
        String exam=serviceToken("dts:content-builder:exam-source:v1",Map.of());assertThrows(AccessDeniedException.class,() -> access.requireAccess(exam));
        assertThrows(AccessDeniedException.class,() -> access.requireAccess(null));assertThrows(AccessDeniedException.class,() -> access.requireAccess("invalid"));
    }
}
