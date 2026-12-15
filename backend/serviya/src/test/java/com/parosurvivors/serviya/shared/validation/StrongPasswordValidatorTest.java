package com.parosurvivors.serviya.shared.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Política de fortaleza de contraseña (M27). Con los defaults (min 8, minúscula + mayúscula + dígito,
 * sin carácter especial) debe aceptar contraseñas fuertes y rechazar las que no cumplen, sin opinar sobre
 * nulo/en blanco (de eso se encarga @NotBlank).
 */
class StrongPasswordValidatorTest {

    private StrongPasswordValidator validator;
    private ConstraintValidatorContext context;

    @BeforeEach
    void setUp() {
        validator = new StrongPasswordValidator();
        ReflectionTestUtils.setField(validator, "minLength", 8);
        ReflectionTestUtils.setField(validator, "requireLowercase", true);
        ReflectionTestUtils.setField(validator, "requireUppercase", true);
        ReflectionTestUtils.setField(validator, "requireDigit", true);
        ReflectionTestUtils.setField(validator, "requireSpecial", false);

        // El camino de rechazo construye un mensaje; encadenamos los stubs para no romper con NPE.
        context = mock(ConstraintValidatorContext.class);
        ConstraintViolationBuilder builder = mock(ConstraintViolationBuilder.class);
        lenient().when(context.buildConstraintViolationWithTemplate(anyString())).thenReturn(builder);
    }

    @Test
    void accepts_whenNullOrBlank_leavingItToNotBlank() {
        assertThat(validator.isValid(null, context)).isTrue();
        assertThat(validator.isValid("   ", context)).isTrue();
    }

    @Test
    void accepts_aStrongPassword() {
        assertThat(validator.isValid("newPass456", context)).isTrue();
    }

    @Test
    void rejects_whenTooShort() {
        assertThat(validator.isValid("Ab3", context)).isFalse();
    }

    @Test
    void rejects_whenMissingUppercase() {
        assertThat(validator.isValid("password456", context)).isFalse();
    }

    @Test
    void rejects_whenMissingDigit() {
        assertThat(validator.isValid("PasswordOnly", context)).isFalse();
    }

    @Test
    void rejects_whenMissingLowercase() {
        assertThat(validator.isValid("PASSWORD456", context)).isFalse();
    }

    @Test
    void requireSpecial_whenEnabled_demandsASymbol() {
        ReflectionTestUtils.setField(validator, "requireSpecial", true);
        assertThat(validator.isValid("newPass456", context)).isFalse(); // sin símbolo
        assertThat(validator.isValid("newPass456!", context)).isTrue();  // con símbolo
    }

    @Test
    void customMinLength_isHonored() {
        ReflectionTestUtils.setField(validator, "minLength", 12);
        assertThat(validator.isValid("newPass456", context)).isFalse(); // 10 < 12
        assertThat(validator.isValid("newPassword456", context)).isTrue();
    }
}
