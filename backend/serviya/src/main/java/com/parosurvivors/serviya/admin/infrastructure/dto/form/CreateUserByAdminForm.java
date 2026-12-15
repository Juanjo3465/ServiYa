package com.parosurvivors.serviya.admin.infrastructure.dto.form;

import com.parosurvivors.serviya.shared.validation.StrongPassword;
import com.parosurvivors.serviya.shared.validation.ValidationPatterns;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Entrada web (Form) para crear un usuario desde el panel admin. POST /api/v1/admin/users.
 * El adminId se extrae del JWT. El rol va en el body y puede ser cualquiera, incluido ADMIN (crear un ADMIN
 * de cuenta nueva); la promocion de una cuenta existente a ADMIN va por grantRoleByAdmin.
 */
@Schema(description = "Datos para crear un usuario (admin)")
public record CreateUserByAdminForm(
        @NotBlank @Email String email,
        @NotBlank @StrongPassword String password,
        @NotBlank String fullName,
        @NotBlank String role,
        @Pattern(regexp = ValidationPatterns.DOCUMENT_TYPE_OPTIONAL, flags = Pattern.Flag.CASE_INSENSITIVE,
                message = ValidationPatterns.DOCUMENT_TYPE_MESSAGE)
        String documentType,
        @Pattern(regexp = ValidationPatterns.DOCUMENT_NUMBER_OPTIONAL, message = ValidationPatterns.DOCUMENT_NUMBER_MESSAGE)
        String documentNumber,
        @Pattern(regexp = ValidationPatterns.PHONE, message = ValidationPatterns.PHONE_MESSAGE)
        String phone) {
}
