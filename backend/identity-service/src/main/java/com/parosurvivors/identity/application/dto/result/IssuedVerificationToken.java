package com.parosurvivors.identity.application.dto.result;

import java.time.LocalDateTime;

public record IssuedVerificationToken(String rawToken, LocalDateTime expiresAt) {
}
