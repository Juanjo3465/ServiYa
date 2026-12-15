package com.parosurvivors.serviya.config;

import com.parosurvivors.serviya.profiles.api.ChatDirectoryBackfillApi;
import com.parosurvivors.serviya.requests.api.RequestConversationBackfillApi;
import com.parosurvivors.serviya.users.api.UserChatBackfillApi;
import com.parosurvivors.serviya.shared.events.infrastructure.inbox.ProcessedEventEntity;
import com.parosurvivors.serviya.shared.events.infrastructure.inbox.ProcessedEventRepository;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Backfill one-shot de CHAT-1: al arrancar, reemite al bus el estado actual de perfiles y solicitudes
 * para que el chat (que empezó a consumir después) construya su directorio y abra las conversaciones de
 * los datos que ya existían. Vive en {@code config} (raíz de composición): es el único punto autorizado
 * a orquestar varios módulos, y llama a cada uno solo por su {@code api}.
 *
 * <p>Se ejecuta UNA vez: un marcador en {@code processed_events} ({@code consumer='chat-backfill'}) lo
 * registra tras completarse. Reutiliza el outbox, así que si el broker está caído los eventos esperan y
 * se publican luego. Re-ejecutarlo sería inocuo de todos modos: el chat es idempotente (abre una
 * conversación por solicitud y hace upsert del perfil por userId). Se puede desactivar con
 * {@code serviya.chat.backfill.enabled=false} (p. ej. en tests).</p>
 */
@Component
@RequiredArgsConstructor
public class ChatBackfillRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ChatBackfillRunner.class);
    private static final String CONSUMER = "chat-backfill";
    private static final String MARKER = "v1";

    private final ChatDirectoryBackfillApi directoryBackfill;
    private final UserChatBackfillApi suspensionBackfill;
    private final RequestConversationBackfillApi conversationBackfill;
    private final ProcessedEventRepository marker;

    @Value("${serviya.chat.backfill.enabled:true}")
    private boolean enabled;

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("Backfill de chat (CHAT-1) deshabilitado por configuración; se omite");
            return;
        }
        if (marker.existsByConsumerAndEventId(CONSUMER, MARKER)) {
            log.debug("Backfill de chat (CHAT-1) ya ejecutado; se omite");
            return;
        }
        int profiles = directoryBackfill.backfillChatDirectory();
        // Después del directorio (que deja los perfiles ACTIVE): corrige a los baneados.
        int suspended = suspensionBackfill.backfillChatSuspensions();
        int requests = conversationBackfill.backfillChatConversations();

        ProcessedEventEntity row = new ProcessedEventEntity();
        row.setConsumer(CONSUMER);
        row.setEventId(MARKER);
        row.setProcessedAt(LocalDateTime.now());
        marker.save(row);

        log.info("Backfill de chat (CHAT-1) completado: {} perfiles -> user.updated, {} baneados -> "
                + "user.suspended, {} solicitudes -> service_request.created (encolados en el outbox)",
                profiles, suspended, requests);
    }
}
