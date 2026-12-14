package com.parosurvivors.serviya.requests.api;

/**
 * Backfill de conversaciones del chat (CHAT-1): reemite cada solicitud existente como
 * {@code service_request.created} (con su estado actual) para que el chat abra la conversación de las
 * solicitudes anteriores a que el monolito empezara a publicar al bus. Operación one-shot, idempotente
 * en el chat (abre una conversación por solicitud).
 */
public interface RequestConversationBackfillApi {

    /** Reemite todas las solicitudes al bus; devuelve cuántas. */
    int backfillChatConversations();
}
