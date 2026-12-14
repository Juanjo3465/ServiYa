package com.parosurvivors.serviya.shared.idempotency.infrastructure;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Envuelve la respuesta de los POST que traen {@code Idempotency-Key} en un {@link ContentCachingResponseWrapper}
 * para que el {@code IdempotencyInterceptor} pueda LEER el body (status + bytes) en {@code afterCompletion} y
 * guardarlo para repeticiones (M31). Solo buffea esos POST (no todas las peticiones) para no gastar memoria en
 * respuestas grandes de GET. Finalmente vuelca el body cacheado al cliente.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class IdempotencyResponseCachingFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!isCandidate(request)) {
            chain.doFilter(request, response);
            return;
        }
        ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(response);
        try {
            chain.doFilter(request, wrapped);
        } finally {
            // Imprescindible: sin esto el body cacheado nunca llega al cliente.
            wrapped.copyBodyToResponse();
        }
    }

    static boolean isCandidate(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && request.getHeader(HEADER) != null
                && !request.getHeader(HEADER).isBlank();
    }
}
