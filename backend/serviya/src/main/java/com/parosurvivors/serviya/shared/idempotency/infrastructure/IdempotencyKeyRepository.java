package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKeyEntity, Long> {

    Optional<IdempotencyKeyEntity> findByUserIdAndScopeAndIdemKey(Long userId, String scope, String idemKey);

    @Modifying
    @Query("DELETE FROM IdempotencyKeyEntity e WHERE e.userId = :userId AND e.scope = :scope AND e.idemKey = :key")
    void deleteByUserIdAndScopeAndIdemKey(@Param("userId") Long userId,
                                          @Param("scope") String scope,
                                          @Param("key") String key);

    @Modifying
    @Query("DELETE FROM IdempotencyKeyEntity e WHERE e.createdAt < :threshold")
    int deleteByCreatedAtBefore(@Param("threshold") LocalDateTime threshold);
}
