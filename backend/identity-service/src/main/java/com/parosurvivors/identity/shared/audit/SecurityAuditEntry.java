package com.parosurvivors.identity.shared.audit;

import java.time.LocalDateTime;

public record SecurityAuditEntry(
        AuditEventType eventType,
        Long userId,
        Long actorId,
        String targetType,
        Long targetId,
        boolean success,
        String detail,
        String ip,
        String userAgent,
        String correlationId,
        LocalDateTime occurredAt) {
}
