package com.parosurvivors.serviya.profiles.infrastructure.dto.form;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;

/**
 * Entrada web (Form) de actualizacion parcial de una direccion. PATCH /api/v1/addresses/{id} (RF-009).
 * Solo campos no-nulos. El id va en el path; el dueno se verifica en el servicio.
 */
@Schema(description = "Campos editables de una direccion (PATCH parcial)")
public record UpdateAddressForm(
        String addressLine,
        String city,
        @DecimalMin(value = "-90.0", message = "La latitud debe estar entre -90 y 90")
        @DecimalMax(value = "90.0", message = "La latitud debe estar entre -90 y 90")
        BigDecimal latitude,
        @DecimalMin(value = "-180.0", message = "La longitud debe estar entre -180 y 180")
        @DecimalMax(value = "180.0", message = "La longitud debe estar entre -180 y 180")
        BigDecimal longitude) {
}
