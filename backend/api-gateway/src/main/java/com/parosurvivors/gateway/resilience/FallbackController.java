package com.parosurvivors.gateway.resilience;

import com.parosurvivors.gateway.error.GatewayErrorCode;
import com.parosurvivors.gateway.error.GatewayErrorWriter;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Degradación controlada (táctica de disponibilidad "Graceful degradation" + "Circuit Breaker"): destino del
 * {@code fallbackUri: forward:/__fallback/<servicio>} de cada ruta. Cuando un servicio de detrás está caído,
 * lento (time limiter) o su breaker está ABIERTO, el cliente recibe AL MOMENTO un 503 con el cuerpo uniforme
 * 4.4 ({@code SERVICE_UNAVAILABLE}) y {@code Retry-After}, en vez de colgarse 30 s o recibir un 500/504 crudo.
 * El fallo queda aislado a ese servicio: si cae notifications-service, el monolito y el chat siguen sirviendo.
 *
 * <p>Solo se llega por {@code forward:} interno (no pasa otra vez por los WebFilters); el acceso directo desde
 * fuera está denegado en {@code GatewaySecurityConfig}.</p>
 */
@RestController
public class FallbackController {

    private static final Logger log = LoggerFactory.getLogger(FallbackController.class);
    public static final String PREFIX = "/__fallback";
    static final String METRIC = "gateway.fallback";

    private final GatewayErrorWriter errorWriter;
    private final MeterRegistry meters;
    private final Duration retryAfter;

    public FallbackController(GatewayErrorWriter errorWriter, MeterRegistry meters,
                              @Value("${serviya.resilience.fallback-retry-after:10s}") Duration retryAfter) {
        this.errorWriter = errorWriter;
        this.meters = meters;
        this.retryAfter = retryAfter;
    }

    @RequestMapping(PREFIX + "/{service}")
    public Mono<Void> fallback(@PathVariable String service, ServerWebExchange exchange) {
        Throwable cause = exchange.getAttribute(ServerWebExchangeUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR);
        String reason = classify(cause);
        meters.counter(METRIC, "service", service, "cause", reason).increment();
        log.warn("Fallback {} → 503 (causa: {}{})", service, reason,
                cause == null ? "" : ", " + cause.getClass().getSimpleName() + ": " + cause.getMessage());

        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter.toSeconds()));
        return errorWriter.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, GatewayErrorCode.SERVICE_UNAVAILABLE,
                "El servicio no está disponible en este momento; reinténtalo en unos segundos.", null);
    }

    static String classify(Throwable cause) {
        if (cause == null) {
            return "unknown";
        }
        if (cause instanceof CallNotPermittedException) {
            return "breaker-open";
        }
        if (cause instanceof TimeoutException
                || cause instanceof org.springframework.cloud.gateway.support.TimeoutException) {
            return "timeout";
        }
        return "error";
    }
}
