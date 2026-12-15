package com.parosurvivors.chat.shared.infrastructure.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.parosurvivors.chat.shared.application.exceptions.RateLimitExceededException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Contrato transversal de errores y correlación en chat-service (M42 / T6.21):
 * formato RFC 9457 (Problem Details) con códigos transversales alineados ({@code RATE_LIMITED},
 * {@code INTERNAL_ERROR}) y propagación de {@code X-Request-Id} → MDC {@code correlationId} → {@code trace_id}.
 */
class ChatErrorContractTest {

    @RestController
    static class ThrowingController {
        @GetMapping("/contract/rate-limit")
        String rateLimited() {
            throw new RateLimitExceededException();
        }

        @GetMapping("/contract/boom")
        String boom() {
            throw new RuntimeException("fallo inesperado");
        }
    }

    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new ThrowingController())
            .addFilters(new CorrelationIdFilter())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void rateLimitReturns429WithAlignedCodeAndTraceId() throws Exception {
        mvc.perform(get("/contract/rate-limit").header("X-Request-Id", "corr-chat-429"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("Retry-After", "10"))
                .andExpect(header().string("X-Request-Id", "corr-chat-429"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.trace_id").value("corr-chat-429"));
    }

    @Test
    void unexpectedErrorReturns500WithAlignedCodeAndTraceId() throws Exception {
        mvc.perform(get("/contract/boom").header("X-Request-Id", "corr-chat-500"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("X-Request-Id", "corr-chat-500"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.trace_id").value("corr-chat-500"));
    }
}
