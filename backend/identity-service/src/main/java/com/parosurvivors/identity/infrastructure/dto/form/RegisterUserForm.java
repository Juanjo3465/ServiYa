package com.parosurvivors.identity.infrastructure.dto.form;

import com.parosurvivors.identity.shared.validation.StrongPassword;
import com.parosurvivors.identity.shared.validation.ValidationPatterns;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

public record RegisterUserForm(
        @NotBlank @Email String email,
        @NotBlank @StrongPassword String password,
        @NotBlank String fullName,
        @NotBlank String role,
        @NotBlank
        @Pattern(regexp = ValidationPatterns.DOCUMENT_TYPE, flags = Pattern.Flag.CASE_INSENSITIVE,
                message = ValidationPatterns.DOCUMENT_TYPE_MESSAGE)
        String documentType,
        @NotBlank
        @Pattern(regexp = ValidationPatterns.DOCUMENT_NUMBER, message = ValidationPatterns.DOCUMENT_NUMBER_MESSAGE)
        String documentNumber,
        @Pattern(regexp = ValidationPatterns.PHONE, message = ValidationPatterns.PHONE_MESSAGE)
        String phone,
        @NotNull Boolean acceptedTerms,
        String addressLine,
        String city,
        @DecimalMin(value = "-90.0", message = "La latitud debe estar entre -90 y 90")
        @DecimalMax(value = "90.0", message = "La latitud debe estar entre -90 y 90")
        BigDecimal latitude,
        @DecimalMin(value = "-180.0", message = "La longitud debe estar entre -180 y 180")
        @DecimalMax(value = "180.0", message = "La longitud debe estar entre -180 y 180")
        BigDecimal longitude) {
}
