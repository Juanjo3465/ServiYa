package com.parosurvivors.serviya.users.application.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;
import com.parosurvivors.serviya.users.application.ports.output.RolePersistencePort;
import com.parosurvivors.serviya.users.application.ports.output.UserRolePersistencePort;
import com.parosurvivors.serviya.users.domain.Role;
import com.parosurvivors.serviya.users.domain.RoleName;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Lecturas de roles de usuario en el monolito (Estrategia B, Fase 8A Slice 4). */
@ExtendWith(MockitoExtension.class)
class UserRoleServiceTest {

    private static final Long USER_ID = 5L;
    private static final Integer OFFERER_ID = 2;

    @Mock UserRolePersistencePort userRolePersistencePort;
    @Mock RolePersistencePort rolePersistencePort;

    @InjectMocks UserRoleService service;

    @Test
    void hasRole_returnsTrueWhenAssigned() {
        when(userRolePersistencePort.findRoleIdsByUserId(USER_ID)).thenReturn(List.of(OFFERER_ID));
        when(rolePersistencePort.findById(OFFERER_ID))
                .thenReturn(Optional.of(Role.builder().id(OFFERER_ID).name(RoleName.OFFERER).build()));

        assertThat(service.hasRole(USER_ID, "OFFERER")).isTrue();
        assertThat(service.hasRole(USER_ID, "ADMIN")).isFalse();
    }

    @Test
    void hasRole_rejectsInvalidRoleName() {
        assertThatThrownBy(() -> service.hasRole(USER_ID, "SUPERUSER"))
                .isInstanceOf(InvalidStateException.class);
    }

    @Test
    void findUserIdsByRole_delegatesToPersistence() {
        when(rolePersistencePort.findByName(RoleName.ADMIN))
                .thenReturn(Optional.of(Role.builder().id(3).name(RoleName.ADMIN).build()));
        when(userRolePersistencePort.findUserIdsByRoleId(3)).thenReturn(List.of(1L, 2L));

        assertThat(service.findUserIdsByRole(RoleName.ADMIN)).containsExactly(1L, 2L);
    }
}
