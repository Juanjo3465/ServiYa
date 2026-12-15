package com.parosurvivors.serviya.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * Red de seguridad de M1 (y M24.b): verifica que el DEFAULT es {@code authenticated()} y que solo lo
 * declarado público es alcanzable sin JWT. Antes, {@code anyRequest().permitAll()} dejaba abierto todo lo
 * no listado; esta prueba fallaría si alguien volviera a ese default o dejara público un endpoint sensible.
 *
 * <p>Las aserciones se centran en el gate de seguridad (401 antes de tocar el controlador), por lo que no
 * dependen de la BD. Para los endpoints públicos basta comprobar que NO devuelven 401/403 (la seguridad los
 * deja pasar; que luego el controlador responda 2xx/4xx/5xx es irrelevante para la autorización).</p>
 */
@SpringBootTest(properties = {
        "JWT_PRIVATE_KEY=MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgQ34gtsVTWWij47x09RZCxR7naS3dlGJMdrHr/lVITJ2hRANCAAQK/Q+kf2OU2hnY1hV7bJELtnwBx+D8LgVmFF81c1eAkY0vt/YVQ200C0aKy6Gpd9XnWVqPBerl7uRIUcm8EM0N",
        "JWT_PUBLIC_KEY=MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAECv0PpH9jlNoZ2NYVe2yRC7Z8Acfg/C4FZhRfNXNXgJGNL7f2FUNtNAtGisuhqXfV51lajwXq5e7kSFHJvBDNDQ==",
        "JWT_KEY_ID=test-key-1",
        "ENCRYPTION_KEY=serviya-test-pii-key-for-context-load-strong-32chars-min",
        "NOTIFICATIONS_PAYLOAD_KEY=serviya-test-payload-key-0123456789abcdef-strong",
        "INTERNAL_SERVICE_SECRET=test-internal-secret-32-chars-minimum",
        "serviya.notifications.outbox.relay-enabled=false",
        "serviya.events.outbox.relay-enabled=false",
        "serviya.chat.backfill.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:testdb;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        // Flyway (default ON desde M25) no corre sobre H2.
        "spring.flyway.enabled=false"
})
@AutoConfigureMockMvc
class SecurityAuthorizationTest {

    @Autowired private MockMvc mockMvc;

    /** La seguridad deja pasar (no corta con 401/403); lo que responda el controlador es indiferente aquí. */
    private static ResultMatcher notBlockedBySecurity() {
        return result -> assertThat(result.getResponse().getStatus())
                .as("la seguridad no debe cortar este endpoint")
                .isNotIn(401, 403);
    }

    // ---------------------------------------------------------------------
    // PROTEGIDOS: sin JWT -> 401 (el default pasó de permitAll a authenticated)
    // ---------------------------------------------------------------------

    @Test
    void anonymous_ownArea_isUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/users/me/addresses")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/offerers/me/availability")).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymous_stateChangingRequests_areUnauthorized() throws Exception {
        mockMvc.perform(post("/api/v1/service-requests")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/service-requests/1/accept")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/reschedule-proposals")).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymous_readingAServiceRequest_isUnauthorized() throws Exception {
        // antes caía en permitAll(); ahora exige sesión (defensa en profundidad: es un recurso privado)
        mockMvc.perform(get("/api/v1/service-requests/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymous_admin_isUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/admin/users")).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymous_clientReputation_isUnauthorized() throws Exception {
        // la reputación del cliente NO es pública (a diferencia de la del oferente/servicio)
        mockMvc.perform(get("/api/v1/clients/1/metrics")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/1/client-feedback")).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------------
    // PÚBLICOS: sin JWT -> NO 401/403 (catálogo/reputación; el JWKS vive en identity-service desde Fase 8A Slice 1)
    // ---------------------------------------------------------------------

    @Test
    void anonymous_publicCatalog_isAllowed() throws Exception {
        mockMvc.perform(get("/api/v1/services")).andExpect(notBlockedBySecurity());
        mockMvc.perform(get("/api/v1/services/search")).andExpect(notBlockedBySecurity());
        mockMvc.perform(get("/api/v1/categories")).andExpect(notBlockedBySecurity());
        mockMvc.perform(get("/api/v1/offerers/1")).andExpect(notBlockedBySecurity());
        mockMvc.perform(get("/api/v1/platform/stats")).andExpect(notBlockedBySecurity());
    }

    // ---------------------------------------------------------------------
    // CON JWT: el gate de seguridad deja pasar (no 401) — el rol lo aplica el gateway
    // ---------------------------------------------------------------------

    @Test
    void authenticated_ownArea_passesSecurityGate() throws Exception {
        // subject numérico para que CurrentUser.id() lo resuelva (lee jwt.getSubject() como Long);
        // así el 401 solo podría venir del gate de seguridad, no de la resolución de identidad.
        mockMvc.perform(get("/api/v1/users/me/addresses").with(jwt().jwt(j -> j.subject("1"))))
                .andExpect(notBlockedBySecurity());
    }
}
