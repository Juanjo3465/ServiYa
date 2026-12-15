package com.parosurvivors.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.parosurvivors.gateway.edge.ClientIpResolver;
import com.parosurvivors.gateway.error.GatewayErrorWriter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Techo global (T3.9) + throttling integrado: deja pasar si hay cuota, FRENA si el balde va bajo, corta con
 * 429 + Retry-After si está vacío, descarta si la cola de frenado está llena, y no toca lo no-API.
 */
@ExtendWith(MockitoExtension.class)
class GlobalRateLimitWebFilterTest {

    @Mock private ReactiveRedisRateLimiter rateLimiter;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private GlobalRateLimitWebFilter filter() {
        return filter(throttle(Duration.ofMillis(100), 10));
    }

    private GlobalRateLimitWebFilter filter(AdaptiveThrottle throttle) {
        return new GlobalRateLimitWebFilter(rateLimiter, new GatewayErrorWriter(new ObjectMapper(), meters),
                throttle, new ClientIpResolver(List.of("127.0.0.0/8", "10.0.0.0/8")));
    }

    private AdaptiveThrottle throttle(Duration maxDelay, int maxConcurrentDelayed) {
        GatewayRateLimitProperties properties = new GatewayRateLimitProperties();
        properties.getThrottle().setMaxDelay(maxDelay);
        properties.getThrottle().setSoftLimitRatio(0.25);
        properties.getThrottle().setMaxConcurrentDelayed(maxConcurrentDelayed);
        return new AdaptiveThrottle(properties, meters);
    }

    private static WebFilterChain recording(AtomicBoolean chained) {
        return e -> {
            chained.set(true);
            return Mono.empty();
        };
    }

    @Test
    void allowsRequest_whenWithinQuota_withoutDelay_andQuotaHeaders() {
        when(rateLimiter.tryConsume(anyString(), anyString()))
                .thenReturn(Mono.just(RateLimitDecision.allow(150, 200)));
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/services"));
        AtomicBoolean chained = new AtomicBoolean(false);

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isTrue();
        assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        HttpHeaders headers = exchange.getResponse().getHeaders();
        assertThat(headers.getFirst("RateLimit-Limit")).isEqualTo("200");
        assertThat(headers.getFirst("RateLimit-Remaining")).isEqualTo("150");
        assertThat(headers.getFirst("X-Throttle-Delay-Ms")).isNull(); // 150/200 > 25 %: sin freno
    }

    @Test
    void throttles_whenBucketBelowSoftLimit_thenLetsThrough() {
        // soft = 200 × 0.25 = 50; quedan 10 ⇒ presión 0.8 ⇒ 80 ms de un máximo de 100 ms.
        when(rateLimiter.tryConsume(anyString(), anyString()))
                .thenReturn(Mono.just(RateLimitDecision.allow(10, 200)));
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/services"));
        AtomicBoolean chained = new AtomicBoolean(false);

        long start = System.nanoTime();
        filter().filter(exchange, recording(chained)).block();
        long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

        assertThat(chained).isTrue(); // frenada, NO rechazada
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Throttle-Delay-Ms")).isEqualTo("80");
        assertThat(elapsedMs).isGreaterThanOrEqualTo(75);
        assertThat(meters.counter(AdaptiveThrottle.METRIC, "result", "delayed").count()).isEqualTo(1.0);
    }

    @Test
    void sheds_with429_whenTooManyRequestsAreAlreadyDelayed() {
        when(rateLimiter.tryConsume(anyString(), anyString()))
                .thenReturn(Mono.just(RateLimitDecision.allow(1, 200)));
        AdaptiveThrottle full = throttle(Duration.ofMillis(100), 0); // cola de frenado sin hueco
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/services"));
        AtomicBoolean chained = new AtomicBoolean(false);

        filter(full).filter(exchange, recording(chained)).block();

        assertThat(chained).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(meters.counter(AdaptiveThrottle.METRIC, "result", "shed").count()).isEqualTo(1.0);
    }

    @Test
    void rejectsWith429_andRetryAfter_whenQuotaExceeded() {
        when(rateLimiter.tryConsume(anyString(), anyString()))
                .thenReturn(Mono.just(RateLimitDecision.rejected(7, 200)));
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/services"));
        AtomicBoolean chained = new AtomicBoolean(false);

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isFalse(); // cortado antes de enrutar
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("7");
        assertThat(exchange.getResponse().getHeaders().getFirst("RateLimit-Remaining")).isEqualTo("0");
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"code\":\"RATE_LIMITED\"");
    }

    @Test
    void skipsNonApiPaths() {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(MockServerHttpRequest.get("/gateway-actuator/health"));
        AtomicBoolean chained = new AtomicBoolean(false);

        filter().filter(exchange, recording(chained)).block();

        assertThat(chained).isTrue();
        verifyNoInteractions(rateLimiter);
    }

    @Test
    void anonymousRequest_usesIpSubject() {
        when(rateLimiter.tryConsume(anyString(), anyString())).thenReturn(Mono.just(RateLimitDecision.allow()));
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/services"));

        filter().filter(exchange, e -> Mono.empty()).block();

        // Sin contexto de seguridad ⇒ sujeto por IP (no por usuario).
        verify(rateLimiter).tryConsume(eq("ip"), anyString());
    }

    @Test
    void anonymousBehindNginx_usesRealClientIp_notTheProxyIp() {
        when(rateLimiter.tryConsume(anyString(), anyString())).thenReturn(Mono.just(RateLimitDecision.allow()));
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/services")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 40000)) // nginx (proxy de confianza)
                .header("X-Real-IP", "203.0.113.9"));

        filter().filter(exchange, e -> Mono.empty()).block();

        verify(rateLimiter).tryConsume("ip", "203.0.113.9");
    }
}
