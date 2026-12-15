package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.EmailVerificationTokenPersistencePort;
import com.parosurvivors.identity.domain.EmailVerificationToken;
import com.parosurvivors.identity.infrastructure.entities.EmailVerificationTokenEntity;
import com.parosurvivors.identity.infrastructure.repositories.EmailVerificationTokenRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EmailVerificationTokenPersistenceAdapter implements EmailVerificationTokenPersistencePort {

    private final EmailVerificationTokenRepository repository;

    @Override
    public EmailVerificationToken save(EmailVerificationToken token) {
        EmailVerificationTokenEntity entity = new EmailVerificationTokenEntity();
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
    public Optional<EmailVerificationToken> findByTokenHash(String tokenHash) {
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

    private EmailVerificationToken toDomain(EmailVerificationTokenEntity e) {
        return EmailVerificationToken.builder()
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
