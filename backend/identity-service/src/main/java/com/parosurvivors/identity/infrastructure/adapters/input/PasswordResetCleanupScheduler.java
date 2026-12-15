package com.parosurvivors.identity.infrastructure.adapters.input;

import com.parosurvivors.identity.application.ports.input.PasswordResetTokenServicePort;
import com.parosurvivors.identity.shared.lock.DistributedLock;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Limpieza diaria de tokens de reset caducados, protegida con {@link DistributedLock} (B9). */
@Component
@RequiredArgsConstructor
public class PasswordResetCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetCleanupScheduler.class);
    private static final String LOCK_KEY = "sched:reset-token-cleanup";
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final PasswordResetTokenServicePort passwordResetTokenService;
    private final DistributedLock distributedLock;

    @Scheduled(cron = "${serviya.password-reset.cron.cleanup-expired:0 30 3 * * *}")
    public void deleteExpiredTokens() {
        distributedLock.runIfAcquired(LOCK_KEY, LOCK_TTL, () -> {
            int deleted = passwordResetTokenService.deleteExpiredTokens(LocalDateTime.now());
            if (deleted > 0) {
                log.info("Deleted {} expired password reset tokens", deleted);
            }
        });
    }
}
