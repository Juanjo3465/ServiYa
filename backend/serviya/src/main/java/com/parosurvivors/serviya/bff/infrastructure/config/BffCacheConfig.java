package com.parosurvivors.serviya.bff.infrastructure.config;

import com.parosurvivors.serviya.bff.application.dto.OffererSummaryView;
import com.parosurvivors.serviya.bff.application.dto.ServiceDetailView;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import com.parosurvivors.serviya.shared.cache.CacheSpec;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registra los cachés tipados del BFF (F6-21 `offerer-summary` 3m, F6-23 `service-detail` 2m). */
@Configuration
public class BffCacheConfig {

    @Bean
    public CacheSpec offererSummaryCacheSpec() {
        return CacheSpec.of(
                CacheNames.OFFERER_SUMMARY,
                Duration.ofMinutes(3),
                OffererSummaryView.class);
    }

    @Bean
    public CacheSpec serviceDetailCacheSpec() {
        return CacheSpec.of(
                CacheNames.SERVICE_DETAIL,
                Duration.ofMinutes(2),
                ServiceDetailView.class);
    }
}
