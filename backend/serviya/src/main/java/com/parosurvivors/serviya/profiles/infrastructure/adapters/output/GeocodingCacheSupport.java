package com.parosurvivors.serviya.profiles.infrastructure.adapters.output;

import com.parosurvivors.serviya.shared.cache.CacheNames;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.Supplier;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Proxy cacheable para geocodificación (F6-20): la clave es un SHA-256 truncado a 24 hex (96 bits)
 * de la dirección normalizada para no almacenar PII en claro en las claves de Redis (§3.1).
 */
@Component
public class GeocodingCacheSupport {

    private static final int HASH_HEX_LENGTH = 24;

    @Cacheable(
            cacheNames = CacheNames.GEOCODING,
            key = "T(com.parosurvivors.serviya.profiles.infrastructure.adapters.output.GeocodingCacheSupport).hashKey(#addressLine, #city)")
    public CachedGeocodeResult resolve(String addressLine, String city, Supplier<CachedGeocodeResult> loader) {
        return loader.get();
    }

    /** Normaliza dirección + ciudad y devuelve SHA-256 truncado a 24 caracteres hex (sin PII). */
    public static String hashKey(String addressLine, String city) {
        String normalized = normalize(addressLine) + "|" + normalize(city);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, HASH_HEX_LENGTH);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
