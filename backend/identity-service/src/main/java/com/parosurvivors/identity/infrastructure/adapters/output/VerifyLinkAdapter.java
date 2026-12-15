package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.VerifyLinkPort;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class VerifyLinkAdapter implements VerifyLinkPort {

    private final String baseUrl;

    public VerifyLinkAdapter(@Value("${serviya.email-verification.frontend-url:http://localhost:8081/verify-email}") String baseUrl) {
        this.baseUrl = baseUrl;
    }

    @Override
    public String buildVerificationLink(String rawToken) {
        String separator = baseUrl.contains("?") ? "&" : "?";
        return baseUrl + separator + "token=" + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
    }
}
