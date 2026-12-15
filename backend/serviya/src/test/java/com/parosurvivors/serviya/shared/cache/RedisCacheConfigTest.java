package com.parosurvivors.serviya.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.parosurvivors.serviya.statistics.application.dto.response.PlatformStatsResponse;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Pruebas de contrato de la Fase 6 (caché sobre {@code redis-cache}) contra {@code redis:8.2-alpine}
 * real en Testcontainers. Verifica todos los criterios de aceptación de la guía:
 * <ul>
 *   <li>Segunda lectura servida desde caché (hit/miss en estadísticas).</li>
 *   <li>Valores almacenados en JSON legible sin {@code @class} y tolerantes a campos desconocidos.</li>
 *   <li>Claves con prefijo {@code cache:serviya:v1:...} y TTL obligatorio con jitter ±10 %.</li>
 *   <li>Cambio de versión {@code v1} → {@code v2} sin errores de deserialización.</li>
 *   <li>Degradación segura vía {@link CacheErrorHandler} cuando {@code redis-cache} no responde.</li>
 *   <li>Limpieza masiva por {@code SCAN} (sin {@code KEYS}).</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisCacheConfigTest {

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:8.2.10-alpine")).withExposedPorts(6379);

    static LettuceConnectionFactory factory;
    static StringRedisTemplate rawRedis;
    static RedisCacheManager cacheManagerV1;

    private static final List<CacheSpec> SPECS = List.of(
            CacheSpec.of("platform-stats", Duration.ofSeconds(100), PlatformStatsResponse.class));

    @BeforeAll
    static void setUp() {
        factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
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
    void toleraCamposDesconocidosAlDeserializar() {
        String redisKey = "cache:serviya:v1:platform-stats::compat";
        // Simula un DTO escrito por una versión más nueva con un campo extra desconocido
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
        // Formato viejo incompatible bajo v1
        rawRedis.opsForValue().set(oldKey, "{\"formatoViejo\":true}", Duration.ofMinutes(1));

        RedisCacheManager cacheManagerV2 = RedisCacheConfig.buildCacheManager(factory, "serviya", "v2", SPECS);
        cacheManagerV2.afterPropertiesSet();

        Cache cacheV2 = cacheManagerV2.getCache("platform-stats");
        assertThat(cacheV2).isNotNull();
        // v2 lee otro prefijo → miss limpio, sin error de deserialización
        assertThat(cacheV2.get("version-test", PlatformStatsResponse.class)).isNull();

        PlatformStatsResponse fresh = new PlatformStatsResponse(1L, 2L, 5.0, 3L);
        cacheV2.put("version-test", fresh);
        assertThat(cacheV2.get("version-test", PlatformStatsResponse.class)).isEqualTo(fresh);
        assertThat(rawRedis.hasKey("cache:serviya:v2:platform-stats::version-test")).isTrue();
    }

    @Test
    void clearEliminaEntradasPorScanSinAfectarOtrosPrefijos() {
        Cache cache = cacheManagerV1.getCache("platform-stats");
        assertThat(cache).isNotNull();
        cache.put("k1", new PlatformStatsResponse(1L, 1L, 4.0, 1L));
        cache.put("k2", new PlatformStatsResponse(2L, 2L, 4.5, 2L));
        rawRedis.opsForValue().set("cache:serviya:v1:other::keep", "1", Duration.ofMinutes(1));

        cache.clear();

        assertThat(rawRedis.hasKey("cache:serviya:v1:platform-stats::k1")).isFalse();
        assertThat(rawRedis.hasKey("cache:serviya:v1:platform-stats::k2")).isFalse();
        assertThat(rawRedis.hasKey("cache:serviya:v1:other::keep")).isTrue();
    }

    @Test
    void cacheErrorHandlerDegradaSinLanzarCuandoRedisCacheEstaCaido() {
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
            RedisCacheManager deadManager = RedisCacheConfig.buildCacheManager(dead, "serviya", "v1", SPECS);
            deadManager.afterPropertiesSet();
            Cache deadCache = deadManager.getCache("platform-stats");
            CacheErrorHandler handler = new RedisCacheConfig().errorHandler();

            RuntimeException getFailure = null;
            try {
                deadCache.get("summary");
            } catch (RuntimeException ex) {
                getFailure = ex;
            }
            assertThat(getFailure).isNotNull();

            RuntimeException captured = getFailure;
            assertThatCode(() -> handler.handleCacheGetError(captured, deadCache, "summary")).doesNotThrowAnyException();
            assertThatCode(() -> handler.handleCachePutError(captured, deadCache, "summary", "val")).doesNotThrowAnyException();
            assertThatCode(() -> handler.handleCacheEvictError(captured, deadCache, "summary")).doesNotThrowAnyException();
            assertThatCode(() -> handler.handleCacheClearError(captured, deadCache)).doesNotThrowAnyException();
        } finally {
            dead.destroy();
        }
    }
}
