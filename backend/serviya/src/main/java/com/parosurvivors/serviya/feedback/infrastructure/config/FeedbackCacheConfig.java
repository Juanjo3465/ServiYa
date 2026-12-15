package com.parosurvivors.serviya.feedback.infrastructure.config;

import com.parosurvivors.serviya.feedback.domain.ClientFeedbackTagCatalog;
import com.parosurvivors.serviya.feedback.domain.ServiceFeedbackTagCatalog;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import com.parosurvivors.serviya.shared.cache.CacheSpec;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registra los cachés tipados de catálogos de tags de feedback (F6-20, TTL 60 min ± 10 % jitter). */
@Configuration
public class FeedbackCacheConfig {

    @Bean
    public CacheSpec serviceFeedbackTagsCacheSpec() {
        return CacheSpec.ofList(
                CacheNames.SERVICE_FEEDBACK_TAGS,
                Duration.ofMinutes(60),
                ServiceFeedbackTagCatalog.class);
    }

    @Bean
    public CacheSpec clientFeedbackTagsCacheSpec() {
        return CacheSpec.ofList(
                CacheNames.CLIENT_FEEDBACK_TAGS,
                Duration.ofMinutes(60),
                ClientFeedbackTagCatalog.class);
    }
}
