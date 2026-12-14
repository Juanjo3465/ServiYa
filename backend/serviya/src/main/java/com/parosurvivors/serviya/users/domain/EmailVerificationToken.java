package com.parosurvivors.serviya.users.domain;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Token de verificación de email (M27). Mapea {@code email_verification_tokens}. Mismo diseño que
 * {@link PasswordResetToken}: solo se persiste el hash SHA-256 del token; el valor en claro nunca se
 * guarda. Un solo uso y con expiración.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmailVerificationToken {
    private Long id;

    // Bloqueo optimista (B16): round-trip de @Version entidad<->dominio.
    private Integer version;
    private Long userId;
    private String tokenHash;
    private LocalDateTime expiresAt;
    private LocalDateTime usedAt;
    private LocalDateTime createdAt;

    public boolean isUsed() {
        return usedAt != null;
    }

    public boolean isExpired() {
        return expiresAt != null && LocalDateTime.now().isAfter(expiresAt);
    }

    /** Sólo es utilizable si no ha sido usado ni ha expirado. */
    public boolean isValid() {
        return !isUsed() && !isExpired();
    }

    public void markAsUsed() {
        this.usedAt = LocalDateTime.now();
    }
}
