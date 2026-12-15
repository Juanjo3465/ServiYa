package com.parosurvivors.serviya.users.infrastructure.adapters.input;

import com.parosurvivors.serviya.notifications.api.Channel;
import com.parosurvivors.serviya.notifications.api.NotificationCommand;
import com.parosurvivors.serviya.notifications.api.NotificationCommandApi;
import com.parosurvivors.serviya.users.api.UserCommandApi;
import com.parosurvivors.serviya.users.application.dto.result.IssuedToken;
import com.parosurvivors.serviya.users.application.ports.input.UserRoleServicePort;
import com.parosurvivors.serviya.users.application.ports.output.TokenProviderPort;
import com.parosurvivors.serviya.users.domain.Role;
import com.parosurvivors.serviya.users.domain.RoleName;
import com.parosurvivors.serviya.users.infrastructure.dto.response.AuthResponse;
import com.parosurvivors.serviya.shared.idempotency.Idempotent;
import com.parosurvivors.serviya.shared.ratelimit.RateLimit;
import com.parosurvivors.serviya.shared.security.RequiresVerifiedEmail;
import com.parosurvivors.serviya.shared.security.CurrentUser;
import com.parosurvivors.serviya.users.infrastructure.adapters.input.api.AccountApi;
import com.parosurvivors.serviya.users.infrastructure.dto.form.ChangeEmailForm;
import com.parosurvivors.serviya.users.infrastructure.dto.form.ChangePasswordForm;
import com.parosurvivors.serviya.users.infrastructure.dto.response.RoleResponse;
import com.parosurvivors.serviya.users.infrastructure.mappers.UserWebMapper;
import com.parosurvivors.serviya.users.infrastructure.repositories.UserRepository;
import com.parosurvivors.serviya.users.infrastructure.dto.response.UserProfileResponse;
import com.parosurvivors.serviya.profiles.api.ProfileQueryApi;
import com.parosurvivors.serviya.profiles.api.dto.ProfileSnapshot;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Adaptador de entrada (REST) de gestion de cuenta del usuario autenticado. Placeholder funcional.
 * Documentacion en {@link AccountApi}. El requesterId se obtendra del JWT (TODO: integrar Spring Security).
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class AccountController implements AccountApi {

    private final UserCommandApi userCommandApi;
    private final UserRoleServicePort userRoleService;
    private final TokenProviderPort tokenProvider;
    private final NotificationCommandApi notificationCommandApi;
    private final UserWebMapper mapper;
    private final UserRepository userRepository;
    private final ProfileQueryApi profileQueryApi;

    /**
     * Obtener información pública de un usuario por ID (acceso sin autenticación).
     */
    @GetMapping("/{userId}")
    public ResponseEntity<UserProfileResponse> getUserProfile(@PathVariable Long userId) {
        var user = userRepository.findById(userId)
            .orElseThrow(() -> new RuntimeException("Usuario no encontrado"));
        ProfileSnapshot userProfile = profileQueryApi.findProfile(userId)
            .orElseThrow(() -> new RuntimeException("Perfil de usuario no encontrado"));

        return ResponseEntity.ok(new UserProfileResponse(
            user.getId(),
            userProfile.fullName(),
            user.getEmail(),
            userProfile.profilePhotoUrl(),
            userProfile.phoneNumber(),
            userProfile.bio()
        ));
    }

    @Override
    @PatchMapping("/me/password")
    @RateLimit("account-security")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordForm form) {
        userCommandApi.changePassword(currentUserId(), form.currentPassword(), form.newPassword());
        return ResponseEntity.noContent().build();
    }

    @Override
    @PatchMapping("/me/email")
    @RateLimit("account-security")
    public ResponseEntity<Void> changeEmail(@Valid @RequestBody ChangeEmailForm form) {
        userCommandApi.changeEmail(currentUserId(), form.newEmail());
        return ResponseEntity.noContent().build();
    }

    @Override
    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteOwnAccount() {
        userCommandApi.deleteUser(currentUserId());
        return ResponseEntity.noContent().build();
    }

    @Override
    @PostMapping("/me/roles/offerer")
    @Idempotent
    @RequiresVerifiedEmail
    public ResponseEntity<AuthResponse> acquireOffererRole() {
        return ResponseEntity.ok(acquirePublicRole("OFFERER"));
    }

    @Override
    @PostMapping("/me/roles/client")
    @Idempotent
    @RequiresVerifiedEmail
    public ResponseEntity<AuthResponse> acquireClientRole() {
        return ResponseEntity.ok(acquirePublicRole("CLIENT"));
    }

    private AuthResponse acquirePublicRole(String roleName) {
        Long userId = currentUserId();
        userCommandApi.assignRole(userId, roleName);
        List<RoleName> roles = userRoleService.getUserRoles(userId).stream()
                .map(Role::getName)
                .toList();
        notificationCommandApi.notify(new NotificationCommand(
                userId,
                "role_acquired",
                "Nuevo rol activado",
                "Ahora tienes el rol " + roleName + " activo en tu cuenta de ServiYa.",
                "USER",
                userId,
                java.util.Set.of(Channel.INTERNAL),
                java.util.Map.of()));
        boolean emailVerified = userRepository.findById(userId)
                .map(u -> Boolean.TRUE.equals(u.getEmailVerified()))
                .orElse(false);
        IssuedToken issued = tokenProvider.issue(userId, roles, emailVerified);
        long expiresIn = issued.expiresAt() == null ? 0L
                : Math.max(0L, java.time.Duration.between(java.time.LocalDateTime.now(), issued.expiresAt()).getSeconds());
        return new AuthResponse(issued.token(), "Bearer", expiresIn);
    }

    @Override
    @GetMapping("/me/roles")
    public ResponseEntity<List<RoleResponse>> getOwnRoles() {
        return ResponseEntity.ok(mapper.toRoleResponses(userRoleService.getUserRoles(currentUserId())));
    }

    /** Id del usuario autenticado, extraido del JWT por el contexto de seguridad. */
    private Long currentUserId() {
        return CurrentUser.id();
    }
}
