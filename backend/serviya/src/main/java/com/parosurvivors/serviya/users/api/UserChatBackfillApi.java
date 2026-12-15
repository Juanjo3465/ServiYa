package com.parosurvivors.serviya.users.api;

/**
 * Backfill del estado de baneo para el chat (CHAT-1): reemite {@code user.suspended} por cada usuario
 * actualmente baneado, para que el directorio del chat marque como suspendidos a los que ya lo estaban
 * antes de que el monolito empezara a publicar al bus. Operación one-shot, idempotente en el chat
 * (suspender es un cambio de estado por userId).
 */
public interface UserChatBackfillApi {

    /** Reemite {@code user.suspended} para cada usuario baneado; devuelve cuántos. */
    int backfillChatSuspensions();
}
