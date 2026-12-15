package com.parosurvivors.serviya.users.infrastructure.adapters.input;

import com.parosurvivors.serviya.shared.lock.DistributedLock;
import com.parosurvivors.serviya.users.application.ports.input.EmailVerificationServicePort;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Adaptador de entrada por TIEMPO (M27): borra los tokens de verificación de email ya caducados. Mismo
 * patrón que {@code PasswordResetCleanupScheduler}: enruta al puerto de entrada y se envuelve en
 * {@link DistributedLock} (clave {@code lock:{sched:email-verification-cleanup}}) para que con ≥2 instancias
 * solo una lo ejecute por disparo (deuda #1); si Redis falla, se omite (D-08). TTL corto (~5 min): es un
 * único DELETE masivo.
 */
@Component
@RequiredArgsConstructor
public class EmailVerificationCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationCleanupScheduler.class);
    private static final String LOCK_EMAIL_VERIFICATION_CLEANUP = "sched:email-verification-cleanup";
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final EmailVerificationServicePort emailVerificationService;
    private final DistributedLock distributedLock;

    @Scheduled(cron = "${serviya.email-verification.cron.cleanup-expired:0 45 3 * * *}")
    public void deleteExpiredTokens() {
        distributedLock.runIfAcquired(LOCK_EMAIL_VERIFICATION_CLEANUP, LOCK_TTL, () -> {
            int deleted = emailVerificationService.deleteExpiredTokens(LocalDateTime.now());
            if (deleted > 0) {
                log.info("Deleted {} expired email verification tokens", deleted);
            }
        });
    }
}
