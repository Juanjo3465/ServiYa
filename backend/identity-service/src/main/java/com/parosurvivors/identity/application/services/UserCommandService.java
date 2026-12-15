package com.parosurvivors.identity.application.services;

import com.parosurvivors.identity.application.ports.input.SessionRevocationServicePort;
import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.domain.User;
import com.parosurvivors.identity.shared.audit.AuditEventType;
import com.parosurvivors.identity.shared.audit.SecurityAuditServicePort;
import com.parosurvivors.identity.shared.exceptions.BusinessRuleException;
import com.parosurvivors.identity.shared.exceptions.InvalidStateException;
import com.parosurvivors.identity.shared.exceptions.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Escritor único de identidad en {@code identity-service} (Fase 8A — Slice 3).
 * Centraliza creación de cuentas (incluido alta por admin), cambios de email/contraseña, baneo/desbaneo,
 * verificación de email, asignación/revocación de roles y borrado lógico, garantizando P2.5 (revocación de
 * refresh + {@code min_iat}), M28 (auditoría) y B5 ({@link AdminActionGuard}).
 */
@Component
@RequiredArgsConstructor
public class UserCommandService {

    private final UserPersistencePort userPersistencePort;
    private final SessionRevocationServicePort sessionRevocationService;
    private final PasswordEncoder passwordEncoder;
    private final SecurityAuditServicePort auditService;
    private final AdminActionGuard adminActionGuard;

    @Transactional
    public User createUserAccount(String email, String rawPassword, String role, Boolean acceptedTerms) {
        if (acceptedTerms == null || !acceptedTerms) {
            throw new InvalidStateException("Data usage consent is required to create an account");
        }
        RoleName roleName = parseRole(role);
        String normalizedEmail = email == null ? "" : email.trim().toLowerCase();
        if (userPersistencePort.existsByEmail(normalizedEmail)) {
            throw new InvalidStateException("Email is already registered: " + normalizedEmail);
        }
        return userPersistencePort.createUser(normalizedEmail, passwordEncoder.encode(rawPassword), roleName, true);
    }

    @Transactional
    public void changeEmail(Long userId, String newEmail, Long actorId) {
        User user = findOrThrow(userId);
        String normalized = newEmail == null ? "" : newEmail.trim().toLowerCase();
        if (userPersistencePort.findByEmail(normalized).isPresent()) {
            throw new InvalidStateException("Email is already taken: " + normalized);
        }
        user.changeEmail(normalized);
        userPersistencePort.update(user);
        auditService.recordAction(AuditEventType.EMAIL_CHANGE, actorOrSelf(actorId, userId), userId,
                "USER", userId, true, null);
    }

    @Transactional
    public void changePassword(Long userId, String currentPassword, String newPassword) {
        User user = findOrThrow(userId);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new BusinessRuleException("Current password is incorrect");
        }
        user.changePassword(passwordEncoder.encode(newPassword));
        userPersistencePort.update(user);
        sessionRevocationService.revokeAllSessions(userId);
        auditService.record(AuditEventType.PASSWORD_CHANGE, userId);
    }

    @Transactional
    public void banUser(Long userId, String reason, Long actorId) {
        if (actorId != null) {
            adminActionGuard.requireNotSelf(actorId, userId);
            adminActionGuard.requireAnotherActiveAdmin(userId);
        }
        User user = findOrThrow(userId);
        user.ban();
        userPersistencePort.update(user);
        sessionRevocationService.revokeAllSessions(userId);
        auditService.recordAction(AuditEventType.BAN, actorOrSelf(actorId, userId), userId,
                "USER", userId, true, reason);
    }

    @Transactional
    public void unbanUser(Long userId, Long actorId) {
        User user = findOrThrow(userId);
        user.unban();
        userPersistencePort.update(user);
        auditService.recordAction(AuditEventType.UNBAN, actorOrSelf(actorId, userId), userId,
                "USER", userId, true, null);
    }

    @Transactional
    public void markEmailVerified(Long userId, Long actorId) {
        User user = findOrThrow(userId);
        if (user.isEmailVerified()) {
            return;
        }
        user.verifyEmail();
        userPersistencePort.update(user);
        auditService.recordAction(AuditEventType.EMAIL_VERIFY, actorOrSelf(actorId, userId), userId,
                "USER", userId, true, null);
    }

    @Transactional
    public void assignRole(Long userId, String roleName, Long actorId) {
        findOrThrow(userId);
        RoleName parsed = parseRole(roleName);
        userPersistencePort.assignRole(userId, parsed);
        auditService.recordAction(AuditEventType.ROLE_GRANT, actorOrSelf(actorId, userId), userId,
                "USER", userId, true, parsed.name());
    }

    @Transactional
    public void revokeRole(Long userId, String roleName, Long actorId) {
        findOrThrow(userId);
        RoleName parsed = parseRole(roleName);
        if (parsed == RoleName.ADMIN) {
            if (actorId != null) {
                adminActionGuard.requireNotSelf(actorId, userId);
            }
            adminActionGuard.requireAnotherActiveAdmin(userId);
        }
        userPersistencePort.revokeRole(userId, parsed);
        sessionRevocationService.revokeAllSessions(userId);
        auditService.recordAction(AuditEventType.ROLE_REVOKE, actorOrSelf(actorId, userId), userId,
                "USER", userId, true, parsed.name());
    }

    /**
     * S3-02: resuelve {@code roleId -> RoleName} y delega en {@link #revokeRole} para garantizar
     * siempre B5 ({@link AdminActionGuard}), P2.5 (revocación de sesiones + {@code min_iat}) y M28 (auditoría).
     */
    @Transactional
    public void removeRole(Long userId, Long roleId, Long actorId) {
        if (roleId == null) {
            throw new InvalidStateException("roleId is required");
        }
        RoleName roleName = userPersistencePort.findRoleNameById(roleId.intValue())
                .orElseThrow(() -> new ResourceNotFoundException("Role not found with id: " + roleId));
        revokeRole(userId, roleName.name(), actorId);
    }

    /** S3-03: compensación si falla la creación de perfil/dirección en el monolito tras crear la cuenta. */
    public void compensateCreatedUser(Long userId) {
        userPersistencePort.deleteUserCompensation(userId);
    }

    @Transactional
    public void deleteUser(Long userId, Long actorId) {
        if (actorId != null && !actorId.equals(userId)) {
            adminActionGuard.requireAnotherActiveAdmin(userId);
        } else if (actorId != null) {
            // Un admin no puede auto-eliminarse dejando el sistema sin admins.
            adminActionGuard.requireAnotherActiveAdmin(userId);
        }
        User user = findOrThrow(userId);
        if (user.isDeleted()) {
            return;
        }
        user.softDelete();
        userPersistencePort.update(user);
        sessionRevocationService.revokeAllSessions(userId);
        auditService.recordAction(AuditEventType.ACCOUNT_DELETE, actorOrSelf(actorId, userId), userId,
                "USER", userId, true, null);
    }

    private User findOrThrow(Long userId) {
        return userPersistencePort.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));
    }

    private static Long actorOrSelf(Long actorId, Long userId) {
        return actorId != null ? actorId : userId;
    }

    private static RoleName parseRole(String roleName) {
        try {
            return RoleName.valueOf(roleName == null ? "" : roleName.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new InvalidStateException("Invalid role: " + roleName);
        }
    }
}
