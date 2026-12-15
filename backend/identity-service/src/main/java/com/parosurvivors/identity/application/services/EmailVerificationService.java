package com.parosurvivors.identity.application.services;

import com.parosurvivors.identity.application.dto.result.IssuedVerificationToken;
import com.parosurvivors.identity.application.ports.input.EmailVerificationServicePort;
import com.parosurvivors.identity.application.ports.output.EmailVerificationTokenPersistencePort;
import com.parosurvivors.identity.domain.EmailVerificationToken;
import com.parosurvivors.identity.shared.exceptions.InvalidStateException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Gestión de tokens de verificación de correo (M27, portado intacto en Fase 8A Slice 2 / I8A-08). */
@Component
public class EmailVerificationService implements EmailVerificationServicePort {

    private static final int RAW_TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EmailVerificationTokenPersistencePort persistencePort;
    private final Duration tokenTtl;

    public EmailVerificationService(
            EmailVerificationTokenPersistencePort persistencePort,
            @Value("${serviya.email-verification.token-ttl:24h}") Duration tokenTtl) {
        this.persistencePort = persistencePort;
        this.tokenTtl = tokenTtl;
    }

    @Override
    @Transactional
    public IssuedVerificationToken createToken(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        persistencePort.invalidateAllActiveForUser(userId, now);
        String rawToken = generateRawToken();
        LocalDateTime expiresAt = now.plus(tokenTtl);
        persistencePort.save(EmailVerificationToken.builder()
                .userId(userId)
                .tokenHash(sha256Hex(rawToken))
                .expiresAt(expiresAt)
                .createdAt(now)
                .build());
        return new IssuedVerificationToken(rawToken, expiresAt);
    }

    @Override
    @Transactional
    public EmailVerificationToken consumeToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidStateException(GENERIC_INVALID_TOKEN_MESSAGE);
        }
        LocalDateTime now = LocalDateTime.now();
        EmailVerificationToken token = persistencePort.findByTokenHash(sha256Hex(rawToken))
                .filter(t -> !t.isUsed() && !t.isExpired(now))
                .orElseThrow(() -> new InvalidStateException(GENERIC_INVALID_TOKEN_MESSAGE));
        persistencePort.invalidateAllActiveForUser(token.getUserId(), now);
        token.setUsedAt(now);
        return token;
    }

    @Override
    @Transactional
    public int deleteExpiredTokens(LocalDateTime cutoff) {
        return persistencePort.deleteExpiredBefore(cutoff);
    }

    private static String generateRawToken() {
        byte[] bytes = new byte[RAW_TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }
}
