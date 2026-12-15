package com.parosurvivors.serviya.shared.events.infrastructure.inbox;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEventEntity, Long> {

    boolean existsByConsumerAndEventId(String consumer, String eventId);
}
