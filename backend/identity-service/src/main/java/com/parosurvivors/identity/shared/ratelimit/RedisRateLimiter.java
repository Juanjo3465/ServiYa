package com.parosurvivors.identity.shared.ratelimit;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

/**
 * Rate limiter de ventana deslizante sobre {@code redis-coord} (S2-02):
 * clave canónica {@code rl:v1:{<scope>:<id>}:<policy>} (§3.1), script Lua cargado desde classpath
 * ({@code redis-scripts/sliding-window.lua}, §3.4) y tag {@code result="allowed"|"rejected"|"error_open"|"error_closed"} (§3.5).
 */
@Component
@ConfigurationProperties(prefix = "serviya.ratelimit")
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private static final DefaultRedisScript<List> SLIDING_WINDOW_SCRIPT = loadScript();

    private static DefaultRedisScript<List> loadScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource("redis-scripts/ratelimit_sliding_window.lua")));
        script.setResultType(List.class);
        return script;
    }

    @Getter
    @Setter
    public static class Policy {
        private int capacity = 5;
        private Duration window = Duration.ofMinutes(15);
        private boolean failOpen = false;
    }

    @Getter
    @Setter
    private boolean enabled = true;

    @Getter
    @Setter
    private Map<String, Policy> policies = Map.of();

    private final StringRedisTemplate redis;
    private final CircuitBreaker breaker;
    private final MeterRegistry meters;

    public RedisRateLimiter(
            @Qualifier("coordRedisTemplate") StringRedisTemplate coordRedisTemplate,
            CircuitBreakerRegistry circuitBreakerRegistry,
            MeterRegistry meters) {
        this.redis = coordRedisTemplate;
        this.breaker = circuitBreakerRegistry.circuitBreaker("redis-coord");
        this.meters = meters;
    }

    /** Clave canónica §3.1: {@code rl:v1:{<scope>:<id>}:<policy>}. */
    public static String keyFor(String policyName, String scope, String identifier) {
        return "rl:v1:{" + scope + ":" + identifier + "}:" + policyName;
    }

    @Override
    public RateLimitDecision tryConsume(String policyName, String scope, String identifier) {
        if (!enabled || identifier == null || identifier.isBlank()) {
            return RateLimitDecision.allow(1);
        }
        Policy policy = policies.getOrDefault(policyName, new Policy());
        String key = keyFor(policyName, scope, identifier);
        try {
            @SuppressWarnings("unchecked")
            List<Long> res = breaker.executeSupplier(() -> redis.execute(
                    SLIDING_WINDOW_SCRIPT,
                    List.of(key),
                    String.valueOf(policy.getCapacity()),
                    String.valueOf(policy.getWindow().toMillis()),
                    UUID.randomUUID().toString()));
            if (res == null || res.size() < 3) {
                return onError(policyName, policy);
            }
            boolean allowed = res.get(0) == 1L;
            meters.counter("ratelimit.decision", "policy", policyName,
                    "result", allowed ? "allowed" : "rejected").increment();
            return allowed ? RateLimitDecision.allow(res.get(1)) : RateLimitDecision.deny(res.get(2));
        } catch (RuntimeException ex) {
            log.warn("Rate limiter error for policy {} (redis-coord): {}", policyName, ex.getMessage());
            return onError(policyName, policy);
        }
    }

    private RateLimitDecision onError(String policyName, Policy policy) {
        String tag = policy.isFailOpen() ? "error_open" : "error_closed";
        meters.counter("ratelimit.decision", "policy", policyName, "result", tag).increment();
        return policy.isFailOpen() ? RateLimitDecision.allow(1) : RateLimitDecision.deny(60);
    }
}
