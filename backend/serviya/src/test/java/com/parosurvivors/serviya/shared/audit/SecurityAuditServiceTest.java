package com.parosurvivors.serviya.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** La auditoría enriquece con el contexto de la petición y es de mejor esfuerzo (no rompe el negocio). */
@ExtendWith(MockitoExtension.class)
class SecurityAuditServiceTest {

    @Mock private SecurityAuditPort auditPort;

    @AfterEach
    void clear() {
        SecurityAuditContext.clear();
    }

    @Test
    void enrichesWithRequestContext() {
        SecurityAuditContext.set("1.2.3.4", "curl/8", "corr-123");
        new SecurityAuditService(auditPort).record(AuditEventType.LOGIN_SUCCESS, 42L);

        ArgumentCaptor<SecurityAuditEntry> captor = ArgumentCaptor.forClass(SecurityAuditEntry.class);
        verify(auditPort).record(captor.capture());
        SecurityAuditEntry entry = captor.getValue();
        assertThat(entry.eventType()).isEqualTo(AuditEventType.LOGIN_SUCCESS);
        assertThat(entry.userId()).isEqualTo(42L);
        assertThat(entry.actorId()).isEqualTo(42L);
        assertThat(entry.targetType()).isNull();
        assertThat(entry.targetId()).isNull();
        assertThat(entry.success()).isTrue();
        assertThat(entry.ip()).isEqualTo("1.2.3.4");
        assertThat(entry.userAgent()).isEqualTo("curl/8");
        assertThat(entry.correlationId()).isEqualTo("corr-123");
        assertThat(entry.occurredAt()).isNotNull();
    }

    @Test
    void recordActionCapturesActorTargetAndTruncatesLongDetail() {
        SecurityAuditContext.set("10.0.0.1", "admin-ui", "corr-admin");
        String longDetail = "x".repeat(600);
        new SecurityAuditService(auditPort).recordAction(
                AuditEventType.ADMIN_SERVICE_DELETE, 1L, null, "SERVICE", 99L, longDetail);

        ArgumentCaptor<SecurityAuditEntry> captor = ArgumentCaptor.forClass(SecurityAuditEntry.class);
        verify(auditPort).record(captor.capture());
        SecurityAuditEntry entry = captor.getValue();
        assertThat(entry.eventType()).isEqualTo(AuditEventType.ADMIN_SERVICE_DELETE);
        assertThat(entry.actorId()).isEqualTo(1L);
        assertThat(entry.userId()).isNull();
        assertThat(entry.targetType()).isEqualTo("SERVICE");
        assertThat(entry.targetId()).isEqualTo(99L);
        assertThat(entry.success()).isTrue();
        assertThat(entry.detail()).hasSize(500);
        assertThat(entry.correlationId()).isEqualTo("corr-admin");
    }

    @Test
    void auditFailureDoesNotPropagate() {
        doThrow(new RuntimeException("db down")).when(auditPort).record(org.mockito.ArgumentMatchers.any());

        // Mejor esfuerzo: un fallo al auditar NO rompe el flujo de negocio.
        assertThatCode(() -> new SecurityAuditService(auditPort)
                .record(AuditEventType.LOGIN_FAILURE, null, false, "x"))
                .doesNotThrowAnyException();
    }
}
