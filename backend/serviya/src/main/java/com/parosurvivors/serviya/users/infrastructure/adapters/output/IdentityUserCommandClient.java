package com.parosurvivors.serviya.users.infrastructure.adapters.output;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.parosurvivors.serviya.notifications.api.Channel;
import com.parosurvivors.serviya.notifications.api.NotificationCommand;
import com.parosurvivors.serviya.notifications.api.NotificationCommandApi;
import com.parosurvivors.serviya.profiles.api.ProfileCommandApi;
import com.parosurvivors.serviya.profiles.api.dto.AddressSnapshot;
import com.parosurvivors.serviya.profiles.api.dto.CreateAddressCommand;
import com.parosurvivors.serviya.profiles.api.dto.CreateProfileCommand;
import com.parosurvivors.serviya.requests.api.RequestCommandApi;
import com.parosurvivors.serviya.requests.api.dto.RequestSnapshot;
import com.parosurvivors.serviya.services.api.ServiceCommandApi;
import com.parosurvivors.serviya.shared.audit.SecurityAuditContext;
import com.parosurvivors.serviya.shared.events.application.ChatEventPublisher;
import com.parosurvivors.serviya.shared.events.application.ports.output.DomainEventPublisherPort;
import com.parosurvivors.serviya.shared.events.domain.RoleAssignedEvent;
import com.parosurvivors.serviya.shared.exceptions.BusinessRuleException;
import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;
import com.parosurvivors.serviya.shared.exceptions.ResourceNotFoundException;
import com.parosurvivors.serviya.shared.security.CurrentUser;
import com.parosurvivors.serviya.users.api.UserCommandApi;
import com.parosurvivors.serviya.users.api.dto.CreateUserAccountCommand;
import com.parosurvivors.serviya.users.api.dto.UserSnapshot;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Implementación HTTP de {@link UserCommandApi} (Fase 8A — Slice 3, Estrategia B).
 *
 * <p>Delega TODAS las escrituras de identidad (cuentas, credenciales, baneos, roles, verificación de email,
 * borrado lógico y revocación de sesiones/{@code min_iat}) a {@code identity-service}
 * ({@code /internal/users/**}), mientras conserva en el monolito únicamente los efectos de dominio locales
 * (perfiles, servicios, solicitudes, eventos internos de métricas/chat y notificaciones).</p>
 */
@Component
public class IdentityUserCommandClient implements UserCommandApi {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(IdentityUserCommandClient.class);

    private final RestClient restClient;
    private final String internalSecret;
    private final ObjectMapper objectMapper;
    private final ProfileCommandApi profileCommandApi;
    private final ServiceCommandApi serviceCommandApi;
    private final RequestCommandApi requestCommandApi;
    private final NotificationCommandApi notificationCommandApi;
    private final ChatEventPublisher chatEventPublisher;
    private final DomainEventPublisherPort domainEventPublisher;

    public IdentityUserCommandClient(
            @Value("${serviya.identity.uri:http://identity-service:8083}") String identityUri,
            @Value("${serviya.internal.secret:}") String internalSecret,
            @Value("${serviya.internal.connect-timeout:2s}") Duration connectTimeout,
            @Value("${serviya.internal.read-timeout:5s}") Duration readTimeout,
            ObjectMapper objectMapper,
            ProfileCommandApi profileCommandApi,
            ServiceCommandApi serviceCommandApi,
            RequestCommandApi requestCommandApi,
            NotificationCommandApi notificationCommandApi,
            ChatEventPublisher chatEventPublisher,
            DomainEventPublisherPort domainEventPublisher) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) connectTimeout.toMillis());
        factory.setReadTimeout((int) readTimeout.toMillis());
        this.restClient = RestClient.builder()
                .baseUrl(identityUri)
                .requestFactory(factory)
                .build();
        this.internalSecret = internalSecret;
        this.objectMapper = objectMapper;
        this.profileCommandApi = profileCommandApi;
        this.serviceCommandApi = serviceCommandApi;
        this.requestCommandApi = requestCommandApi;
        this.notificationCommandApi = notificationCommandApi;
        this.chatEventPublisher = chatEventPublisher;
        this.domainEventPublisher = domainEventPublisher;
    }

    private record CreateAccountBody(String email, String password, String role, Boolean acceptedTerms) {
    }

    private record ChangeEmailBody(String newEmail) {
    }

    private record ChangePasswordBody(String currentPassword, String newPassword) {
    }

    private record BanUserBody(String reason) {
    }

    private record AssignRoleBody(String roleName) {
    }

    @Override
    @Transactional
    public UserSnapshot createUserAccount(CreateUserAccountCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("CreateUserAccountCommand is required");
        }
        UserSnapshot created = execute(() -> headers(restClient.post().uri("/internal/users"))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateAccountBody(command.email(), command.password(), command.role(), command.acceptedTerms()))
                .retrieve()
                .body(UserSnapshot.class));
        if (created == null) {
            throw new IllegalStateException("identity-service no devolvió UserSnapshot");
        }

        String role = command.role() == null ? "" : command.role().trim().toUpperCase();
        // S3-03: si falla la creación de perfil/dirección tras crear la cuenta en identity-service,
        // compensar borrando la cuenta recién creada para no dejar usuarios huérfanos sin user_profiles.
        try {
            if ("OFFERER".equals(role)) {
                profileCommandApi.createOffererProfile(created.id());
            }
            profileCommandApi.createProfile(new CreateProfileCommand(
                    created.id(),
                    command.fullName(),
                    nullToEmpty(command.documentType()),
                    nullToEmpty(command.documentNumber()),
                    nullToEmpty(command.phone()),
                    "NATURAL"));
            if (command.addressLine() != null && !command.addressLine().isBlank()
                    && command.city() != null && !command.city().isBlank()
                    && command.latitude() != null && command.longitude() != null) {
                AddressSnapshot address = profileCommandApi.createAddress(new CreateAddressCommand(
                        created.id(), command.addressLine(), command.city(), command.latitude(), command.longitude()));
                profileCommandApi.updateMainAddress(created.id(), address.id());
            }
            domainEventPublisher.publish(new RoleAssignedEvent(created.id(), role));
            chatEventPublisher.userRegistered(created.id(), command.fullName(), null, role);
            return created;
        } catch (RuntimeException ex) {
            compensateCreatedUser(created.id());
            throw ex;
        }
    }

    private void compensateCreatedUser(Long userId) {
        try {
            headers(restClient.delete().uri("/internal/users/{id}/compensation", userId))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RuntimeException compEx) {
            log.error("Falló compensación de usuario huérfano {} en identity-service", userId, compEx);
        }
    }

    @Override
    public void changeEmail(Long userId, String newEmail) {
        executeVoid(() -> headers(restClient.patch().uri("/internal/users/{id}/email", userId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ChangeEmailBody(newEmail))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void changePassword(Long userId, String currentPassword, String newPassword) {
        executeVoid(() -> headers(restClient.patch().uri("/internal/users/{id}/password", userId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ChangePasswordBody(currentPassword, newPassword))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    @Transactional
    public void banUser(Long userId, String reason) {
        executeVoid(() -> headers(restClient.post().uri("/internal/users/{id}/ban", userId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BanUserBody(reason))
                .retrieve()
                .toBodilessEntity());
        chatEventPublisher.userSuspended(userId, reason);
        notifyDualChannel(userId, "account_banned", "Tu cuenta fue suspendida",
                "Tu cuenta en ServiYa fue suspendida. Motivo: " + reason
                        + ". No podrás iniciar sesión mientras dure la suspensión.");
    }

    @Override
    @Transactional
    public void unbanUser(Long userId) {
        executeVoid(() -> headers(restClient.post().uri("/internal/users/{id}/unban", userId))
                .retrieve()
                .toBodilessEntity());
        chatEventPublisher.userReactivated(userId);
        notifyDualChannel(userId, "account_unbanned", "Tu cuenta fue reactivada",
                "Tu cuenta en ServiYa fue reactivada. Ya puedes iniciar sesión de nuevo.");
    }

    @Override
    public void markEmailVerified(Long userId) {
        executeVoid(() -> headers(restClient.post().uri("/internal/users/{id}/verify-email", userId))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    @Transactional
    public void assignRole(Long userId, String roleName) {
        executeVoid(() -> headers(restClient.post().uri("/internal/users/{id}/roles", userId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new AssignRoleBody(roleName))
                .retrieve()
                .toBodilessEntity());
        domainEventPublisher.publish(new RoleAssignedEvent(userId, roleName.trim().toUpperCase()));
    }

    @Override
    public void revokeRole(Long userId, String roleName) {
        executeVoid(() -> headers(restClient.delete().uri("/internal/users/{id}/roles/{role}", userId, roleName))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void removeRole(Long userId, Long roleId) {
        executeVoid(() -> headers(restClient.delete().uri("/internal/users/{id}/roles/by-id/{roleId}", userId, roleId))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    @Transactional
    public void deleteUser(Long userId) {
        executeVoid(() -> headers(restClient.delete().uri("/internal/users/{id}", userId))
                .retrieve()
                .toBodilessEntity());
        chatEventPublisher.userDeleted(userId);
        serviceCommandApi.deactivateAllByOfferer(userId);
        List<RequestSnapshot> cancelled = requestCommandApi.cancelActiveRequestsForUser(userId);
        for (RequestSnapshot req : cancelled) {
            Long counterpartyId = userId.equals(req.clientId()) ? req.offererId() : req.clientId();
            notificationCommandApi.notify(new NotificationCommand(
                    counterpartyId,
                    "request_cancelled_account_deleted",
                    "Solicitud cancelada: la otra parte eliminó su cuenta",
                    "La solicitud #" + req.id() + " fue cancelada porque la otra parte eliminó su cuenta en ServiYa.",
                    "SERVICE_REQUEST",
                    req.id(),
                    Set.of(Channel.EMAIL),
                    Map.of()));
        }
    }

    private <T extends RestClient.RequestHeadersSpec<?>> T headers(T spec) {
        spec.header("X-Internal-Secret", internalSecret);
        String corrId = SecurityAuditContext.correlationId();
        if (corrId != null && !corrId.isBlank()) {
            spec.header("X-Request-Id", corrId);
        }
        try {
            Long actorId = CurrentUser.id();
            if (actorId != null) {
                spec.header("X-Actor-Id", String.valueOf(actorId));
            }
        } catch (RuntimeException ignored) {
            // llamadas sin contexto de usuario autenticado (p. ej. seeds/jobs)
        }
        return spec;
    }

    private void notifyDualChannel(Long userId, String type, String title, String message) {
        notificationCommandApi.notify(new NotificationCommand(
                userId, type, title, message, "USER", userId,
                Set.of(Channel.INTERNAL, Channel.EMAIL), Map.of()));
    }

    private <T> T execute(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (HttpClientErrorException ex) {
            throw translate(ex, objectMapper);
        }
    }

    private void executeVoid(Runnable call) {
        try {
            call.run();
        } catch (HttpClientErrorException ex) {
            throw translate(ex, objectMapper);
        }
    }

    /** S3-01: extrae el campo {@code message} del JSON {@code ErrorResponse} (fallback a texto plano). */
    static RuntimeException translate(HttpClientErrorException ex, ObjectMapper mapper) {
        String msg = extractMessage(ex.getResponseBodyAsString(), mapper);
        if (ex.getStatusCode() == HttpStatus.BAD_REQUEST) {
            return new IllegalArgumentException(msg.isBlank() ? "Datos de entrada inválidos" : msg);
        }
        if (ex.getStatusCode() == HttpStatus.NOT_FOUND) {
            return new ResourceNotFoundException(msg.isBlank() ? "Recurso no encontrado en identity-service" : msg);
        }
        if (ex.getStatusCode() == HttpStatus.CONFLICT) {
            return new InvalidStateException(msg.isBlank() ? "Estado inválido en identity-service" : msg);
        }
        if (ex.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY) {
            return new BusinessRuleException(msg.isBlank() ? "Regla de negocio incumplida en identity-service" : msg);
        }
        return ex;
    }

    static String extractMessage(String body, ObjectMapper mapper) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode msgNode = root.path("message");
            if (!msgNode.isMissingNode() && !msgNode.isNull() && !msgNode.asText().isBlank()) {
                return msgNode.asText();
            }
        } catch (Exception ignored) {
            // fallback a cuerpo plano si no es JSON
        }
        return body;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
