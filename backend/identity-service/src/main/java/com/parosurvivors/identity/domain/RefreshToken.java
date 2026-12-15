package com.parosurvivors.identity.domain;

import java.time.Duration;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RefreshToken {
    private Long id;
    private Integer version;
    private Long userId;
    private String familyId;
    private String tokenHash;
    private LocalDateTime issuedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime revokedAt;
    private Long replacedById;
    private String userAgent;
    private String ip;

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public boolean isRotated() {
        return replacedById != null;
    }

    public boolean isExpired(LocalDateTime now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    public boolean withinGrace(LocalDateTime now, Duration grace) {
        if (issuedAt == null || grace == null || grace.isZero() || grace.isNegative()) {
            return false;
        }
        return !now.isAfter(issuedAt.plus(grace));
    }
}
