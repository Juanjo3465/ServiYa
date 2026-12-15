package com.parosurvivors.identity.infrastructure.dto.form;

import com.parosurvivors.identity.shared.validation.StrongPassword;
import jakarta.validation.constraints.NotBlank;

public record ConfirmPasswordResetForm(
        @NotBlank String token,
        @NotBlank @StrongPassword String newPassword) {
}
