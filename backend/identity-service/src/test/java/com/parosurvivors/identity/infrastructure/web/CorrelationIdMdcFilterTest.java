package com.parosurvivors.identity.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Verifica el Invariante #3 (M42 / T6.4): {@link CorrelationIdMdcFilter} lee {@code X-Request-Id},
 * lo expone en el MDC bajo la clave unificada {@code correlationId} y lo limpia al salir.
 */
class CorrelationIdMdcFilterTest {

    private final CorrelationIdMdcFilter filter = new CorrelationIdMdcFilter();

    @Test
    void putsXRequestIdInMdcAndClearsAfterRequest() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/.well-known/jwks.json");
        req.addHeader("X-Request-Id", "req-abc-123");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicReference<String> observed = new AtomicReference<>();

        FilterChain chain = (r, s) -> observed.set(MDC.get("correlationId"));

        filter.doFilter(req, res, chain);

        assertThat(observed.get()).isEqualTo("req-abc-123");
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void defaultsToDashWhenHeaderAbsentAndClearsMdc() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/.well-known/jwks.json");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicReference<String> observed = new AtomicReference<>();

        FilterChain chain = (r, s) -> observed.set(MDC.get("correlationId"));

        filter.doFilter(req, res, chain);

        assertThat(observed.get()).isEqualTo("-");
        assertThat(MDC.get("correlationId")).isNull();
    }
}
