package com.parosurvivors.identity.infrastructure.adapters.input;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.parosurvivors.identity.infrastructure.security.JwtKeys;
import com.parosurvivors.identity.infrastructure.security.JwtTestSupport;
import com.parosurvivors.identity.infrastructure.security.SecurityConfig;
import com.parosurvivors.identity.shared.exception.handlers.RestAccessErrorHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifica la configuración HTTP/Security del Slice 1 en {@code identity-service}:
 * {@code GET /.well-known/jwks.json} es público y devuelve la clave pública ES256 sin {@code d},
 * mientras que cualquier ruta no declarada pública responde 401 con cuerpo contrato 4.4 ({@code TOKEN_MISSING}).
 */
@WebMvcTest(JwksController.class)
@Import({SecurityConfig.class, RestAccessErrorHandler.class, JwksSecurityWebMvcTest.TestJwtConfig.class})
class JwksSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @TestConfiguration
    static class TestJwtConfig {
        @Bean
        JwtKeys jwtKeys() {
            return new JwtKeys(JwtTestSupport.properties());
        }
    }

    @Test
    void jwksEndpointIsPublicAndExposesEs256PublicKey() throws Exception {
        mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("max-age=300")))
                .andExpect(jsonPath("$.keys[0].kty").value("EC"))
                .andExpect(jsonPath("$.keys[0].crv").value("P-256"))
                .andExpect(jsonPath("$.keys[0].alg").value("ES256"))
                .andExpect(jsonPath("$.keys[0].use").value("sig"))
                .andExpect(jsonPath("$.keys[0].kid").value(JwtTestSupport.KEY_ID))
                .andExpect(jsonPath("$.keys[0].x").isNotEmpty())
                .andExpect(jsonPath("$.keys[0].y").isNotEmpty())
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    }

    @Test
    void nonPublicEndpointReturns401WithContract44Body() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users").header("X-Request-Id", "req-sec-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("TOKEN_MISSING"))
                .andExpect(jsonPath("$.correlationId").value("req-sec-1"));
    }
}
