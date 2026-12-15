package com.parosurvivors.serviya.shared.audit;

import java.time.LocalDateTime;

/** Vista de lectura de un registro de {@code security_audit} (M28). */
public record SecurityAuditRecord(
        Long id,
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
