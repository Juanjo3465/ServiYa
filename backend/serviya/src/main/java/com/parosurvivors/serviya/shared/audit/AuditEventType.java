package com.parosurvivors.serviya.shared.audit;

/**
 * Tipos de evento de la auditoría transversal de seguridad y acciones administrativas (T6.1 + M28).
 * Se registran en {@code security_audit} con userId (sujeto), actorId (quien ejecuta), targetType/targetId,
 * IP, user agent, correlationId, resultado y fecha. El {@code REFRESH_REUSE_DETECTED} es la señal de
 * robo de refresh (revoca la familia); dispara además una alerta (T6.3).
 */
public enum AuditEventType {
    LOGIN_SUCCESS,
    LOGIN_FAILURE,
    REFRESH,
    REFRESH_REUSE_DETECTED,
    LOGOUT,
    LOGOUT_ALL,
    BAN,
    UNBAN,
    ROLE_GRANT,
    ROLE_REVOKE,
    PASSWORD_CHANGE,
    PASSWORD_RESET,
    EMAIL_CHANGE,
    EMAIL_VERIFY,
    ACCOUNT_DELETE,
    ADMIN_USER_CREATE,
    ADMIN_USER_UPDATE,
    ADMIN_USER_DELETE,
    ADMIN_SERVICE_DELETE,
    MODERATION_WARN,
    MODERATION_BAN,
    MODERATION_REVERT_FEEDBACK,
    MODERATION_MARK_NOT_PROVIDED,
    MODERATION_CLOSE_REPORT
}
