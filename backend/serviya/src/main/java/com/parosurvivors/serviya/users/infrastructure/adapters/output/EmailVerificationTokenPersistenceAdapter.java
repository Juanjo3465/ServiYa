package com.parosurvivors.serviya.users.infrastructure.adapters.output;

import com.parosurvivors.serviya.users.application.ports.output.EmailVerificationTokenPersistencePort;
import com.parosurvivors.serviya.users.domain.EmailVerificationToken;
import com.parosurvivors.serviya.users.infrastructure.mappers.EmailVerificationTokenPersistenceMapper;
import com.parosurvivors.serviya.users.infrastructure.repositories.EmailVerificationTokenRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EmailVerificationTokenPersistenceAdapter implements EmailVerificationTokenPersistencePort {

    private final EmailVerificationTokenRepository repository;
    private final EmailVerificationTokenPersistenceMapper mapper;

    @Override
    public EmailVerificationToken save(EmailVerificationToken token) {
        return mapper.toDomain(repository.save(mapper.toEntity(token)));
    }

    @Override
    public EmailVerificationToken update(EmailVerificationToken token) {
        return mapper.toDomain(repository.save(mapper.toEntity(token)));
    }

    @Override
    public Optional<EmailVerificationToken> findByTokenHash(String tokenHash) {
        return repository.findByTokenHash(tokenHash).map(mapper::toDomain);
    }

    @Override
    public int invalidateAllForUser(Long userId, LocalDateTime usedAt) {
        return repository.markAllAsUsedByUserId(userId, usedAt);
    }

    @Override
    public int deleteExpiredBefore(LocalDateTime cutoff) {
        return repository.deleteByExpiresAtBefore(cutoff);
    }
}
