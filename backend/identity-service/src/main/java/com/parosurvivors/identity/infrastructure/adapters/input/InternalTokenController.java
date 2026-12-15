package com.parosurvivors.identity.infrastructure.adapters.input;

import com.parosurvivors.identity.application.dto.result.IssuedToken;
import com.parosurvivors.identity.application.ports.input.SessionRevocationServicePort;
import com.parosurvivors.identity.application.ports.output.TokenProviderPort;
import com.parosurvivors.identity.domain.RoleName;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints internos (solo red privada; el gateway bloquea {@code /internal/**} con {@code denyAll()}).
 * Permiten que el monolito durante Fase 8A Slice 2→3 solicite la emisión de un access token ES256 (p. ej.
 * tras {@code acquireRole}) o revoque todas las sesiones de un usuario SIN poseer {@code JWT_PRIVATE_KEY}.
 */
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class InternalTokenController {

    private final TokenProviderPort tokenProvider;
    private final SessionRevocationServicePort sessionRevocationService;

    public record IssueTokenRequest(Long userId, List<RoleName> roles, boolean emailVerified) {
    }

    public record IssueTokenResponse(String token, LocalDateTime expiresAt) {
    }

    @PostMapping("/tokens/issue")
    public ResponseEntity<IssueTokenResponse> issueToken(@RequestBody IssueTokenRequest request) {
        IssuedToken issued = tokenProvider.issue(request.userId(), request.roles(), request.emailVerified());
        return ResponseEntity.ok(new IssueTokenResponse(issued.token(), issued.expiresAt()));
    }

    @PostMapping("/sessions/revoke/{userId}")
    public ResponseEntity<Void> revokeAllSessions(@PathVariable Long userId) {
        sessionRevocationService.revokeAllSessions(userId);
        return ResponseEntity.noContent().build();
    }
}
