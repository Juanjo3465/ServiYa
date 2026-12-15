package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.TokenRevocationPort;
import com.parosurvivors.identity.infrastructure.security.JwtProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Escritor de {@code auth:min_iat:{userId}} sobre {@code redis-coord} en {@code identity-service}
 * (Fase 8A Slice 2 / I8A-07, usando usuario ACL dedicado {@code svc-identity-coord} y breaker {@code redis-coord}).
 */
@Component
public class RedisTokenRevocationAdapter implements TokenRevocationPort {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenRevocationAdapter.class);
    private static final String KEY_PREFIX = "auth:min_iat:";

    private final StringRedisTemplate redis;
    private final CircuitBreaker breaker;
    private final JwtProperties jwtProperties;

    public RedisTokenRevocationAdapter(
            @Qualifier("coordRedisTemplate") StringRedisTemplate coordRedisTemplate,
            CircuitBreakerRegistry circuitBreakerRegistry,
            JwtProperties jwtProperties) {
        this.redis = coordRedisTemplate;
        this.breaker = circuitBreakerRegistry.circuitBreaker("redis-coord");
        this.jwtProperties = jwtProperties;
    }

    public static String minIatKey(Long userId) {
        return KEY_PREFIX + userId;
    }

    @Override
    public void revokeAllIssuedBefore(Long userId, Instant cutoff) {
        String key = minIatKey(userId);
        String value = Long.toString(cutoff.getEpochSecond());
        Duration ttl = jwtProperties.getAccessTtl().plus(jwtProperties.getRevocationClockSkew());
        try {
            breaker.executeRunnable(() -> redis.opsForValue().set(key, value, ttl));
            log.debug("min_iat escrito para el usuario {} (corte {}, TTL {}s)", userId, value, ttl.getSeconds());
        } catch (RuntimeException ex) {
            log.error("No se pudo escribir min_iat para el usuario {} (redis-coord no respondió); "
                    + "la revocación inmediata del access se omite, expirará por TTL", userId, ex);
        }
    }
}
