package com.parosurvivors.serviya.bff.infrastructure.config;

import com.parosurvivors.serviya.bff.application.dto.OffererSummaryView;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import com.parosurvivors.serviya.shared.cache.CacheSpec;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registra el caché tipado del resumen público de oferente (F6-21, TTL 3 min ± 10 % jitter). */
@Configuration
public class BffCacheConfig {

    @Bean
    public CacheSpec offererSummaryCacheSpec() {
        return CacheSpec.of(
                CacheNames.OFFERER_SUMMARY,
                Duration.ofMinutes(3),
                OffererSummaryView.class);
    }
}
