package com.parosurvivors.serviya.profiles.application.services;

import com.parosurvivors.serviya.profiles.api.ChatDirectoryBackfillApi;
import com.parosurvivors.serviya.profiles.application.ports.output.UserProfilePersistencePort;
import com.parosurvivors.serviya.profiles.domain.UserProfile;
import com.parosurvivors.serviya.shared.events.application.ChatEventPublisher;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Backfill del directorio del chat: por cada perfil existente emite un evento {@code user.updated}
 * (mismo efecto que {@code user.registered} en el chat: upsert de la proyección por userId, sin
 * requerir el rol). Los eventos se encolan en el outbox dentro de esta transacción; el relay los
 * publica a {@code serviya.users}. Orquestado una sola vez por {@code config.ChatBackfillRunner}.
 */
@Component
@RequiredArgsConstructor
public class ChatDirectoryBackfillService implements ChatDirectoryBackfillApi {

    private final UserProfilePersistencePort userProfilePersistencePort;
    private final ChatEventPublisher chatEventPublisher;

    @Override
    @Transactional
    public int backfillChatDirectory() {
        List<UserProfile> profiles = userProfilePersistencePort.findAll();
        for (UserProfile profile : profiles) {
            chatEventPublisher.userUpdated(
                    profile.getUserId(), profile.getFullName(), profile.getProfilePhotoUrl());
        }
        return profiles.size();
    }
}
