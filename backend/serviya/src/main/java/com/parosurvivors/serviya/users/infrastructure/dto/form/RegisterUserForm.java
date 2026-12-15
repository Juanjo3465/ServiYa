package com.parosurvivors.serviya.users.infrastructure.dto.form;

import com.parosurvivors.serviya.shared.validation.StrongPassword;
import com.parosurvivors.serviya.shared.validation.ValidationPatterns;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

/**
 * Entrada web (Form) de registro de un nuevo usuario. POST /api/v1/auth/register (RF-002, RF-004).
 * Agrupa credenciales + datos de perfil + rol deseado + consentimiento; el servicio delega la
 * creacion comun en UserCreationService.createUserAccount.
 */
@Schema(description = "Datos de registro de un nuevo usuario (CLIENT u OFFERER)")
public record RegisterUserForm(
        @NotBlank @Email String email,
        @NotBlank @StrongPassword String password,
        @NotBlank String fullName,
        // Rol deseado: CLIENT u OFFERER (nunca ADMIN). Va en el body, no en query.
        @NotBlank String role,
        @NotBlank
        @Pattern(regexp = ValidationPatterns.DOCUMENT_TYPE, flags = Pattern.Flag.CASE_INSENSITIVE,
                message = ValidationPatterns.DOCUMENT_TYPE_MESSAGE)
        String documentType,
        @NotBlank
        @Pattern(regexp = ValidationPatterns.DOCUMENT_NUMBER, message = ValidationPatterns.DOCUMENT_NUMBER_MESSAGE)
        String documentNumber,
        @Pattern(regexp = ValidationPatterns.PHONE, message = ValidationPatterns.PHONE_MESSAGE)
        String phone,
        @NotNull Boolean acceptedTerms,

        // --- Direccion principal (opcional) ---
        // Si se envia, se crea en la MISMA transaccion del registro y queda como direccion principal,
        // de modo que el usuario entra con su direccion ya cargada en "Mis direcciones".
        // Los cuatro campos van juntos: la tabla addresses exige coordenadas (lat/lng NOT NULL), asi que
        // una linea de direccion sin coordenadas no es persistible. Si falta alguno, se ignora el bloque.
        @Schema(description = "Direccion (se cifra con AES-256-GCM)") String addressLine,
        String city,
        @DecimalMin(value = "-90.0", message = "La latitud debe estar entre -90 y 90")
        @DecimalMax(value = "90.0", message = "La latitud debe estar entre -90 y 90")
        BigDecimal latitude,
        @DecimalMin(value = "-180.0", message = "La longitud debe estar entre -180 y 180")
        @DecimalMax(value = "180.0", message = "La longitud debe estar entre -180 y 180")
        BigDecimal longitude) {
}
