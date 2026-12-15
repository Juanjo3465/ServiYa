package com.parosurvivors.serviya.profiles.infrastructure.dto.form;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;

/**
 * Entrada web (Form) para crear una direccion. POST /api/v1/users/me/addresses (RF-009).
 * El userId se extrae del JWT. addressLine se cifra (AES-256-GCM) antes de persistir.
 * M30: se validan los rangos geográficos de las coordenadas (lat [-90,90], lng [-180,180]) cuando vienen.
 */
@Schema(description = "Datos para crear una direccion")
public record CreateAddressForm(
        @NotBlank String addressLine,
        @NotBlank String city,
        @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
        @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude) {
}
