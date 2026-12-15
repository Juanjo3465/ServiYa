package com.parosurvivors.serviya.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.parosurvivors.serviya.profiles.application.dto.result.CoordinatesResult;
import com.parosurvivors.serviya.profiles.infrastructure.adapters.output.CachedGeocodeResult;
import com.parosurvivors.serviya.profiles.infrastructure.adapters.output.GeocodingCacheSupport;
import com.parosurvivors.serviya.profiles.infrastructure.config.ProfilesCacheConfig;
import com.parosurvivors.serviya.statistics.application.dto.response.PlatformStatsResponse;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Pruebas de contrato de la Fase 6 (caché sobre {@code redis-cache}) contra {@code redis:8.2.10-alpine}
 * real en Testcontainers con {@code cache.test.conf} ({@code allkeys-lfu}, sin persistencia) y ACL
 * {@code svc-serviya-cache} ({@code default off}, restringido a {@code ~cache:serviya:*}, sin {@code KEYS}, F6-09).
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisCacheConfigTest {

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:8.2.10-alpine"))
                    .withCopyFileToContainer(
                            MountableFile.forClasspathResource("redis-test/cache.test.conf"),
                            "/usr/local/etc/redis/redis.conf")
                    .withCopyFileToContainer(
                            MountableFile.forClasspathResource("redis-test/users.cache.test.acl"),
                            "/usr/local/etc/redis/users.acl")
                    .withCommand("redis-server", "/usr/local/etc/redis/redis.conf")
                    .withExposedPorts(6379);

    static LettuceConnectionFactory factory;
    static StringRedisTemplate rawRedis;
    static RedisCacheManager cacheManagerV1;

    private static final List<CacheSpec> SPECS = List.of(
            CacheSpec.of("platform-stats", Duration.ofSeconds(100), PlatformStatsResponse.class),
            new ProfilesCacheConfig().geocodingCacheSpec());

    @BeforeAll
    static void setUp() {
        RedisStandaloneConfiguration cfg = new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379));
        cfg.setUsername("svc-serviya-cache");
        cfg.setPassword(RedisPassword.of("test-cache-secret"));
        factory = new LettuceConnectionFactory(cfg);
        factory.afterPropertiesSet();
        factory.start();
        rawRedis = new StringRedisTemplate(factory);
        rawRedis.afterPropertiesSet();
        cacheManagerV1 = RedisCacheConfig.buildCacheManager(factory, "serviya", "v1", SPECS);
        cacheManagerV1.afterPropertiesSet();
    }

    @AfterAll
    static void tearDown() {
        if (factory != null) {
            factory.destroy();
        }
    }

    @Test
    void segundaLecturaSirveDesdeCacheConJsonLegibleYTtlConJitter() {
        RedisCache cache = (RedisCache) cacheManagerV1.getCache("platform-stats");
        assertThat(cache).isNotNull();
        cache.clear();

        // 1ª lectura -> miss
        assertThat(cache.get("summary", PlatformStatsResponse.class)).isNull();
        assertThat(cache.getStatistics().getMisses()).isGreaterThanOrEqualTo(1L);

        // Escritura + 2ª lectura -> hit
        PlatformStatsResponse dto = new PlatformStatsResponse(12L, 34L, 4.8, 7L);
        cache.put("summary", dto);

        PlatformStatsResponse cached = cache.get("summary", PlatformStatsResponse.class);
        assertThat(cached).isEqualTo(dto);
        assertThat(cache.getStatistics().getHits()).isGreaterThanOrEqualTo(1L);

        // Clave sigue la convención §3.1, valor es JSON legible sin @class, y tiene TTL con jitter ±10 %
        String redisKey = "cache:serviya:v1:platform-stats::summary";
        String rawJson = rawRedis.opsForValue().get(redisKey);
        assertThat(rawJson)
                .isNotNull()
                .contains("\"activeOfferers\":12")
                .contains("\"completedServices\":34")
                .doesNotContain("@class");

        Long ttlSeconds = rawRedis.getExpire(redisKey, TimeUnit.SECONDS);
        assertThat(ttlSeconds).isNotNull().isBetween(85L, 111L);
    }

    @Test
    void rechazaCachesNoRegistradosEnCacheSpec() {
        // F6-05: disableCreateOnMissingCache() evita cachés ad-hoc con serializador genérico.
        assertThat(cacheManagerV1.getCache("unregistered-cache")).isNull();
    }

    @Test
    void toleraCamposDesconocidosAlDeserializar() {
        String redisKey = "cache:serviya:v1:platform-stats::compat";
        rawRedis.opsForValue().set(
                redisKey,
                "{\"activeOfferers\":5,\"completedServices\":9,\"averageRating\":4.5,\"totalCategories\":3,\"extraField\":\"ignored\"}",
                Duration.ofMinutes(1));

        Cache cache = cacheManagerV1.getCache("platform-stats");
        assertThat(cache).isNotNull();
        PlatformStatsResponse dto = cache.get("compat", PlatformStatsResponse.class);
        assertThat(dto).isEqualTo(new PlatformStatsResponse(5L, 9L, 4.5, 3L));
    }

    @Test
    void cambioDeVersionV1AV2NoProduceErroresDeDeserializacion() {
        String oldKey = "cache:serviya:v1:platform-stats::version-test";
        rawRedis.opsForValue().set(oldKey, "{\"formatoViejo\":true}", Duration.ofMinutes(1));

        RedisCacheManager cacheManagerV2 = RedisCacheConfig.buildCacheManager(factory, "serviya", "v2", SPECS);
        cacheManagerV2.afterPropertiesSet();

        Cache cacheV2 = cacheManagerV2.getCache("platform-stats");
        assertThat(cacheV2).isNotNull();
        assertThat(cacheV2.get("version-test", PlatformStatsResponse.class)).isNull();

        PlatformStatsResponse fresh = new PlatformStatsResponse(1L, 2L, 5.0, 3L);
        cacheV2.put("version-test", fresh);
        assertThat(cacheV2.get("version-test", PlatformStatsResponse.class)).isEqualTo(fresh);
        assertThat(rawRedis.hasKey("cache:serviya:v2:platform-stats::version-test")).isTrue();
    }

    @Test
    void clearEliminaEntradasPorScanSinUsarKeys() {
        Cache cache = cacheManagerV1.getCache("platform-stats");
        assertThat(cache).isNotNull();
        cache.put("k1", new PlatformStatsResponse(1L, 1L, 4.0, 1L));
        cache.put("k2", new PlatformStatsResponse(2L, 2L, 4.5, 2L));
        rawRedis.opsForValue().set("cache:serviya:v1:other::keep", "1", Duration.ofMinutes(1));

        // El usuario ACL svc-serviya-cache NO tiene KEYS: clear() solo funciona porque usa SCAN.
        cache.clear();

        assertThat(rawRedis.hasKey("cache:serviya:v1:platform-stats::k1")).isFalse();
        assertThat(rawRedis.hasKey("cache:serviya:v1:platform-stats::k2")).isFalse();
        assertThat(rawRedis.hasKey("cache:serviya:v1:other::keep")).isTrue();
    }

    @Test
    void proxyCacheableDegradaAlOrigenYRegistraMetricaCuandoRedisCacheEstaCaido() {
        // F6-06 + F6-09: prueba real a través del proxy @Cacheable de Spring con redis-cache caído.
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(DeadCacheProxyTestConfig.class)) {
            SampleCachedService service = ctx.getBean(SampleCachedService.class);
            SimpleMeterRegistry meters = ctx.getBean(SimpleMeterRegistry.class);

            PlatformStatsResponse first = service.loadStats();
            PlatformStatsResponse second = service.loadStats();

            assertThat(first).isEqualTo(new PlatformStatsResponse(10L, 20L, 4.9, 5L));
            assertThat(second).isEqualTo(first);
            assertThat(service.invocations()).isEqualTo(2); // ambas lecturas degradaron al origen sin lanzar
            assertThat(meters.get("redis.cache.error").tag("cache", "platform-stats").tag("operation", "get")
                    .counter().count()).isEqualTo(2.0);
            assertThat(meters.get("redis.cache.error").tag("cache", "platform-stats").tag("operation", "put")
                    .counter().count()).isEqualTo(2.0);
        }
    }

    @Test
    void circuitBreakerRedisCacheAbreYHaceFastFailEnMenosDe50ms() {
        // F6-19: circuit breaker independiente "redis-cache" decorando RedisCacheWriter.
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(4)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(50f)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .build();
        CircuitBreaker cacheBreaker = CircuitBreaker.of("redis-cache", cbConfig);

        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofMillis(250))
                .clientOptions(ClientOptions.builder()
                        .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(250)).build())
                        .build())
                .build();
        LettuceConnectionFactory dead =
                new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 6391), clientConfig);
        dead.afterPropertiesSet();
        dead.start();
        try {
            RedisCacheManager mgr = RedisCacheConfig.buildCacheManager(dead, "serviya", "v1", SPECS, cacheBreaker);
            mgr.afterPropertiesSet();
            Cache deadCache = mgr.getCache("platform-stats");
            assertThat(deadCache).isNotNull();

            // 2 fallos reales contra el puerto cerrado abren el breaker
            for (int i = 0; i < 2; i++) {
                try {
                    deadCache.get("summary");
                } catch (RuntimeException ignored) {
                    // esperado: fallo de conexión
                }
            }
            assertThat(cacheBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

            // Con el breaker ABIERTO, la siguiente llamada debe hacer fast-fail en < 50 ms sin tocar la red
            long startNs = System.nanoTime();
            RuntimeException fastFail = null;
            try {
                deadCache.get("summary");
            } catch (RuntimeException ex) {
                fastFail = ex;
            }
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);

            assertThat(fastFail).isNotNull();
            assertThat(elapsedMs).isLessThan(50L);
        } finally {
            dead.destroy();
        }
    }

    @Test
    void geocodingUsaHashSha256SinPiiYNegativeCaching() {
        // F6-20: clave determinística sin PII + wrapper CachedGeocodeResult para negative caching
        String h1 = GeocodingCacheSupport.hashKey("  Calle 10 # 5-20  ", "Bogotá");
        String h2 = GeocodingCacheSupport.hashKey("calle 10 # 5-20", "bogotá");
        assertThat(h1).isEqualTo(h2).hasSize(24).doesNotContain("calle").doesNotContain("bogot");

        Cache geoCache = cacheManagerV1.getCache(CacheNames.GEOCODING);
        assertThat(geoCache).isNotNull();

        CachedGeocodeResult found = CachedGeocodeResult.of(new CoordinatesResult(new BigDecimal("4.6097"), new BigDecimal("-74.0817")));
        geoCache.put(h1, found);
        assertThat(geoCache.get(h1, CachedGeocodeResult.class)).isEqualTo(found);
        // F6-22: hit exitoso -> ~24h ± 10 % (entre 21h y 27h)
        Long hitTtlMinutes = rawRedis.getExpire("cache:serviya:v1:geocoding::" + h1, TimeUnit.MINUTES);
        assertThat(hitTtlMinutes).isNotNull().isBetween(1260L, 1620L);

        String missingKey = GeocodingCacheSupport.hashKey("Direccion Inexistente 999", "Nowhere");
        geoCache.put(missingKey, CachedGeocodeResult.notFound());
        CachedGeocodeResult cachedMissing = geoCache.get(missingKey, CachedGeocodeResult.class);
        assertThat(cachedMissing).isNotNull();
        assertThat(cachedMissing.found()).isFalse();
        assertThat(cachedMissing.coordinates()).isNull();
        // F6-22: negative caching -> ~15m ± 10 % (entre 13m y 17m, nunca 24h)
        Long negTtlSeconds = rawRedis.getExpire("cache:serviya:v1:geocoding::" + missingKey, TimeUnit.SECONDS);
        assertThat(negTtlSeconds).isNotNull().isBetween(780L, 1020L);
    }

    @Configuration
    @EnableCaching
    static class DeadCacheProxyTestConfig implements CachingConfigurer {

        private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

        @Bean
        SimpleMeterRegistry simpleMeterRegistry() {
            return meters;
        }

        @Bean(destroyMethod = "destroy")
        LettuceConnectionFactory deadFactory() {
            LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                    .commandTimeout(Duration.ofMillis(200))
                    .clientOptions(ClientOptions.builder()
                            .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(200)).build())
                            .build())
                    .build();
            LettuceConnectionFactory dead =
                    new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 6391), clientConfig);
            dead.afterPropertiesSet();
            dead.start();
            return dead;
        }

        @Bean
        @Override
        public CacheManager cacheManager() {
            RedisCacheManager mgr = RedisCacheConfig.buildCacheManager(deadFactory(), "serviya", "v1", SPECS);
            mgr.afterPropertiesSet();
            return mgr;
        }

        @Override
        public CacheErrorHandler errorHandler() {
            return new RedisCacheConfig.GracefulCacheErrorHandler(meters);
        }

        @Bean
        SampleCachedService sampleCachedService() {
            return new SampleCachedService();
        }
    }

    static class SampleCachedService {
        private final AtomicInteger calls = new AtomicInteger();

        // Replica exactamente la anotación de PlatformStatsService (sin sync=true, F6-16)
        @Cacheable(cacheNames = CacheNames.PLATFORM_STATS, key = "'" + CacheNames.PLATFORM_STATS_KEY + "'")
        public PlatformStatsResponse loadStats() {
            calls.incrementAndGet();
            return new PlatformStatsResponse(10L, 20L, 4.9, 5L);
        }

        int invocations() {
            return calls.get();
        }
    }
}
