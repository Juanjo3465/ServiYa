package com.parosurvivors.serviya.profiles.infrastructure.adapters.output;

import com.parosurvivors.serviya.profiles.application.dto.result.CoordinatesResult;
import com.parosurvivors.serviya.profiles.application.ports.output.GeocodingPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * Implementación de GeocodingPort usando la API Nominatim de OpenStreetMap.
 * <p>
 * Nominatim es un servicio de geocodificación gratuito basado en datos de OpenStreetMap.
 * No requiere API key pero tiene límites de uso (1 req/seg según política de uso).
 * </p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NominatimGeocodingAdapter implements GeocodingPort {

    private final WebClient webClient;
    private final ObjectMapper objectMapper;
    private final GeocodingCacheSupport geocodingCacheSupport;

    @Value("${app.geocoding.nominatim.base-url:https://nominatim.openstreetmap.org}")
    private String baseUrl;

    @Value("${app.geocoding.nominatim.user-agent:ServiYa/1.0}")
    private String userAgent;

    @Value("${app.geocoding.nominatim.timeout-seconds:5}")
    private int timeoutSeconds;

    @Value("${app.geocoding.enabled:true}")
    private boolean enabled;

    @Override
    public Optional<CoordinatesResult> geocode(String addressLine, String city) {
        if (!enabled) {
            log.debug("Geocoding está deshabilitado, devolviendo vacío");
            return Optional.empty();
        }

        CachedGeocodeResult cached = geocodingCacheSupport.resolve(
                addressLine, city, () -> fetchFromNominatim(addressLine, city));
        if (cached == null || !cached.found() || cached.coordinates() == null) {
            return Optional.empty();
        }
        return Optional.of(cached.coordinates());
    }

    /**
     * Consulta Nominatim: devuelve {@link CachedGeocodeResult#of} si encuentra coordenadas,
     * {@link CachedGeocodeResult#notFound()} si Nominatim responde 200 vacío (negative caching),
     * o {@code null} ante error de red/HTTP transitorio (NO se cachea gracias a {@code disableCachingNullValues()}).
     */
    private CachedGeocodeResult fetchFromNominatim(String addressLine, String city) {
        String query = addressLine + ", " + city;
        String encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8);
        String url = baseUrl + "/search?q=" + encodedQuery + "&format=json&limit=1&addressdetails=1";

        log.debug("Geocodificando dirección en Nominatim (hash={})", GeocodingCacheSupport.hashKey(addressLine, city));

        try {
            JsonNode response = webClient.get()
                    .uri(url)
                    .header(HttpHeaders.USER_AGENT, userAgent)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .onErrorResume(WebClientResponseException.class, ex -> {
                        log.warn("Error HTTP al geocodificar: {} - {}", ex.getStatusCode(), ex.getResponseBodyAsString());
                        return Mono.empty();
                    })
                    .onErrorResume(Exception.class, ex -> {
                        log.warn("Error al geocodificar: {}", ex.getMessage());
                        return Mono.empty();
                    })
                    .block();

            if (response == null) {
                return null; // error transitorio de red/HTTP → no cachear
            }

            if (response.isArray() && response.size() > 0) {
                JsonNode firstResult = response.get(0);
                BigDecimal latitude = new BigDecimal(firstResult.get("lat").asText());
                BigDecimal longitude = new BigDecimal(firstResult.get("lon").asText());

                log.debug("Geocodificación exitosa: lat={}, lon={}", latitude, longitude);
                return CachedGeocodeResult.of(new CoordinatesResult(latitude, longitude));
            }

            log.debug("No se encontraron resultados en Nominatim (negative cache)");
            return CachedGeocodeResult.notFound();

        } catch (Exception e) {
            log.error("Error inesperado al geocodificar: {}", e.getMessage(), e);
            return null; // error transitorio → no cachear
        }
    }
}