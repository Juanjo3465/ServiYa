package com.parosurvivors.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Verifica S2-04: fail-fast y validación en tiempo constante de {@code X-Internal-Secret} en {@code /internal/**}. */
class InternalSecretFilterTest {

    @Test
    void failsFastWhenSecretMissingOrTooShort() {
        assertThatThrownBy(() -> new InternalSecretFilter("")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new InternalSecretFilter("short-123")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsInternalRequestWithoutValidSecret() throws Exception {
        InternalSecretFilter filter = new InternalSecretFilter("super-secret-internal-key-32chars");
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/internal/tokens/issue");
        req.addHeader("X-Request-Id", "corr-int-1");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(req, res, (r, s) -> passed.set(true));

        assertThat(passed.get()).isFalse();
        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("INTERNAL_AUTH_REQUIRED");
        assertThat(res.getContentAsString()).contains("\"correlationId\":\"corr-int-1\"");
    }

    @Test
    void allowsInternalRequestWithValidSecret() throws Exception {
        InternalSecretFilter filter = new InternalSecretFilter("super-secret-internal-key-32chars");
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/internal/tokens/issue");
        req.addHeader(InternalSecretFilter.HEADER, "super-secret-internal-key-32chars");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(req, res, (r, s) -> passed.set(true));

        assertThat(passed.get()).isTrue();
    }
}
