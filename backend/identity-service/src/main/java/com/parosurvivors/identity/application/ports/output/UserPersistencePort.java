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
    void update(User user);
    List<RoleName> findRolesByUserId(Long userId);
}
