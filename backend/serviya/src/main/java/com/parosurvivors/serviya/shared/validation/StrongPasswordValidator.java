package com.parosurvivors.serviya.shared.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;

/**
 * Valida {@link StrongPassword} contra la política configurable (M27). Es un bean de Spring (la fábrica de
 * validadores de Spring lo gestiona), por eso puede inyectar configuración con {@code @Value}.
 *
 * <p>Defaults (endurecen el antiguo {@code @Size(min=8)}): mínimo 8, exige minúscula, mayúscula y dígito;
 * el carácter especial es opcional (apagado por defecto). Todo configurable vía
 * {@code serviya.security.password.*}. El mensaje se construye enumerando SOLO los requisitos que fallan,
 * para que el usuario sepa qué corregir.</p>
 */
public class StrongPasswordValidator implements ConstraintValidator<StrongPassword, String> {

    @Value("${serviya.security.password.min-length:8}")
    private int minLength;

    @Value("${serviya.security.password.require-lowercase:true}")
    private boolean requireLowercase;

    @Value("${serviya.security.password.require-uppercase:true}")
    private boolean requireUppercase;

    @Value("${serviya.security.password.require-digit:true}")
    private boolean requireDigit;

    @Value("${serviya.security.password.require-special:false}")
    private boolean requireSpecial;

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        // Nulo/en blanco lo cubre @NotBlank; aquí no se opina para no duplicar mensajes.
        if (value == null || value.isBlank()) {
            return true;
        }

        List<String> missing = new ArrayList<>();
        if (value.length() < minLength) {
            missing.add("al menos " + minLength + " caracteres");
        }
        if (requireLowercase && value.chars().noneMatch(Character::isLowerCase)) {
            missing.add("una minúscula");
        }
        if (requireUppercase && value.chars().noneMatch(Character::isUpperCase)) {
            missing.add("una mayúscula");
        }
        if (requireDigit && value.chars().noneMatch(Character::isDigit)) {
            missing.add("un dígito");
        }
        if (requireSpecial && value.chars().allMatch(Character::isLetterOrDigit)) {
            missing.add("un carácter especial");
        }
        if (missing.isEmpty()) {
            return true;
        }

        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(
                "La contraseña debe contener " + String.join(", ", missing))
                .addConstraintViolation();
        return false;
    }
}
