package com.parosurvivors.serviya.profiles.infrastructure.config;

import com.parosurvivors.serviya.profiles.infrastructure.adapters.output.CachedGeocodeResult;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import com.parosurvivors.serviya.shared.cache.CacheSpec;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registra el caché tipado de geocodificación (F6-20 / F6-22 / M39):
 * 24 h ± 10 % para geocodificaciones exitosas ({@code found == true}) y 15 min ± 10 % para
 * negative caching ({@code found == false}). Clave SHA-256 truncada (sin PII).
 */
@Configuration
public class ProfilesCacheConfig {

    public static final Duration HIT_TTL = Duration.ofHours(24);
    public static final Duration NEGATIVE_TTL = Duration.ofMinutes(15);

    @Bean
    public CacheSpec geocodingCacheSpec() {
        return CacheSpec.ofWithTtlResolver(
                CacheNames.GEOCODING,
                HIT_TTL,
                CachedGeocodeResult.class,
                value -> (value instanceof CachedGeocodeResult result && !result.found())
                        ? NEGATIVE_TTL
                        : HIT_TTL);
    }
}
