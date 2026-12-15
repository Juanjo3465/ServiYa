package com.parosurvivors.serviya.users.application.services;

import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;
import com.parosurvivors.serviya.shared.exceptions.ResourceNotFoundException;
import com.parosurvivors.serviya.users.application.ports.input.UserRoleServicePort;
import com.parosurvivors.serviya.users.application.ports.output.RolePersistencePort;
import com.parosurvivors.serviya.users.application.ports.output.UserRolePersistencePort;
import com.parosurvivors.serviya.users.domain.Role;
import com.parosurvivors.serviya.users.domain.RoleName;
import com.parosurvivors.serviya.users.domain.UserRoleAssignment;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Lecturas de roles de usuario sobre la tabla puente {@code user_roles} (Fase 8A — Estrategia B).
 * Las escrituras de roles y la revocación de sesiones ({@code min_iat}) viven en {@code identity-service}.
 */
@Component
@RequiredArgsConstructor
public class UserRoleService implements UserRoleServicePort {

    private final UserRolePersistencePort userRolePersistencePort;
    private final RolePersistencePort rolePersistencePort;

    @Override
    public List<Role> getUserRoles(Long userId) {
        return userRolePersistencePort.findRoleIdsByUserId(userId).stream()
                .map(roleId -> rolePersistencePort.findById(roleId)
                        .orElseThrow(() -> new ResourceNotFoundException("Role not found with id: " + roleId)))
                .toList();
    }

    @Override
    public boolean hasRole(Long userId, String roleName) {
        RoleName target = parseRole(roleName);
        return getUserRoles(userId).stream().anyMatch(role -> role.getName() == target);
    }

    @Override
    public List<UserRoleAssignment> getUserRoleAssignments(Long userId) {
        return userRolePersistencePort.findAssignmentsByUserId(userId).stream()
                .map(assignment -> {
                    Role role = rolePersistencePort.findById(assignment.roleId())
                            .orElseThrow(() -> new ResourceNotFoundException(
                                    "Role not found with id: " + assignment.roleId()));
                    return new UserRoleAssignment(role.getId(), role.getName(), assignment.assignedAt());
                })
                .toList();
    }

    @Override
    public List<Long> findUserIdsByRole(RoleName roleName) {
        Role role = rolePersistencePort.findByName(roleName)
                .orElseThrow(() -> new ResourceNotFoundException("Role not found: " + roleName));
        return userRolePersistencePort.findUserIdsByRoleId(role.getId());
    }

    private RoleName parseRole(String roleName) {
        try {
            return RoleName.valueOf(roleName == null ? "" : roleName.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new InvalidStateException("Invalid role: " + roleName);
        }
    }
}
