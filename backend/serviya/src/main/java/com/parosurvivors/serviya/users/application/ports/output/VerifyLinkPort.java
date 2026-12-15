package com.parosurvivors.serviya.users.application.ports.output;

/**
 * Puerto de salida para construir el enlace de verificación de email que viaja en el correo (M27). Igual
 * que {@link ResetLinkPort}: la URL base del frontend es configuración del BACKEND y el enlace se arma
 * aquí; nunca se acepta una URL que venga en la petición (evita <i>link poisoning</i>).
 */
public interface VerifyLinkPort {

    /** URL completa de la vista de verificación del frontend, con el token en el query string. */
    String buildVerificationLink(String rawToken);
}
