package com.parosurvivors.identity.infrastructure.dto.response;

import com.parosurvivors.identity.domain.RoleName;
import java.time.LocalDateTime;
import java.util.List;

public record AuthResponse(
        String token,
        String tokenType,
        Long userId,
        List<RoleName> roles,
        LocalDateTime expiresAt) {

    public static AuthResponse bearer(String token, Long userId, List<RoleName> roles, LocalDateTime expiresAt) {
        return new AuthResponse(token, "Bearer", userId, roles, expiresAt);
    }
}
