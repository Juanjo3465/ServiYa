package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.NotificationDispatchPort;
import com.parosurvivors.identity.application.ports.output.UserOnboardingPort;
import com.parosurvivors.identity.shared.audit.SecurityAuditContext;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Cliente HTTP interno hacia el monolito (Fase 8A — separación sin separar BD ni duplicar secretos de
 * cifrado PII / {@code NOTIFICATIONS_PAYLOAD_KEY}). Propaga {@code X-Request-Id} para trazabilidad.
 * En Fase 8B se sustituirá por outbox/eventos propios de identidad.
 */
@Component
public class MonolithInternalClient implements NotificationDispatchPort, UserOnboardingPort {

    private static final Logger log = LoggerFactory.getLogger(MonolithInternalClient.class);

    private final RestClient restClient;

    public MonolithInternalClient(@Value("${serviya.monolith.uri:http://backend:8080}") String monolithUri) {
        this.restClient = RestClient.builder().baseUrl(monolithUri).build();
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
        withCorrelationId(req).retrieve().toBodilessEntity();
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
            withCorrelationId(req).retrieve().toBodilessEntity();
        } catch (RuntimeException ex) {
            log.warn("No se pudo despachar notificación {} para usuario {} vía monolito interno: {}",
                    type, userId, ex.getMessage());
        }
    }

    private RestClient.RequestBodySpec withCorrelationId(RestClient.RequestBodySpec spec) {
        String corrId = SecurityAuditContext.correlationId();
        if (corrId != null && !corrId.isBlank()) {
            return spec.header("X-Request-Id", corrId);
        }
        return spec;
    }
}
