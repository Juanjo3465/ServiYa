package com.parosurvivors.serviya.shared.idempotency.application;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Puerto de salida del almacén de claves de idempotencia (M31). Cada operación corre en su PROPIA transacción
 * (REQUIRES_NEW en el adaptador) para ser independiente de la transacción de negocio: la marca IN_PROGRESS
 * debe quedar commiteada y visible para peticiones concurrentes antes de ejecutar el negocio.
 */
public interface IdempotencyStorePort {

    /**
     * Inserta una fila IN_PROGRESS para {@code (userId, scope, key)}. Si ya existía (violación de la clave
     * única) lanza {@link DuplicateIdempotencyKeyException} → el llamador debe leer el estado con
     * {@link #find}. Corre en su propia transacción (REQUIRES_NEW) y hace flush para detectar el duplicado
     * dentro del método (no al commit).
     */
    void insertInProgress(Long userId, String scope, String key, LocalDateTime now);

    Optional<IdempotencyRecord> find(Long userId, String scope, String key);

    /** Marca la fila como COMPLETED guardando la respuesta a repetir (status + body + content-type + cabeceras). */
    void markCompleted(Long userId, String scope, String key, int status, String body, String contentType,
                       String headers);

    /** Borra la fila (p. ej. tras un fallo, para permitir reintento con la misma clave). */
    void delete(Long userId, String scope, String key);

    /** Limpieza: borra filas creadas antes de {@code threshold}. Devuelve cuántas borró. */
    int deleteOlderThan(LocalDateTime threshold);
}
