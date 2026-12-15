package com.parosurvivors.identity.infrastructure.security;

import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuración de la emisión de tokens de acceso ES256 en {@code identity-service}
 * (Fase 8A — Slice 1 de {@code guia-implementacion-auth.md}). Externalizada a
 * {@code serviya.security.jwt.*} para ajustarla sin recompilar y para que las claves se inyecten por entorno.
 */
@Component
@Getter
@Setter
@ConfigurationProperties(prefix = "serviya.security.jwt")
public class JwtProperties {

    /** Clave EC P-256 privada (PKCS#8), en base64 del DER o PEM con armadura. Solo la tiene el emisor. */
    private String privateKey;

    /** Clave EC P-256 pública (X.509 SubjectPublicKeyInfo), en base64 del DER o PEM. Se publica en el JWKS. */
    private String publicKey;

    /** Identificador de la clave ({@code kid}); permite publicar/rotar varias claves en el JWKS. */
    private String keyId;

    /** Emisor ({@code iss}): URL lógica estable, no la URL interna del servicio. */
    private String issuer;

    /** Audiencia ({@code aud}): identificador de la API destinataria. */
    private String audience;

    /** Vida del access token (formato de duración de Spring, p. ej. {@code 15m}). */
    private Duration accessTtl = Duration.ofMinutes(15);

    /** Tipo del token en el header JOSE ({@code typ}); por defecto {@code at+jwt} (RFC 9068). */
    private String typ = "at+jwt";

    // --- Refresh token (se usa a partir del Slice 2) ---

    /** Vida ABSOLUTA de la familia de refresh (no se extiende al rotar). Por defecto 30 días. */
    private Duration refreshTtl = Duration.ofDays(30);

    /** Ventana de gracia de reuso: dentro de ella no se rota (varias pestañas). Por defecto 15 s. */
    private Duration refreshGrace = Duration.ofSeconds(15);

    /** Nombre de la cookie HttpOnly que transporta el refresh. */
    private String refreshCookieName = "serviya_refresh";

    /** Path de la cookie: la acota a los endpoints de auth (refresh + logout). */
    private String refreshCookiePath = "/api/v1/auth";

    /** {@code Secure}: en dev sobre http debe ser false; en prod (https), true. */
    private boolean refreshCookieSecure = false;

    /** {@code SameSite}: Strict por defecto (defensa CSRF principal, P2.2). */
    private String refreshCookieSameSite = "Strict";

    // --- Revocación min_iat (se usa a partir del Slice 2) ---

    /** Tolerancia de reloj sumada a {@link #accessTtl} para el TTL de la clave {@code min_iat}. */
    private Duration revocationClockSkew = Duration.ofSeconds(60);
}
