package com.parosurvivors.identity.infrastructure.adapters.output;

import com.parosurvivors.identity.application.ports.output.ResetLinkPort;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ResetLinkAdapter implements ResetLinkPort {

    private final String baseUrl;

    public ResetLinkAdapter(@Value("${serviya.password-reset.frontend-url:http://localhost:8081/reset-password}") String baseUrl) {
        this.baseUrl = baseUrl;
    }

    @Override
    public String buildResetLink(String rawToken) {
        String separator = baseUrl.contains("?") ? "&" : "?";
        return baseUrl + separator + "token=" + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
    }
}
