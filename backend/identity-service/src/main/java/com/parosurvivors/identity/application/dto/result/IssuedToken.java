package com.parosurvivors.identity.application.dto.result;

import java.time.LocalDateTime;

/**
 * Salida del puerto de emisión de tokens ({@code TokenProviderPort}). Contiene el token firmado
 * y su instante de expiración. Tipo de aplicación (no web).
 */
public record IssuedToken(
        String token,
        LocalDateTime expiresAt) {
}
