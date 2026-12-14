package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import com.parosurvivors.serviya.shared.idempotency.application.DuplicateIdempotencyKeyException;
import com.parosurvivors.serviya.shared.idempotency.application.IdempotencyRecord;
import com.parosurvivors.serviya.shared.idempotency.application.IdempotencyStorePort;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adaptador de persistencia del almacén de idempotencia (M31). Cada método abre su PROPIA transacción
 * (REQUIRES_NEW) para commitear independientemente del negocio: así la marca IN_PROGRESS es visible de
 * inmediato para peticiones concurrentes, y la respuesta solo se persiste tras el éxito.
 */
@Component
@RequiredArgsConstructor
public class IdempotencyStoreAdapter implements IdempotencyStorePort {

    private static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    private static final String STATUS_COMPLETED = "COMPLETED";

    private final IdempotencyKeyRepository repository;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void insertInProgress(Long userId, String scope, String key, LocalDateTime now) {
        IdempotencyKeyEntity entity = new IdempotencyKeyEntity();
        entity.setUserId(userId);
        entity.setScope(scope);
        entity.setIdemKey(key);
        entity.setStatus(STATUS_IN_PROGRESS);
        entity.setCreatedAt(now);
        try {
            // saveAndFlush: fuerza el chequeo de la clave única DENTRO del método (no al commit), para
            // capturar el duplicado aquí y salir lanzando (la tx REQUIRES_NEW revierte limpio, sin
            // dejar la tx 'rollback-only' con un retorno normal).
            repository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException();
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<IdempotencyRecord> find(Long userId, String scope, String key) {
        return repository.findByUserIdAndScopeAndIdemKey(userId, scope, key)
                .map(e -> new IdempotencyRecord(
                        STATUS_COMPLETED.equals(e.getStatus()),
                        e.getResponseStatus(),
                        e.getResponseBody(),
                        e.getResponseContentType(),
                        e.getResponseHeaders()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markCompleted(Long userId, String scope, String key, int status, String body, String contentType,
                              String headers) {
        repository.findByUserIdAndScopeAndIdemKey(userId, scope, key).ifPresent(e -> {
            e.setStatus(STATUS_COMPLETED);
            e.setResponseStatus(status);
            e.setResponseBody(body);
            e.setResponseContentType(contentType);
            e.setResponseHeaders(headers);
        });
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void delete(Long userId, String scope, String key) {
        repository.deleteByUserIdAndScopeAndIdemKey(userId, scope, key);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int deleteOlderThan(LocalDateTime threshold) {
        return repository.deleteByCreatedAtBefore(threshold);
    }
}
