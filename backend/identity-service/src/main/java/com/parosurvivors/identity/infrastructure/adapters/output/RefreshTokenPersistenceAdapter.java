package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.RefreshTokenPort;
import com.parosurvivors.identity.domain.RefreshToken;
import com.parosurvivors.identity.infrastructure.entities.RefreshTokenEntity;
import com.parosurvivors.identity.infrastructure.repositories.RefreshTokenRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RefreshTokenPersistenceAdapter implements RefreshTokenPort {

    private final RefreshTokenRepository repository;

    @Override
    public RefreshToken save(RefreshToken token) {
        RefreshTokenEntity entity = new RefreshTokenEntity();
        entity.setId(token.getId());
        entity.setVersion(token.getVersion());
        entity.setUserId(token.getUserId());
        entity.setFamilyId(token.getFamilyId());
        entity.setTokenHash(token.getTokenHash());
        entity.setIssuedAt(token.getIssuedAt());
        entity.setExpiresAt(token.getExpiresAt());
        entity.setRevokedAt(token.getRevokedAt());
        entity.setReplacedById(token.getReplacedById());
        entity.setUserAgent(token.getUserAgent());
        entity.setIp(token.getIp());
        return toDomain(repository.save(entity));
    }

    @Override
    public Optional<RefreshToken> findByTokenHash(String tokenHash) {
        return repository.findByTokenHash(tokenHash).map(this::toDomain);
    }

    @Override
    public int markReplaced(Long id, Long replacedById) {
        return repository.markReplaced(id, replacedById);
    }

    @Override
    public int revokeFamily(String familyId, LocalDateTime now) {
        return repository.revokeFamily(familyId, now);
    }

    @Override
    public int revokeAllForUser(Long userId, LocalDateTime now) {
        return repository.revokeAllForUser(userId, now);
    }

    @Override
    public int deleteExpiredOrRevokedBefore(LocalDateTime cutoff) {
        return repository.deleteExpiredOrRevokedBefore(cutoff);
    }

    private RefreshToken toDomain(RefreshTokenEntity e) {
        return RefreshToken.builder()
                .id(e.getId())
                .version(e.getVersion())
                .userId(e.getUserId())
                .familyId(e.getFamilyId())
                .tokenHash(e.getTokenHash())
                .issuedAt(e.getIssuedAt())
                .expiresAt(e.getExpiresAt())
                .revokedAt(e.getRevokedAt())
                .replacedById(e.getReplacedById())
                .userAgent(e.getUserAgent())
                .ip(e.getIp())
                .build();
    }
}
