package com.parosurvivors.serviya.users.infrastructure.adapters.input;

import com.parosurvivors.serviya.notifications.api.Channel;
import com.parosurvivors.serviya.notifications.api.NotificationCommand;
import com.parosurvivors.serviya.notifications.api.NotificationCommandApi;
import com.parosurvivors.serviya.profiles.api.ProfileCommandApi;
import com.parosurvivors.serviya.profiles.api.dto.AddressSnapshot;
import com.parosurvivors.serviya.profiles.api.dto.CreateAddressCommand;
import com.parosurvivors.serviya.profiles.api.dto.CreateProfileCommand;
import com.parosurvivors.serviya.shared.events.application.ChatEventPublisher;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints internos (solo red privada; bloqueados en el gateway con {@code /internal/** -> denyAll()})
 * invocados por {@code identity-service} en Fase 8A Slice 2 para inicializar perfiles/direcciones/chat
 * y despachar notificaciones sin duplicar {@code ENCRYPTION_KEY} ni {@code NOTIFICATIONS_PAYLOAD_KEY} en
 * {@code identity-service}. En Fase 8B se sustituirán por eventos/outbox de identidad.
 */
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class InternalOnboardingController {

    private final ProfileCommandApi profileCommandApi;
    private final ChatEventPublisher chatEventPublisher;
    private final NotificationCommandApi notificationCommandApi;

    public record OnboardingRequest(
            Long userId, String fullName, String role, String documentType,
            String documentNumber, String phone, String addressLine, String city,
            BigDecimal latitude, BigDecimal longitude) {
        boolean hasAddress() {
            return addressLine != null && !addressLine.isBlank()
                    && city != null && !city.isBlank()
                    && latitude != null && longitude != null;
        }
    }

    public record NotificationDispatchRequest(
            Long userId, String type, String title, String message,
            String entityType, Long entityId, Set<String> channels,
            Map<String, String> protectedData) {
    }

    @PostMapping("/onboarding/user")
    @Transactional
    public ResponseEntity<Void> onboardUser(@RequestBody OnboardingRequest req) {
        if ("OFFERER".equalsIgnoreCase(req.role())) {
            profileCommandApi.createOffererProfile(req.userId());
        }
        profileCommandApi.createProfile(new CreateProfileCommand(
                req.userId(),
                req.fullName(),
                req.documentType() == null ? "" : req.documentType(),
                req.documentNumber() == null ? "" : req.documentNumber(),
                req.phone() == null ? "" : req.phone(),
                "NATURAL"));
        if (req.hasAddress()) {
            AddressSnapshot address = profileCommandApi.createAddress(new CreateAddressCommand(
                    req.userId(), req.addressLine(), req.city(), req.latitude(), req.longitude()));
            profileCommandApi.updateMainAddress(req.userId(), address.id());
        }
        chatEventPublisher.userRegistered(req.userId(), req.fullName(), null, req.role());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/notifications/dispatch")
    @Transactional
    public ResponseEntity<Void> dispatchNotification(@RequestBody NotificationDispatchRequest req) {
        Set<Channel> channels = req.channels() == null ? Set.of(Channel.INTERNAL)
                : req.channels().stream().map(Channel::valueOf).collect(Collectors.toSet());
        notificationCommandApi.notify(new NotificationCommand(
                req.userId(), req.type(), req.title(), req.message(),
                req.entityType(), req.entityId(), channels,
                req.protectedData() == null ? Map.of() : req.protectedData()));
        return ResponseEntity.noContent().build();
    }
}
