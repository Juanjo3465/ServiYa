package com.parosurvivors.identity.application.services;

import com.parosurvivors.identity.application.dto.result.AuthResult;
import com.parosurvivors.identity.application.dto.result.IssuedToken;
import com.parosurvivors.identity.application.ports.input.TokenSessionServicePort;
import com.parosurvivors.identity.application.ports.output.RefreshTokenPort;
import com.parosurvivors.identity.application.ports.output.TokenProviderPort;
import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.domain.RefreshToken;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.shared.audit.AuditEventType;
import com.parosurvivors.identity.shared.audit.SecurityAuditServicePort;
import com.parosurvivors.identity.shared.exceptions.UnauthorizedException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manejo de sesión con refresh tokens rotativos en {@code identity-service} (Fase 2 / Fase 8A Slice 2).
 */
@Component
public class RefreshTokenService implements TokenSessionServicePort {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final int RAW_TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenPort refreshTokenPort;
    private final TokenProviderPort tokenProvider;
    private final UserPersistencePort userPersistencePort;
    private final Duration refreshTtl;
    private final Duration refreshGrace;
    private final SecurityAuditServicePort auditService;

    public RefreshTokenService(RefreshTokenPort refreshTokenPort,
                               TokenProviderPort tokenProvider,
                               UserPersistencePort userPersistencePort,
                               SecurityAuditServicePort auditService,
                               @Value("${serviya.security.jwt.refresh-ttl:30d}") Duration refreshTtl,
                               @Value("${serviya.security.jwt.refresh-grace:15s}") Duration refreshGrace) {
        this.refreshTokenPort = refreshTokenPort;
        this.tokenProvider = tokenProvider;
        this.userPersistencePort = userPersistencePort;
        this.auditService = auditService;
        this.refreshTtl = refreshTtl;
        this.refreshGrace = refreshGrace;
    }

    @Override
    @Transactional
    public AuthResult startSession(Long userId, List<RoleName> roles) {
        LocalDateTime now = LocalDateTime.now();
        String rawRefresh = generateRawToken();
        RefreshToken token = RefreshToken.builder()
                .userId(userId)
                .familyId(UUID.randomUUID().toString())
                .tokenHash(sha256Hex(rawRefresh))
                .issuedAt(now)
                .expiresAt(now.plus(refreshTtl))
                .build();
        RefreshToken saved = refreshTokenPort.save(token);

        boolean emailVerified = userPersistencePort.findById(userId)
                .map(User::isEmailVerified)
                .orElse(false);
        IssuedToken access = tokenProvider.issue(userId, roles, emailVerified);
        return new AuthResult(access.token(), userId, roles, access.expiresAt(),
                rawRefresh, saved.getExpiresAt());
    }

    @Override
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public AuthResult refresh(String rawRefreshToken, String userAgent, String ip) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new UnauthorizedException("Missing refresh token");
        }
        LocalDateTime now = LocalDateTime.now();
        RefreshToken token = refreshTokenPort.findByTokenHash(sha256Hex(rawRefreshToken))
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));

        if (token.isRevoked()) {
            throw new UnauthorizedException("Refresh token revoked");
        }
        if (token.isRotated()) {
            refreshTokenPort.revokeFamily(token.getFamilyId(), now);
            log.warn("Refresh token reuse detected for family {}; family revoked", token.getFamilyId());
            auditService.record(AuditEventType.REFRESH_REUSE_DETECTED, token.getUserId(), false,
                    "family " + token.getFamilyId());
            throw new UnauthorizedException("Refresh token reuse detected");
        }
        if (token.isExpired(now)) {
            throw new UnauthorizedException("Refresh token expired");
        }

        User user = userPersistencePort.findById(token.getUserId())
                .filter(u -> !u.isBanned() && !u.isDeleted())
                .orElseGet(() -> {
                    refreshTokenPort.revokeFamily(token.getFamilyId(), now);
                    return null;
                });
        if (user == null) {
            throw new UnauthorizedException("Account is not active");
        }
        List<RoleName> roles = user.getRoles();
        IssuedToken access = tokenProvider.issue(user.getId(), roles, user.isEmailVerified());
        auditService.record(AuditEventType.REFRESH, user.getId());

        if (token.withinGrace(now, refreshGrace)) {
            return new AuthResult(access.token(), user.getId(), roles, access.expiresAt(),
                    rawRefreshToken, token.getExpiresAt());
        }

        String newRaw = generateRawToken();
        RefreshToken rotated = refreshTokenPort.save(RefreshToken.builder()
                .userId(user.getId())
                .familyId(token.getFamilyId())
                .tokenHash(sha256Hex(newRaw))
                .issuedAt(now)
                .expiresAt(token.getExpiresAt())
                .userAgent(userAgent)
                .ip(ip)
                .build());

        if (refreshTokenPort.markReplaced(token.getId(), rotated.getId()) == 0) {
            throw new UnauthorizedException("Refresh token already rotated");
        }
        return new AuthResult(access.token(), user.getId(), roles, access.expiresAt(),
                newRaw, rotated.getExpiresAt());
    }

    @Override
    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        Optional<RefreshToken> token = refreshTokenPort.findByTokenHash(sha256Hex(rawRefreshToken));
        token.ifPresent(t -> {
            refreshTokenPort.revokeFamily(t.getFamilyId(), LocalDateTime.now());
            auditService.record(AuditEventType.LOGOUT, t.getUserId());
        });
    }

    @Override
    @Transactional
    public int deleteExpiredOrRevoked(LocalDateTime cutoff) {
        return refreshTokenPort.deleteExpiredOrRevokedBefore(cutoff);
    }

    private static String generateRawToken() {
        byte[] bytes = new byte[RAW_TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }
}
