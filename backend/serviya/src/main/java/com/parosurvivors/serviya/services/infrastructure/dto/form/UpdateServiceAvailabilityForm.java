package com.parosurvivors.serviya.services.infrastructure.dto.form;

import java.time.LocalTime;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Schema(description = "Campos editables de la disponibilidad de un servicio (PATCH parcial)")
public record UpdateServiceAvailabilityForm (

    @Min(0) @Max(6) byte weekDay,
    LocalTime startTime,
    LocalTime endTime,
    boolean isActive

){}
