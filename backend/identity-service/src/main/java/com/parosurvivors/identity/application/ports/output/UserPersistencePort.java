package com.parosurvivors.identity.application.ports.output;

import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import java.util.List;
import java.util.Optional;

public interface UserPersistencePort {
    Optional<User> findByEmail(String email);
    Optional<User> findById(Long userId);
    boolean existsByEmail(String email);
    User createUser(String email, String encodedPassword, RoleName role, boolean acceptedTerms);
    /** Compensación S2-01: elimina un usuario recién creado si falla el onboarding remoto en el monolito. */
    void deleteUserCompensation(Long userId);
    void update(User user);
    List<RoleName> findRolesByUserId(Long userId);
    List<Long> findUserIdsByRole(RoleName roleName);
    boolean hasRole(Long userId, RoleName roleName);
    void assignRole(Long userId, RoleName roleName);
    void revokeRole(Long userId, RoleName roleName);
    Optional<RoleName> findRoleNameById(Integer roleId);
    void removeRoleById(Long userId, Integer roleId);
}
