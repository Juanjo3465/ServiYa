package com.parosurvivors.serviya.users.application.services;

import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;
import com.parosurvivors.serviya.users.application.dto.result.IssuedVerificationToken;
import com.parosurvivors.serviya.users.application.ports.input.EmailVerificationServicePort;
import com.parosurvivors.serviya.users.application.ports.output.EmailVerificationTokenPersistencePort;
import com.parosurvivors.serviya.users.domain.EmailVerificationToken;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ciclo de vida de los tokens de verificación de email (M27). Mismo criptograma que el reset de contraseña:
 * token aleatorio de 256 bits ({@link SecureRandom}) del que solo se persiste el SHA-256 (hex, determinista
 * para buscar por índice; BCrypt haría imposible el lookup y aquí no hace falta frenar fuerza bruta porque
 * la entropía ya es alta). TTL largo por defecto (24 h): verificar el correo no es urgente como un reset.
 */
@Component
@RequiredArgsConstructor
public class EmailVerificationService implements EmailVerificationServicePort {

    private static final int TOKEN_BYTES = 32; // 256 bits
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder TOKEN_ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final EmailVerificationTokenPersistencePort persistencePort;

    @Value("${serviya.email-verification.token-ttl-minutes:1440}")
    private long tokenTtlMinutes;

    @Override
    @Transactional
    public IssuedVerificationToken createToken(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        // Un único token utilizable a la vez: emitir uno nuevo quema los anteriores.
        persistencePort.invalidateAllForUser(userId, now);

        String rawToken = generateRawToken();
        LocalDateTime expiresAt = now.plusMinutes(tokenTtlMinutes);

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
        EmailVerificationToken token = persistencePort.findByTokenHash(sha256Hex(rawToken))
                .filter(EmailVerificationToken::isValid)
                .orElseThrow(() -> new InvalidStateException(GENERIC_INVALID_TOKEN_MESSAGE));

        LocalDateTime now = LocalDateTime.now();
        token.markAsUsed();
        persistencePort.update(token);
        persistencePort.invalidateAllForUser(token.getUserId(), now);
        return token;
    }

    @Override
    @Transactional
    public int deleteExpiredTokens(LocalDateTime cutoff) {
        return persistencePort.deleteExpiredBefore(cutoff);
    }

    private static String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return TOKEN_ENCODER.encodeToString(bytes);
    }

    /** SHA-256 en hex (64 chars, encaja con CHAR(64)); determinista para permitir el lookup indexado. */
    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
