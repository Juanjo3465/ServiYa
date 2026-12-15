package com.parosurvivors.identity.shared.exception.handlers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.parosurvivors.identity.shared.dto.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * Emite un cuerpo {@link ErrorResponse} uniforme (contrato 4.4) para los fallos de la cadena de filtros
 * de Spring Security (que no pasan por {@link GlobalExceptionHandler}):
 * 401 {@code TOKEN_MISSING} ({@link AuthenticationEntryPoint#commence}) y
 * 403 {@code FORBIDDEN} ({@link AccessDeniedHandler#handle}).
 */
@Component
@RequiredArgsConstructor
public class RestAccessErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        write(request, response, HttpStatus.UNAUTHORIZED, "TOKEN_MISSING", "Se requiere autenticacion");
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        write(request, response, HttpStatus.FORBIDDEN, "FORBIDDEN", "No tienes permiso para acceder a este recurso");
    }

    private void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
                       String code, String message) throws IOException {
        String existing = request.getHeader("X-Request-Id");
        String correlationId = (existing != null && !existing.isBlank()) ? existing : UUID.randomUUID().toString();
        ErrorResponse body = ErrorResponse.builder()
                .status(status.value())
                .error(status.getReasonPhrase())
                .code(code)
                .message(message)
                .correlationId(correlationId)
                .path(request.getRequestURI())
                .timestamp(LocalDateTime.now())
                .build();
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), body);
    }
}
