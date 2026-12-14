package com.parosurvivors.serviya.users.infrastructure.adapters.output;

import com.parosurvivors.serviya.users.application.ports.output.VerifyLinkPort;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Adaptador de salida de {@link VerifyLinkPort}: arma el enlace a partir de la URL base configurada en
 * {@code serviya.frontend.verify-email-url} (variable de entorno {@code FRONTEND_VERIFY_EMAIL_URL}). La URL
 * apunta al FRONTEND, que lee el token del query string y lo reenvía al backend. Cambia por entorno.
 */
@Component
public class VerifyLinkAdapter implements VerifyLinkPort {

    @Value("${serviya.frontend.verify-email-url}")
    private String verifyBaseUrl;

    @Override
    public String buildVerificationLink(String rawToken) {
        String encodedToken = URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
        String separator = verifyBaseUrl.contains("?") ? "&" : "?";
        return verifyBaseUrl + separator + "token=" + encodedToken;
    }
}
