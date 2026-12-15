package com.parosurvivors.serviya.users.application.dto.result;

import java.time.LocalDateTime;

/**
 * Salida de {@code EmailVerificationServicePort.createToken} (M27): el token de verificación EN CLARO y su
 * expiración. Igual que {@link IssuedResetToken}: es el único instante en que el token existe en claro (la
 * tabla solo guarda su hash SHA-256); vive lo justo para armar el enlace del correo y no se persiste.
 */
public record IssuedVerificationToken(
        String rawToken,
        LocalDateTime expiresAt) {
}
