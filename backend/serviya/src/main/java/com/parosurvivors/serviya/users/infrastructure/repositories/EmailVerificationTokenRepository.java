package com.parosurvivors.serviya.users.infrastructure.repositories;

import com.parosurvivors.serviya.users.infrastructure.entities.EmailVerificationTokenEntity;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationTokenEntity, Long> {

    /** Lookup del flujo de verificación. La columna tiene UNIQUE, así que devuelve 0 o 1 fila. */
    Optional<EmailVerificationTokenEntity> findByTokenHash(String tokenHash);

    /**
     * Quema de una sola pasada los tokens vivos del usuario (used_at IS NULL). Las dos banderas van EN
     * PAREJA (ver {@code PasswordResetTokenRepository}): consumeToken llega con el token recién marcado
     * usado en el contexto de persistencia, así que hay que bajar ese cambio ANTES del bulk update
     * (flushAutomatically) y vaciar el contexto DESPUÉS (clearAutomatically).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE EmailVerificationTokenEntity t SET t.usedAt = :usedAt "
            + "WHERE t.userId = :userId AND t.usedAt IS NULL")
    int markAllAsUsedByUserId(@Param("userId") Long userId, @Param("usedAt") LocalDateTime usedAt);

    /** Limpieza periódica (sin banderas: el scheduler corre en su propia tx sin contexto que sincronizar). */
    @Modifying
    @Query("DELETE FROM EmailVerificationTokenEntity t WHERE t.expiresAt < :cutoff")
    int deleteByExpiresAtBefore(@Param("cutoff") LocalDateTime cutoff);
}
