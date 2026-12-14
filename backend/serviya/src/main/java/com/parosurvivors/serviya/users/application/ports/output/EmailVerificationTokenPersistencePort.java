package com.parosurvivors.serviya.users.application.ports.output;

import com.parosurvivors.serviya.users.domain.EmailVerificationToken;
import java.time.LocalDateTime;
import java.util.Optional;

/** Puerto de salida de persistencia de los tokens de verificación de email (M27). */
public interface EmailVerificationTokenPersistencePort {

    EmailVerificationToken save(EmailVerificationToken token);

    EmailVerificationToken update(EmailVerificationToken token);

    /** Lookup por hash SHA-256 (la columna es UNIQUE: 0 o 1 fila). Única vía de resolución del flujo. */
    Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

    /** Quema (marca usados) todos los tokens vivos del usuario. Devuelve cuántos afectó. */
    int invalidateAllForUser(Long userId, LocalDateTime usedAt);

    /** Borra los tokens ya expirados antes del corte. Devuelve cuántos borró. */
    int deleteExpiredBefore(LocalDateTime cutoff);
}
