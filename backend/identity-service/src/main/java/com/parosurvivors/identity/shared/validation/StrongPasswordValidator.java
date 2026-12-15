package com.parosurvivors.identity.shared.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;

/** Validador de {@link StrongPassword} configurable vía {@code serviya.security.password.*} (M27). */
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
