package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import com.parosurvivors.serviya.shared.idempotency.application.IdempotencyService;
import com.parosurvivors.serviya.shared.lock.DistributedLock;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Borra las claves de idempotencia caducadas (M31). Una clave solo necesita vivir mientras el cliente pueda
 * reintentar la misma operación (minutos/horas); conservarlas más solo engorda la tabla. Retención
 * configurable ({@code serviya.idempotency.retention-hours}, por defecto 24h).
 *
 * <p>Envuelto en {@link DistributedLock} para que con ≥2 instancias solo una lo ejecute por disparo (deuda
 * #1). Si Redis falla, se omite. Mismo patrón que {@code PasswordResetCleanupScheduler}.</p>
 */
@Component
@RequiredArgsConstructor
public class IdempotencyKeyCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyCleanupScheduler.class);
    private static final String LOCK_IDEMPOTENCY_CLEANUP = "sched:idempotency-cleanup";
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final IdempotencyService idempotencyService;
    private final DistributedLock distributedLock;

    @Value("${serviya.idempotency.retention-hours:24}")
    private long retentionHours;

    @Scheduled(cron = "${serviya.idempotency.cron.cleanup:0 15 3 * * *}")
    public void deleteExpiredKeys() {
        distributedLock.runIfAcquired(LOCK_IDEMPOTENCY_CLEANUP, LOCK_TTL, () -> {
            int deleted = idempotencyService.deleteOlderThan(LocalDateTime.now().minusHours(retentionHours));
            if (deleted > 0) {
                log.info("Deleted {} expired idempotency keys", deleted);
            }
        });
    }
}
