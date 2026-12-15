package com.parosurvivors.identity.shared.lock;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

/**
 * Implementación de {@link DistributedLock} sobre {@code redis-coord} (S2-03):
 * script Lua en classpath ({@code redis-scripts/lock-release.lua}, §3.4), tag {@code result="released"|"lost"|"error"}
 * (§3.5) y protección de cardinalidad en {@code metricResourceTag} recortando IDs numéricos y UUIDs (BK-06).
 */
@Component
public class RedisDistributedLock implements DistributedLock {

    private static final Logger log = LoggerFactory.getLogger(RedisDistributedLock.class);
    private static final String KEY_PREFIX = "lock:{";
    private static final String KEY_SUFFIX = "}";
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = loadReleaseScript();

    private static DefaultRedisScript<Long> loadReleaseScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource("redis-scripts/lock_release.lua")));
        script.setResultType(Long.class);
        return script;
    }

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
            String result = (deleted != null && deleted > 0) ? "released" : "lost";
            meters.counter("redis.lock.release", "resource", metricResource, "result", result).increment();
        } catch (RuntimeException ex) {
            meters.counter("redis.lock.release", "resource", metricResource, "result", "error").increment();
            log.warn("Error al liberar lock {}: {}", key, ex.getMessage());
        }
    }

    static String metricResourceTag(String resource) {
        if (resource == null || resource.isBlank()) {
            return "unknown";
        }
        int lastColon = resource.lastIndexOf(':');
        if (lastColon > 0) {
            String tail = resource.substring(lastColon + 1);
            if (tail.matches("\\d+") || UUID_PATTERN.matcher(tail).matches()) {
                return resource.substring(0, lastColon);
            }
        }
        return resource;
    }
}
