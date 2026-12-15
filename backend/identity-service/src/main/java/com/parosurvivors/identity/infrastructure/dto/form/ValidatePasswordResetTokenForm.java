package com.parosurvivors.identity.infrastructure.dto.form;

import jakarta.validation.constraints.NotBlank;

public record ValidatePasswordResetTokenForm(@NotBlank String token) {
}
