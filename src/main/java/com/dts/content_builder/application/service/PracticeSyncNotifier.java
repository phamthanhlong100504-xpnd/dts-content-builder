package com.dts.content_builder.application.service;

import com.dts.content_builder.config.JwtProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Best-effort HTTP bridge notifying dts-practice whenever published questions change or leave PUBLISHED status.
 */
@Service
@Slf4j
public class PracticeSyncNotifier {

    public static final String SYNC_TOKEN_HEADER = "X-DTS-Practice-Sync-Token";
    private static final String KEY_CONTEXT = "dts:practice:question-sync:v1";

    private final URI practiceOrigin;
    private final boolean enabled;
    private final JwtProperties jwtProperties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public PracticeSyncNotifier(
            @Value("${practice.service-url:http://dts-practice-service:8087}") String practiceOrigin,
            @Value("${practice.sync.enabled:true}") boolean enabled,
            JwtProperties jwtProperties,
            ObjectMapper objectMapper
    ) {
        this.practiceOrigin = URI.create(practiceOrigin.endsWith("/") ? practiceOrigin.substring(0, practiceOrigin.length() - 1) : practiceOrigin);
        this.enabled = enabled;
        this.jwtProperties = jwtProperties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    public Optional<Map<String, Object>> checkImpact(UUID contentBuilderQuestionId) {
        if (!enabled || contentBuilderQuestionId == null) {
            return Optional.empty();
        }
        try {
            String token = mintSyncToken();
            if (token == null) {
                return Optional.empty();
            }
            HttpRequest request = HttpRequest.newBuilder(
                            practiceOrigin.resolve("/api/v1/questions/internal/impact?cbQuestionId=" + contentBuilderQuestionId))
                    .timeout(Duration.ofSeconds(3))
                    .header(SYNC_TOKEN_HEADER, token)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                Map<String, Object> body = objectMapper.readValue(response.body(), new TypeReference<>() {});
                return Optional.ofNullable(body);
            }
            log.warn("Practice impact pre-check returned HTTP {} for question {}", response.statusCode(), contentBuilderQuestionId);
        } catch (Exception ex) {
            log.warn("Practice impact pre-check failed for question {}: {}", contentBuilderQuestionId, ex.getMessage());
        }
        return Optional.empty();
    }

    public void triggerSyncAfterCommit(String reason) {
        if (!enabled) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchAsync(reason);
                }
            });
        } else {
            dispatchAsync(reason);
        }
    }

    private void dispatchAsync(String reason) {
        Thread.startVirtualThread(() -> {
            try {
                String token = mintSyncToken();
                if (token == null) {
                    return;
                }
                HttpRequest request = HttpRequest.newBuilder(
                                practiceOrigin.resolve("/api/v1/questions/internal/sync"))
                        .timeout(Duration.ofSeconds(10))
                        .header(SYNC_TOKEN_HEADER, token)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    log.info("Triggered dts-practice question sync ({}) -> HTTP {}", reason, response.statusCode());
                } else {
                    log.warn("dts-practice question sync ({}) returned HTTP {}: {}", reason, response.statusCode(), response.body());
                }
            } catch (Exception ex) {
                log.warn("Failed to notify dts-practice sync ({}): {}", reason, ex.getMessage());
            }
        });
    }

    private String mintSyncToken() {
        String secret = jwtProperties.getSecret();
        if (secret == null || secret.isBlank()) {
            return null;
        }
        SecretKey key = deriveKey(secret);
        Instant now = Instant.now();
        return Jwts.builder()
                .header().type("dts-service+jwt").and()
                .issuer("dts-content-builder")
                .subject("content-builder-sync")
                .audience().add("dts-practice").and()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(45)))
                .id(UUID.randomUUID().toString())
                .claim("purpose", "PRACTICE_QUESTION_SYNC")
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    private static SecretKey deriveKey(String encodedSecret) {
        byte[] rootKey;
        try {
            rootKey = Decoders.BASE64.decode(encodedSecret);
        } catch (Exception ignored) {
            rootKey = encodedSecret.getBytes(StandardCharsets.UTF_8);
        }
        try {
            if (rootKey.length < 32) {
                rootKey = MessageDigest.getInstance("SHA-256").digest(rootKey);
            }
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(rootKey, "HmacSHA256"));
            return new SecretKeySpec(mac.doFinal(KEY_CONTEXT.getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot derive practice sync key", ex);
        }
    }
}
