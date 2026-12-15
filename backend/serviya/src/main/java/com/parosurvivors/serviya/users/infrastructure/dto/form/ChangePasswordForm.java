package com.parosurvivors.serviya.users.infrastructure.dto.form;

import com.parosurvivors.serviya.shared.validation.StrongPassword;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * Entrada web (Form) para cambiar la contrasena propia. PATCH /api/v1/users/me/password (RF-007).
 * El userId NO viaja aqui: se extrae del JWT en el controller.
 */
@Schema(description = "Cambio de contrasena del usuario autenticado")
public record ChangePasswordForm(
        @NotBlank String currentPassword,
        @NotBlank @StrongPassword String newPassword) {
}
