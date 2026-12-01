package com.dts.content_builder.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class JwtProvider {
    private final SecretKey accessKey;
    private final String issuer;
    private static final Pattern ROLE = Pattern.compile("ROLE_[A-Z][A-Z0-9_]*");
    private static final Pattern PERMISSION = Pattern.compile("[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*");

    public JwtProvider(JwtProperties properties) {
        if (properties.getSecret() == null || properties.getSecret().isBlank()) {
            throw new IllegalArgumentException("JWT secret must be configured");
        }
        this.accessKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(properties.getSecret()));
        this.issuer = properties.getIssuer();
        if (issuer == null || issuer.isBlank()) throw new IllegalArgumentException("JWT issuer must be configured");
    }

    public Claims validateAccessToken(String token) {
        Claims claims = Jwts.parser().verifyWith(accessKey).requireIssuer(issuer).build()
                .parseSignedClaims(token).getPayload();
        if (claims.getExpiration() == null) throw new IllegalArgumentException("Access token expiry required");
        if (claims.get("type") != null && !"access".equals(claims.get("type"))) {
            throw new IllegalArgumentException("Invalid token type");
        }
        getUserId(claims);
        getRoles(claims);
        getPermissions(claims);
        return claims;
    }

    public UUID getUserId(Claims claims) {
        String subject = claims.getSubject();
        if (subject == null) throw new IllegalArgumentException("UUID subject required");
        UUID id = UUID.fromString(subject);
        if (!id.toString().equals(subject)) throw new IllegalArgumentException("Canonical UUID subject required");
        return id;
    }

    public List<String> getRoles(Claims claims) { return strings(claims.get("roles"), ROLE); }
    public List<String> getPermissions(Claims claims) { return strings(claims.get("permissions"), PERMISSION); }

    private static List<String> strings(Object value, Pattern pattern) {
        if (!(value instanceof List<?> values)) throw new IllegalArgumentException("Token authorities must be arrays");
        if (values.stream().anyMatch(v -> !(v instanceof String s) || !pattern.matcher(s).matches()))
            throw new IllegalArgumentException("Invalid token authority");
        return values.stream().map(String.class::cast).distinct().toList();
    }
}
