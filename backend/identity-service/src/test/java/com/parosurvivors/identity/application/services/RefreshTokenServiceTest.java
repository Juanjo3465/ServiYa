package com.parosurvivors.identity.application.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.parosurvivors.identity.application.dto.result.AuthResult;
import com.parosurvivors.identity.application.dto.result.IssuedToken;
import com.parosurvivors.identity.application.ports.output.RefreshTokenPort;
import com.parosurvivors.identity.application.ports.output.TokenProviderPort;
import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.domain.RefreshToken;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.shared.audit.AuditEventType;
import com.parosurvivors.identity.shared.audit.SecurityAuditServicePort;
import com.parosurvivors.identity.shared.exceptions.UnauthorizedException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RefreshTokenServiceTest {

    private RefreshTokenPort refreshTokenPort;
    private TokenProviderPort tokenProvider;
    private UserPersistencePort userPersistencePort;
    private SecurityAuditServicePort auditService;
    private RefreshTokenService service;

    @BeforeEach
    void setUp() {
        refreshTokenPort = mock(RefreshTokenPort.class);
        tokenProvider = mock(TokenProviderPort.class);
        userPersistencePort = mock(UserPersistencePort.class);
        auditService = mock(SecurityAuditServicePort.class);
        service = new RefreshTokenService(
                refreshTokenPort, tokenProvider, userPersistencePort, auditService,
                Duration.ofDays(30), Duration.ofSeconds(15));
    }

    @Test
    void reuseOfRotatedTokenRevokesEntireFamilyAndAudits() {
        RefreshToken rotated = RefreshToken.builder()
                .id(10L)
                .userId(7L)
                .familyId("fam-1")
                .issuedAt(LocalDateTime.now().minusMinutes(5))
                .expiresAt(LocalDateTime.now().plusDays(29))
                .replacedById(11L)
                .build();
        when(refreshTokenPort.findByTokenHash(any())).thenReturn(Optional.of(rotated));

        assertThatThrownBy(() -> service.refresh("raw-token", "ua", null))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("reuse");

        verify(refreshTokenPort).revokeFamily(eq("fam-1"), any());
        verify(auditService).record(eq(AuditEventType.REFRESH_REUSE_DETECTED), eq(7L), eq(false), any());
    }

    @Test
    void refreshWithinGracePeriodKeepsSameRefreshToken() {
        LocalDateTime now = LocalDateTime.now();
        RefreshToken active = RefreshToken.builder()
                .id(10L)
                .userId(7L)
                .familyId("fam-2")
                .issuedAt(now.minusSeconds(3))
                .expiresAt(now.plusDays(30))
                .build();
        when(refreshTokenPort.findByTokenHash(any())).thenReturn(Optional.of(active));
        when(userPersistencePort.findById(7L)).thenReturn(Optional.of(User.builder()
                .id(7L).banned(false).emailVerified(true).roles(List.of(RoleName.CLIENT)).build()));
        when(tokenProvider.issue(7L, List.of(RoleName.CLIENT), true))
                .thenReturn(new IssuedToken("new-jwt", now.plusMinutes(15)));

        AuthResult result = service.refresh("raw-in-grace", "ua", null);

        assertThat(result.token()).isEqualTo("new-jwt");
        assertThat(result.refreshToken()).isEqualTo("raw-in-grace");
        verify(auditService).record(AuditEventType.REFRESH, 7L);
    }
}
