package com.parosurvivors.serviya.shared.validation;

import static org.assertj.core.api.Assertions.assertThat;

import com.parosurvivors.serviya.profiles.infrastructure.dto.form.AvailabilitySlotForm;
import com.parosurvivors.serviya.profiles.infrastructure.dto.form.CreateAddressForm;
import com.parosurvivors.serviya.profiles.infrastructure.dto.form.UpdateProfileForm;
import com.parosurvivors.serviya.services.infrastructure.dto.form.CreateServiceAvailabilityForm;
import com.parosurvivors.serviya.services.infrastructure.dto.form.UpdateServiceAvailabilityForm;
import com.parosurvivors.serviya.users.infrastructure.dto.form.RegisterUserForm;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalTime;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Verificación M30: formatos consistentes de teléfono, documento, coordenadas y franjas horarias en los Form DTOs.
 */
class ValidationConsistencyTest {

    private static Validator validator;

    @BeforeAll
    static void initValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void phoneFormatAcceptsValidAndRejectsInvalid() {
        assertThat(validator.validate(new UpdateProfileForm(null, "+57 300 123 4567", null, null))).isEmpty();
        assertThat(validator.validate(new UpdateProfileForm(null, "3001234567", null, null))).isEmpty();
        assertThat(validator.validate(new UpdateProfileForm(null, "", null, null))).isEmpty();
        assertThat(validator.validate(new UpdateProfileForm(null, null, null, null))).isEmpty();

        assertThat(validator.validate(new UpdateProfileForm(null, "abc-not-phone", null, null)))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("phone"));
        assertThat(validator.validate(new UpdateProfileForm(null, "123", null, null)))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("phone"));
    }

    @Test
    void documentFormatAcceptsValidAndRejectsInvalid() {
        RegisterUserForm valid = new RegisterUserForm(
                "user@example.com", "Secret123", "Ana Perez", "CLIENT",
                "CC", "1020304050", "3001234567", true,
                "Calle 10 #20-30", "Bogota", new BigDecimal("4.7110"), new BigDecimal("-74.0721"));
        assertThat(validator.validate(valid)).isEmpty();

        RegisterUserForm badDocType = new RegisterUserForm(
                "user@example.com", "Secret123", "Ana Perez", "CLIENT",
                "XYZ", "1020304050", "3001234567", true,
                null, null, null, null);
        assertThat(validator.validate(badDocType))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("documentType"));

        RegisterUserForm badDocNumber = new RegisterUserForm(
                "user@example.com", "Secret123", "Ana Perez", "CLIENT",
                "CC", "12", "3001234567", true,
                null, null, null, null);
        assertThat(validator.validate(badDocNumber))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("documentNumber"));
    }

    @Test
    void coordinatesRejectOutOfRangeLatitudeAndLongitude() {
        assertThat(validator.validate(new CreateAddressForm(
                "Calle 1", "Bogota", new BigDecimal("4.6097"), new BigDecimal("-74.0817")))).isEmpty();

        assertThat(validator.validate(new CreateAddressForm(
                "Calle 1", "Bogota", new BigDecimal("95.0"), new BigDecimal("-74.0"))))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("latitude"));

        assertThat(validator.validate(new CreateAddressForm(
                "Calle 1", "Bogota", new BigDecimal("4.6"), new BigDecimal("-185.0"))))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("longitude"));
    }

    @Test
    void availabilityFormsValidateWeekDayRangeWithoutTypeErrors() {
        assertThat(validator.validate(new AvailabilitySlotForm(
                7, LocalTime.of(8, 0), LocalTime.of(12, 0), true)))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("weekDay"));

        assertThat(validator.validate(new CreateServiceAvailabilityForm(
                -1, LocalTime.of(8, 0), LocalTime.of(12, 0), true)))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("weekDay"));

        // Antes usaba @Size sobre byte primitivo (lanzaba UnexpectedTypeException en tiempo de ejecución).
        assertThat(validator.validate(new UpdateServiceAvailabilityForm(
                (byte) 3, LocalTime.of(8, 0), LocalTime.of(12, 0), true))).isEmpty();
        assertThat(validator.validate(new UpdateServiceAvailabilityForm(
                (byte) 7, LocalTime.of(8, 0), LocalTime.of(12, 0), true)))
                .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("weekDay"));
    }
}
