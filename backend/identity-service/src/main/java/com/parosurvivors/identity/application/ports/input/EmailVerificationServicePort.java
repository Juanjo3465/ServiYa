package com.parosurvivors.identity.application.ports.input;

import com.parosurvivors.identity.application.dto.result.IssuedVerificationToken;
import com.parosurvivors.identity.domain.EmailVerificationToken;
import java.time.LocalDateTime;

public interface EmailVerificationServicePort {
    String GENERIC_INVALID_TOKEN_MESSAGE = "El enlace de verificación es inválido o ha expirado";
    IssuedVerificationToken createToken(Long userId);
    EmailVerificationToken consumeToken(String rawToken);
    int deleteExpiredTokens(LocalDateTime cutoff);
}
