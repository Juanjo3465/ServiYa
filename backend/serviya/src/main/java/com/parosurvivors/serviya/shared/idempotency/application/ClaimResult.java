package com.parosurvivors.serviya.shared.idempotency.application;

/**
 * Resultado de intentar reclamar una clave de idempotencia (M31).
 * <ul>
 *   <li>{@link Claimed}: primera vez; el llamador debe ejecutar la operación.</li>
 *   <li>{@link InProgress}: otra petición con la misma clave aún se está ejecutando → responder 409.</li>
 *   <li>{@link Replay}: la operación ya se completó con éxito → devolver la respuesta guardada.</li>
 * </ul>
 */
public sealed interface ClaimResult {

    record Claimed() implements ClaimResult {}

    record InProgress() implements ClaimResult {}

    record Replay(int status, String body, String contentType, String headers) implements ClaimResult {}
}
