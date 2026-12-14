package com.parosurvivors.serviya.shared.idempotency.application;

import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Orquesta el protocolo de idempotencia (M31) sobre {@link IdempotencyStorePort}. No es transaccional: cada
 * operación del puerto commitea en su propia transacción (REQUIRES_NEW), de modo que la marca IN_PROGRESS es
 * visible para peticiones concurrentes y la respuesta solo se guarda tras el éxito del negocio.
 */
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final IdempotencyStorePort store;

    /**
     * Reclama la clave. Primera vez ⇒ {@link ClaimResult.Claimed}. Si ya existía: COMPLETED ⇒
     * {@link ClaimResult.Replay}; IN_PROGRESS ⇒ {@link ClaimResult.InProgress}.
     */
    public ClaimResult claim(Long userId, String scope, String key) {
        try {
            store.insertInProgress(userId, scope, key, LocalDateTime.now());
            return new ClaimResult.Claimed();
        } catch (DuplicateIdempotencyKeyException dup) {
            // Ya existe: decidir entre replay (COMPLETED) o en curso (IN_PROGRESS) leyendo la fila.
        }
        Optional<IdempotencyRecord> existing = store.find(userId, scope, key);
        if (existing.isEmpty()) {
            // Carrera rarísima: la fila se borró entre el insert fallido y la lectura. Dejar pasar como
            // primera vez (no bloquear al cliente); el peor caso es ejecutar una vez.
            return new ClaimResult.Claimed();
        }
        IdempotencyRecord record = existing.get();
        if (record.completed()) {
            return new ClaimResult.Replay(
                    record.responseStatus() != null ? record.responseStatus() : 200,
                    record.responseBody() != null ? record.responseBody() : "",
                    record.responseContentType(),
                    record.responseHeaders());
        }
        return new ClaimResult.InProgress();
    }

    public void complete(Long userId, String scope, String key, int status, String body, String contentType,
                         String headers) {
        store.markCompleted(userId, scope, key, status, body, contentType, headers);
    }

    public void release(Long userId, String scope, String key) {
        store.delete(userId, scope, key);
    }

    public int deleteOlderThan(LocalDateTime threshold) {
        return store.deleteOlderThan(threshold);
    }
}
