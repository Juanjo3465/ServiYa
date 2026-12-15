package com.parosurvivors.identity.application.ports.output;

import java.time.Instant;

public interface TokenRevocationPort {
    void revokeAllIssuedBefore(Long userId, Instant cutoff);
}
