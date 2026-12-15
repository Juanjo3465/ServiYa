package com.parosurvivors.serviya.metrics.application.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.parosurvivors.serviya.metrics.application.ports.output.ClientMetricsPersistencePort;
import com.parosurvivors.serviya.metrics.domain.ClientMetrics;
import com.parosurvivors.serviya.shared.exceptions.ResourceNotFoundException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Lógica de aplicación de métricas de cliente (M24): find-or-create, contadores, agregación de rating y
 * reversos con piso en 0. Es el módulo donde vive el lost-update (§3.2); la concurrencia la cubre
 * {@code EventInboxTest} (reintento ante conflicto de bloqueo optimista).
 */
@ExtendWith(MockitoExtension.class)
class ClientMetricsServiceTest {

    private static final Long CLIENT_ID = 10L;

    @Mock private ClientMetricsPersistencePort port;
    @InjectMocks private ClientMetricsService service;

    @Test
    void applyFeedbackSubmitted_onNewClient_createsRowAndAggregates() {
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());

        service.applyClientFeedbackSubmitted(CLIENT_ID, 4, true, 2, 1);

        ArgumentCaptor<ClientMetrics> captor = ArgumentCaptor.forClass(ClientMetrics.class);
        verify(port).save(captor.capture());
        ClientMetrics saved = captor.getValue();
        assertThat(saved.getClientId()).isEqualTo(CLIENT_ID);
        assertThat(saved.getAverageRating()).isEqualByComparingTo("4.00");
        assertThat(saved.getTotalRatings()).isEqualTo(1);
        assertThat(saved.getTotalComments()).isEqualTo(1);
        assertThat(saved.getTotalPositiveTags()).isEqualTo(2);
        assertThat(saved.getTotalNegativeTags()).isEqualTo(1);
    }

    @Test
    void applyFeedbackSubmitted_onExistingClient_updatesInPlace() {
        ClientMetrics existing = ClientMetrics.builder()
                .id(1L).clientId(CLIENT_ID).totalComments(5).build();
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.of(existing));

        service.applyClientFeedbackSubmitted(CLIENT_ID, null, true, 0, 0);

        ArgumentCaptor<ClientMetrics> captor = ArgumentCaptor.forClass(ClientMetrics.class);
        verify(port).update(captor.capture());
        verify(port, never()).save(any());
        assertThat(captor.getValue().getTotalComments()).isEqualTo(6);
        // rating null -> no se toca la agregación
        assertThat(captor.getValue().getTotalRatings()).isZero();
    }

    @Test
    void applyFeedbackReverted_recomputesRatingAndFloorsCounters() {
        ClientMetrics existing = ClientMetrics.builder()
                .id(1L).clientId(CLIENT_ID)
                .averageRating(new java.math.BigDecimal("4.00")).totalRatings(2)
                .totalComments(3).totalPositiveTags(1).totalNegativeTags(0).build();
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.of(existing));

        // revierte un rating de 4, un comentario y 2 tags positivos (debe hacer piso en 0, no -1)
        service.applyClientFeedbackReverted(CLIENT_ID, 4, true, 2, 0);

        ArgumentCaptor<ClientMetrics> captor = ArgumentCaptor.forClass(ClientMetrics.class);
        verify(port).update(captor.capture());
        ClientMetrics m = captor.getValue();
        assertThat(m.getTotalRatings()).isEqualTo(1);
        assertThat(m.getAverageRating()).isEqualByComparingTo("4.00"); // (4*2 - 4) / 1
        assertThat(m.getTotalComments()).isEqualTo(2);
        assertThat(m.getTotalPositiveTags()).isZero(); // 1 - 2 => piso en 0
    }

    @Test
    void applyFeedbackReverted_whenNoRow_doesNothing() {
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());

        service.applyClientFeedbackReverted(CLIENT_ID, 5, true, 1, 1);

        verify(port, never()).update(any());
        verify(port, never()).save(any());
    }

    @Test
    void applyRequestStatusChanged_accepted_incrementsAcceptedCounter() {
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());

        service.applyRequestStatusChanged(CLIENT_ID, "ACCEPTED");

        ArgumentCaptor<ClientMetrics> captor = ArgumentCaptor.forClass(ClientMetrics.class);
        verify(port).save(captor.capture());
        assertThat(captor.getValue().getTotalAcceptedRequests()).isEqualTo(1);
    }

    @Test
    void applyRequestStatusChanged_statusWithoutCounter_persistsNothing() {
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());

        service.applyRequestStatusChanged(CLIENT_ID, "PENDING");

        // el servicio hace find-or-create antes del switch, pero un estado sin contador NO persiste nada
        verify(port, never()).save(any());
        verify(port, never()).update(any());
    }

    @Test
    void applyRequestStatusChanged_null_isNoop() {
        service.applyRequestStatusChanged(CLIENT_ID, null);

        verify(port, never()).save(any());
        verify(port, never()).update(any());
    }

    @Test
    void incrementRequestsSent_incrementsAndPersists() {
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());

        service.incrementRequestsSent(CLIENT_ID);

        ArgumentCaptor<ClientMetrics> captor = ArgumentCaptor.forClass(ClientMetrics.class);
        verify(port).save(captor.capture());
        assertThat(captor.getValue().getTotalRequestsSent()).isEqualTo(1);
    }

    @Test
    void initializeMetrics_isIdempotent() {
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());
        service.initializeMetrics(CLIENT_ID);
        verify(port).save(any());

        // segunda vez: ya existe -> no vuelve a crear
        when(port.findByClientId(CLIENT_ID)).thenReturn(
                Optional.of(ClientMetrics.builder().id(1L).clientId(CLIENT_ID).build()));
        service.initializeMetrics(CLIENT_ID);
        verify(port).save(any()); // sigue siendo 1 sola invocación
    }

    @Test
    void getAllMetrics_whenAbsent_throwsNotFound() {
        when(port.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getAllMetrics(CLIENT_ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
