package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.NotificationDispatchPort;
import com.parosurvivors.identity.application.ports.output.UserOnboardingPort;
import com.parosurvivors.identity.infrastructure.security.InternalSecretFilter;
import com.parosurvivors.identity.shared.audit.SecurityAuditContext;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Cliente HTTP interno hacia el monolito (Fase 8A).
 * Configura timeouts explícitos (2s connect / 5s read, S2-06), envía {@code X-Internal-Secret} (S2-04)
 * y propaga {@code X-Request-Id}.
 */
@Component
public class MonolithInternalClient implements NotificationDispatchPort, UserOnboardingPort {

    private static final Logger log = LoggerFactory.getLogger(MonolithInternalClient.class);

    private final RestClient restClient;
    private final String internalSecret;

    public MonolithInternalClient(
            @Value("${serviya.monolith.uri:http://backend:8080}") String monolithUri,
            @Value("${serviya.internal.secret:}") String internalSecret,
            @Value("${serviya.internal.connect-timeout:2s}") Duration connectTimeout,
            @Value("${serviya.internal.read-timeout:5s}") Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) connectTimeout.toMillis());
        factory.setReadTimeout((int) readTimeout.toMillis());
        this.restClient = RestClient.builder()
                .baseUrl(monolithUri)
                .requestFactory(factory)
                .build();
        this.internalSecret = internalSecret;
    }

    @Override
    public void onboardNewUser(Long userId, String fullName, String role, String documentType,
                               String documentNumber, String phone, String addressLine, String city,
                               BigDecimal latitude, BigDecimal longitude) {
        record OnboardingRequest(
                Long userId, String fullName, String role, String documentType,
                String documentNumber, String phone, String addressLine, String city,
                BigDecimal latitude, BigDecimal longitude) {}

        var req = restClient.post()
                .uri("/internal/onboarding/user")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new OnboardingRequest(userId, fullName, role, documentType, documentNumber,
                        phone, addressLine, city, latitude, longitude));
        withInternalHeaders(req).retrieve().toBodilessEntity();
    }

    @Override
    public void dispatch(Long userId, String type, String title, String message,
                         String entityType, Long entityId, Set<String> channels,
                         Map<String, String> protectedData) {
        record DispatchRequest(
                Long userId, String type, String title, String message,
                String entityType, Long entityId, Set<String> channels,
                Map<String, String> protectedData) {}
        try {
            var req = restClient.post()
                    .uri("/internal/notifications/dispatch")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new DispatchRequest(userId, type, title, message,
                            entityType, entityId, channels, protectedData));
            withInternalHeaders(req).retrieve().toBodilessEntity();
        } catch (RuntimeException ex) {
            log.warn("No se pudo despachar notificación {} para usuario {} vía monolito interno: {}",
                    type, userId, ex.getMessage());
        }
    }

    private RestClient.RequestBodySpec withInternalHeaders(RestClient.RequestBodySpec spec) {
        spec.header(InternalSecretFilter.HEADER, internalSecret);
        String corrId = SecurityAuditContext.correlationId();
        if (corrId != null && !corrId.isBlank()) {
            spec.header("X-Request-Id", corrId);
        }
        return spec;
    }
}
