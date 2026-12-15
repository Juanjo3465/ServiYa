package com.parosurvivors.serviya.profiles.api;

/**
 * Backfill del directorio del chat (CHAT-1): reemite el estado actual de los perfiles como eventos de
 * integración para que el chat construya su {@code user_directory} con los usuarios que ya existían
 * antes de que el monolito empezara a publicar al bus. Operación one-shot, idempotente en el chat
 * (la proyección es un upsert por userId).
 */
public interface ChatDirectoryBackfillApi {

    /** Reemite todos los perfiles al bus; devuelve cuántos. */
    int backfillChatDirectory();
}
