package com.parosurvivors.identity.infrastructure.dto.form;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record RequestPasswordResetForm(@NotBlank @Email String email) {
}
