package com.parosurvivors.serviya.shared.cache;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.type.TypeFactory;
import java.time.Duration;
import java.util.function.Function;

/**
 * Especificación declarativa de un caché tipado en {@code redis-cache} (Fase 6, D-10).
 *
 * <p>Cada módulo de negocio declara sus propios beans {@code CacheSpec} sin que {@code shared} tenga
 * que importar DTOs de otros módulos (respeta la arquitectura modular y ArchUnit). Soporta un
 * {@code ttlResolver} opcional para TTL condicional por valor (p. ej. negative caching corto en
 * geocoding, F6-22).</p>
 */
public record CacheSpec(String name, Duration ttl, JavaType valueType, Function<Object, Duration> ttlResolver) {

    public CacheSpec(String name, Duration ttl, JavaType valueType) {
        this(name, ttl, valueType, null);
    }

    public Duration resolveTtl(Object value) {
        if (ttlResolver != null && value != null) {
            Duration resolved = ttlResolver.apply(value);
            if (resolved != null && !resolved.isNegative() && !resolved.isZero()) {
                return resolved;
            }
        }
        return ttl;
    }

    public static CacheSpec of(String name, Duration ttl, Class<?> type) {
        return new CacheSpec(name, ttl, TypeFactory.defaultInstance().constructType(type), null);
    }

    public static CacheSpec ofWithTtlResolver(
            String name, Duration defaultTtl, Class<?> type, Function<Object, Duration> ttlResolver) {
        return new CacheSpec(name, defaultTtl, TypeFactory.defaultInstance().constructType(type), ttlResolver);
    }

    public static CacheSpec ofList(String name, Duration ttl, Class<?> elementType) {
        return new CacheSpec(
                name,
                ttl,
                TypeFactory.defaultInstance().constructCollectionType(java.util.List.class, elementType),
                null);
    }
}
