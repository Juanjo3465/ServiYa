package com.parosurvivors.identity.infrastructure.repositories;

import com.parosurvivors.identity.infrastructure.entities.UserRoleEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRoleRepository extends JpaRepository<UserRoleEntity, Long> {
    List<UserRoleEntity> findByUserId(Long userId);
}
