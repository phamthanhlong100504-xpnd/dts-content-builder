package com.dts.content_builder.config;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ContentJwtTestTokens {
    // Public test fixture only; never a deployment credential.
    public static final String SECRET = "MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDEyMzQ1Njc4OQ==";
    public static final UUID USER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private ContentJwtTestTokens() {}
    public static String token(String role, String permission) {
        return signed(Map.of("sub",USER.toString(),"iss","dts-identity-service",
                "exp",Date.from(Instant.now().plusSeconds(300)),
                "roles",List.of(role),"permissions",permission == null ? List.of() : List.of(permission)), SECRET);
    }
    public static String signed(Map<String,Object> claims, String secret) {
        return Jwts.builder().claims(claims).signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret))).compact();
    }
}
