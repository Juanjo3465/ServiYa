package com.parosurvivors.identity.application.ports.output;

import java.math.BigDecimal;

/**
 * Puerto de salida para inicializar el perfil de marketplace (perfil personal, perfil oferente,
 * dirección principal y evento de registro para chat) tras crear la cuenta de identidad.
 * En Fase 8A delega en el endpoint interno del monolito para no acoplar {@code identity-service}
 * a {@code profiles} ni a {@code ENCRYPTION_KEY} de PII.
 */
public interface UserOnboardingPort {
    void onboardNewUser(Long userId, String fullName, String role, String documentType,
                        String documentNumber, String phone, String addressLine, String city,
                        BigDecimal latitude, BigDecimal longitude);
}
