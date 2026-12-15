package com.parosurvivors.identity.infrastructure.adapters.input;

import com.parosurvivors.identity.application.services.UserCommandService;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.shared.validation.StrongPassword;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API interna de escritura de usuarios (Fase 8A — Slice 3). Protegida por {@code X-Internal-Secret} (S2-04),
 * bloqueada en el gateway ({@code /internal/** -> denyAll()}) y con validación Bean Validation en sus DTOs (S3-05).
 */
@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class InternalUserCommandController {

    private final UserCommandService userCommandService;

    public record CreateAccountRequest(
            @NotBlank @Email String email,
            @NotBlank @StrongPassword String password,
            @NotBlank String role,
            @NotNull Boolean acceptedTerms) {
    }

    public record UserSnapshotResponse(
            Long id, String email, boolean banned, boolean deleted,
            LocalDateTime deletedAt, LocalDateTime createdAt, Set<String> roles) {
    }

    public record ChangeEmailRequest(@NotBlank @Email String newEmail) {
    }

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @StrongPassword String newPassword) {
    }

    public record BanUserRequest(String reason) {
    }

    public record AssignRoleRequest(@NotBlank String roleName) {
    }

    @PostMapping
    public ResponseEntity<UserSnapshotResponse> createUserAccount(@Valid @RequestBody CreateAccountRequest req) {
        User created = userCommandService.createUserAccount(
                req.email(), req.password(), req.role(), req.acceptedTerms());
        Set<String> roles = created.getRoles() == null ? Set.of()
                : created.getRoles().stream().map(Enum::name).collect(Collectors.toCollection(LinkedHashSet::new));
        return ResponseEntity.status(HttpStatus.CREATED).body(new UserSnapshotResponse(
                created.getId(), created.getEmail(), created.isBanned(), created.isDeleted(),
                created.getDeletedAt(), created.getCreatedAt(), roles));
    }

    @PatchMapping("/{userId}/email")
    public ResponseEntity<Void> changeEmail(
            @PathVariable Long userId,
            @Valid @RequestBody ChangeEmailRequest req,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.changeEmail(userId, req.newEmail(), actorId);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{userId}/password")
    public ResponseEntity<Void> changePassword(
            @PathVariable Long userId,
            @Valid @RequestBody ChangePasswordRequest req) {
        userCommandService.changePassword(userId, req.currentPassword(), req.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{userId}/ban")
    public ResponseEntity<Void> banUser(
            @PathVariable Long userId,
            @RequestBody(required = false) BanUserRequest req,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.banUser(userId, req == null ? null : req.reason(), actorId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{userId}/unban")
    public ResponseEntity<Void> unbanUser(
            @PathVariable Long userId,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.unbanUser(userId, actorId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{userId}/verify-email")
    public ResponseEntity<Void> markEmailVerified(
            @PathVariable Long userId,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.markEmailVerified(userId, actorId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{userId}/roles")
    public ResponseEntity<Void> assignRole(
            @PathVariable Long userId,
            @Valid @RequestBody AssignRoleRequest req,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.assignRole(userId, req.roleName(), actorId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{userId}/roles/{roleName}")
    public ResponseEntity<Void> revokeRole(
            @PathVariable Long userId,
            @PathVariable String roleName,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.revokeRole(userId, roleName, actorId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{userId}/roles/by-id/{roleId}")
    public ResponseEntity<Void> removeRole(
            @PathVariable Long userId,
            @PathVariable Long roleId,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.removeRole(userId, roleId, actorId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> deleteUser(
            @PathVariable Long userId,
            @RequestHeader(value = "X-Actor-Id", required = false) Long actorId) {
        userCommandService.deleteUser(userId, actorId);
        return ResponseEntity.noContent().build();
    }

    /** S3-03: compensación invocada por el monolito si falla la creación de perfil/dirección tras crear la cuenta. */
    @DeleteMapping("/{userId}/compensation")
    public ResponseEntity<Void> compensateCreatedUser(@PathVariable Long userId) {
        userCommandService.compensateCreatedUser(userId);
        return ResponseEntity.noContent().build();
    }
}
