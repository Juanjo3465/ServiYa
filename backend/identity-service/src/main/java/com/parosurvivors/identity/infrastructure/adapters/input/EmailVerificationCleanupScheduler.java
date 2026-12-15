package com.parosurvivors.identity.infrastructure.adapters.input;

import com.parosurvivors.identity.application.ports.input.EmailVerificationServicePort;
import com.parosurvivors.identity.shared.lock.DistributedLock;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Limpieza diaria de tokens de verificación de correo caducados, protegida con {@link DistributedLock} (M27/B9). */
@Component
@RequiredArgsConstructor
public class EmailVerificationCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationCleanupScheduler.class);
    private static final String LOCK_KEY = "sched:email-verification-cleanup";
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final EmailVerificationServicePort emailVerificationService;
    private final DistributedLock distributedLock;

    @Scheduled(cron = "${serviya.email-verification.cron.cleanup-expired:0 45 3 * * *}")
    public void deleteExpiredTokens() {
        distributedLock.runIfAcquired(LOCK_KEY, LOCK_TTL, () -> {
            int deleted = emailVerificationService.deleteExpiredTokens(LocalDateTime.now());
            if (deleted > 0) {
                log.info("Deleted {} expired email verification tokens", deleted);
            }
        });
    }
}
