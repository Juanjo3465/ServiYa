package com.parosurvivors.serviya.shared.audit;

/**
 * Caso de uso de auditoría transversal de seguridad y acciones sensibles/admin (T6.1 + M28).
 * Enriquece con IP/user agent/correlationId de la petición y la fecha; el llamador solo aporta el tipo,
 * actor/sujeto, recurso afectado (si aplica), resultado y un detalle corto (sin datos sensibles/PII).
 */
public interface SecurityAuditServicePort {

    void record(AuditEventType eventType, Long userId, boolean success, String detail);

    /** Atajo para eventos de resultado exitoso sin detalle. */
    default void record(AuditEventType eventType, Long userId) {
        record(eventType, userId, true, null);
    }

    /** Registra una acción sensible o administrativa con actor explícito y recurso objetivo (M28). */
    void recordAction(AuditEventType eventType, Long actorId, Long subjectUserId,
                      String targetType, Long targetId, boolean success, String detail);

    /** Atajo para acciones administrativas/sensibles exitosas. */
    default void recordAction(AuditEventType eventType, Long actorId, Long subjectUserId,
                              String targetType, Long targetId, String detail) {
        recordAction(eventType, actorId, subjectUserId, targetType, targetId, true, detail);
    }
}
