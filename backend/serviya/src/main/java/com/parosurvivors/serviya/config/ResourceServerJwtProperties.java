package com.parosurvivors.serviya.config;

import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Propiedades de verificación JWT ES256 del monolito como <b>resource server puro</b> (Fase 8A — Slice 4).
 * Desacoplado de {@code users.infrastructure.security.*}: consume el JWKS de {@code identity-service}
 * (soporta rotación de claves P1.2 sin redeploy) y expone {@code clockSkew} configurable (S4-02/S4-04).
 */
@Component
@Getter
@Setter
@ConfigurationProperties(prefix = "serviya.security.jwt")
public class ResourceServerJwtProperties {

    private String jwksUri = "http://localhost:8083/.well-known/jwks.json";
    private String issuer = "https://auth.serviya.local";
    private String audience = "marketplace-api";
    private String typ = "at+jwt";
    private Duration clockSkew = Duration.ofSeconds(60);
}
