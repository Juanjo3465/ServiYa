package com.parosurvivors.serviya.feedback.application.services;

import com.parosurvivors.serviya.feedback.application.ports.input.ClientFeedbackTagCatalogServicePort;
import com.parosurvivors.serviya.feedback.application.ports.output.ClientFeedbackTagCatalogPersistencePort;
import com.parosurvivors.serviya.feedback.domain.ClientFeedbackTagCatalog;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Catálogo de tags disponibles para reseñas de cliente (client_feedback_tags_catalog).
 * Solo lectura; cacheado 60m ± 10 % en {@code redis-cache} (F6-20).
 */
@Component
@RequiredArgsConstructor
public class ClientFeedbackTagCatalogService implements ClientFeedbackTagCatalogServicePort {

    private final ClientFeedbackTagCatalogPersistencePort clientFeedbackTagCatalogPersistencePort;

    @Override
    @Cacheable(cacheNames = CacheNames.CLIENT_FEEDBACK_TAGS, key = "'" + CacheNames.TAGS_KEY + "'")
    public List<ClientFeedbackTagCatalog> getCatalog() {
        return clientFeedbackTagCatalogPersistencePort.findAll();
    }
}
