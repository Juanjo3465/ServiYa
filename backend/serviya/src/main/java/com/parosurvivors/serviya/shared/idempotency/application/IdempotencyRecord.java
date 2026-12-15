package com.parosurvivors.serviya.shared.idempotency.application;

/**
 * Fila de idempotencia tal como la ve la aplicación (M31). {@code completed=false} ⇒ IN_PROGRESS (los
 * campos de respuesta son nulos); {@code completed=true} ⇒ COMPLETED con la respuesta guardada.
 */
public record IdempotencyRecord(
        boolean completed,
        Integer responseStatus,
        String responseBody,
        String responseContentType,
        String responseHeaders) {
}
