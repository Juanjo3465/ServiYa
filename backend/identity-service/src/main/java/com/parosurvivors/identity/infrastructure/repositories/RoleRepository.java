package com.parosurvivors.identity.infrastructure.repositories;

import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.infrastructure.entities.RoleEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleRepository extends JpaRepository<RoleEntity, Integer> {
    Optional<RoleEntity> findByName(RoleName name);
}
