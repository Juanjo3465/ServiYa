package com.parosurvivors.serviya.profiles.infrastructure.adapters.output;

import com.parosurvivors.serviya.profiles.application.dto.result.CoordinatesResult;

/**
 * Wrapper DTO para cachear resultados de geocodificación en {@code redis-cache} (F6-20 / F6-15).
 * Permite negative caching explícito ({@code found = false}) cuando Nominatim responde 200 sin
 * resultados, manteniendo {@code disableCachingNullValues()} activo para errores transitorios de red.
 */
public record CachedGeocodeResult(boolean found, CoordinatesResult coordinates) {

    public static CachedGeocodeResult of(CoordinatesResult coordinates) {
        return new CachedGeocodeResult(true, coordinates);
    }

    public static CachedGeocodeResult notFound() {
        return new CachedGeocodeResult(false, null);
    }
}
