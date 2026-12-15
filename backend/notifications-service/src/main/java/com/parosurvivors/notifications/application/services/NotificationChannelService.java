package com.parosurvivors.notifications.application.services;

import com.parosurvivors.notifications.application.ports.input.NotificationChannelServicePort;
import com.parosurvivors.notifications.application.ports.output.NotificationChannelPersistencePort;
import com.parosurvivors.notifications.domain.NotificationChannel;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Catálogo de canales de notificación (2 canales estáticos: {@code INTERNAL}, {@code EMAIL}).
 * Cacheado en memoria local (F6-24) sin depender de {@code redis-cache}.
 */
@Component
@RequiredArgsConstructor
public class NotificationChannelService implements NotificationChannelServicePort {

    private final NotificationChannelPersistencePort notificationChannelPersistencePort;
    private volatile List<NotificationChannel> cachedChannels;

    @Override
    public List<NotificationChannel> getChannels() {
        List<NotificationChannel> local = cachedChannels;
        if (local == null) {
            synchronized (this) {
                local = cachedChannels;
                if (local == null) {
                    List<NotificationChannel> loaded = notificationChannelPersistencePort.findAll();
                    // Solo cacheamos si hay canales cargados (evita congelar lista vacía durante bootstrap).
                    if (loaded != null && !loaded.isEmpty()) {
                        local = List.copyOf(loaded);
                        cachedChannels = local;
                    } else {
                        return loaded != null ? loaded : List.of();
                    }
                }
            }
        }
        return local;
    }

    @Override
    public Optional<NotificationChannel> findByName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        List<NotificationChannel> channels = getChannels();
        if (!channels.isEmpty()) {
            return channels.stream()
                    .filter(ch -> name.equalsIgnoreCase(ch.getName()))
                    .findFirst();
        }
        return notificationChannelPersistencePort.findByName(name);
    }
}
