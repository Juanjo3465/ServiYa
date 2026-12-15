package com.parosurvivors.identity.shared.dto;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

/**
 * Cuerpo de error de {@code identity-service}, alineado con el contrato 4.4
 * ({@code status, error, code, message, correlationId, path, timestamp}; Invariante #2 de
 * {@code CHECKLIST-TRANSVERSAL-SERVICIOS.md} / M30 / M42).
 */
@Getter
@Setter
@AllArgsConstructor
@Builder
public class ErrorResponse {
    private int status;
    private String error;
    private String code;
    private String message;
    private String correlationId;
    private String path;
    private LocalDateTime timestamp;
}
