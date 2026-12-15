package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import com.parosurvivors.serviya.shared.idempotency.Idempotent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

/**
 * Integración MVC de la idempotencia (M31): dos POST con la misma {@code Idempotency-Key} ejecutan el negocio
 * UNA sola vez y la repetición devuelve la MISMA respuesta (status + body); claves distintas ejecutan de
 * nuevo; sin cabecera, siempre ejecuta. Usa H2 (la tabla idempotency_keys se crea con @Sql) + un controller
 * de prueba {@code @Idempotent} que cuenta ejecuciones reales.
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
        "spring.datasource.url=jdbc:h2:mem:idemtest;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.flyway.enabled=false"
})
@AutoConfigureMockMvc
@Sql(statements = "CREATE TABLE IF NOT EXISTS idempotency_keys ("
        + "id BIGINT AUTO_INCREMENT PRIMARY KEY, idem_key VARCHAR(255) NOT NULL, scope VARCHAR(255) NOT NULL, "
        + "user_id BIGINT NOT NULL, status VARCHAR(20) NOT NULL, response_status INT, "
        + "response_body VARCHAR(4000), response_content_type VARCHAR(150), response_headers VARCHAR(4000), "
        + "created_at TIMESTAMP NOT NULL, CONSTRAINT uq_idem UNIQUE (user_id, scope, idem_key))")
class IdempotencyMvcIT {

    static final AtomicInteger COUNTER = new AtomicInteger(0);

    @Autowired MockMvc mockMvc;

    @TestConfiguration
    static class TestControllerConfig {
        @Bean
        TestIdempotentController testIdempotentController() {
            return new TestIdempotentController();
        }
    }

    @RestController
    static class TestIdempotentController {
        @PostMapping("/api/v1/test-idempotent")
        @Idempotent
        ResponseEntity<String> run() {
            int n = COUNTER.incrementAndGet();
            // Location + cabecera de negocio X-* para comprobar que el replay las repite.
            return ResponseEntity.ok()
                    .header("Location", "/api/v1/test-idempotent/" + n)
                    .header("X-Custom", "v" + n)
                    .body("count=" + n);
        }
    }

    @Test
    void sameKeyRunsOnceAndReplays_differentKeyRunsAgain_noKeyAlwaysRuns() throws Exception {
        COUNTER.set(0);
        var user = jwt().jwt(j -> j.subject("1"));

        // 1ª vez con clave K: ejecuta (count=1); fija Location + X-Custom
        mockMvc.perform(post("/api/v1/test-idempotent").with(user).header("Idempotency-Key", "K"))
                .andExpect(status().isOk())
                .andExpect(content().string("count=1"))
                .andExpect(header().string("Location", "/api/v1/test-idempotent/1"))
                .andExpect(header().string("X-Custom", "v1"));

        // 2ª vez con la MISMA clave K: NO re-ejecuta, repite respuesta Y cabeceras guardadas (count=1, v1)
        mockMvc.perform(post("/api/v1/test-idempotent").with(user).header("Idempotency-Key", "K"))
                .andExpect(status().isOk())
                .andExpect(content().string("count=1"))
                .andExpect(header().string("Location", "/api/v1/test-idempotent/1"))
                .andExpect(header().string("X-Custom", "v1"));

        // clave distinta K2: ejecuta de nuevo (count=2) con sus propias cabeceras
        mockMvc.perform(post("/api/v1/test-idempotent").with(user).header("Idempotency-Key", "K2"))
                .andExpect(status().isOk())
                .andExpect(content().string("count=2"))
                .andExpect(header().string("Location", "/api/v1/test-idempotent/2"))
                .andExpect(header().string("X-Custom", "v2"));

        // sin cabecera: siempre ejecuta (count=3)
        mockMvc.perform(post("/api/v1/test-idempotent").with(user))
                .andExpect(status().isOk())
                .andExpect(content().string("count=3"));
    }
}
