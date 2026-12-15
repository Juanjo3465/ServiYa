package com.parosurvivors.serviya.users.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.interfaces.ECPublicKey;
import org.junit.jupiter.api.Test;

/**
 * Fail-fast de la clave pública ES256 en el monolito (Fase 8A Slice 2 / I8A-08):
 * el monolito solo necesita {@code JWT_PUBLIC_KEY} + {@code JWT_KEY_ID} (NO exige {@code JWT_PRIVATE_KEY}).
 */
class JwtKeysTest {

    @Test
    void loadsValidP256PublicKeyWithoutPrivateKey() {
        JwtProperties props = JwtTestSupport.properties();
        props.setPrivateKey(null);
        JwtKeys keys = new JwtKeys(props);

        assertThat(keys.publicKey()).isInstanceOf(ECPublicKey.class);
        assertThat(keys.publicKey().getParams().getCurve().getField().getFieldSize()).isEqualTo(256);
        assertThat(keys.keyId()).isEqualTo(JwtTestSupport.KEY_ID);
    }

    @Test
    void failsFastWhenPublicKeyMissing() {
        JwtProperties props = JwtTestSupport.properties();
        props.setPublicKey("   ");

        assertThatThrownBy(() -> new JwtKeys(props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PUBLIC_KEY");
    }

    @Test
    void failsFastWhenKeyIdBlank() {
        JwtProperties props = JwtTestSupport.properties();
        props.setKeyId("  ");

        assertThatThrownBy(() -> new JwtKeys(props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_KEY_ID");
    }

    @Test
    void failsFastWhenPublicKeyIsNotValidBase64() {
        JwtProperties props = JwtTestSupport.properties();
        props.setPublicKey("###-not-base64-###");

        assertThatThrownBy(() -> new JwtKeys(props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PUBLIC_KEY");
    }
}
