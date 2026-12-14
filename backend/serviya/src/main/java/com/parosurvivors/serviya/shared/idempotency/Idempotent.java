package com.parosurvivors.serviya.shared.idempotency;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marca un handler REST (POST de cambio de estado) como idempotente (M31). Si la petición trae la cabecera
 * {@code Idempotency-Key}, el {@code IdempotencyInterceptor} garantiza que ejecutar la operación más de una
 * vez con la misma clave (reintentos de red, doble submit, reintento del gateway) produce el efecto una sola
 * vez: la primera ejecución se guarda y las repeticiones devuelven la MISMA respuesta (status + body) sin
 * re-ejecutar el negocio. Sin la cabecera, el endpoint funciona como siempre (la idempotencia es opt-in por
 * el cliente).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Idempotent {
}
