package com.dts.content_builder.config;

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import static com.dts.content_builder.config.ContentJwtTestTokens.*;
import static org.junit.jupiter.api.Assertions.*;

class ContentJwtProviderTest {
    private JwtProvider provider() {
        JwtProperties props = new JwtProperties();props.setSecret(SECRET);return new JwtProvider(props);
    }
    @Test void identityPermissionsRemainRawUntilFilterMapsThem() {
        var jwt=provider();var claims=jwt.validateAccessToken(token("ROLE_ADMIN","simulation-scenarios:read"));
        assertEquals(USER,jwt.getUserId(claims));
        assertEquals(List.of("ROLE_ADMIN"),jwt.getRoles(claims));
        assertEquals(List.of("simulation-scenarios:read"),jwt.getPermissions(claims));
    }
    @Test void adminV16ExamSessionPermissionWithUnderscoreIsAccepted() {
        Map<String,Object> claims = new HashMap<>();
        claims.put("sub", USER.toString());
        claims.put("iss", "dts-identity-service");
        claims.put("exp", Date.from(Instant.now().plusSeconds(300)));
        claims.put("roles", List.of("ROLE_ADMIN"));
        claims.put("permissions", List.of("content-releases:read", "exam_session:read", "official-exams:release-result"));
        var jwt = provider();
        var parsed = jwt.validateAccessToken(signed(claims, SECRET));
        assertEquals(List.of("content-releases:read", "exam_session:read", "official-exams:release-result"), jwt.getPermissions(parsed));
    }
    @Test void malformedPermissionStillRejectedAfterUnderscoreCompatibility() {
        Map<String,Object> claims = new HashMap<>();
        claims.put("sub", USER.toString());
        claims.put("iss", "dts-identity-service");
        claims.put("exp", Date.from(Instant.now().plusSeconds(300)));
        claims.put("roles", List.of("ROLE_ADMIN"));
        claims.put("permissions", List.of("exam_session:read", "bad.permission:read"));
        assertThrows(RuntimeException.class, () -> provider().validateAccessToken(signed(claims, SECRET)));
    }
    static Stream<Arguments> malformedClaims() {
        return Stream.of(
            Arguments.of("sub","Hoa"), Arguments.of("sub","1-1-1-1-1"),
            Arguments.of("sub","not-a-uuid"), Arguments.of("sub",null),
            Arguments.of("iss","different-service"), Arguments.of("iss",null),
            Arguments.of("exp",null), Arguments.of("exp",Date.from(Instant.now().minusSeconds(60))),
            Arguments.of("roles","ROLE_ADMIN"), Arguments.of("roles",List.of(12)),
            Arguments.of("roles",List.of("ADMIN")), Arguments.of("roles",null),
            Arguments.of("permissions","simulation-scenarios:read"),
            Arguments.of("permissions",List.of(12)), Arguments.of("permissions",null),
            Arguments.of("permissions",List.of("PERM_simulation-scenarios:read")),
            Arguments.of("permissions",List.of("simulation-scenarios:read "))
        );
    }
    @ParameterizedTest @MethodSource("malformedClaims")
    void invalidIdentityClaimsAreRejected(String key,Object value) {
        Map<String,Object> claims=new HashMap<>();claims.put("sub",USER.toString());claims.put("iss","dts-identity-service");
        claims.put("exp",Date.from(Instant.now().plusSeconds(300)));claims.put("roles",List.of("ROLE_ADMIN"));
        claims.put("permissions",List.of("simulation-scenarios:read"));
        if(value == null) claims.remove(key); else claims.put(key,value);
        String signed=signed(claims,SECRET);
        assertThrows(RuntimeException.class,()->provider().validateAccessToken(signed));
    }
    @Test void wrongSignatureIsRejected() {
        String signed=token("ROLE_ADMIN","simulation-scenarios:read");
        String[] parts=signed.split("\\.");parts[2]=(parts[2].startsWith("A")?"B":"A")+parts[2].substring(1);
        assertThrows(RuntimeException.class,()->provider().validateAccessToken(String.join(".",parts)));
    }
    @Test void configuredIssuerIsUsed() {
        JwtProperties props=new JwtProperties();props.setSecret(SECRET);props.setIssuer("local-identity");
        var claims=Map.<String,Object>of("sub",USER.toString(),"iss","local-identity",
                "exp",Date.from(Instant.now().plusSeconds(300)),"roles",List.of("ROLE_ADMIN"),"permissions",List.of());
        assertEquals("local-identity",new JwtProvider(props).validateAccessToken(signed(claims,SECRET)).getIssuer());
    }
    @Test void emptyIssuerConfigurationIsRefused() {
        JwtProperties props=new JwtProperties();props.setSecret(SECRET);props.setIssuer(" ");
        assertThrows(IllegalArgumentException.class,()->new JwtProvider(props));
    }
    @Test void refreshTokenCannotBeUsedAsAccessToken() {
        Map<String,Object> claims = new HashMap<>();
        claims.put("sub", USER.toString());
        claims.put("iss", "dts-identity-service");
        claims.put("exp", Date.from(Instant.now().plusSeconds(300)));
        claims.put("type", "refresh");
        claims.put("roles", List.of("ROLE_ADMIN"));
        claims.put("permissions", List.of("questions:read"));
        assertThrows(IllegalArgumentException.class, () -> provider().validateAccessToken(signed(claims, SECRET)));
    }
}
