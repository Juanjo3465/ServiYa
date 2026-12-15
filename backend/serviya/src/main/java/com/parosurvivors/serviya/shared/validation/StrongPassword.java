package com.parosurvivors.serviya.shared.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;

/**
 * Política de fortaleza de contraseña (M27). Reemplaza al simple {@code @Size(min=8)}: exige longitud
 * mínima y clases de caracteres. Las reglas concretas (longitud, qué clases se exigen) viven en
 * {@link StrongPasswordValidator}, parametrizadas por configuración ({@code serviya.security.password.*})
 * para poder endurecerlas sin tocar código. Un valor nulo/en blanco NO se valida aquí (lo cubre
 * {@code @NotBlank}), de modo que las anotaciones se combinan sin mensajes duplicados.
 */
@Documented
@Constraint(validatedBy = StrongPasswordValidator.class)
@Target({FIELD, PARAMETER, RECORD_COMPONENT, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface StrongPassword {

    String message() default "La contraseña no cumple la política de seguridad";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
