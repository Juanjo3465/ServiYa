package com.parosurvivors.identity.application.ports.output;

import com.parosurvivors.identity.domain.PasswordResetToken;
import java.time.LocalDateTime;
import java.util.Optional;

public interface PasswordResetTokenPersistencePort {
    PasswordResetToken save(PasswordResetToken token);
    Optional<PasswordResetToken> findByTokenHash(String tokenHash);
    void invalidateAllActiveForUser(Long userId, LocalDateTime now);
    int deleteExpiredBefore(LocalDateTime cutoff);
}
