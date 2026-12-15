package com.parosurvivors.identity.contract;

import com.parosurvivors.identity.infrastructure.adapters.input.JwksController;
import com.parosurvivors.identity.infrastructure.security.JwtKeys;
import com.parosurvivors.identity.infrastructure.security.JwtTestSupport;
import io.restassured.module.mockmvc.RestAssuredMockMvc;
import org.junit.jupiter.api.BeforeEach;

/**
 * Clase base de los contract tests de Spring Cloud Contract en {@code identity-service}
 * (Fase 8A — Slice 1). El plugin SCC genera un test por contrato en
 * {@code src/test/resources/contracts/} que verifica que {@code identity-service} (PRODUCTOR del JWKS)
 * honra la forma esperada por {@code api-gateway} y el resto de verificadores.
 */
public abstract class ContractVerifierBase {

    @BeforeEach
    void setup() {
        JwksController jwksController = new JwksController(new JwtKeys(JwtTestSupport.properties()));
        RestAssuredMockMvc.standaloneSetup(jwksController);
    }
}
