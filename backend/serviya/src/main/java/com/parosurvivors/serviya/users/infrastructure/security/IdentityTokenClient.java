package com.parosurvivors.serviya.users.infrastructure.security;

import com.parosurvivors.serviya.users.application.dto.result.IssuedToken;
import com.parosurvivors.serviya.users.application.ports.output.TokenProviderPort;
import com.parosurvivors.serviya.users.domain.RoleName;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Adaptador de salida de transición (Fase 8A Slice 2 → Slice 3): delega la emisión de access tokens ES256
 * (usada únicamente por {@code AccountController.acquireRole} hasta Slice 3) al endpoint interno de
 * {@code identity-service} ({@code POST /internal/tokens/issue}), permitiendo retirar {@code JWT_PRIVATE_KEY}
 * y {@code JwtService} del monolito desde Slice 2 (guardrail I8A-08).
 */
@Component
public class IdentityTokenClient implements TokenProviderPort {

    private final RestClient restClient;

    public IdentityTokenClient(@Value("${serviya.identity.uri:http://identity-service:8083}") String identityUri) {
        this.restClient = RestClient.builder().baseUrl(identityUri).build();
    }

    private record IssueTokenRequest(Long userId, List<RoleName> roles, boolean emailVerified) {
    }

    private record IssueTokenResponse(String token, LocalDateTime expiresAt) {
    }

    @Override
    public IssuedToken issue(Long userId, List<RoleName> roles, boolean emailVerified) {
        IssueTokenResponse response = restClient.post()
                .uri("/internal/tokens/issue")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IssueTokenRequest(userId, roles, emailVerified))
                .retrieve()
                .body(IssueTokenResponse.class);
        if (response == null || response.token() == null) {
            throw new IllegalStateException("identity-service no devolvió token");
        }
        return new IssuedToken(response.token(), response.expiresAt());
    }
}
