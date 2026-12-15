package com.parosurvivors.identity.application.dto.result;

import java.time.LocalDateTime;

public record IssuedResetToken(String rawToken, LocalDateTime expiresAt) {
}
