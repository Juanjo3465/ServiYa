package com.parosurvivors.identity.infrastructure.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.parosurvivors.identity.infrastructure.adapters.output.RedisTokenRevocationAdapter;
import com.parosurvivors.identity.infrastructure.security.JwtTestSupport;
import com.parosurvivors.identity.shared.lock.RedisDistributedLock;
import com.parosurvivors.identity.shared.ratelimit.RateLimitDecision;
import com.parosurvivors.identity.shared.ratelimit.RedisRateLimiter;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/**
 * Integración real contra {@code redis:8.2.10-alpine} con {@code coord.test.conf} + ACL
 * {@code svc-identity-coord} ({@code user default off}) — cubre S2-02, S2-03 y S2-09.
 */
@Testcontainers(disabledWithoutDocker = true)
class IdentityRedisCoordTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.2.10-alpine")
            .withExposedPorts(6379)
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("redis/coord.test.conf"),
                    "/usr/local/etc/redis/coord.test.conf")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("redis/users.coord.test.acl"),
                    "/usr/local/etc/redis/users.coord.test.acl")
            .withCommand("redis-server", "/usr/local/etc/redis/coord.test.conf");

    private LettuceConnectionFactory factory;
    private StringRedisTemplate template;
    private SimpleMeterRegistry meters;
    private CircuitBreakerRegistry cbRegistry;

    @BeforeEach
    void setUp() {
        RedisCoordConfig config = new RedisCoordConfig();
        factory = config.coordRedisConnectionFactory(
                "standalone", REDIS.getHost(), REDIS.getMappedPort(6379),
                "svc-identity-coord", "test-identity-coord-pass",
                false, Duration.ofSeconds(2), Duration.ofSeconds(2));
        factory.afterPropertiesSet();
        template = config.coordRedisTemplate(factory);
        meters = new SimpleMeterRegistry();
        cbRegistry = CircuitBreakerRegistry.ofDefaults();
    }

    @AfterEach
    void tearDown() {
        if (factory != null) {
            factory.destroy();
        }
    }

    @Test
    void distributedLockAcquiresRunsAndReleasesWithCanonicalMetrics() {
        RedisDistributedLock lock = new RedisDistributedLock(template, cbRegistry, meters);
        AtomicBoolean ran = new AtomicBoolean(false);
        String resource = "sched:email-verification-cleanup";

        boolean acquired = lock.runIfAcquired(resource, Duration.ofSeconds(10), () -> {
            ran.set(true);
            // Un segundo intento mientras está tomado debe ver busy
            boolean second = lock.runIfAcquired(resource, Duration.ofSeconds(10), () -> {});
            assertThat(second).isFalse();
        });

        assertThat(acquired).isTrue();
        assertThat(ran.get()).isTrue();
        assertThat(meters.counter("redis.lock.release", "resource", resource, "result", "released").count())
                .isEqualTo(1.0);
        assertThat(meters.timer("redis.lock.held", "resource", resource).count()).isEqualTo(1L);
    }

    @Test
    void rateLimiterUsesCanonicalKeyAndRejectedTag() {
        RedisRateLimiter limiter = new RedisRateLimiter(template, cbRegistry, meters);
        RedisRateLimiter.Policy policy = new RedisRateLimiter.Policy();
        policy.setCapacity(2);
        policy.setWindow(Duration.ofMinutes(60));
        policy.setFailOpen(false);
        limiter.setPolicies(Map.of("reset-email", policy));

        assertThat(limiter.tryConsume("reset-email", "email", "ana@test.com").allowed()).isTrue();
        assertThat(limiter.tryConsume("reset-email", "email", "ana@test.com").allowed()).isTrue();
        RateLimitDecision third = limiter.tryConsume("reset-email", "email", "ana@test.com");

        assertThat(third.allowed()).isFalse();
        assertThat(third.retryAfterSeconds()).isGreaterThanOrEqualTo(1L);
        // PTTL verifica existencia + TTL respetando el ACL mínimo de svc-identity-coord (+pttl, sin +exists/+ttl).
        assertThat(template.getExpire("rl:v1:{email:ana@test.com}:reset-email", TimeUnit.MILLISECONDS))
                .isNotNull().isGreaterThan(0L);
        assertThat(meters.counter("ratelimit.decision", "policy", "reset-email", "result", "rejected").count())
                .isEqualTo(1.0);
    }

    @Test
    void tokenRevocationAdapterWritesMinIatWithTtl() {
        RedisTokenRevocationAdapter adapter = new RedisTokenRevocationAdapter(
                template, cbRegistry, JwtTestSupport.properties());
        Instant cutoff = Instant.now().plusSeconds(1);

        adapter.revokeAllIssuedBefore(99L, cutoff);

        String stored = template.opsForValue().get("auth:min_iat:99");
        Long pttl = template.getExpire("auth:min_iat:99", TimeUnit.MILLISECONDS);
        assertThat(stored).isEqualTo(String.valueOf(cutoff.getEpochSecond()));
        assertThat(pttl).isNotNull().isGreaterThan(0L);
    }
}
