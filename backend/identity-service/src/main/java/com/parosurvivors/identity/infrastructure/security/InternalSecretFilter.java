package com.parosurvivors.identity.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Barrera obligatoria de autenticación interna para {@code /internal/**} (S2-04, S3-04):
 * valida {@code X-Internal-Secret} en tiempo constante, emite 401 con cuerpo contrato 4.4
 * incluyendo {@code correlationId}, y aplica fail-fast si el secreto falta o es < 16 caracteres.
 */
@Component
public class InternalSecretFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Internal-Secret";

    private final byte[] expectedSecret;

    public InternalSecretFilter(@Value("${serviya.internal.secret:}") String secret) {
        if (secret == null || secret.isBlank() || secret.length() < 16) {
            throw new IllegalStateException(
                    "INTERNAL_SERVICE_SECRET no está definida o es demasiado corta (mínimo 16 caracteres). "
                            + "Configúrala en .env o el gestor de secretos (S2-04).");
        }
        this.expectedSecret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String provided = request.getHeader(HEADER);
        if (provided == null || !MessageDigest.isEqual(
                expectedSecret, provided.getBytes(StandardCharsets.UTF_8))) {
            String correlationId = resolveCorrelationId(request);
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(
                    "{\"status\":401,\"error\":\"Unauthorized\",\"code\":\"INTERNAL_AUTH_REQUIRED\","
                            + "\"message\":\"Se requiere cabecera X-Internal-Secret válida\","
                            + "\"correlationId\":\"" + escapeJson(correlationId) + "\","
                            + "\"path\":\"" + escapeJson(request.getRequestURI()) + "\","
                            + "\"timestamp\":\"" + LocalDateTime.now() + "\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static String resolveCorrelationId(HttpServletRequest request) {
        String header = request.getHeader("X-Request-Id");
        if (header != null && !header.isBlank()) {
            return header;
        }
        String mdc = MDC.get("correlationId");
        if (mdc != null && !mdc.isBlank() && !"-".equals(mdc)) {
            return mdc;
        }
        return UUID.randomUUID().toString();
    }

    private static String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
