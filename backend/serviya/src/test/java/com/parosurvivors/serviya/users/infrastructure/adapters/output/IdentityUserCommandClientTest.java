package com.parosurvivors.serviya.users.infrastructure.adapters.output;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.parosurvivors.serviya.shared.exceptions.BusinessRuleException;
import com.parosurvivors.serviya.shared.exceptions.InvalidStateException;
import com.parosurvivors.serviya.shared.exceptions.ResourceNotFoundException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

/** Verifica S3-01: extracción del campo {@code message} de {@code ErrorResponse} JSON + fallback. */
class IdentityUserCommandClientTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void extractsCleanMessageFromContract44JsonOn409() {
        String json = "{\"status\":409,\"error\":\"Conflict\",\"code\":\"INVALID_STATE\","
                + "\"message\":\"Email is already registered: ana@test.com\",\"correlationId\":\"corr-1\"}";
        HttpClientErrorException ex = HttpClientErrorException.create(
                HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY, json.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        RuntimeException translated = IdentityUserCommandClient.translate(ex, mapper);

        assertThat(translated).isInstanceOf(InvalidStateException.class)
                .hasMessage("Email is already registered: ana@test.com");
    }

    @Test
    void translates404And422WithCleanJsonMessage() {
        String json404 = "{\"status\":404,\"code\":\"NOT_FOUND\",\"message\":\"User not found with id: 9\"}";
        HttpClientErrorException ex404 = HttpClientErrorException.create(
                HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY, json404.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        assertThat(IdentityUserCommandClient.translate(ex404, mapper))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User not found with id: 9");

        String json422 = "{\"status\":422,\"code\":\"BUSINESS_RULE\",\"message\":\"Current password is incorrect\"}";
        HttpClientErrorException ex422 = HttpClientErrorException.create(
                HttpStatus.UNPROCESSABLE_ENTITY, "Unprocessable Entity", HttpHeaders.EMPTY, json422.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        assertThat(IdentityUserCommandClient.translate(ex422, mapper))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Current password is incorrect");
    }

    @Test
    void translates400ValidationErrorToIllegalArgumentException() {
        String json400 = "{\"status\":400,\"code\":\"VALIDATION_FAILED\",\"message\":\"password: debe contener un dígito\"}";
        HttpClientErrorException ex400 = HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY,
                json400.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        assertThat(IdentityUserCommandClient.translate(ex400, mapper))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("password: debe contener un dígito");
    }

    @Test
    void fallsBackToPlainBodyWhenResponseIsNotJson() {
        HttpClientErrorException ex = HttpClientErrorException.create(
                HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY,
                "plain text error".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        assertThat(IdentityUserCommandClient.translate(ex, mapper))
                .isInstanceOf(InvalidStateException.class)
                .hasMessage("plain text error");
    }
}
