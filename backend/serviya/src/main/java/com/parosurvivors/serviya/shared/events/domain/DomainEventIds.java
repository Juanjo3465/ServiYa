package com.parosurvivors.serviya.shared.events.domain;

import java.util.UUID;

/**
 * Genera la identidad única de cada ocurrencia de un evento de dominio. Ese id nace con el evento
 * (en el servicio que lo publica) y es su clave de idempotencia: si el mismo evento se entrega más de
 * una vez (p. ej. al pasar a un broker at-least-once), el inbox de métricas lo reconoce y no lo aplica
 * dos veces. Dos ocurrencias legítimas del mismo tipo (p. ej. dos cambios de estado de la misma
 * solicitud) reciben ids distintos, así que sí se cuentan ambas.
 */
public final class DomainEventIds {

    private DomainEventIds() {
    }

    public static String newId() {
        return UUID.randomUUID().toString();
    }
}
