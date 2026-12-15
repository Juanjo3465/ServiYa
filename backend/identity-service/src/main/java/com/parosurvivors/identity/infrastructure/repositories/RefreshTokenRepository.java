package com.parosurvivors.identity.infrastructure.repositories;

import com.parosurvivors.identity.infrastructure.entities.RefreshTokenEntity;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, Long> {

    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    @Modifying
    @Query("UPDATE RefreshTokenEntity r SET r.replacedById = :replacedById "
            + "WHERE r.id = :id AND r.replacedById IS NULL AND r.revokedAt IS NULL")
    int markReplaced(@Param("id") Long id, @Param("replacedById") Long replacedById);

    @Modifying
    @Query("UPDATE RefreshTokenEntity r SET r.revokedAt = :now "
            + "WHERE r.familyId = :familyId AND r.revokedAt IS NULL")
    int revokeFamily(@Param("familyId") String familyId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE RefreshTokenEntity r SET r.revokedAt = :now "
            + "WHERE r.userId = :userId AND r.revokedAt IS NULL")
    int revokeAllForUser(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("DELETE FROM RefreshTokenEntity r WHERE r.expiresAt < :cutoff OR r.revokedAt < :cutoff")
    int deleteExpiredOrRevokedBefore(@Param("cutoff") LocalDateTime cutoff);
}
