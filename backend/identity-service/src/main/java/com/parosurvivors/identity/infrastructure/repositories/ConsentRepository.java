package com.parosurvivors.identity.infrastructure.repositories;

import com.parosurvivors.identity.infrastructure.entities.ConsentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsentRepository extends JpaRepository<ConsentEntity, Long> {
    void deleteByUserId(Long userId);
}
