package com.parosurvivors.serviya.shared.idempotency.application;

/**
 * Señala que {@code (userId, scope, key)} ya existía al intentar reclamar la clave (M31). La lanza el
 * adaptador (traduciendo la violación de la clave única) para que {@link IdempotencyService} decida entre
 * replay (COMPLETED) o 409 (IN_PROGRESS) sin acoplarse al tipo de excepción de Spring Data.
 */
public class DuplicateIdempotencyKeyException extends RuntimeException {
    public DuplicateIdempotencyKeyException() {
        super("La clave de idempotencia ya existe");
    }
}
