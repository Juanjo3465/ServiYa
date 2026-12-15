package com.parosurvivors.identity.infrastructure.dto.response;

import java.time.Duration;
import java.time.LocalDateTime;

/** Respuesta de autenticación alineada con el contrato del frontend ({@code token, tokenType, expiresIn}). */
public record AuthResponse(
        String token,
        String tokenType,
        Long expiresIn) {

    public static AuthResponse bearer(String token, LocalDateTime expiresAt) {
        long expiresIn = expiresAt == null ? 0L
                : Math.max(0L, Duration.between(LocalDateTime.now(), expiresAt).getSeconds());
        return new AuthResponse(token, "Bearer", expiresIn);
    }
}
