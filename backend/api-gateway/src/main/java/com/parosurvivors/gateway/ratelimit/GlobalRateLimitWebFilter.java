package com.parosurvivors.gateway.ratelimit;

import com.parosurvivors.gateway.edge.ClientIpResolver;
import com.parosurvivors.gateway.error.GatewayErrorCode;
import com.parosurvivors.gateway.error.GatewayErrorWriter;
import java.time.Duration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Techo global de rate limiting del gateway (T3.9): aplica la política {@code api-default} a todo
 * {@code /api/v1/**}, por usuario autenticado (sujeto {@code user:<sub>} del JWT ya validado) o por IP si es
 * anónimo. Al superar la cuota responde 429 con el cuerpo 4.4 ({@link GatewayErrorCode#RATE_LIMITED}) y la
 * cabecera {@code Retry-After}.
 *
 * <p><b>Throttling integrado</b> ({@link AdaptiveThrottle}): la misma llamada a Redis que decide el 429 devuelve
 * los tokens restantes; si el balde está por debajo del umbral blando, la petición se <b>retrasa</b> (sin
 * bloquear hilos: {@link Mono#delay}) en proporción a lo vacío que esté. Tres zonas sobre un único balde:
 * pasa → se frena → 429. Si ya hay demasiadas peticiones frenadas, se rechaza al momento (load shedding).
 * Cabeceras informativas: {@code RateLimit-Limit}, {@code RateLimit-Remaining} y, si hubo freno,
 * {@code X-Throttle-Delay-Ms}.</p>
 *
 * <p>Orden por defecto (0): corre <b>después</b> de la cadena de Spring Security (orden -100), de modo que
 * el sujeto pueda ser el usuario autenticado. Las cuotas estrictas por endpoint siguen en los servicios
 * (son domain-aware); esto es solo la red de seguridad contra scraping y bucles.</p>
 */
@Component
@Order(0)
public class GlobalRateLimitWebFilter implements WebFilter {

    private static final String API_PREFIX = "/api/v1/";
    static final String SUBJECT_USER = "user";
    static final String SUBJECT_IP = "ip";
    static final String HEADER_LIMIT = "RateLimit-Limit";
    static final String HEADER_REMAINING = "RateLimit-Remaining";
    static final String HEADER_THROTTLE_DELAY = "X-Throttle-Delay-Ms";
    /** Retry-After sugerido cuando se descarta por cola de throttling llena (sobrecarga transitoria). */
    static final long SHED_RETRY_SECONDS = 1L;

    private final ReactiveRedisRateLimiter rateLimiter;
    private final GatewayErrorWriter errorWriter;
    private final AdaptiveThrottle throttle;
    private final ClientIpResolver ipResolver;

    public GlobalRateLimitWebFilter(ReactiveRedisRateLimiter rateLimiter, GatewayErrorWriter errorWriter,
                                    AdaptiveThrottle throttle, ClientIpResolver ipResolver) {
        this.rateLimiter = rateLimiter;
        this.errorWriter = errorWriter;
        this.throttle = throttle;
        this.ipResolver = ipResolver;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (!path.startsWith(API_PREFIX)) {
            return chain.filter(exchange); // actuator/estáticos fuera del techo
        }
        return subject(exchange).flatMap(subject -> rateLimiter.tryConsume(subject.type(), subject.id())
                .flatMap(decision -> decision.allowed()
                        ? admit(exchange, chain, decision)
                        : reject(exchange, decision)));
    }

    /** Permitida por el rate limit: pasa directa o, si el balde va bajo, tras el retraso del throttling. */
    private Mono<Void> admit(ServerWebExchange exchange, WebFilterChain chain, RateLimitDecision decision) {
        quotaHeaders(exchange, decision);
        Duration delay = throttle.delayFor(decision);
        if (delay.isZero()) {
            return chain.filter(exchange);
        }
        if (!throttle.tryAcquireDelaySlot()) {
            // Demasiadas peticiones ya esperando: no se encola (load shedding).
            exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(SHED_RETRY_SECONDS));
            return errorWriter.write(exchange, HttpStatus.TOO_MANY_REQUESTS, GatewayErrorCode.RATE_LIMITED,
                    "El servicio está recibiendo demasiadas peticiones; reinténtalo en un momento.", null);
        }
        exchange.getResponse().getHeaders().set(HEADER_THROTTLE_DELAY, Long.toString(delay.toMillis()));
        // El hueco se libera al acabar la ESPERA (o si el cliente cancela), no al acabar la petición.
        return Mono.delay(delay)
                .doFinally(signal -> throttle.release())
                .then(Mono.defer(() -> chain.filter(exchange)));
    }

    private static void quotaHeaders(ServerWebExchange exchange, RateLimitDecision decision) {
        if (decision.hasQuotaInfo()) {
            HttpHeaders headers = exchange.getResponse().getHeaders();
            headers.set(HEADER_LIMIT, Long.toString(decision.limit()));
            headers.set(HEADER_REMAINING, Long.toString(decision.remaining()));
        }
    }

    private Mono<Void> reject(ServerWebExchange exchange, RateLimitDecision decision) {
        quotaHeaders(exchange, decision);
        exchange.getResponse().getHeaders()
                .set(HttpHeaders.RETRY_AFTER, Long.toString(decision.retryAfterSeconds()));
        return errorWriter.write(exchange, HttpStatus.TOO_MANY_REQUESTS, GatewayErrorCode.RATE_LIMITED,
                "Has superado el límite de peticiones; reinténtalo más tarde.", null);
    }

    /** Sujeto de la cuota: {@code user:<sub>} si hay un principal autenticado, si no {@code ip:<addr>}. */
    private Mono<Subject> subject(ServerWebExchange exchange) {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(GlobalRateLimitWebFilter::isAuthenticated)
                .map(auth -> new Subject(SUBJECT_USER, auth.getName()))
                .defaultIfEmpty(new Subject(SUBJECT_IP, ipResolver.resolve(exchange)));
    }

    private static boolean isAuthenticated(Authentication auth) {
        return auth != null && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken)
                && auth.getName() != null;
    }

    private record Subject(String type, String id) {
    }
}
