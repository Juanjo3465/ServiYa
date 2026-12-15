package com.parosurvivors.serviya.shared.cache;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.type.TypeFactory;
import java.time.Duration;

/**
 * Especificación declarativa de un caché tipado en {@code redis-cache} (Fase 6, D-10).
 *
 * <p>Cada módulo de negocio declara sus propios beans {@code CacheSpec} sin que {@code shared} tenga
 * que importar DTOs de otros módulos (respeta la arquitectura modular y ArchUnit).</p>
 */
public record CacheSpec(String name, Duration ttl, JavaType valueType) {

    public static CacheSpec of(String name, Duration ttl, Class<?> type) {
        return new CacheSpec(name, ttl, TypeFactory.defaultInstance().constructType(type));
    }

    public static CacheSpec ofList(String name, Duration ttl, Class<?> elementType) {
        return new CacheSpec(
                name,
                ttl,
                TypeFactory.defaultInstance().constructCollectionType(java.util.List.class, elementType));
    }
}
