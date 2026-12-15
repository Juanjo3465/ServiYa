package com.parosurvivors.serviya.users.infrastructure.security;

import com.parosurvivors.serviya.shared.audit.SecurityAuditContext;
import com.parosurvivors.serviya.users.application.dto.result.IssuedToken;
import com.parosurvivors.serviya.users.application.ports.output.TokenProviderPort;
import com.parosurvivors.serviya.users.domain.RoleName;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Adaptador de salida de transición (Fase 8A): delega la emisión de access tokens ES256 a
 * {@code identity-service} ({@code POST /internal/tokens/issue}), con timeouts explícitos (2s/5s, S2-06),
 * {@code X-Internal-Secret} (S2-04) y propagación de {@code X-Request-Id}.
 */
@Component
public class IdentityTokenClient implements TokenProviderPort {

    private final RestClient restClient;
    private final String internalSecret;

    public IdentityTokenClient(
            @Value("${serviya.identity.uri:http://identity-service:8083}") String identityUri,
            @Value("${serviya.internal.secret:}") String internalSecret,
            @Value("${serviya.internal.connect-timeout:2s}") Duration connectTimeout,
            @Value("${serviya.internal.read-timeout:5s}") Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) connectTimeout.toMillis());
        factory.setReadTimeout((int) readTimeout.toMillis());
        this.restClient = RestClient.builder()
                .baseUrl(identityUri)
                .requestFactory(factory)
                .build();
        this.internalSecret = internalSecret;
    }

    private record IssueTokenRequest(Long userId, List<RoleName> roles, boolean emailVerified) {
    }

    private record IssueTokenResponse(String token, LocalDateTime expiresAt) {
    }

    @Override
    public IssuedToken issue(Long userId, List<RoleName> roles, boolean emailVerified) {
        RestClient.RequestBodySpec req = restClient.post()
                .uri("/internal/tokens/issue")
                .header("X-Internal-Secret", internalSecret)
                .contentType(MediaType.APPLICATION_JSON);
        String corrId = SecurityAuditContext.correlationId();
        if (corrId != null && !corrId.isBlank()) {
            req.header("X-Request-Id", corrId);
        }
        IssueTokenResponse response = req
                .body(new IssueTokenRequest(userId, roles, emailVerified))
                .retrieve()
                .body(IssueTokenResponse.class);
        if (response == null || response.token() == null) {
            throw new IllegalStateException("identity-service no devolvió token");
        }
        return new IssuedToken(response.token(), response.expiresAt());
    }
}
