package com.parosurvivors.identity.application.dto.result;

import com.parosurvivors.identity.domain.RoleName;
import java.time.LocalDateTime;
import java.util.List;

public record AuthResult(
        String token,
        Long userId,
        List<RoleName> roles,
        LocalDateTime expiresAt,
        String refreshToken,
        LocalDateTime refreshExpiresAt) {
}
