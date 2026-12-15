package com.parosurvivors.identity.domain;

import java.time.LocalDateTime;
import java.util.List;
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
public class User {
    private Long id;
    private Integer version;
    private String email;
    private String passwordHash;
    private boolean banned;
    private boolean emailVerified;
    private LocalDateTime deletedAt;
    private LocalDateTime createdAt;
    private List<RoleName> roles;

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public void changePassword(String encodedPassword) {
        this.passwordHash = encodedPassword;
    }

    public void verifyEmail() {
        this.emailVerified = true;
    }

    public void changeEmail(String newEmail) {
        this.email = newEmail;
    }

    public void ban() {
        this.banned = true;
    }

    public void unban() {
        this.banned = false;
    }

    public void softDelete() {
        this.deletedAt = LocalDateTime.now();
    }
}
