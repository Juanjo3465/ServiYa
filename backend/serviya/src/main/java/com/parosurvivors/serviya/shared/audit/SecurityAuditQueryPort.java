package com.parosurvivors.serviya.shared.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Puerto de lectura del audit log transversal para el panel de administración (M28). */
public interface SecurityAuditQueryPort {

    Page<SecurityAuditRecord> search(
            AuditEventType eventType, Long actorId, Long userId, String targetType, Pageable pageable);
}
