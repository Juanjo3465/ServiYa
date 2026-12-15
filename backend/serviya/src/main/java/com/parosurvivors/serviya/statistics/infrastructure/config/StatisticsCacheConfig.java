package com.parosurvivors.serviya.statistics.infrastructure.config;

import com.parosurvivors.serviya.shared.cache.CacheSpec;
import com.parosurvivors.serviya.statistics.application.dto.response.PlatformStatsResponse;
import com.parosurvivors.serviya.statistics.application.services.PlatformStatsService;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registra el caché tipado de estadísticas públicas (Fase 6, TTL 5 min ± 10 % jitter). */
@Configuration
public class StatisticsCacheConfig {

    @Bean
    public CacheSpec platformStatsCacheSpec() {
        return CacheSpec.of(
                PlatformStatsService.CACHE_PLATFORM_STATS,
                Duration.ofMinutes(5),
                PlatformStatsResponse.class);
    }
}
