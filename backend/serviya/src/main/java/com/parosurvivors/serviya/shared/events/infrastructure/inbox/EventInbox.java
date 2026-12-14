package com.parosurvivors.serviya.shared.events.infrastructure.inbox;

import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Guarda de idempotencia para los listeners de eventos de dominio (inbox). Envuelve la aplicación de un
 * evento de modo que se ejecute como mucho UNA vez por {@code (consumer, eventId)}.
 *
 * <p>Corre en {@code REQUIRES_NEW}: abre una transacción propia (los listeners de métricas se disparan
 * AFTER_COMMIT, fuera de toda transacción) y el servicio de métricas, declarado {@code REQUIRED}, se une
 * a ella. Así el registro en el inbox y la escritura de la métrica confirman juntos o se revierten
 * juntos. Antes cada servicio era {@code REQUIRES_NEW}; ahora el límite transaccional lo fija el inbox.</p>
 *
 * <p>Caso normal (reentrega secuencial): el chequeo previo detecta el duplicado y no se aplica nada.
 * Caso de carrera (dos entregas a la vez, posible con un broker at-least-once): ambas pueden pasar el
 * chequeo, pero la restricción {@code UNIQUE(consumer, event_id)} hace fallar la confirmación de la
 * segunda y revierte su escritura de métrica, de modo que el efecto neto sigue siendo una sola vez.</p>
 */
@Component
@RequiredArgsConstructor
public class EventInbox {

    private static final Logger log = LoggerFactory.getLogger(EventInbox.class);

    private final ProcessedEventRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void runOnce(String consumer, String eventId, Runnable action) {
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
}
