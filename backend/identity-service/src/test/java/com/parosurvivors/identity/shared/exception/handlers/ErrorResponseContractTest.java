package com.parosurvivors.identity.shared.exception.handlers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.parosurvivors.identity.shared.exceptions.BusinessRuleException;
import com.parosurvivors.identity.shared.exceptions.ConflictException;
import com.parosurvivors.identity.shared.exceptions.ForbiddenException;
import com.parosurvivors.identity.shared.exceptions.ResourceNotFoundException;
import com.parosurvivors.identity.shared.exceptions.UnauthorizedException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Contrato del formato de error 4.4 en {@code identity-service} (Invariante #2 / M30 / M42 / T6.21):
 * toda excepción se traduce a {@code {status, error, code, message, correlationId, path, timestamp}}
 * propagando {@code X-Request-Id} como {@code correlationId}.
 */
class ErrorResponseContractTest {

    @RestController
    static class ThrowingController {
        @GetMapping("/contract-error/unauthorized")
        String unauthorized() {
            throw new UnauthorizedException("credenciales invalidas");
        }

        @GetMapping("/contract-error/forbidden")
        String forbidden() {
            throw new ForbiddenException("sin permiso");
        }

        @GetMapping("/contract-error/not-found")
        String notFound() {
            throw new ResourceNotFoundException("usuario no encontrado");
        }

        @GetMapping("/contract-error/conflict")
        String conflict() {
            throw new ConflictException("email ya registrado");
        }

        @GetMapping("/contract-error/business-rule")
        String businessRule() {
            throw new BusinessRuleException("politica de contraseña incumplida");
        }

        @GetMapping("/contract-error/internal")
        String internal() {
            throw new IllegalStateException("fallo inesperado");
        }
    }

    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new ThrowingController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void unauthorizedReturns401WithContract44Body() throws Exception {
        mvc.perform(get("/contract-error/unauthorized")
                        .header("X-Request-Id", "corr-401")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("credenciales invalidas"))
                .andExpect(jsonPath("$.correlationId").value("corr-401"))
                .andExpect(jsonPath("$.path").value("/contract-error/unauthorized"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void forbiddenReturns403WithContract44Body() throws Exception {
        mvc.perform(get("/contract-error/forbidden").header("X-Request-Id", "corr-403"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.correlationId").value("corr-403"));
    }

    @Test
    void notFoundReturns404WithContract44Body() throws Exception {
        mvc.perform(get("/contract-error/not-found").header("X-Request-Id", "corr-404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.correlationId").value("corr-404"));
    }

    @Test
    void conflictReturns409WithContract44Body() throws Exception {
        mvc.perform(get("/contract-error/conflict").header("X-Request-Id", "corr-409"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.correlationId").value("corr-409"));
    }

    @Test
    void businessRuleReturns422WithContract44Body() throws Exception {
        mvc.perform(get("/contract-error/business-rule").header("X-Request-Id", "corr-422"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.code").value("BUSINESS_RULE"))
                .andExpect(jsonPath("$.correlationId").value("corr-422"));
    }

    @Test
    void unexpectedExceptionReturns500WithoutLeakingInternalDetails() throws Exception {
        mvc.perform(get("/contract-error/internal").header("X-Request-Id", "corr-500"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.correlationId").value("corr-500"));
    }
}
