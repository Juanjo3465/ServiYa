package com.parosurvivors.identity.application.ports.input;

import com.parosurvivors.identity.application.dto.result.IssuedResetToken;
import com.parosurvivors.identity.application.dto.result.TokenValidationResult;
import com.parosurvivors.identity.domain.PasswordResetToken;
import java.time.LocalDateTime;

public interface PasswordResetTokenServicePort {
    String GENERIC_INVALID_TOKEN_MESSAGE = "El enlace de recuperación es inválido o ha expirado";
    IssuedResetToken createToken(Long userId);
    TokenValidationResult validateToken(String rawToken);
    PasswordResetToken consumeToken(String rawToken);
    int deleteExpiredTokens(LocalDateTime cutoff);
}
