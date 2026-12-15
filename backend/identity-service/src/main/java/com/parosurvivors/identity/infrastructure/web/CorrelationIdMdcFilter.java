package com.parosurvivors.identity.infrastructure.web;

import com.parosurvivors.identity.shared.audit.SecurityAuditContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Expone el {@code X-Request-Id} de la petición en el MDC (clave unificada {@code correlationId},
 * Invariante #3 de {@code CHECKLIST-TRANSVERSAL-SERVICIOS.md} / T6.4) para correlacionar logs de punta
 * a punta con el gateway, el monolito, notificaciones y chat. Limpia el MDC al salir para no filtrar
 * el identificador al reutilizar el hilo del pool.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdMdcFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "correlationId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String correlationId = request.getHeader(HEADER);
        String value = (correlationId != null && !correlationId.isBlank()) ? correlationId : "-";
        try {
            SecurityAuditContext.set(request.getRemoteAddr(), request.getHeader("User-Agent"), correlationId);
            MDC.put(MDC_KEY, value);
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
            SecurityAuditContext.clear();
        }
    }
}
