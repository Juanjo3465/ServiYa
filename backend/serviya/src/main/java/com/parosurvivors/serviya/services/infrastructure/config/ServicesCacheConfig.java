package com.parosurvivors.serviya.services.infrastructure.config;

import com.parosurvivors.serviya.services.application.services.MarketplaceCategory;
import com.parosurvivors.serviya.services.domain.Category;
import com.parosurvivors.serviya.shared.cache.CacheSpec;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registra el caché tipado del catálogo de categorías (Fase 6, TTL 30 min ± 10 % jitter). */
@Configuration
public class ServicesCacheConfig {

    @Bean
    public CacheSpec categoriesCacheSpec() {
        return CacheSpec.ofList(
                MarketplaceCategory.CACHE_CATEGORIES,
                Duration.ofMinutes(30),
                Category.class);
    }
}
