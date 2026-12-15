package com.parosurvivors.serviya.shared.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface SecurityAuditRepository extends JpaRepository<SecurityAuditEntity, Long> {

    @Query("""
            SELECT a FROM SecurityAuditEntity a
            WHERE (:eventType IS NULL OR a.eventType = :eventType)
              AND (:actorId IS NULL OR a.actorId = :actorId)
              AND (:userId IS NULL OR a.userId = :userId)
              AND (:targetType IS NULL OR a.targetType = :targetType)
            ORDER BY a.occurredAt DESC, a.id DESC
            """)
    Page<SecurityAuditEntity> search(
            @Param("eventType") AuditEventType eventType,
            @Param("actorId") Long actorId,
            @Param("userId") Long userId,
            @Param("targetType") String targetType,
            Pageable pageable);
}
