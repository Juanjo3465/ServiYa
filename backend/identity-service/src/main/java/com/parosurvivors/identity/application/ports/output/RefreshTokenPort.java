package com.parosurvivors.identity.application.ports.output;

import com.parosurvivors.identity.domain.RefreshToken;
import java.time.LocalDateTime;
import java.util.Optional;

public interface RefreshTokenPort {
    RefreshToken save(RefreshToken token);
    Optional<RefreshToken> findByTokenHash(String tokenHash);
    int markReplaced(Long id, Long replacedById);
    int revokeFamily(String familyId, LocalDateTime now);
    int revokeAllForUser(Long userId, LocalDateTime now);
    int deleteExpiredOrRevokedBefore(LocalDateTime cutoff);
}
