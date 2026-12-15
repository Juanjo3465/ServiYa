package com.parosurvivors.identity.shared.audit;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persiste en {@code security_audit} (REQUIRES_NEW) y emite {@code security.audit.event{type,result}} (T6.2/M28).
 */
@Component
@RequiredArgsConstructor
public class SecurityAuditPersistenceAdapter implements SecurityAuditPort {

    private static final String METRIC = "security.audit.event";

    private final SecurityAuditRepository repository;
    private final MeterRegistry meters;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(SecurityAuditEntry entry) {
        SecurityAuditEntity entity = new SecurityAuditEntity();
        entity.setEventType(entry.eventType());
        entity.setUserId(entry.userId());
        entity.setActorId(entry.actorId());
        entity.setTargetType(entry.targetType());
        entity.setTargetId(entry.targetId());
        entity.setSuccess(entry.success());
        entity.setDetail(entry.detail());
        entity.setIp(entry.ip());
        entity.setUserAgent(entry.userAgent());
        entity.setCorrelationId(entry.correlationId());
        entity.setOccurredAt(entry.occurredAt());
        repository.save(entity);

        meters.counter(METRIC, "type", entry.eventType().name(),
                "result", entry.success() ? "success" : "failure").increment();
    }
}
