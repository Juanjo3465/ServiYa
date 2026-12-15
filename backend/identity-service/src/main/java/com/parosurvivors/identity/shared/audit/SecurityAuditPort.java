package com.parosurvivors.identity.shared.audit;

public interface SecurityAuditPort {
    void record(SecurityAuditEntry entry);
}
