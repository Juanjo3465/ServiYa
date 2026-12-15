package com.parosurvivors.identity.infrastructure.adapters.input;

import com.parosurvivors.identity.application.ports.input.TokenSessionServicePort;
import com.parosurvivors.identity.shared.lock.DistributedLock;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Limpieza diaria de refresh tokens caducados/revocados, protegida con {@link DistributedLock} (B9). */
@Component
@RequiredArgsConstructor
public class RefreshTokenCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleanupScheduler.class);
    private static final String LOCK_KEY = "sched:refresh-token-cleanup";
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final TokenSessionServicePort tokenSessionService;
    private final DistributedLock distributedLock;

    @Scheduled(cron = "${serviya.refresh-token.cron.cleanup:0 35 3 * * *}")
    public void deleteExpiredOrRevokedTokens() {
        distributedLock.runIfAcquired(LOCK_KEY, LOCK_TTL, () -> {
            int deleted = tokenSessionService.deleteExpiredOrRevoked(LocalDateTime.now());
            if (deleted > 0) {
                log.info("Deleted {} expired/revoked refresh tokens", deleted);
            }
        });
    }
}
