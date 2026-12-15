package com.parosurvivors.serviya.users.application.api;

import com.parosurvivors.serviya.shared.contract.PageResult;
import com.parosurvivors.serviya.shared.exceptions.ResourceNotFoundException;
import com.parosurvivors.serviya.users.api.UserQueryApi;
import com.parosurvivors.serviya.users.api.dto.RoleSnapshot;
import com.parosurvivors.serviya.users.api.dto.UserRoleAssignmentSnapshot;
import com.parosurvivors.serviya.users.api.dto.UserSearchCriteria;
import com.parosurvivors.serviya.users.api.dto.UserSnapshot;
import com.parosurvivors.serviya.users.api.dto.UserSummary;
import com.parosurvivors.serviya.users.application.dto.item.UserSummaryItem;
import com.parosurvivors.serviya.users.application.dto.query.SearchUsersQuery;
import com.parosurvivors.serviya.users.application.ports.input.RoleServicePort;
import com.parosurvivors.serviya.users.application.ports.input.UserQueryServicePort;
import com.parosurvivors.serviya.users.application.ports.input.UserRoleServicePort;
import com.parosurvivors.serviya.users.domain.Role;
import com.parosurvivors.serviya.users.domain.RoleName;
import com.parosurvivors.serviya.users.domain.User;
import com.parosurvivors.serviya.users.domain.UserRoleAssignment;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * Implementación de {@link UserQueryApi} (Fase 8A Slice 3, Estrategia B: lecturas locales por BD compartida).
 * Las escrituras ({@code UserCommandApi}) viven ahora en {@code IdentityUserCommandClient} → {@code identity-service}.
 */
@Component
@RequiredArgsConstructor
public class UserApiFacade implements UserQueryApi {

    private final UserQueryServicePort userQueryServicePort;
    private final UserRoleServicePort userRoleServicePort;
    private final RoleServicePort roleServicePort;

    // ---------------------------------------------------------------------
    // UserQueryApi
    // ---------------------------------------------------------------------

    @Override
    public Optional<UserSnapshot> findById(Long userId) {
        try {
            return Optional.of(toSnapshot(userQueryServicePort.getUserById(userId)));
        } catch (ResourceNotFoundException ex) {
            return Optional.empty();
        }
    }

    @Override
    public PageResult<UserSummary> search(UserSearchCriteria criteria, int page, int size) {
        SearchUsersQuery query = new SearchUsersQuery(
                criteria == null ? null : criteria.email(),
                criteria == null ? null : criteria.fullName(),
                criteria == null ? null : criteria.role(),
                criteria == null ? null : criteria.banned(),
                criteria == null ? null : criteria.deleted());

        Page<UserSummaryItem> result = userQueryServicePort.searchUsers(query, PageRequest.of(page, size));
        return new PageResult<>(
                result.getContent().stream().map(this::toSummary).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    @Override
    public List<RoleSnapshot> getAllRoles() {
        return roleServicePort.getRoles().stream()
                .map(this::toRoleSnapshot)
                .toList();
    }

    @Override
    public List<RoleSnapshot> getRoles(Long userId) {
        return userRoleServicePort.getUserRoles(userId).stream()
                .map(this::toRoleSnapshot)
                .toList();
    }

    @Override
    public List<UserRoleAssignmentSnapshot> getRoleAssignments(Long userId) {
        return userRoleServicePort.getUserRoleAssignments(userId).stream()
                .map(this::toAssignmentSnapshot)
                .toList();
    }

    @Override
    public List<Long> findUserIdsByRole(String roleName) {
        return userRoleServicePort.findUserIdsByRole(toRoleName(roleName));
    }

    @Override
    public boolean hasRole(Long userId, String roleName) {
        return userRoleServicePort.hasRole(userId, roleName);
    }

    // (UserCommandApi delegado a IdentityUserCommandClient -> identity-service en Fase 8A Slice 3)

    // ---------------------------------------------------------------------
    // Mapping
    // ---------------------------------------------------------------------

    private UserSnapshot toSnapshot(User user) {
        return new UserSnapshot(
                user.getId(),
                user.getEmail(),
                user.isBanned(),
                user.isDeleted(),
                user.getDeletedAt(),
                user.getCreatedAt(),
                toRoleNames(user));
    }

    private Set<String> toRoleNames(User user) {
        if (user.getRoles() == null || user.getRoles().isEmpty()) {
            return Set.of();
        }
        return user.getRoles().stream()
                .map(Enum::name)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private UserSummary toSummary(UserSummaryItem item) {
        return new UserSummary(
                item.id(),
                item.email(),
                Boolean.TRUE.equals(item.banned()),
                item.deletedAt(),
                item.createdAt());
    }

    private RoleSnapshot toRoleSnapshot(Role role) {
        return new RoleSnapshot(role.getId(), role.getName() == null ? null : role.getName().name());
    }

    private UserRoleAssignmentSnapshot toAssignmentSnapshot(UserRoleAssignment assignment) {
        return new UserRoleAssignmentSnapshot(
                assignment.roleId(),
                assignment.name() == null ? null : assignment.name().name(),
                assignment.assignedAt());
    }

    private RoleName toRoleName(String roleName) {
        if (roleName == null) {
            throw new IllegalArgumentException("roleName is required");
        }
        try {
            return RoleName.valueOf(roleName);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unknown role: " + roleName, ex);
        }
    }
}
