package com.parosurvivors.serviya.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Propiedades de verificación JWT ES256 del monolito como <b>resource server puro</b> (Fase 8A — Slice 4).
 * Desacoplado de {@code users.infrastructure.security.*}: solo conoce los parámetros de verificación
 * ({@code publicKey}, {@code keyId}, {@code issuer}, {@code audience}, {@code typ}), nunca clave privada.
 */
@Component
@Getter
@Setter
@ConfigurationProperties(prefix = "serviya.security.jwt")
public class ResourceServerJwtProperties {

    private String publicKey;
    private String keyId;
    private String issuer = "https://auth.serviya.local";
    private String audience = "marketplace-api";
    private String typ = "at+jwt";
}
