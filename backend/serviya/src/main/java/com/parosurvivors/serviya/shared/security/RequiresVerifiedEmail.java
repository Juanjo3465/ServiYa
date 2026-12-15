package com.parosurvivors.serviya.shared.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * M27: marca un handler cuya acción solo se permite si el correo del usuario está verificado (crear
 * servicio, crear solicitud, adquirir rol...). Lo hace cumplir {@link VerifiedEmailInterceptor} leyendo el
 * claim {@code email_verified} del JWT, SIN acoplar los módulos de negocio al módulo de usuarios: la
 * anotación vive en el kernel {@code shared} y el gate es transversal, como {@code @RateLimit} o
 * {@code @Idempotent}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresVerifiedEmail {
}
