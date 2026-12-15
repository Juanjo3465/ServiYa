package com.parosurvivors.serviya.shared.exception.handlers;

import com.parosurvivors.serviya.shared.dto.ErrorResponse;
import com.parosurvivors.serviya.shared.exceptions.BusinessRuleException;
import com.parosurvivors.serviya.shared.exceptions.EmailNotVerifiedException;
import com.parosurvivors.serviya.shared.exceptions.ForbiddenException;
import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;
import com.parosurvivors.serviya.shared.exceptions.RateLimitExceededException;
import com.parosurvivors.serviya.shared.exceptions.ResourceNotFoundException;
import com.parosurvivors.serviya.shared.exceptions.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Traduce las excepciones de aplicación a respuestas con el cuerpo 4.4 ({@code status, error, code, message,
 * correlationId}; se conservan {@code path}/{@code timestamp}). Clave (decisión #12 / M10): la
 * autenticación fallida es <b>401</b> ({@link UnauthorizedException}); la autorización de dominio
 * (propiedad/participación) es <b>403</b> ({@link ForbiddenException}). El cliente refresca ante 401, no 403.
 */
@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        return build(request, HttpStatus.NOT_FOUND, "NOT_FOUND", ex.getMessage());
    }

    /** Cuota agotada -> 429 + Retry-After, para que el cliente sepa cuánto esperar antes de reintentar. */
    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ErrorResponse> handleRateLimitExceeded(RateLimitExceededException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(body(request, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", ex.getMessage()));
    }

    @ExceptionHandler(InvalidStateException.class)
    public ResponseEntity<ErrorResponse> handleInvalidState(InvalidStateException ex, HttpServletRequest request) {
        return build(request, HttpStatus.CONFLICT, "CONFLICT", ex.getMessage());
    }

    // M30: regla de negocio = petición bien formada pero semánticamente inválida -> 422 (no 400, que queda
    // para sintaxis/formato vía bean validation). Alinea con el doc de diseño/CLAUDE.md ("422 regla de negocio").
    @ExceptionHandler(BusinessRuleException.class)
    public ResponseEntity<ErrorResponse> handleBusinessRule(BusinessRuleException ex, HttpServletRequest request) {
        return build(request, HttpStatus.UNPROCESSABLE_ENTITY, "BUSINESS_RULE", ex.getMessage());
    }

    /** Autenticación fallida (login, baneo, token ausente/ inválido) -> 401. El cliente debe refrescar/reautenticar. */
    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ErrorResponse> handleUnauthorized(UnauthorizedException ex, HttpServletRequest request) {
        return build(request, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", ex.getMessage());
    }

    /** Autenticado pero sin permiso (propiedad/participación) -> 403. El cliente NO debe refrescar (decisión #12). */
    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<ErrorResponse> handleForbidden(ForbiddenException ex, HttpServletRequest request) {
        return build(request, HttpStatus.FORBIDDEN, "FORBIDDEN", ex.getMessage());
    }

    // M27: 403 con código propio para que el frontend distinga "verifica tu correo" de un forbidden genérico.
    @ExceptionHandler(EmailNotVerifiedException.class)
    public ResponseEntity<ErrorResponse> handleEmailNotVerified(EmailNotVerifiedException ex,
                                                                HttpServletRequest request) {
        return build(request, HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED", ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidationException(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining(", "));
        return build(request, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
    }

    // M30: red de seguridad. Un IllegalArgumentException que escape de la capa de aplicación (argumento de
    // entrada inválido, valor de enum desconocido, guardas defensivas de los facades) es un error del CLIENTE,
    // no un 500. Las reglas de negocio ya usan BusinessRuleException (422); esto cubre el resto como 400.
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest request) {
        return build(request, HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", ex.getMessage());
    }

    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResourceFound(
            org.springframework.web.servlet.resource.NoResourceFoundException ex, HttpServletRequest request) {
        return build(request, HttpStatus.NOT_FOUND, "NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGenericException(Exception ex, HttpServletRequest request) {
        // Un 500 inesperado SIEMPRE se registra con su stack (antes se tragaba en silencio: imposible de
        // diagnosticar). El correlationId permite cruzar el log con la respuesta que vio el cliente.
        log.error("500 no manejado [{}] {} {}: {}", correlationId(request), request.getMethod(),
                request.getRequestURI(), ex.toString(), ex);
        return build(request, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Ha ocurrido un error inesperado");
    }

    private ResponseEntity<ErrorResponse> build(HttpServletRequest request, HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(body(request, status, code, message));
    }

    /** Cuerpo 4.4 con el correlationId de la petición (lo pone el gateway) o uno nuevo. */
    private ErrorResponse body(HttpServletRequest request, HttpStatus status, String code, String message) {
        return ErrorResponse.builder()
                .status(status.value())
                .error(status.getReasonPhrase())
                .code(code)
                .message(message)
                .correlationId(correlationId(request))
                .path(request.getRequestURI())
                .timestamp(LocalDateTime.now())
                .build();
    }

    private static String correlationId(HttpServletRequest request) {
        String existing = request.getHeader("X-Request-Id");
        return (existing != null && !existing.isBlank()) ? existing : UUID.randomUUID().toString();
    }
}
