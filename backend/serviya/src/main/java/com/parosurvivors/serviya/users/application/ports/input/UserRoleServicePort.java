package com.parosurvivors.serviya.users.application.ports.input;

import com.parosurvivors.serviya.users.domain.Role;
import com.parosurvivors.serviya.users.domain.RoleName;
import com.parosurvivors.serviya.users.domain.UserRoleAssignment;
import java.util.List;

/**
 * Puerto de consulta de roles de usuario (Estrategia B — Fase 8A Slice 3/4).
 * Las mutaciones de roles (assign/revoke/acquire) viven exclusivamente en {@code identity-service}
 * a través de {@code UserCommandApi}.
 */
public interface UserRoleServicePort {

    List<Role> getUserRoles(Long userId);

    boolean hasRole(Long userId, String roleName);

    /** RF-067: roles del usuario con la fecha en que se concedió cada uno. */
    List<UserRoleAssignment> getUserRoleAssignments(Long userId);

    /**
     * Ids de los usuarios que tienen un rol dado. Lo usa el módulo de reportes para notificar a la
     * cola de administradores (RF-073) sin acoplarse a la persistencia de usuarios.
     */
    List<Long> findUserIdsByRole(RoleName roleName);
}
