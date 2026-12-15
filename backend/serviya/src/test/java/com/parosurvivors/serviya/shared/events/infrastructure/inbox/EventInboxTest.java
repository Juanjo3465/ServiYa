package com.parosurvivors.serviya.shared.events.infrastructure.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Idempotencia y reintento del inbox (M40 / B7). El {@link PlatformTransactionManager} se mockea para que
 * {@code TransactionTemplate} ejecute el callback sin una BD real; así se verifica que un conflicto de
 * bloqueo optimista se reintenta (re-aplicando la acción) en vez de perderse.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EventInboxTest {

    private static final String CONSUMER = "client-metrics";
    private static final String EVENT_ID = "evt-1";

    @Mock private ProcessedEventRepository repository;
    @Mock private PlatformTransactionManager txManager;

    private EventInbox inbox;

    @BeforeEach
    void setUp() {
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
        inbox = new EventInbox(repository, txManager);
    }

    @Test
    void runOnce_firstDelivery_appliesActionAndRecordsInbox() {
        when(repository.existsByConsumerAndEventId(CONSUMER, EVENT_ID)).thenReturn(false);
        AtomicInteger runs = new AtomicInteger();

        inbox.runOnce(CONSUMER, EVENT_ID, runs::incrementAndGet);

        assertThat(runs.get()).isEqualTo(1);
        verify(repository).save(any(ProcessedEventEntity.class));
    }

    @Test
    void runOnce_duplicate_skipsActionAndInbox() {
        when(repository.existsByConsumerAndEventId(CONSUMER, EVENT_ID)).thenReturn(true);
        AtomicInteger runs = new AtomicInteger();

        inbox.runOnce(CONSUMER, EVENT_ID, runs::incrementAndGet);

        assertThat(runs.get()).isZero();
        verify(repository, never()).save(any());
    }

    @Test
    void runOnce_nullEventId_appliesWithoutInbox() {
        AtomicInteger runs = new AtomicInteger();

        inbox.runOnce(CONSUMER, null, runs::incrementAndGet);

        assertThat(runs.get()).isEqualTo(1);
        verify(repository, never()).existsByConsumerAndEventId(any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    void runOnce_retriesOnOptimisticLock_untilSuccess() {
        when(repository.existsByConsumerAndEventId(CONSUMER, EVENT_ID)).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();
        Runnable flaky = () -> {
            if (attempts.incrementAndGet() < 3) {
                throw new OptimisticLockingFailureException("conflicto de version");
            }
        };

        inbox.runOnce(CONSUMER, EVENT_ID, flaky);

        // falló 2 veces y a la 3ª aplicó: ningún incremento se pierde
        assertThat(attempts.get()).isEqualTo(3);
    }

    @Test
    void runOnce_exhaustsRetries_thenRethrows() {
        when(repository.existsByConsumerAndEventId(CONSUMER, EVENT_ID)).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();
        Runnable alwaysConflict = () -> {
            attempts.incrementAndGet();
            throw new OptimisticLockingFailureException("conflicto permanente");
        };

        assertThatThrownBy(() -> inbox.runOnce(CONSUMER, EVENT_ID, alwaysConflict))
                .isInstanceOf(OptimisticLockingFailureException.class);
        // MAX_ATTEMPTS = 5
        assertThat(attempts.get()).isEqualTo(5);
    }
}
