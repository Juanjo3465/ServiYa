package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import com.parosurvivors.serviya.shared.idempotency.Idempotent;
import com.parosurvivors.serviya.shared.idempotency.application.ClaimResult;
import com.parosurvivors.serviya.shared.idempotency.application.IdempotencyService;
import com.parosurvivors.serviya.shared.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.ContentCachingResponseWrapper;
import org.springframework.web.util.WebUtils;

/**
 * Hace cumplir la idempotencia (M31) en los handlers {@link Idempotent} que reciben {@code Idempotency-Key}.
 *
 * <p>preHandle: reclama la clave. Si ya se completó, REPITE la respuesta guardada (status + body + cabeceras
 * repetibles, p. ej. {@code Location}) y corta; si otra petición con la misma clave sigue en curso responde
 * 409; si es la primera, deja pasar y marca la petición para completarla luego. afterCompletion: si el handler
 * respondió 2xx, guarda status+body+content-type+cabeceras para repeticiones; si no (error, excepción), LIBERA
 * la clave para permitir reintento.</p>
 */
@RequiredArgsConstructor
public class IdempotencyInterceptor implements HandlerInterceptor {

    private static final String ATTR_USER = IdempotencyInterceptor.class.getName() + ".user";
    private static final String ATTR_SCOPE = IdempotencyInterceptor.class.getName() + ".scope";
    private static final String ATTR_KEY = IdempotencyInterceptor.class.getName() + ".key";

    private final IdempotencyService idempotencyService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod hm) || hm.getMethodAnnotation(Idempotent.class) == null) {
            return true;
        }
        String key = request.getHeader(IdempotencyResponseCachingFilter.HEADER);
        if (key == null || key.isBlank()) {
            return true; // idempotencia opt-in: sin cabecera, comportamiento normal
        }
        Long userId = currentUserOrNull();
        if (userId == null) {
            return true; // sin identidad no hay scope fiable; que siga la cadena (seguridad ya autenticó)
        }

        String scope = request.getMethod() + " " + request.getRequestURI();
        ClaimResult result = idempotencyService.claim(userId, scope, key);

        if (result instanceof ClaimResult.Replay replay) {
            writeReplay(response, replay);
            return false;
        }
        if (result instanceof ClaimResult.InProgress) {
            writeInProgress(response);
            return false;
        }
        // Claimed: ejecutar el negocio; recordar para afterCompletion.
        request.setAttribute(ATTR_USER, userId);
        request.setAttribute(ATTR_SCOPE, scope);
        request.setAttribute(ATTR_KEY, key);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Object userId = request.getAttribute(ATTR_USER);
        if (userId == null) {
            return; // no reclamamos nada en esta petición
        }
        String scope = (String) request.getAttribute(ATTR_SCOPE);
        String key = (String) request.getAttribute(ATTR_KEY);
        int status = response.getStatus();
        boolean success = ex == null && status >= 200 && status < 300;
        if (!success) {
            // error/excepción: liberar la clave para que el cliente pueda reintentar la operación
            idempotencyService.release((Long) userId, scope, key);
            return;
        }
        ContentCachingResponseWrapper wrapper = WebUtils.getNativeResponse(response, ContentCachingResponseWrapper.class);
        String body = wrapper != null ? new String(wrapper.getContentAsByteArray(), resolveCharset(wrapper)) : "";
        HttpServletResponse source = wrapper != null ? wrapper : response;
        String contentType = source.getContentType();
        String headers = IdempotencyHeaderCodec.serialize(source);
        idempotencyService.complete((Long) userId, scope, key, status, body, contentType, headers);
    }

    private void writeReplay(HttpServletResponse response, ClaimResult.Replay replay) throws Exception {
        response.setStatus(replay.status());
        IdempotencyHeaderCodec.applyTo(response, replay.headers());
        if (replay.contentType() != null && !replay.contentType().isBlank()) {
            response.setContentType(replay.contentType());
        }
        byte[] bytes = replay.body() != null ? replay.body().getBytes(StandardCharsets.UTF_8) : new byte[0];
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }

    private void writeInProgress(HttpServletResponse response) throws Exception {
        response.setStatus(HttpStatus.CONFLICT.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        byte[] bytes = ("{\"code\":\"REQUEST_IN_PROGRESS\",\"message\":\"Ya hay una petición con esta "
                + "Idempotency-Key en curso; reintente cuando termine\"}").getBytes(StandardCharsets.UTF_8);
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }

    private java.nio.charset.Charset resolveCharset(ContentCachingResponseWrapper wrapper) {
        String enc = wrapper.getCharacterEncoding();
        try {
            return enc != null ? java.nio.charset.Charset.forName(enc) : StandardCharsets.UTF_8;
        } catch (Exception e) {
            return StandardCharsets.UTF_8;
        }
    }

    private Long currentUserOrNull() {
        try {
            return CurrentUser.id();
        } catch (Exception e) {
            return null;
        }
    }
}
