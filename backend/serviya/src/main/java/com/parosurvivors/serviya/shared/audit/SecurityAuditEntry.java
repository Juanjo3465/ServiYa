package com.parosurvivors.serviya.shared.audit;

import java.time.LocalDateTime;

/**
 * Entrada de auditoría a persistir (T6.1 + M28). {@code userId} es el usuario sujeto del evento (puede ser
 * nulo en login fallido de correo inexistente o acciones sobre recursos sin usuario directo); {@code actorId}
 * es quien ejecutó la acción (igual a {@code userId} en acciones propias, o el {@code adminId} en acciones
 * administrativas/moderación); {@code targetType}/{@code targetId} identifican el recurso afectado.
 * {@code ip}/{@code userAgent}/{@code correlationId} salen del contexto de la petición
 * ({@link SecurityAuditContext}); nunca se registran tokens ni contraseñas (regla #5).
 */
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
