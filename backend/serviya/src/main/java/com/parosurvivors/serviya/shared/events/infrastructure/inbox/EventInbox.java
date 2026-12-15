package com.parosurvivors.serviya.shared.events.infrastructure.inbox;

import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Guarda de idempotencia para los listeners de eventos de dominio (inbox). Envuelve la aplicación de un
 * evento de modo que se ejecute como mucho UNA vez por {@code (consumer, eventId)}.
 *
 * <p>Cada intento corre en {@code REQUIRES_NEW} (vía {@link TransactionTemplate}): abre una transacción
 * propia (los listeners de métricas se disparan AFTER_COMMIT, fuera de toda transacción) y el servicio de
 * métricas, declarado {@code REQUIRED}, se une a ella. Así el registro en el inbox y la escritura de la
 * métrica confirman juntos o se revierten juntos.</p>
 *
 * <p>Caso normal (reentrega secuencial): el chequeo previo detecta el duplicado y no se aplica nada.
 * Caso de carrera (dos entregas a la vez, posible con un broker at-least-once): ambas pueden pasar el
 * chequeo, pero la restricción {@code UNIQUE(consumer, event_id)} hace fallar la confirmación de la
 * segunda y revierte su escritura de métrica, de modo que el efecto neto sigue siendo una sola vez.</p>
 *
 * <p><b>Lost-update (M40 / B7):</b> dos eventos DISTINTOS que tocan la MISMA fila de métrica a la vez
 * chocan en el {@code @Version} (optimistic lock). Antes, la excepción se logueaba en el listener
 * AFTER_COMMIT y el incremento se PERDÍA. Ahora cada intento se reintenta con backoff: como cada reintento
 * abre una transacción nueva, el {@code action} vuelve a LEER la fila (ya actualizada por el ganador) y
 * re-aplica su incremento sobre el valor fresco, por lo que ningún incremento se pierde.</p>
 */
@Component
public class EventInbox {

    private static final Logger log = LoggerFactory.getLogger(EventInbox.class);

    /** Nº máximo de intentos (1 original + reintentos) ante conflicto de bloqueo optimista. */
    private static final int MAX_ATTEMPTS = 5;
    /** Backoff base en ms; crece lineal por intento y lleva un jitter para desincronizar colisiones. */
    private static final long BASE_BACKOFF_MS = 15L;

    private final ProcessedEventRepository repository;
    private final TransactionTemplate txTemplate;

    public EventInbox(ProcessedEventRepository repository, PlatformTransactionManager txManager) {
        this.repository = repository;
        this.txTemplate = new TransactionTemplate(txManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Aplica {@code action} a lo sumo una vez por {@code (consumer, eventId)}, reintentando ante conflicto
     * de bloqueo optimista para no perder incrementos concurrentes sobre la misma fila.
     */
    public void runOnce(String consumer, String eventId, Runnable action) {
        for (int attempt = 1; ; attempt++) {
            try {
                txTemplate.executeWithoutResult(status -> applyOnce(consumer, eventId, action));
                return;
            } catch (OptimisticLockingFailureException | CannotAcquireLockException ex) {
                if (attempt >= MAX_ATTEMPTS) {
                    log.warn("Reintentos agotados ({}) aplicando evento {} en {}: {}",
                            MAX_ATTEMPTS, eventId, consumer, ex.toString());
                    throw ex;
                }
                log.debug("Conflicto de bloqueo aplicando evento {} en {} (intento {}/{}); se reintenta",
                        eventId, consumer, attempt, MAX_ATTEMPTS);
                backoff(attempt);
            }
        }
    }

    /** Cuerpo transaccional de un intento: chequeo de idempotencia + registro en el inbox + acción. */
    private void applyOnce(String consumer, String eventId, Runnable action) {
        if (eventId == null) {
            // Evento sin identidad (p. ej. construido por una ruta antigua): no se puede deduplicar, pero
            // no debe perderse. Se aplica sin registrar en el inbox.
            log.warn("Evento para {} sin eventId; se aplica sin idempotencia", consumer);
            action.run();
            return;
        }
        if (repository.existsByConsumerAndEventId(consumer, eventId)) {
            log.debug("Evento {} ya aplicado por {}; se omite (idempotencia)", eventId, consumer);
            return;
        }
        ProcessedEventEntity row = new ProcessedEventEntity();
        row.setConsumer(consumer);
        row.setEventId(eventId);
        row.setProcessedAt(LocalDateTime.now());
        repository.save(row);
        action.run();
    }

    private void backoff(int attempt) {
        long millis = BASE_BACKOFF_MS * attempt + (long) (Math.random() * BASE_BACKOFF_MS);
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrumpido durante el backoff del inbox", ie);
        }
    }
}
