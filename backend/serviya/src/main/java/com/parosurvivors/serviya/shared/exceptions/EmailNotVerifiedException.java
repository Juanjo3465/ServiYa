package com.parosurvivors.serviya.shared.exceptions;

/**
 * M27: el usuario está autenticado pero su correo NO está verificado y la acción lo exige (crear servicio,
 * crear solicitud, adquirir rol...). El {@code GlobalExceptionHandler} la traduce a <b>403</b> con el código
 * {@code EMAIL_NOT_VERIFIED}, distinto del {@code FORBIDDEN} genérico para que el frontend pueda mostrar el
 * aviso "verifica tu correo" en vez de un error de permisos cualquiera.
 */
public class EmailNotVerifiedException extends RuntimeException {
    public EmailNotVerifiedException(String message) {
        super(message);
    }
}
