package com.parosurvivors.identity.application.ports.output;

import com.parosurvivors.identity.domain.EmailVerificationToken;
import java.time.LocalDateTime;
import java.util.Optional;

public interface EmailVerificationTokenPersistencePort {
    EmailVerificationToken save(EmailVerificationToken token);
    Optional<EmailVerificationToken> findByTokenHash(String tokenHash);
    void invalidateAllActiveForUser(Long userId, LocalDateTime now);
    int deleteExpiredBefore(LocalDateTime cutoff);
}
