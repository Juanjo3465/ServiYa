package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.PasswordResetTokenPersistencePort;
import com.parosurvivors.identity.domain.PasswordResetToken;
import com.parosurvivors.identity.infrastructure.entities.PasswordResetTokenEntity;
import com.parosurvivors.identity.infrastructure.repositories.PasswordResetTokenRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PasswordResetTokenPersistenceAdapter implements PasswordResetTokenPersistencePort {

    private final PasswordResetTokenRepository repository;

    @Override
    public PasswordResetToken save(PasswordResetToken token) {
        PasswordResetTokenEntity entity = new PasswordResetTokenEntity();
        entity.setId(token.getId());
        entity.setVersion(token.getVersion());
        entity.setUserId(token.getUserId());
        entity.setTokenHash(token.getTokenHash());
        entity.setExpiresAt(token.getExpiresAt());
        entity.setUsedAt(token.getUsedAt());
        entity.setCreatedAt(token.getCreatedAt());
        return toDomain(repository.save(entity));
    }

    @Override
    public Optional<PasswordResetToken> findByTokenHash(String tokenHash) {
        return repository.findByTokenHash(tokenHash).map(this::toDomain);
    }

    @Override
    public void invalidateAllActiveForUser(Long userId, LocalDateTime now) {
        repository.invalidateAllActiveForUser(userId, now);
    }

    @Override
    public int deleteExpiredBefore(LocalDateTime cutoff) {
        return repository.deleteExpiredBefore(cutoff);
    }

    private PasswordResetToken toDomain(PasswordResetTokenEntity e) {
        return PasswordResetToken.builder()
                .id(e.getId())
                .version(e.getVersion())
                .userId(e.getUserId())
                .tokenHash(e.getTokenHash())
                .expiresAt(e.getExpiresAt())
                .usedAt(e.getUsedAt())
                .createdAt(e.getCreatedAt())
                .build();
    }
}
