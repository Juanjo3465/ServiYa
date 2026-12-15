package com.parosurvivors.serviya.users.infrastructure.dto.form;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * Entrada web (Form) para confirmar la verificación de email con el token del enlace (M27).
 * POST /api/v1/auth/verify-email. El token viaja en el body (no en query) por ser una credencial.
 */
@Schema(description = "Confirmación de verificación de email con token")
public record VerifyEmailForm(
        @NotBlank String token) {
}
