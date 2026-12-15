package com.parosurvivors.identity.application.services;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.shared.exceptions.InvalidStateException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Verifica B5 ({@link AdminActionGuard}) en {@code identity-service} (I8A-08 / Fase 8A Slice 3). */
class AdminActionGuardTest {

    private UserPersistencePort userPersistencePort;
    private AdminActionGuard guard;

    @BeforeEach
    void setUp() {
        userPersistencePort = mock(UserPersistencePort.class);
        guard = new AdminActionGuard(userPersistencePort);
    }

    @Test
    void rejectsSelfDestructiveAction() {
        assertThatThrownBy(() -> guard.requireNotSelf(1L, 1L))
                .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void rejectsActionRemovingLastActiveAdmin() {
        when(userPersistencePort.hasRole(1L, RoleName.ADMIN)).thenReturn(true);
        when(userPersistencePort.findUserIdsByRole(RoleName.ADMIN)).thenReturn(List.of(1L, 2L));
        when(userPersistencePort.findById(2L)).thenReturn(Optional.of(User.builder().id(2L).banned(true).build()));

        assertThatThrownBy(() -> guard.requireAnotherActiveAdmin(1L))
                .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void allowsActionWhenAnotherActiveAdminExists() {
        when(userPersistencePort.hasRole(1L, RoleName.ADMIN)).thenReturn(true);
        when(userPersistencePort.findUserIdsByRole(RoleName.ADMIN)).thenReturn(List.of(1L, 2L));
        when(userPersistencePort.findById(2L)).thenReturn(Optional.of(User.builder().id(2L).banned(false).build()));

        assertThatCode(() -> guard.requireAnotherActiveAdmin(1L)).doesNotThrowAnyException();
    }
}
