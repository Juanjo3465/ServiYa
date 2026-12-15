package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.infrastructure.entities.ConsentEntity;
import com.parosurvivors.identity.infrastructure.entities.RoleEntity;
import com.parosurvivors.identity.infrastructure.entities.UserEntity;
import com.parosurvivors.identity.infrastructure.entities.UserRoleEntity;
import com.parosurvivors.identity.infrastructure.repositories.ConsentRepository;
import com.parosurvivors.identity.infrastructure.repositories.RoleRepository;
import com.parosurvivors.identity.infrastructure.repositories.UserRepository;
import com.parosurvivors.identity.infrastructure.repositories.UserRoleRepository;
import com.parosurvivors.identity.shared.exceptions.InvalidStateException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class UserPersistenceAdapter implements UserPersistencePort {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserRoleRepository userRoleRepository;
    private final ConsentRepository consentRepository;

    @Override
    public Optional<User> findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findByEmailIgnoreCase(email.trim()).map(this::toDomainWithRoles);
    }

    @Override
    public Optional<User> findById(Long userId) {
        return userRepository.findById(userId).map(this::toDomainWithRoles);
    }

    @Override
    public boolean existsByEmail(String email) {
        return email != null && userRepository.existsByEmailIgnoreCase(email.trim());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public User createUser(String email, String encodedPassword, RoleName roleName, boolean acceptedTerms) {
        RoleEntity role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new InvalidStateException("Role not found: " + roleName));

        LocalDateTime now = LocalDateTime.now();
        UserEntity entity = new UserEntity();
        entity.setEmail(email);
        entity.setPasswordHash(encodedPassword);
        entity.setBanned(false);
        entity.setEmailVerified(false);
        entity.setCreatedAt(now);
        UserEntity saved = userRepository.save(entity);

        UserRoleEntity userRole = new UserRoleEntity();
        userRole.setUserId(saved.getId());
        userRole.setRoleId(role.getId());
        userRole.setAssignedAt(now);
        userRoleRepository.save(userRole);

        ConsentEntity consent = new ConsentEntity();
        consent.setUserId(saved.getId());
        consent.setAccepted(acceptedTerms);
        consent.setConsentedAt(now);
        consentRepository.save(consent);

        return User.builder()
                .id(saved.getId())
                .version(saved.getVersion())
                .email(saved.getEmail())
                .passwordHash(saved.getPasswordHash())
                .banned(Boolean.TRUE.equals(saved.getBanned()))
                .emailVerified(Boolean.TRUE.equals(saved.getEmailVerified()))
                .deletedAt(saved.getDeletedAt())
                .createdAt(saved.getCreatedAt())
                .roles(List.of(roleName))
                .build();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deleteUserCompensation(Long userId) {
        consentRepository.deleteByUserId(userId);
        userRoleRepository.deleteByUserId(userId);
        userRepository.deleteById(userId);
    }

    @Override
    public void update(User user) {
        UserEntity entity = userRepository.findById(user.getId())
                .orElseThrow(() -> new InvalidStateException("User not found: " + user.getId()));
        entity.setEmail(user.getEmail());
        entity.setPasswordHash(user.getPasswordHash());
        entity.setBanned(user.isBanned());
        entity.setEmailVerified(user.isEmailVerified());
        entity.setDeletedAt(user.getDeletedAt());
        userRepository.save(entity);
    }

    @Override
    public List<RoleName> findRolesByUserId(Long userId) {
        List<UserRoleEntity> assignments = userRoleRepository.findByUserId(userId);
        if (assignments.isEmpty()) {
            return List.of();
        }
        Map<Integer, RoleName> roleById = roleRepository.findAll().stream()
                .collect(Collectors.toMap(RoleEntity::getId, RoleEntity::getName));
        return assignments.stream()
                .map(a -> roleById.get(a.getRoleId()))
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    @Override
    public List<Long> findUserIdsByRole(RoleName roleName) {
        return roleRepository.findByName(roleName)
                .map(role -> userRoleRepository.findByRoleId(role.getId()).stream()
                        .map(UserRoleEntity::getUserId)
                        .toList())
                .orElse(List.of());
    }

    @Override
    public boolean hasRole(Long userId, RoleName roleName) {
        return roleRepository.findByName(roleName)
                .map(role -> userRoleRepository.existsByUserIdAndRoleId(userId, role.getId()))
                .orElse(false);
    }

    @Override
    public void assignRole(Long userId, RoleName roleName) {
        RoleEntity role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new com.parosurvivors.identity.shared.exceptions.ResourceNotFoundException(
                        "Role not found: " + roleName));
        if (userRoleRepository.existsByUserIdAndRoleId(userId, role.getId())) {
            throw new InvalidStateException("User " + userId + " already has role: " + roleName);
        }
        UserRoleEntity entity = new UserRoleEntity();
        entity.setUserId(userId);
        entity.setRoleId(role.getId());
        entity.setAssignedAt(LocalDateTime.now());
        userRoleRepository.save(entity);
    }

    @Override
    public void revokeRole(Long userId, RoleName roleName) {
        RoleEntity role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new com.parosurvivors.identity.shared.exceptions.ResourceNotFoundException(
                        "Role not found: " + roleName));
        if (!userRoleRepository.existsByUserIdAndRoleId(userId, role.getId())) {
            throw new InvalidStateException("User " + userId + " does not have role: " + roleName);
        }
        userRoleRepository.deleteByUserIdAndRoleId(userId, role.getId());
    }

    @Override
    public Optional<RoleName> findRoleNameById(Integer roleId) {
        return roleRepository.findById(roleId).map(RoleEntity::getName);
    }

    @Override
    public void removeRoleById(Long userId, Integer roleId) {
        userRoleRepository.deleteByUserIdAndRoleId(userId, roleId);
    }

    private User toDomainWithRoles(UserEntity entity) {
        return User.builder()
                .id(entity.getId())
                .version(entity.getVersion())
                .email(entity.getEmail())
                .passwordHash(entity.getPasswordHash())
                .banned(Boolean.TRUE.equals(entity.getBanned()))
                .emailVerified(Boolean.TRUE.equals(entity.getEmailVerified()))
                .deletedAt(entity.getDeletedAt())
                .createdAt(entity.getCreatedAt())
                .roles(findRolesByUserId(entity.getId()))
                .build();
    }
}
