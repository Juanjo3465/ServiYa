package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.http.HttpHeaders;

/**
 * Serializa y repite las cabeceras de respuesta de una operación idempotente (M31), para que una repetición
 * devuelva no solo status+body+content-type sino también cabeceras semánticas como {@code Location} o
 * cabeceras de negocio {@code X-*}.
 *
 * <p>Formato serializado: una cabecera por línea {@code nombre \t valor}, varias líneas si la cabecera tiene
 * varios valores. Las cabeceras gestionadas por el framework o propias de CADA petición se EXCLUYEN (denylist):
 * recalcularlas/repetirlas sería incorrecto (p. ej. {@code X-Request-Id} debe reflejar la petición actual,
 * {@code Set-Cookie} es de sesión, {@code Content-Length} se recalcula y {@code Content-Type} se guarda aparte).</p>
 */
final class IdempotencyHeaderCodec {

    private static final char LINE = '\n';
    private static final char SEP = '\t';

    /** Cabeceras que NUNCA se capturan ni se repiten (comparación sin distinguir mayúsculas). */
    private static final Set<String> DENY = Set.of(
            HttpHeaders.CONTENT_LENGTH.toLowerCase(),
            HttpHeaders.CONTENT_TYPE.toLowerCase(),
            HttpHeaders.TRANSFER_ENCODING.toLowerCase(),
            HttpHeaders.CONNECTION.toLowerCase(),
            "keep-alive",
            HttpHeaders.DATE.toLowerCase(),
            "server",
            HttpHeaders.SET_COOKIE.toLowerCase(),
            "x-request-id"); // correlación por petición (CorrelationContext.HEADER)

    private IdempotencyHeaderCodec() {
    }

    /** Serializa las cabeceras repetibles de {@code response}; devuelve null si no hay ninguna. */
    static String serialize(HttpServletResponse response) {
        StringBuilder sb = new StringBuilder();
        for (String name : response.getHeaderNames()) {
            if (name == null || DENY.contains(name.toLowerCase())) {
                continue;
            }
            for (String value : response.getHeaders(name)) {
                if (value == null || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
                    continue; // valores con CR/LF no son válidos en HTTP; se descartan por seguridad
                }
                if (sb.length() > 0) {
                    sb.append(LINE);
                }
                sb.append(name).append(SEP).append(value);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** Aplica a {@code response} las cabeceras serializadas con {@link #serialize}. No-op si es null/vacío. */
    static void applyTo(HttpServletResponse response, String serialized) {
        if (serialized == null || serialized.isEmpty()) {
            return;
        }
        for (String line : serialized.split("\n")) {
            int i = line.indexOf(SEP);
            if (i <= 0) {
                continue;
            }
            response.addHeader(line.substring(0, i), line.substring(i + 1));
        }
    }
}
