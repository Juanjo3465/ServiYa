package com.parosurvivors.identity.application.services;

import com.parosurvivors.identity.application.dto.command.ConfirmPasswordResetCommand;
import com.parosurvivors.identity.application.dto.command.LoginCommand;
import com.parosurvivors.identity.application.dto.command.RegisterUserCommand;
import com.parosurvivors.identity.application.dto.command.RequestPasswordResetCommand;
import com.parosurvivors.identity.application.dto.result.AuthResult;
import com.parosurvivors.identity.application.dto.result.IssuedResetToken;
import com.parosurvivors.identity.application.dto.result.IssuedVerificationToken;
import com.parosurvivors.identity.application.dto.result.TokenValidationResult;
import com.parosurvivors.identity.application.ports.input.EmailVerificationServicePort;
import com.parosurvivors.identity.application.ports.input.PasswordResetTokenServicePort;
import com.parosurvivors.identity.application.ports.input.SessionRevocationServicePort;
import com.parosurvivors.identity.application.ports.input.TokenSessionServicePort;
import com.parosurvivors.identity.application.ports.input.UserAuthenticationServicePort;
import com.parosurvivors.identity.application.ports.output.NotificationDispatchPort;
import com.parosurvivors.identity.application.ports.output.ResetLinkPort;
import com.parosurvivors.identity.application.ports.output.UserOnboardingPort;
import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.application.ports.output.VerifyLinkPort;
import com.parosurvivors.identity.domain.EmailVerificationToken;
import com.parosurvivors.identity.domain.PasswordResetToken;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.shared.audit.AuditEventType;
import com.parosurvivors.identity.shared.audit.SecurityAuditServicePort;
import com.parosurvivors.identity.shared.exceptions.ConflictException;
import com.parosurvivors.identity.shared.exceptions.InvalidStateException;
import com.parosurvivors.identity.shared.exceptions.UnauthorizedException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orquestador de autenticación en {@code identity-service} (Fase 8A — Slice 2):
 * login, registro público (RF-001/RF-002/RF-004), recuperación de contraseña (RF-003),
 * verificación de correo (M27) y auditoría (M28).
 */
@Component
@RequiredArgsConstructor
public class UserAuthenticationService implements UserAuthenticationServicePort {

    private final UserPersistencePort userPersistencePort;
    private final PasswordResetTokenServicePort passwordResetTokenServicePort;
    private final EmailVerificationServicePort emailVerificationServicePort;
    private final TokenSessionServicePort tokenSessionService;
    private final SessionRevocationServicePort sessionRevocationService;
    private final PasswordEncoder passwordEncoder;
    private final ResetLinkPort resetLinkPort;
    private final VerifyLinkPort verifyLinkPort;
    private final NotificationDispatchPort notificationDispatchPort;
    private final UserOnboardingPort userOnboardingPort;
    private final SecurityAuditServicePort auditService;

    @Override
    public AuthResult login(LoginCommand command) {
        User user = userPersistencePort.findByEmail(command.email())
                .orElseThrow(() -> {
                    auditService.record(AuditEventType.LOGIN_FAILURE, null, false, "unknown email");
                    return new UnauthorizedException("Invalid email or password");
                });

        if (!passwordEncoder.matches(command.password(), user.getPasswordHash())) {
            auditService.record(AuditEventType.LOGIN_FAILURE, user.getId(), false, "bad password");
            throw new UnauthorizedException("Invalid email or password");
        }
        if (user.isBanned()) {
            auditService.record(AuditEventType.LOGIN_FAILURE, user.getId(), false, "banned");
            throw new UnauthorizedException("Account is banned");
        }
        if (user.isDeleted()) {
            auditService.record(AuditEventType.LOGIN_FAILURE, user.getId(), false, "deleted");
            throw new UnauthorizedException("Account no longer exists");
        }

        List<RoleName> roles = userPersistencePort.findRolesByUserId(user.getId());
        AuthResult result = tokenSessionService.startSession(user.getId(), roles);
        auditService.record(AuditEventType.LOGIN_SUCCESS, user.getId());
        return result;
    }

    /**
     * S2-01: NO lleva {@code @Transactional} envolviendo las llamadas HTTP al monolito.
     * {@code createUser} hace COMMIT en su propia transacción ({@code REQUIRES_NEW}) para que el monolito
     * vea la fila de {@code users} al insertar en {@code user_profiles}/{@code addresses} (evita error FK /
     * deadlock en MySQL REPEATABLE READ). Si falla el onboarding remoto, se compensa borrando el usuario.
     */
    @Override
    public AuthResult register(RegisterUserCommand command) {
        RoleName roleName = requirePublicRole(command.role());
        if (command.acceptedTerms() == null || !command.acceptedTerms()) {
            throw new InvalidStateException("Data usage consent is required to create an account");
        }
        if (userPersistencePort.existsByEmail(command.email())) {
            throw new ConflictException("Email already registered");
        }

        User created = userPersistencePort.createUser(
                command.email().trim().toLowerCase(),
                passwordEncoder.encode(command.password()),
                roleName,
                true);

        // Inicialización de perfil/dirección/offerer/evento chat en el monolito (ya con users commiteado).
        try {
            userOnboardingPort.onboardNewUser(
                    created.getId(),
                    command.fullName(),
                    roleName.name(),
                    command.documentType(),
                    command.documentNumber(),
                    command.phone(),
                    command.addressLine(),
                    command.city(),
                    command.latitude(),
                    command.longitude());
        } catch (RuntimeException ex) {
            userPersistencePort.deleteUserCompensation(created.getId());
            throw ex;
        }

        notificationDispatchPort.dispatch(
                created.getId(),
                "welcome",
                "¡Bienvenido a ServiYa!",
                "Tu cuenta fue creada correctamente. Completa tu perfil y empieza a usar ServiYa.",
                "USER",
                created.getId(),
                Set.of("INTERNAL", "EMAIL"),
                Map.of());

        sendVerificationLink(created.getId());
        return tokenSessionService.startSession(created.getId(), List.of(roleName));
    }

    @Override
    @Transactional
    public void requestPasswordReset(RequestPasswordResetCommand command) {
        userPersistencePort.findByEmail(command.email())
                .filter(user -> !user.isBanned() && !user.isDeleted())
                .ifPresent(this::sendPasswordResetLink);
    }

    @Override
    public void validatePasswordResetToken(String rawToken) {
        if (passwordResetTokenServicePort.validateToken(rawToken) != TokenValidationResult.VALID) {
            throw new InvalidStateException(PasswordResetTokenServicePort.GENERIC_INVALID_TOKEN_MESSAGE);
        }
    }

    @Override
    @Transactional
    public void confirmPasswordReset(ConfirmPasswordResetCommand command) {
        PasswordResetToken token = passwordResetTokenServicePort.consumeToken(command.token());
        User user = userPersistencePort.findById(token.getUserId())
                .filter(candidate -> !candidate.isBanned() && !candidate.isDeleted())
                .orElseThrow(() -> new InvalidStateException(
                        PasswordResetTokenServicePort.GENERIC_INVALID_TOKEN_MESSAGE));

        user.changePassword(passwordEncoder.encode(command.newPassword()));
        userPersistencePort.update(user);

        sessionRevocationService.revokeAllSessions(user.getId());
        auditService.record(AuditEventType.PASSWORD_RESET, user.getId());

        notificationDispatchPort.dispatch(
                user.getId(),
                "password_changed",
                "Tu contraseña fue actualizada",
                "La contraseña de tu cuenta de ServiYa acaba de cambiarse. Si no fuiste tú, "
                        + "restablecela de inmediato y contacta con soporte.",
                "USER",
                user.getId(),
                Set.of("INTERNAL", "EMAIL"),
                Map.of());
    }

    @Override
    @Transactional
    public void verifyEmail(String rawToken) {
        EmailVerificationToken token = emailVerificationServicePort.consumeToken(rawToken);
        User user = userPersistencePort.findById(token.getUserId())
                .filter(candidate -> !candidate.isDeleted())
                .orElseThrow(() -> new InvalidStateException(
                        EmailVerificationServicePort.GENERIC_INVALID_TOKEN_MESSAGE));
        if (user.isEmailVerified()) {
            return;
        }
        user.verifyEmail();
        userPersistencePort.update(user);
        auditService.record(AuditEventType.EMAIL_VERIFY, user.getId());
    }

    @Override
    @Transactional
    public void resendVerificationEmail(Long userId) {
        userPersistencePort.findById(userId)
                .filter(user -> !user.isBanned() && !user.isDeleted())
                .filter(user -> !user.isEmailVerified())
                .ifPresent(user -> sendVerificationLink(user.getId()));
    }

    private void sendVerificationLink(Long userId) {
        IssuedVerificationToken issued = emailVerificationServicePort.createToken(userId);
        String verifyLink = verifyLinkPort.buildVerificationLink(issued.rawToken());
        long minutesValid = Math.max(1, Duration.between(LocalDateTime.now(), issued.expiresAt()).toMinutes());
        long hoursValid = Math.max(1, minutesValid / 60);

        notificationDispatchPort.dispatch(
                userId,
                "email_verification",
                "Verifica tu correo",
                "Confirma tu dirección de correo para completar la configuración de tu cuenta de ServiYa. "
                        + "El enlace vence en " + hoursValid + " horas.",
                "USER",
                userId,
                Set.of("EMAIL"),
                Map.of("actionUrl", verifyLink, "actionLabel", "Verificar mi correo"));
    }

    private void sendPasswordResetLink(User user) {
        IssuedResetToken issued = passwordResetTokenServicePort.createToken(user.getId());
        String resetLink = resetLinkPort.buildResetLink(issued.rawToken());
        long minutesValid = Math.max(1, Duration.between(LocalDateTime.now(), issued.expiresAt()).toMinutes());

        notificationDispatchPort.dispatch(
                user.getId(),
                "password_reset",
                "Restablece tu contraseña",
                "Recibimos una solicitud para restablecer la contraseña de tu cuenta de ServiYa. "
                        + "El enlace vence en " + minutesValid + " minutos y sirve una sola vez. "
                        + "Si no lo solicitaste, ignora este correo: tu contraseña no cambiará.",
                "USER",
                user.getId(),
                Set.of("EMAIL"),
                Map.of("actionUrl", resetLink, "actionLabel", "Restablecer mi contraseña"));
    }

    private RoleName requirePublicRole(String role) {
        RoleName roleName;
        try {
            roleName = RoleName.valueOf(role == null ? "" : role.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new InvalidStateException("Invalid role: " + role);
        }
        if (roleName == RoleName.ADMIN) {
            throw new InvalidStateException("Public registration cannot create ADMIN accounts");
        }
        return roleName;
    }
}
