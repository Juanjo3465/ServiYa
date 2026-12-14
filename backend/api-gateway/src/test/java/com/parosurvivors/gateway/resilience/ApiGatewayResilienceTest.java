package com.parosurvivors.gateway.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.parosurvivors.gateway.security.TestJwks;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Táctica de reliability del gateway, de extremo a extremo con backends reales (MockWebServer):
 * <ul>
 *   <li><b>Retry acotado</b>: un GET que pierde la conexión se reintenta y acaba en 200; un POST NO se reintenta;
 *       un 500 de negocio NO se reintenta.</li>
 *   <li><b>Time limiter</b>: un servicio colgado devuelve 503 {@code SERVICE_UNAVAILABLE} rápido, no a los 30 s.</li>
 *   <li><b>Circuit breaker</b>: un servicio caído abre su breaker y se corta al instante (fail fast) sin afectar a
 *       los demás servicios (aislamiento de fallos).</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "resilience4j.timelimiter.instances.chat-service.timeout-duration=700ms",
        "resilience4j.circuitbreaker.instances.notifications-service.minimum-number-of-calls=4",
        "resilience4j.circuitbreaker.instances.notifications-service.sliding-window-size=4",
        "resilience4j.circuitbreaker.instances.notifications-service.wait-duration-in-open-state=60s",
        "serviya.waf.auto-ban.enabled=false"})
class ApiGatewayResilienceTest {

    private static final String ISSUER = "https://auth.serviya.local";
    private static final String AUDIENCE = "marketplace-api";
    private static final TestJwks JWKS = new TestJwks();
    private static final String TOKEN = JWKS.validToken(ISSUER, AUDIENCE, "7", List.of("CLIENT"));

    private static final Map<String, AtomicInteger> HITS = new ConcurrentHashMap<>();
    private static final MockWebServer JWKS_SERVER = start(new Dispatcher() {
        @Override
        public MockResponse dispatch(RecordedRequest request) {
            return new MockResponse().setHeader(HttpHeaders.CONTENT_TYPE, "application/json").setBody(JWKS.jwksJson());
        }
    });
    /** chat-service simulado: cada ruta provoca un modo de fallo distinto. */
    private static final MockWebServer CHAT = start(new Dispatcher() {
        @Override
        public MockResponse dispatch(RecordedRequest request) {
            String path = request.getPath();
            int hit = HITS.computeIfAbsent(request.getMethod() + " " + path, k -> new AtomicInteger()).incrementAndGet();
            if (path.startsWith("/api/chat/v1/flaky") && (hit == 1 || request.getMethod().equals("POST"))) {
                return new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST); // conexión perdida sin respuesta
            }
            if (path.startsWith("/api/chat/v1/boom")) {
                return new MockResponse().setResponseCode(500).setBody("business error");
            }
            if (path.startsWith("/api/chat/v1/slow")) {
                return new MockResponse().setBody("too late").setHeadersDelay(3, TimeUnit.SECONDS);
            }
            return new MockResponse().setBody("chat ok");
        }
    });
    private static final MockWebServer MONOLITH = start(new Dispatcher() {
        @Override
        public MockResponse dispatch(RecordedRequest request) {
            return new MockResponse().setBody("monolith ok");
        }
    });
    /** Puerto sin nadie escuchando: notifications-service "caído" (connection refused). */
    private static final int DEAD_PORT = freePort();

    @Autowired private WebTestClient client;
    @Autowired private CircuitBreakerRegistry breakers;
    @Autowired private MeterRegistry meters;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("MONOLITH_URI", () -> MONOLITH.url("/").toString().replaceAll("/$", ""));
        registry.add("CHAT_SERVICE_URI", () -> CHAT.url("/").toString().replaceAll("/$", ""));
        registry.add("NOTIFICATIONS_SERVICE_URI", () -> "http://127.0.0.1:" + DEAD_PORT);
        registry.add("JWT_JWKS_URI", () -> JWKS_SERVER.url("/.well-known/jwks.json").toString());
        registry.add("JWT_ISSUER", () -> ISSUER);
        registry.add("JWT_AUDIENCE", () -> AUDIENCE);
    }

    @AfterAll
    static void stop() throws IOException {
        JWKS_SERVER.shutdown();
        CHAT.shutdown();
        MONOLITH.shutdown();
    }

    @Test
    void idempotentGet_isRetried_afterLostConnection() {
        client.get().uri("/api/chat/v1/flaky-get").headers(bearer()).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("chat ok");
        assertThat(HITS.get("GET /api/chat/v1/flaky-get")).hasValue(2); // 1 fallo + 1 reintento con éxito
    }

    @Test
    void post_isNeverRetried_andDegradesTo503() {
        client.post().uri("/api/chat/v1/flaky-post").headers(bearer()).exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(HITS.get("POST /api/chat/v1/flaky-post")).hasValue(1); // sin duplicar el efecto
    }

    @Test
    void businessError500_isPassedThrough_notRetried_notMaskedByFallback() {
        client.get().uri("/api/chat/v1/boom").headers(bearer()).exchange()
                .expectStatus().isEqualTo(500)
                .expectBody(String.class).isEqualTo("business error");
        assertThat(HITS.get("GET /api/chat/v1/boom")).hasValue(1);
    }

    @Test
    void hangingService_timesOut_with503_insteadOfWaiting30s() {
        long start = System.nanoTime();
        client.get().uri("/api/chat/v1/slow").headers(bearer()).exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().exists(HttpHeaders.RETRY_AFTER)
                .expectBody().jsonPath("$.code").isEqualTo("SERVICE_UNAVAILABLE")
                .jsonPath("$.correlationId").exists();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
        assertThat(meters.counter(FallbackController.METRIC, "service", "chat-service", "cause", "timeout").count())
                .isGreaterThanOrEqualTo(1.0);
    }

    @Test
    void deadService_opensItsBreaker_failsFast_andOtherServicesKeepWorking() {
        for (int i = 0; i < 4; i++) {
            client.get().uri("/api/v1/notifications").headers(bearer()).exchange()
                    .expectStatus().isEqualTo(503)
                    .expectBody().jsonPath("$.code").isEqualTo("SERVICE_UNAVAILABLE");
        }
        assertThat(breakers.circuitBreaker("notifications-service").getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        // Breaker abierto: ni se intenta la conexión (fail fast).
        client.get().uri("/api/v1/notifications").headers(bearer()).exchange().expectStatus().isEqualTo(503);
        assertThat(meters.counter(FallbackController.METRIC, "service", "notifications-service",
                "cause", "breaker-open").count()).isGreaterThanOrEqualTo(1.0);

        // Aislamiento: el monolito sigue sirviendo.
        client.get().uri("/api/v1/services").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("monolith ok");
    }

    @Test
    void fallbackEndpoint_isNotReachableFromOutside() {
        client.get().uri("/__fallback/monolith").headers(bearer()).exchange().expectStatus().isForbidden();
    }

    private static Consumer<HttpHeaders> bearer() {
        return headers -> headers.setBearerAuth(TOKEN);
    }

    private static MockWebServer start(Dispatcher dispatcher) {
        MockWebServer server = new MockWebServer();
        server.setDispatcher(dispatcher);
        try {
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
