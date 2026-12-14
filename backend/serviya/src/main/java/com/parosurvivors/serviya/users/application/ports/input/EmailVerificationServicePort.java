package com.parosurvivors.serviya.users.application.ports.input;

import com.parosurvivors.serviya.users.application.dto.result.IssuedVerificationToken;
import com.parosurvivors.serviya.users.domain.EmailVerificationToken;
import java.time.LocalDateTime;

/**
 * Puerto de entrada del ciclo de vida del token de verificación de email (M27). Mismo diseño que el de
 * recuperación de contraseña: el token en claro NO se persiste (solo su SHA-256) y el {@code userId} sale
 * SIEMPRE del token encontrado, nunca del cliente.
 */
public interface EmailVerificationServicePort {

    /** Mensaje único de rechazo (no existe / expiró / ya se usó): no debe delatar el estado del token. */
    String GENERIC_INVALID_TOKEN_MESSAGE = "Invalid or expired email verification token";

    /** Emite un token nuevo e invalida los vivos del usuario (uno utilizable a la vez). Devuelve el claro. */
    IssuedVerificationToken createToken(Long userId);

    /**
     * Valida y consume el token en un paso atómico: lo marca usado y quema los demás del usuario. Devuelve
     * el token consumido (de ahí sale el {@code userId} de confianza).
     *
     * @throws com.parosurvivors.serviya.shared.exceptions.InvalidStateException si no existe, expiró o ya
     *         fue usado (mensaje genérico único).
     */
    EmailVerificationToken consumeToken(String rawToken);

    /** Limpieza programada de tokens ya expirados. Devuelve cuántos borró. */
    int deleteExpiredTokens(LocalDateTime cutoff);
}
