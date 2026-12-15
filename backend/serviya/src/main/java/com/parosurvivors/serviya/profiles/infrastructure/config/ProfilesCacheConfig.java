package com.parosurvivors.serviya.profiles.infrastructure.config;

import com.parosurvivors.serviya.profiles.infrastructure.adapters.output.CachedGeocodeResult;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import com.parosurvivors.serviya.shared.cache.CacheSpec;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registra el caché tipado de geocodificación (F6-20 / M39, TTL 24 h ± 10 % jitter, clave SHA-256). */
@Configuration
public class ProfilesCacheConfig {

    @Bean
    public CacheSpec geocodingCacheSpec() {
        return CacheSpec.of(
                CacheNames.GEOCODING,
                Duration.ofHours(24),
                CachedGeocodeResult.class);
    }
}
