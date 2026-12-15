package com.parosurvivors.identity.application.dto.command;

import java.math.BigDecimal;

public record RegisterUserCommand(
        String email,
        String password,
        String fullName,
        String role,
        String documentType,
        String documentNumber,
        String phone,
        Boolean acceptedTerms,
        String addressLine,
        String city,
        BigDecimal latitude,
        BigDecimal longitude) {

    public boolean hasAddress() {
        return addressLine != null && !addressLine.isBlank()
                && city != null && !city.isBlank()
                && latitude != null && longitude != null;
    }
}
