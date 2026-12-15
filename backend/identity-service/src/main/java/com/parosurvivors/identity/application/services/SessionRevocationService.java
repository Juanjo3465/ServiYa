package com.parosurvivors.identity.application.services;

import com.parosurvivors.identity.application.ports.input.SessionRevocationServicePort;
import com.parosurvivors.identity.application.ports.output.RefreshTokenPort;
import com.parosurvivors.identity.application.ports.output.TokenRevocationPort;
import java.time.Instant;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Revocación total de sesión: (1) revoca todas las familias de refresh en BD (garantía durable),
 * (2) escribe {@code min_iat} en {@code redis-coord} (mejor esfuerzo).
 */
@Component
@RequiredArgsConstructor
public class SessionRevocationService implements SessionRevocationServicePort {

    private final RefreshTokenPort refreshTokenPort;
    private final TokenRevocationPort tokenRevocationPort;

    @Override
    @Transactional
    public void revokeAllSessions(Long userId) {
        refreshTokenPort.revokeAllForUser(userId, LocalDateTime.now());
        tokenRevocationPort.revokeAllIssuedBefore(userId, Instant.now().plusSeconds(1));
    }
}
