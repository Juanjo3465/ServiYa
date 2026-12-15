package com.parosurvivors.serviya.profiles.infrastructure.dto.form;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;

/**
 * Entrada web (Form) para crear una direccion. POST /api/v1/users/me/addresses (RF-009).
 * El userId se extrae del JWT. addressLine se cifra (AES-256-GCM) antes de persistir.
 */
@Schema(description = "Datos para crear una direccion")
public record CreateAddressForm(
        @NotBlank String addressLine,
        @NotBlank String city,
        @DecimalMin(value = "-90.0", message = "La latitud debe estar entre -90 y 90")
        @DecimalMax(value = "90.0", message = "La latitud debe estar entre -90 y 90")
        BigDecimal latitude,
        @DecimalMin(value = "-180.0", message = "La longitud debe estar entre -180 y 180")
        @DecimalMax(value = "180.0", message = "La longitud debe estar entre -180 y 180")
        BigDecimal longitude) {
}
