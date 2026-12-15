package com.parosurvivors.identity.application.ports.input;

public interface SessionRevocationServicePort {
    void revokeAllSessions(Long userId);
}
