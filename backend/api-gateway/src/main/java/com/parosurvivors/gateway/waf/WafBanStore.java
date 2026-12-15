package com.parosurvivors.gateway.waf;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Mono;

/**
 * Estado del auto-baneo del WAF en {@code redis-coord}, con las convenciones del rate limiting (claves
 * {@code rl:v1:{ip:<addr>}:waf-*}, script Lua atómico, mismo circuit breaker {@code redis-coord}). Al vivir en
 * Redis, el baneo lo comparten todas las instancias del gateway (y sobrevive a un failover active → spare).
 *
 * <p><b>Fail-open</b>: si Redis no responde, ni se consulta ni se registra el baneo — el WAF sigue bloqueando
 * las firmas de ataque petición a petición (eso no depende de Redis); solo se pierde la "memoria" de reincidencia.</p>
 */
public class WafBanStore {

    private static final Logger log = LoggerFactory.getLogger(WafBanStore.class);
    static final String STRIKES_POLICY = "waf-strikes";
    static final String BAN_POLICY = "waf-ban";
    private static final String METRIC = "gateway.waf.ban";

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> STRIKE =
            RedisScript.of(new ClassPathResource("redis-scripts/waf_strike.lua"), List.class);
    private static final RedisScript<Long> BAN_CHECK =
            RedisScript.of(new ClassPathResource("redis-scripts/waf_ban_check.lua"), Long.class);

    private final ReactiveStringRedisTemplate redis;
    private final CircuitBreaker breaker;
    private final MeterRegistry meters;
    private final WafProperties.AutoBan config;

    public WafBanStore(ReactiveStringRedisTemplate redis, CircuitBreaker breaker, MeterRegistry meters,
                       WafProperties.AutoBan config) {
        this.redis = redis;
        this.breaker = breaker;
        this.meters = meters;
        this.config = config;
    }

    static String key(String ip, String policy) {
        return "rl:v1:{ip:" + ip + "}:" + policy;
    }

    /** Segundos de baneo que le quedan a la IP; 0 si no está baneada (o si Redis no responde: fail-open). */
    public Mono<Long> banSecondsRemaining(String ip) {
        if (!config.isEnabled()) {
            return Mono.just(0L);
        }
        // Script (HMGET + TIME con el reloj de Redis): el HMGET reactivo directo de Spring Data Redis falla al
        // deserializar el nil de una clave ausente, y ese error abriría el breaker COMPARTIDO de redis-coord.
        return Mono.defer(() -> redis.execute(BAN_CHECK, List.of(key(ip, BAN_POLICY)), List.of()).next())
                .transformDeferred(CircuitBreakerOperator.of(breaker))
                .map(remainingMs -> remainingMs <= 0 ? 0L : Math.max(1L, (long) Math.ceil(remainingMs / 1000.0)))
                .defaultIfEmpty(0L)
                .onErrorResume(ex -> {
                    meters.counter(METRIC, "result", "check-error").increment();
                    log.warn("WAF: consulta de baneo sin redis-coord ({}); fail-open", ex.getClass().getSimpleName());
                    return Mono.just(0L);
                });
    }

    /** Registra un bloqueo del WAF para la IP; devuelve {@code true} si con él la IP queda baneada. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public Mono<Boolean> recordStrike(String ip) {
        if (!config.isEnabled()) {
            return Mono.just(false);
        }
        List<String> args = List.of(Integer.toString(config.getStrikes()),
                Long.toString(config.getWindow().toMillis()),
                Long.toString(config.getDuration().toMillis()),
                UUID.randomUUID().toString());
        return Mono.defer(() -> redis.execute(STRIKE, List.of(key(ip, STRIKES_POLICY), key(ip, BAN_POLICY)), args)
                        .next())
                .transformDeferred(CircuitBreakerOperator.of(breaker))
                .map(result -> {
                    List<?> values = (List<?>) result;
                    boolean banned = !values.isEmpty() && values.get(0) instanceof Number n && n.longValue() == 1L;
                    if (banned) {
                        meters.counter(METRIC, "result", "banned").increment();
                        log.warn("WAF: IP {} baneada {} por reincidencia ({} bloqueos en {})",
                                ip, config.getDuration(), values.get(1), config.getWindow());
                    }
                    return banned;
                })
                .onErrorResume(ex -> {
                    meters.counter(METRIC, "result", "strike-error").increment();
                    log.warn("WAF: strike no registrado sin redis-coord ({}); fail-open", ex.getClass().getSimpleName());
                    return Mono.just(false);
                });
    }
}
