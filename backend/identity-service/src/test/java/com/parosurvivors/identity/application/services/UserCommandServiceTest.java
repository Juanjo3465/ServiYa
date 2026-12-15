package com.parosurvivors.identity.application.services;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.parosurvivors.identity.application.ports.input.SessionRevocationServicePort;
import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.shared.audit.AuditEventType;
import com.parosurvivors.identity.shared.audit.SecurityAuditServicePort;
import com.parosurvivors.identity.shared.exceptions.InvalidStateException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class UserCommandServiceTest {

    private UserPersistencePort userPersistencePort;
    private SessionRevocationServicePort sessionRevocationService;
    private SecurityAuditServicePort auditService;
    private UserCommandService service;

    @BeforeEach
    void setUp() {
        userPersistencePort = mock(UserPersistencePort.class);
        sessionRevocationService = mock(SessionRevocationServicePort.class);
        auditService = mock(SecurityAuditServicePort.class);
        service = new UserCommandService(
                userPersistencePort, sessionRevocationService,
                new BCryptPasswordEncoder(), auditService,
                new AdminActionGuard(userPersistencePort));
    }

    @Test
    void banUserRevokesSessionsAndAuditsWithActor() {
        User target = User.builder().id(5L).email("u@test.com").banned(false).build();
        when(userPersistencePort.hasRole(5L, RoleName.ADMIN)).thenReturn(false);
        when(userPersistencePort.findById(5L)).thenReturn(Optional.of(target));

        service.banUser(5L, "spam", 1L);

        verify(userPersistencePort).update(target);
        verify(sessionRevocationService).revokeAllSessions(5L);
        verify(auditService).recordAction(eq(AuditEventType.BAN), eq(1L), eq(5L), eq("USER"), eq(5L), eq(true), eq("spam"));
    }

    @Test
    void banSelfIsBlockedByB5Guard() {
        assertThatThrownBy(() -> service.banUser(1L, "oops", 1L))
                .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void revokeLastAdminRoleIsBlockedByB5Guard() {
        when(userPersistencePort.findById(1L)).thenReturn(Optional.of(User.builder().id(1L).build()));
        when(userPersistencePort.hasRole(1L, RoleName.ADMIN)).thenReturn(true);
        when(userPersistencePort.findUserIdsByRole(RoleName.ADMIN)).thenReturn(List.of(1L));

        assertThatThrownBy(() -> service.revokeRole(1L, "ADMIN", 2L))
                .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void removeRoleByIdDelegatesToRevokeRoleWithB5AndRevocation() {
        when(userPersistencePort.findRoleNameById(3)).thenReturn(Optional.of(RoleName.ADMIN));
        when(userPersistencePort.findById(1L)).thenReturn(Optional.of(User.builder().id(1L).build()));
        when(userPersistencePort.hasRole(1L, RoleName.ADMIN)).thenReturn(true);
        when(userPersistencePort.findUserIdsByRole(RoleName.ADMIN)).thenReturn(List.of(1L));

        assertThatThrownBy(() -> service.removeRole(1L, 3L, 2L))
                .isInstanceOf(InvalidStateException.class);
    }
}
