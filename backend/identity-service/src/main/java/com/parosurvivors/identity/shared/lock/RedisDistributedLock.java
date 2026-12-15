package com.parosurvivors.identity.shared.lock;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Implementación de {@link DistributedLock} sobre {@code redis-coord} ({@code SET NX PX} + Lua release por
 * propietario, breaker {@code redis-coord}, fail-closed D-08 y métricas {@code redis.lock.*}; B9/I8A-08).
 */
@Component
public class RedisDistributedLock implements DistributedLock {

    private static final Logger log = LoggerFactory.getLogger(RedisDistributedLock.class);
    private static final String KEY_PREFIX = "lock:{";
    private static final String KEY_SUFFIX = "}";

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final CircuitBreaker breaker;
    private final MeterRegistry meters;

    public RedisDistributedLock(
            @Qualifier("coordRedisTemplate") StringRedisTemplate coordRedisTemplate,
            CircuitBreakerRegistry circuitBreakerRegistry,
            MeterRegistry meters) {
        this.redis = coordRedisTemplate;
        this.breaker = circuitBreakerRegistry.circuitBreaker("redis-coord");
        this.meters = meters;
    }

    @Override
    public boolean runIfAcquired(String resource, Duration ttl, Runnable task) {
        String key = KEY_PREFIX + resource + KEY_SUFFIX;
        String token = UUID.randomUUID().toString();
        String metricResource = metricResourceTag(resource);
        Timer.Sample acquireSample = Timer.start(meters);

        Boolean acquired;
        try {
            acquired = breaker.executeSupplier(() -> redis.opsForValue().setIfAbsent(key, token, ttl));
        } catch (RuntimeException ex) {
            acquireSample.stop(meters.timer("redis.lock.acquire", "resource", metricResource, "result", "error"));
            log.warn("No se pudo adquirir lock distribuido {} (redis-coord no respondió); se omite (D-08)", resource, ex);
            return false;
        }

        if (!Boolean.TRUE.equals(acquired)) {
            acquireSample.stop(meters.timer("redis.lock.acquire", "resource", metricResource, "result", "busy"));
            return false;
        }
        acquireSample.stop(meters.timer("redis.lock.acquire", "resource", metricResource, "result", "acquired"));

        Timer.Sample heldSample = Timer.start(meters);
        try {
            task.run();
            return true;
        } finally {
            heldSample.stop(meters.timer("redis.lock.held", "resource", metricResource));
            releaseQuietly(key, token, metricResource);
        }
    }

    private void releaseQuietly(String key, String token, String metricResource) {
        try {
            Long deleted = breaker.executeSupplier(() -> redis.execute(RELEASE_SCRIPT, List.of(key), token));
            String result = (deleted != null && deleted > 0) ? "ok" : "lost";
            meters.counter("redis.lock.release", "resource", metricResource, "result", result).increment();
        } catch (RuntimeException ex) {
            meters.counter("redis.lock.release", "resource", metricResource, "result", "error").increment();
            log.warn("Error al liberar lock {}: {}", key, ex.getMessage());
        }
    }

    private static String metricResourceTag(String resource) {
        if (resource == null || resource.isBlank()) {
            return "unknown";
        }
        int lastColon = resource.lastIndexOf(':');
        if (lastColon > 0 && resource.substring(lastColon + 1).matches("\\d+")) {
            return resource.substring(0, lastColon);
        }
        return resource;
    }
}
