package com.parosurvivors.serviya.shared.cache;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.parosurvivors.serviya.shared.config.AppRedisProperties;
import com.parosurvivors.serviya.shared.config.RedisCoordConfig;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Configuración de caché de aplicación sobre la instancia dedicada {@code redis-cache} (Fase 6).
 *
 * <ul>
 *   <li>Instancia separada de {@code redis-coord} (ADR-001): {@code allkeys-lfu}, sin persistencia.</li>
 *   <li>Prefijo versionado (§3.1): {@code cache:<service>:<version>:<cache-name>::<key>}.</li>
 *   <li>Serialización JSON tipada sin metadatos {@code @class} en cachés registrados (D-10), con
 *       {@code FAIL_ON_UNKNOWN_PROPERTIES = false} para tolerar evolución de DTOs.</li>
 *   <li>TTL obligatorio con jitter ±10 % (anti-avalanche) vía {@link RedisCacheWriter.TtlFunction}.</li>
 *   <li>Borrado masivo con {@code SCAN} ({@link BatchStrategies#scan(int)}), nunca {@code KEYS}.</li>
 *   <li>Degradación segura vía {@link CacheErrorHandler}: si {@code redis-cache} falla, se loguea
 *       {@code WARN} y se consulta la fuente original sin romper la petición.</li>
 * </ul>
 */
@Configuration
@EnableCaching
public class RedisCacheConfig implements CachingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheConfig.class);

    private static final Duration DEFAULT_TTL = Duration.ofMinutes(10);
    private static final double JITTER_RATIO = 0.10;
    private static final int SCAN_BATCH_SIZE = 1000;

    @Bean
    public LettuceConnectionFactory cacheRedisConnectionFactory(
            AppRedisProperties props,
            @Value("${spring.application.name:serviya}") String appName) {
        return RedisCoordConfig.buildStandaloneFactory(props.getCache(), appName + "-cache");
    }

    @Bean
    public StringRedisTemplate cacheRedisTemplate(
            @Qualifier("cacheRedisConnectionFactory") LettuceConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    /**
     * Health indicator de {@code redis-cache} por {@code PING} (mínimo privilegio del usuario
     * {@code svc-serviya-cache}, sin {@code INFO}). Registrado en el grupo de health {@code redis}.
     */
    @Bean("redisCacheHealthIndicator")
    public HealthIndicator redisCacheHealthIndicator(
            @Qualifier("cacheRedisConnectionFactory") LettuceConnectionFactory factory) {
        return () -> {
            try (RedisConnection conn = factory.getConnection()) {
                String pong = conn.ping();
                return "PONG".equalsIgnoreCase(pong)
                        ? Health.up().withDetail("ping", pong).build()
                        : Health.down().withDetail("ping", String.valueOf(pong)).build();
            } catch (Exception ex) {
                return Health.down(ex).build();
            }
        };
    }

    @Bean
    public RedisCacheManager cacheManager(
            @Qualifier("cacheRedisConnectionFactory") LettuceConnectionFactory factory,
            AppRedisProperties props,
            @Value("${spring.application.name:serviya}") String appName,
            List<CacheSpec> specs) {
        String keyVersion = props.getCache().getKeyVersion();
        if (keyVersion == null || keyVersion.isBlank()) {
            keyVersion = "v1";
        }
        return buildCacheManager(factory, appName, keyVersion, specs);
    }

    /** Construye el {@link RedisCacheManager} (extraído para pruebas de migración {@code v1}→{@code v2}). */
    public static RedisCacheManager buildCacheManager(
            LettuceConnectionFactory factory,
            String appName,
            String keyVersion,
            List<CacheSpec> specs) {
        ObjectMapper cacheMapper = cacheObjectMapper();
        String prefix = "cache:" + appName + ":" + keyVersion + ":";

        RedisCacheConfiguration defaults = RedisCacheConfiguration.defaultCacheConfig()
                .prefixCacheNameWith(prefix)
                .entryTtl(jitteredTtl(DEFAULT_TTL))
                .disableCachingNullValues()
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(
                        new GenericJackson2JsonRedisSerializer(cacheMapper)));

        Map<String, RedisCacheConfiguration> perCache = new HashMap<>();
        for (CacheSpec spec : specs) {
            Jackson2JsonRedisSerializer<Object> typedSerializer =
                    new Jackson2JsonRedisSerializer<>(cacheMapper, spec.valueType());
            perCache.put(
                    spec.name(),
                    defaults.entryTtl(jitteredTtl(spec.ttl()))
                            .serializeValuesWith(
                                    RedisSerializationContext.SerializationPair.fromSerializer(typedSerializer)));
        }

        // SCAN en lugar de KEYS (el usuario ACL svc-serviya-cache no tiene permiso KEYS).
        RedisCacheWriter writer =
                RedisCacheWriter.nonLockingRedisCacheWriter(factory, BatchStrategies.scan(SCAN_BATCH_SIZE));

        return RedisCacheManager.builder(writer)
                .cacheDefaults(defaults)
                .withInitialCacheConfigurations(perCache)
                .enableStatistics()
                .build();
    }

    /** ObjectMapper dedicado para caché: JSON limpio, fechas ISO-8601 y tolerante a campos nuevos. */
    static ObjectMapper cacheObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return mapper;
    }

    /** TTL con jitter uniforme ±10 % para evitar expiraciones sincronizadas (avalanche). */
    static RedisCacheWriter.TtlFunction jitteredTtl(Duration baseTtl) {
        return (key, value) -> {
            long baseMillis = Math.max(100L, baseTtl.toMillis());
            double factor = 1.0 + ThreadLocalRandom.current().nextDouble(-JITTER_RATIO, JITTER_RATIO);
            return Duration.ofMillis(Math.max(100L, Math.round(baseMillis * factor)));
        };
    }

    /**
     * Degradación segura: si {@code redis-cache} cae o da timeout, se loguea {@code WARN} (sin
     * exponer el valor cacheado ni secretos) y la operación continúa contra la fuente original.
     */
    @Override
    public CacheErrorHandler errorHandler() {
        return new GracefulCacheErrorHandler();
    }

    static final class GracefulCacheErrorHandler implements CacheErrorHandler {

        @Override
        public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
            log.warn("redis-cache GET falló (cache='{}', key='{}'); se consulta la fuente original: {}",
                    cacheName(cache), key, exception.getMessage());
        }

        @Override
        public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
            log.warn("redis-cache PUT falló (cache='{}', key='{}'); se continúa sin cachear: {}",
                    cacheName(cache), key, exception.getMessage());
        }

        @Override
        public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
            log.warn("redis-cache EVICT falló (cache='{}', key='{}'); expirará por TTL: {}",
                    cacheName(cache), key, exception.getMessage());
        }

        @Override
        public void handleCacheClearError(RuntimeException exception, Cache cache) {
            log.warn("redis-cache CLEAR falló (cache='{}'); las entradas expirarán por TTL: {}",
                    cacheName(cache), exception.getMessage());
        }

        private static String cacheName(Cache cache) {
            return cache != null ? cache.getName() : "unknown";
        }
    }
}
