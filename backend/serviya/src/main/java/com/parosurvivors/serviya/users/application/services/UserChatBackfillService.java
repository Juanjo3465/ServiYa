package com.parosurvivors.serviya.users.application.services;

import com.parosurvivors.serviya.users.api.UserChatBackfillApi;
import com.parosurvivors.serviya.users.application.ports.output.UserReadPort;
import com.parosurvivors.serviya.shared.events.application.ChatEventPublisher;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Backfill del estado de baneo del chat: por cada usuario baneado (y no borrado) emite
 * {@code user.suspended}. El directorio del chat lo construye el backfill de perfiles emitiendo
 * {@code user.updated} (que lo deja ACTIVE); esta suspensión va DESPUÉS para corregir a los baneados.
 * Los eventos se encolan en el outbox dentro de esta transacción; el relay los publica a
 * {@code serviya.users}. Orquestado una sola vez por {@code config.ChatBackfillRunner}.
 */
@Component
@RequiredArgsConstructor
public class UserChatBackfillService implements UserChatBackfillApi {

    /** El motivo viaja en el evento pero el chat solo marca el estado (no lo interpreta). */
    private static final String REASON = "backfill";

    private final UserReadPort userReadPort;
    private final ChatEventPublisher chatEventPublisher;

    @Override
    @Transactional
    public int backfillChatSuspensions() {
        List<Long> bannedUserIds = userReadPort.findBannedUserIds();
        for (Long userId : bannedUserIds) {
            chatEventPublisher.userSuspended(userId, REASON);
        }
        return bannedUserIds.size();
    }
}
