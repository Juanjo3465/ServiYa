package com.parosurvivors.identity.application.ports.output;

import java.util.Map;
import java.util.Set;

/**
 * Puerto de salida para despachar notificaciones transaccionales (bienvenida, verificación de email,
 * reset de contraseña, cambio de contraseña). En Fase 8A se resuelve vía llamada interna al monolito
 * (que escribe en {@code notification_outbox} con su {@code NOTIFICATIONS_PAYLOAD_KEY}); en Fase 8B se
 * sustituirá por outbox/eventos propios de identidad sin tocar la lógica de aplicación.
 */
public interface NotificationDispatchPort {
    void dispatch(Long userId, String type, String title, String message,
                  String entityType, Long entityId, Set<String> channels, Map<String, String> protectedData);
}
