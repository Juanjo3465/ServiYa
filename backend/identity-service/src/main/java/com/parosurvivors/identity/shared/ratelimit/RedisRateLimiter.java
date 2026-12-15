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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Rate limiter de ventana deslizante sobre {@code redis-coord} ({@code rl:v1:*}, breaker {@code redis-coord})
 * para las cuotas por identidad/correo en {@code identity-service} ({@code reset-email}, {@code verify-email-resend}).
 */
@Component
@ConfigurationProperties(prefix = "serviya.ratelimit")
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private static final DefaultRedisScript<List> SLIDING_WINDOW_SCRIPT = new DefaultRedisScript<>(
            "local key = KEYS[1]\n"
                    + "local capacity = tonumber(ARGV[1])\n"
                    + "local windowMs = tonumber(ARGV[2])\n"
                    + "local member = ARGV[3]\n"
                    + "local t = redis.call('TIME')\n"
                    + "local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)\n"
                    + "redis.call('ZREMRANGEBYSCORE', key, '-inf', nowMs - windowMs)\n"
                    + "local count = redis.call('ZCARD', key)\n"
                    + "if count < capacity then\n"
                    + "  redis.call('ZADD', key, nowMs, member)\n"
                    + "  redis.call('PEXPIRE', key, windowMs)\n"
                    + "  return {1, capacity - count - 1, 0}\n"
                    + "end\n"
                    + "local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')\n"
                    + "local retryMs = windowMs\n"
                    + "if oldest[2] then retryMs = math.max(1000, tonumber(oldest[2]) + windowMs - nowMs) end\n"
                    + "return {0, 0, math.ceil(retryMs / 1000)}\n",
            List.class);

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

    @Override
    public RateLimitDecision tryConsume(String policyName, String scope, String identifier) {
        if (!enabled || identifier == null || identifier.isBlank()) {
            return RateLimitDecision.allow(1);
        }
        Policy policy = policies.getOrDefault(policyName, new Policy());
        String key = "rl:v1:" + policyName + ":" + scope + ":" + identifier;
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
            meters.counter("ratelimit.decision", "policy", policyName, "result", allowed ? "allowed" : "denied").increment();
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
