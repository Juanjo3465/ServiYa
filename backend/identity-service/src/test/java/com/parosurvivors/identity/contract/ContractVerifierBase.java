package com.parosurvivors.identity.contract;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.parosurvivors.identity.application.dto.result.AuthResult;
import com.parosurvivors.identity.application.ports.input.SessionRevocationServicePort;
import com.parosurvivors.identity.application.ports.input.TokenSessionServicePort;
import com.parosurvivors.identity.application.ports.input.UserAuthenticationServicePort;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.infrastructure.adapters.input.AuthController;
import com.parosurvivors.identity.infrastructure.adapters.input.JwksController;
import com.parosurvivors.identity.infrastructure.security.JwtKeys;
import com.parosurvivors.identity.infrastructure.security.JwtTestSupport;
import com.parosurvivors.identity.shared.audit.SecurityAuditServicePort;
import com.parosurvivors.identity.shared.ratelimit.RateLimiter;
import io.restassured.module.mockmvc.RestAssuredMockMvc;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;

/**
 * Clase base de los contract tests de Spring Cloud Contract en {@code identity-service}
 * (Fase 8A — Slices 1 y 2: JWKS + borde de login).
 */
public abstract class ContractVerifierBase {

    private static final String SAMPLE_JWT =
            "eyJhbGciOiJFUzI1NiIsImtpZCI6InRlc3Qta2V5LTEiLCJ0eXAiOiJhdCtqd3QifQ"
            + ".eyJzdWIiOiIxIiwiaXNzIjoiaHR0cHM6Ly9hdXRoLnNlcnZpeWEubG9jYWwiLCJhdWQiOiJtYXJrZXRwbGFjZS1hcGkifQ"
            + ".MEUCIQDexampleContractShapeSignatureValueAAAAAAAAAAAAAAAAAAAAAA";

    @BeforeEach
    void setup() {
        JwksController jwksController = new JwksController(new JwtKeys(JwtTestSupport.properties()));

        UserAuthenticationServicePort authService = mock(UserAuthenticationServicePort.class);
        when(authService.login(any())).thenReturn(new AuthResult(
                SAMPLE_JWT,
                1L,
                List.of(RoleName.CLIENT),
                LocalDateTime.now().plusMinutes(15),
                "refresh-token-raw-value-for-contract",
                LocalDateTime.now().plusDays(30)));

        AuthController authController = new AuthController(
                authService,
                mock(TokenSessionServicePort.class),
                mock(SessionRevocationServicePort.class),
                mock(SecurityAuditServicePort.class),
                mock(RateLimiter.class),
                JwtTestSupport.properties());

        RestAssuredMockMvc.standaloneSetup(jwksController, authController);
    }
}
