package com.parosurvivors.serviya.requests.application.services;

import com.parosurvivors.serviya.requests.api.RequestConversationBackfillApi;
import com.parosurvivors.serviya.requests.application.ports.output.ServiceRequestReadPort;
import com.parosurvivors.serviya.requests.domain.ServiceRequest;
import com.parosurvivors.serviya.shared.events.application.ChatEventPublisher;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Backfill de conversaciones del chat: por cada solicitud existente emite {@code service_request.created}
 * con su estado ACTUAL (el chat abre la conversación y, si el estado es terminal, la deja en solo
 * lectura). Los eventos se encolan en el outbox dentro de esta transacción; el relay los publica a
 * {@code serviya.requests}. Orquestado una sola vez por {@code config.ChatBackfillRunner}.
 */
@Component
@RequiredArgsConstructor
public class RequestConversationBackfillService implements RequestConversationBackfillApi {

    private final ServiceRequestReadPort serviceRequestReadPort;
    private final ChatEventPublisher chatEventPublisher;

    @Override
    @Transactional
    public int backfillChatConversations() {
        List<ServiceRequest> requests = serviceRequestReadPort.findAll();
        for (ServiceRequest request : requests) {
            chatEventPublisher.requestCreated(
                    request.getId(),
                    request.getClientId(),
                    request.getOffererId(),
                    request.getServiceId(),
                    request.getStatus() == null ? null : request.getStatus().name(),
                    request.getCreatedAt());
        }
        return requests.size();
    }
}
