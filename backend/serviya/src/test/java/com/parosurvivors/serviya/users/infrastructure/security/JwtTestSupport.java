package com.parosurvivors.serviya.users.infrastructure.security;

import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;

/**
 * Claves EC P-256 de PRUEBA para tests de verificación del resource server en el monolito.
 * Desde Fase 8A Slice 2, el monolito no carga clave privada en producción; {@link #testPrivateKey()}
 * se usa solo para firmar tokens sintéticos en tests de verificación ({@code JwtDecoderTokenContractTest}).
 */
public final class JwtTestSupport {

    public static final String PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgQ34gtsVTWWij47x09RZCxR7naS3dlGJMdrHr/lVITJ2hRANCAAQK/Q+kf2OU2hnY1hV7bJELtnwBx+D8LgVmFF81c1eAkY0vt/YVQ200C0aKy6Gpd9XnWVqPBerl7uRIUcm8EM0N";
    public static final String PUBLIC_KEY =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAECv0PpH9jlNoZ2NYVe2yRC7Z8Acfg/C4FZhRfNXNXgJGNL7f2FUNtNAtGisuhqXfV51lajwXq5e7kSFHJvBDNDQ==";
    public static final String KEY_ID = "test-key-1";
    public static final String ISSUER = "https://auth.serviya.test";
    public static final String AUDIENCE = "marketplace-api";

    private JwtTestSupport() {}

    public static JwtProperties properties() {
        JwtProperties p = new JwtProperties();
        p.setPublicKey(PUBLIC_KEY);
        p.setKeyId(KEY_ID);
        p.setIssuer(ISSUER);
        p.setAudience(AUDIENCE);
        p.setAccessTtl(Duration.ofMinutes(15));
        p.setTyp("at+jwt");
        return p;
    }

    public static ECPrivateKey testPrivateKey() {
        try {
            byte[] der = Base64.getDecoder().decode(PRIVATE_KEY);
            return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to load test EC private key", ex);
        }
    }
}
