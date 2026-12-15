package com.parosurvivors.serviya.services.application.services;


import com.parosurvivors.serviya.services.application.dto.command.CreateCategoryCommand;
import com.parosurvivors.serviya.services.application.mappers.CategoryCommandMapper;
import com.parosurvivors.serviya.services.application.ports.input.MarketplaceCategoryPort;
import com.parosurvivors.serviya.services.application.ports.output.CategoryPersistencePort;
import com.parosurvivors.serviya.services.domain.Category;
import com.parosurvivors.serviya.shared.cache.CacheNames;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Component;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class MarketplaceCategory implements MarketplaceCategoryPort {

    public static final String CACHE_CATEGORIES = CacheNames.CATEGORIES;

    private final CategoryPersistencePort persistencePort;
    private final CategoryCommandMapper mapper;

    /**
     * Crea una categoría e invalida por clave exacta (DEL O(1), sin SCAN masivo, F6-07) tanto el
     * listado de categorías como el resumen de estadísticas públicas (que cuenta {@code totalCategories}).
     */
    @Override
    @Caching(evict = {
        @CacheEvict(cacheNames = CacheNames.CATEGORIES, key = "'" + CacheNames.CATEGORIES_KEY + "'"),
        @CacheEvict(cacheNames = CacheNames.PLATFORM_STATS, key = "'" + CacheNames.PLATFORM_STATS_KEY + "'")
    })
    public Category create(CreateCategoryCommand command) {
        Category category = mapper.toDomain(command);

        return persistencePort.save(category);
    }

    @Override
    public Optional<Category> getById(Long id) {
        return persistencePort.findById(id);
    }

    @Override
    @Cacheable(cacheNames = CacheNames.CATEGORIES, key = "'" + CacheNames.CATEGORIES_KEY + "'", sync = true)
    public List<Category> getAll() {
        return persistencePort.findAll().stream()
                .collect(Collectors.toList());
    }


}
