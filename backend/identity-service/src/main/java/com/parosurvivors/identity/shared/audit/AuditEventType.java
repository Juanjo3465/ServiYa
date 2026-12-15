package com.parosurvivors.identity.shared.audit;

/** Tipos de evento de auditoría transversal (T6.1 + M28). */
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
    ADMIN_USER_DELETE
}
