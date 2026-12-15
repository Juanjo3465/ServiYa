package com.parosurvivors.serviya.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.parosurvivors.serviya.users.infrastructure.security.JwtTestSupport;
import java.security.interfaces.ECPublicKey;
import org.junit.jupiter.api.Test;

/**
 * Fail-fast de {@link ResourceServerJwtKeys} en el monolito como resource server puro (Fase 8A Slice 4):
 * solo carga {@code JWT_PUBLIC_KEY} + {@code JWT_KEY_ID}, desacoplado de {@code users}.
 */
class ResourceServerJwtKeysTest {

    private static ResourceServerJwtProperties validProps() {
        ResourceServerJwtProperties p = new ResourceServerJwtProperties();
        p.setPublicKey(JwtTestSupport.PUBLIC_KEY);
        p.setKeyId(JwtTestSupport.KEY_ID);
        return p;
    }

    @Test
    void loadsValidP256PublicKey() {
        ResourceServerJwtKeys keys = new ResourceServerJwtKeys(validProps());

        assertThat(keys.publicKey()).isInstanceOf(ECPublicKey.class);
        assertThat(keys.publicKey().getParams().getCurve().getField().getFieldSize()).isEqualTo(256);
        assertThat(keys.keyId()).isEqualTo(JwtTestSupport.KEY_ID);
    }

    @Test
    void failsFastWhenPublicKeyMissing() {
        ResourceServerJwtProperties props = validProps();
        props.setPublicKey("   ");

        assertThatThrownBy(() -> new ResourceServerJwtKeys(props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PUBLIC_KEY");
    }

    @Test
    void failsFastWhenKeyIdBlank() {
        ResourceServerJwtProperties props = validProps();
        props.setKeyId("  ");

        assertThatThrownBy(() -> new ResourceServerJwtKeys(props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_KEY_ID");
    }

    @Test
    void failsFastWhenPublicKeyIsNotValidBase64() {
        ResourceServerJwtProperties props = validProps();
        props.setPublicKey("###-not-base64-###");

        assertThatThrownBy(() -> new ResourceServerJwtKeys(props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PUBLIC_KEY");
    }
}
