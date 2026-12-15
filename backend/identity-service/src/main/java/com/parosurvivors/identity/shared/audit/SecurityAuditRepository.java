package com.parosurvivors.identity.shared.audit;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SecurityAuditRepository extends JpaRepository<SecurityAuditEntity, Long> {
}
