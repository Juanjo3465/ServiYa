package com.parosurvivors.identity.application.ports.input;

import com.parosurvivors.identity.application.dto.result.AuthResult;
import com.parosurvivors.identity.domain.RoleName;
import java.time.LocalDateTime;
import java.util.List;

public interface TokenSessionServicePort {
    AuthResult startSession(Long userId, List<RoleName> roles);
    AuthResult refresh(String rawRefreshToken, String userAgent, String ip);
    void logout(String rawRefreshToken);
    int deleteExpiredOrRevoked(LocalDateTime cutoff);
}
