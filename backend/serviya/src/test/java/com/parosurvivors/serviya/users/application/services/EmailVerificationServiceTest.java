package com.parosurvivors.serviya.users.application.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;
import com.parosurvivors.serviya.users.application.dto.result.IssuedVerificationToken;
import com.parosurvivors.serviya.users.application.ports.output.EmailVerificationTokenPersistencePort;
import com.parosurvivors.serviya.users.domain.EmailVerificationToken;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Ciclo de vida del token de verificación de email (M27). Mismo contrato que el reset de contraseña:
 * token aleatorio, persistencia SOLO del hash SHA-256, expiración, un único token vivo por usuario y
 * consumo de un solo uso con error genérico (inexistente / expirado / ya usado son indistinguibles).
 */
@ExtendWith(MockitoExtension.class)
class EmailVerificationServiceTest {

    private static final long TTL_MINUTES = 1440;
    private static final Long USER_ID = 7L;

    @Mock private EmailVerificationTokenPersistencePort tokenPort;

    @InjectMocks private EmailVerificationService service;

    @BeforeEach
    void setTtl() {
        ReflectionTestUtils.setField(service, "tokenTtlMinutes", TTL_MINUTES);
    }

    private EmailVerificationToken captureSaved() {
        ArgumentCaptor<EmailVerificationToken> captor = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(tokenPort).save(captor.capture());
        return captor.getValue();
    }

    // ===================== createToken =====================

    @Test
    void createToken_persistsOnlyTheHashAndReturnsTheRawValue() {
        IssuedVerificationToken issued = service.createToken(USER_ID);
        EmailVerificationToken saved = captureSaved();

        // 32 bytes en Base64 url-safe sin padding => 43 chars del alfabeto url-safe (apto para query param).
        assertThat(issued.rawToken()).matches("^[A-Za-z0-9_-]{43}$");
        // Lo que se guarda es el SHA-256 en hex, NUNCA el token en claro.
        assertThat(saved.getTokenHash()).matches("^[0-9a-f]{64}$");
        assertThat(saved.getTokenHash()).isNotEqualTo(issued.rawToken());
        assertThat(saved.getUserId()).isEqualTo(USER_ID);
        assertThat(saved.getUsedAt()).isNull();
        // created_at se asigna en el servicio (convención del proyecto, nunca @CreationTimestamp).
        assertThat(saved.getCreatedAt()).isNotNull();
    }

    @Test
    void createToken_expiresAfterTheConfiguredTtl() {
        LocalDateTime before = LocalDateTime.now();
        IssuedVerificationToken issued = service.createToken(USER_ID);
        LocalDateTime after = LocalDateTime.now();

        assertThat(issued.expiresAt())
                .isAfterOrEqualTo(before.plusMinutes(TTL_MINUTES))
                .isBeforeOrEqualTo(after.plusMinutes(TTL_MINUTES));
        assertThat(captureSaved().getExpiresAt()).isEqualTo(issued.expiresAt());
    }

    @Test
    void createToken_burnsPreviousTokensSoOnlyOneLinkStaysUsable() {
        service.createToken(USER_ID);

        verify(tokenPort).invalidateAllForUser(eq(USER_ID), any(LocalDateTime.class));
    }

    @Test
    void createToken_generatesADifferentTokenEveryTime() {
        String first = service.createToken(USER_ID).rawToken();
        String second = service.createToken(USER_ID).rawToken();

        assertThat(first).isNotEqualTo(second);
    }

    // ===================== consumeToken =====================

    @Test
    void consumeToken_marksItUsedAndBurnsTheRest() {
        when(tokenPort.findByTokenHash(any())).thenReturn(Optional.of(validToken()));

        EmailVerificationToken consumed = service.consumeToken("token-valido");

        assertThat(consumed.getUserId()).isEqualTo(USER_ID);
        assertThat(consumed.isUsed()).isTrue();
        verify(tokenPort).update(consumed);
        // Tras verificar, ningún otro enlace del usuario debe seguir sirviendo.
        verify(tokenPort).invalidateAllForUser(eq(USER_ID), any(LocalDateTime.class));
    }

    @Test
    void consumeToken_rejectsMissingUsedAndExpiredWithTheSameGenericError() {
        when(tokenPort.findByTokenHash(any())).thenReturn(Optional.empty());
        String missing = messageOfRejection("t");

        when(tokenPort.findByTokenHash(any())).thenReturn(Optional.of(usedToken()));
        String used = messageOfRejection("t");

        when(tokenPort.findByTokenHash(any())).thenReturn(Optional.of(expiredToken()));
        String expired = messageOfRejection("t");

        assertThat(missing).isEqualTo(used).isEqualTo(expired);
        verify(tokenPort, never()).update(any());
    }

    @Test
    void consumeToken_rejectsBlankInput() {
        assertThatThrownBy(() -> service.consumeToken(null)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.consumeToken(" ")).isInstanceOf(InvalidStateException.class);
        verify(tokenPort, never()).findByTokenHash(any());
    }

    @Test
    void consumeToken_findsTheTokenItJustIssued() {
        // Round-trip real: el hash guardado al emitir es el mismo que se calcula al consumir (SHA-256
        // determinista; con BCrypt este lookup sería imposible).
        IssuedVerificationToken issued = service.createToken(USER_ID);
        String storedHash = captureSaved().getTokenHash();
        when(tokenPort.findByTokenHash(storedHash)).thenReturn(Optional.of(validToken()));

        assertThat(service.consumeToken(issued.rawToken()).getUserId()).isEqualTo(USER_ID);
    }

    // ===================== limpieza =====================

    @Test
    void deleteExpiredTokens_delegatesTheCutoff() {
        LocalDateTime cutoff = LocalDateTime.now();
        when(tokenPort.deleteExpiredBefore(cutoff)).thenReturn(4);

        assertThat(service.deleteExpiredTokens(cutoff)).isEqualTo(4);
    }

    // ===================== helpers =====================

    private String messageOfRejection(String rawToken) {
        try {
            service.consumeToken(rawToken);
            throw new AssertionError("Se esperaba InvalidStateException");
        } catch (InvalidStateException e) {
            return e.getMessage();
        }
    }

    private EmailVerificationToken validToken() {
        return EmailVerificationToken.builder()
                .id(1L)
                .userId(USER_ID)
                .tokenHash("hash")
                .expiresAt(LocalDateTime.now().plusMinutes(TTL_MINUTES))
                .createdAt(LocalDateTime.now())
                .build();
    }

    private EmailVerificationToken usedToken() {
        EmailVerificationToken token = validToken();
        token.setUsedAt(LocalDateTime.now().minusMinutes(1));
        return token;
    }

    private EmailVerificationToken expiredToken() {
        EmailVerificationToken token = validToken();
        token.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        return token;
    }
}
