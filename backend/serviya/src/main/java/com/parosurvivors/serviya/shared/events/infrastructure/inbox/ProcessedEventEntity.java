package com.parosurvivors.serviya.shared.events.infrastructure.inbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * Inbox de idempotencia: registra qué eventos ya aplicó cada consumidor para no procesarlos dos veces
 * (patrón inbox). La clave es {@code (consumer, event_id)}: el MISMO evento lo consumen varios listeners
 * (p. ej. un cambio de estado alimenta métricas de cliente y de oferente), y cada uno debe poder
 * aplicarlo una vez, de forma independiente.
 *
 * <p>Hoy los eventos son in-process (entrega única), así que el inbox no cambia el resultado; su razón
 * de ser es dejar seguros los listeners para cuando estos eventos viajen por un broker at-least-once
 * (M3), donde un mismo evento puede entregarse más de una vez.</p>
 *
 * <p>La fila se inserta en la MISMA transacción que la escritura de la métrica ({@link EventInbox} corre
 * {@code REQUIRES_NEW} y los servicios de métricas se unen a ella): o se aplican ambas o ninguna. La
 * restricción {@code UNIQUE} es la garantía real ante una carrera; si dos entregas concurrentes pasan el
 * chequeo previo, la segunda falla al confirmar y su escritura de métrica se revierte.</p>
 */
@Entity
@Table(name = "processed_events",
        uniqueConstraints = @UniqueConstraint(name = "uk_processed_events_consumer_event",
                columnNames = {"consumer", "event_id"}))
@Getter
@Setter
public class ProcessedEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "consumer", nullable = false, length = 80)
    private String consumer;

    @Column(name = "event_id", nullable = false, length = 36)
    private String eventId;

    @Column(name = "processed_at", nullable = false)
    private LocalDateTime processedAt;
}
