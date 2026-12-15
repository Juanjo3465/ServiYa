package com.parosurvivors.identity.shared.audit;

public interface SecurityAuditServicePort {

    default void record(AuditEventType eventType, Long userId) {
        record(eventType, userId, true, null);
    }

    void record(AuditEventType eventType, Long userId, boolean success, String detail);

    void recordAction(AuditEventType eventType, Long actorId, Long subjectUserId,
                      String targetType, Long targetId, boolean success, String detail);
}
