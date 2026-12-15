package com.parosurvivors.serviya.config;

import java.security.KeyFactory;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import org.springframework.stereotype.Component;

/**
 * Carga la clave pública EC P-256 en el monolito como <b>resource server puro</b> (Fase 8A — Slice 4).
 * Vive en {@code config} (desacoplado de {@code users.infrastructure.security.*}): solo carga
 * {@code JWT_PUBLIC_KEY} + {@code JWT_KEY_ID} (fail-fast) y nunca toca {@code JWT_PRIVATE_KEY}.
 */
@Component
public class ResourceServerJwtKeys {

    private static final int P256_FIELD_SIZE = 256;

    private final ECPublicKey publicKey;
    private final String keyId;

    public ResourceServerJwtKeys(ResourceServerJwtProperties properties) {
        this.publicKey = loadPublicKey(properties.getPublicKey());
        this.keyId = requireKeyId(properties.getKeyId());
    }

    public ECPublicKey publicKey() {
        return publicKey;
    }

    public String keyId() {
        return keyId;
    }

    private static ECPublicKey loadPublicKey(String value) {
        byte[] der = decode(value, "JWT_PUBLIC_KEY");
        try {
            var key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
            if (!(key instanceof ECPublicKey ecKey) || !isP256(ecKey.getParams().getCurve().getField().getFieldSize())) {
                throw invalidKey("JWT_PUBLIC_KEY", "no es una clave EC P-256");
            }
            return ecKey;
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw invalidKey("JWT_PUBLIC_KEY", "no se pudo leer como X.509 EC P-256 (" + ex.getMessage() + ")");
        }
    }

    private static boolean isP256(int fieldSize) {
        return fieldSize == P256_FIELD_SIZE;
    }

    private static String requireKeyId(String keyId) {
        if (keyId == null || keyId.isBlank()) {
            throw invalidKey("JWT_KEY_ID", "está vacío");
        }
        return keyId.trim();
    }

    private static byte[] decode(String value, String name) {
        if (value == null || value.isBlank()) {
            throw invalidKey(name, "no está definida. El arranque se aborta para no verificar sin clave");
        }
        String cleaned = value.replaceAll("-----BEGIN[^-]*-----", "")
                .replaceAll("-----END[^-]*-----", "")
                .replaceAll("\\s", "");
        try {
            return Base64.getDecoder().decode(cleaned);
        } catch (IllegalArgumentException ex) {
            throw invalidKey(name, "no es base64 válido (DER o PEM de una clave EC P-256)");
        }
    }

    private static IllegalStateException invalidKey(String name, String reason) {
        return new IllegalStateException(name + " " + reason
                + ". Configura JWT_PUBLIC_KEY y JWT_KEY_ID en .env o el entorno.");
    }
}
