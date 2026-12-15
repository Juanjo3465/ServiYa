package com.parosurvivors.serviya.users.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;


import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;

/**
 * Cuenta de usuario (credenciales y estado de la cuenta). Mapea la tabla {@code users}.
 * Los roles son una vista de conveniencia (tabla puente {@code user_roles}); no son una
 * columna de esta tabla y el mapper de persistencia los ignora.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {
    private Long id;

    // Bloqueo optimista (B16): round-trip de @Version entidad<->dominio.
    private Integer version;
    private String email;
    private String passwordHash;
    @Builder.Default
    private Boolean banned = false;
    /** M27: el correo arranca sin verificar; se confirma con el token del enlace. */
    @Builder.Default
    private Boolean emailVerified = false;
    private LocalDateTime deletedAt;
    private LocalDateTime createdAt;

    /** Roles asignados (hidratados desde user_roles); no se persiste como columna de users. */
    @Builder.Default
    private List<RoleName> roles = new ArrayList<>();

    // =====================================================
    // BUSINESS METHODS
    // =====================================================

    public void ban() {
        this.banned = true;
    }

    public void unban() {
        this.banned = false;
    }

    public boolean isBanned() {
        return Boolean.TRUE.equals(banned);
    }

    public void softDelete() {
        this.deletedAt = LocalDateTime.now();
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    /** La cuenta puede operar: ni baneada ni eliminada. */
    public boolean isActive() {
        return !isBanned() && !isDeleted();
    }

    public void changeEmail(String newEmail) {
        if (newEmail == null || !newEmail.matches("^[A-Za-z0-9+_.-]+@(.+)$")) {
            throw new InvalidStateException("Invalid email format");
        }
        this.email = newEmail;
        // M27: un correo nuevo vuelve a estar sin verificar hasta que se confirme el nuevo enlace.
        this.emailVerified = false;
    }

    /** M27: marca el correo como verificado (consumido el token del enlace). */
    public void verifyEmail() {
        this.emailVerified = true;
    }

    public boolean isEmailVerified() {
        return Boolean.TRUE.equals(emailVerified);
    }

    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
    }

    public boolean hasRole(RoleName role) {
        return roles != null && roles.contains(role);
    }
}
