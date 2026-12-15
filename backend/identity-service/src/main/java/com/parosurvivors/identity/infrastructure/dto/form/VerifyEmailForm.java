package com.parosurvivors.identity.infrastructure.dto.form;

import jakarta.validation.constraints.NotBlank;

public record VerifyEmailForm(@NotBlank String token) {
}
