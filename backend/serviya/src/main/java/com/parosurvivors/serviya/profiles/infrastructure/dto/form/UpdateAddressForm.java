package com.parosurvivors.serviya.profiles.infrastructure.dto.form;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;

/**
 * Entrada web (Form) de actualizacion parcial de una direccion. PATCH /api/v1/addresses/{id} (RF-009).
 * Solo campos no-nulos. El id va en el path; el dueno se verifica en el servicio.
 * M30: rangos geográficos validados cuando el campo viene (PATCH parcial, por eso sin @NotNull).
 */
@Schema(description = "Campos editables de una direccion (PATCH parcial)")
public record UpdateAddressForm(
        String addressLine,
        String city,
        @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
        @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude) {
}
