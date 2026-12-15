package com.parosurvivors.serviya.statistics.application.services;

import com.parosurvivors.serviya.feedback.api.FeedbackQueryApi;
import com.parosurvivors.serviya.requests.api.RequestQueryApi;
import com.parosurvivors.serviya.services.api.ServiceQueryApi;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import com.parosurvivors.serviya.shared.contract.Roles;
import com.parosurvivors.serviya.statistics.application.dto.response.PlatformStatsResponse;
import com.parosurvivors.serviya.users.api.UserQueryApi;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Read model de estadisticas de la plataforma. Compone datos publicos de users/requests/feedback/
 * services sin tocar sus repositorios, tablas ni dominio.
 *
 * <p>Caché (Fase 6): NO usa {@code sync = true} porque en Spring Cache {@code sync = true} invoca
 * {@code Cache.get(key, Callable)} saltándose el {@code CacheErrorHandler} y propagaría errores si
 * {@code redis-cache} cae (F6-16). Las excepciones de BD NO se capturan aquí para evitar cache
 * poisoning del fallback (0, 0, 0.0, 0) en {@code redis-cache} (F6-03); el fallback degradado lo
 * aplica {@code StatisticsController}.</p>
 */
@Component
@RequiredArgsConstructor
public class PlatformStatsService {

    public static final String CACHE_PLATFORM_STATS = CacheNames.PLATFORM_STATS;

    private final UserQueryApi userQueryApi;
    private final RequestQueryApi requestQueryApi;
    private final FeedbackQueryApi feedbackQueryApi;
    private final ServiceQueryApi serviceQueryApi;

    @Cacheable(cacheNames = CacheNames.PLATFORM_STATS, key = "'" + CacheNames.PLATFORM_STATS_KEY + "'")
    public PlatformStatsResponse getPlatformStats() {
        long activeOfferers = userQueryApi.findUserIdsByRole(Roles.OFFERER).size();
        long completedServices = requestQueryApi.countByStatus("COMPLETED");
        double averageRating = clamp(feedbackQueryApi.averageServiceFeedbackRating());
        long totalCategories = serviceQueryApi.getCategories().size();
        return new PlatformStatsResponse(activeOfferers, completedServices, averageRating, totalCategories);
    }

    private double clamp(double rating) {
        return Math.min(5.0, Math.max(0.0, rating));
    }
}
