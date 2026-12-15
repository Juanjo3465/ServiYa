package com.parosurvivors.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Contrato del token en el RESOURCE SERVER de {@code identity-service} (S2-08 / Invariante #1 de
 * {@code CHECKLIST-TRANSVERSAL-SERVICIOS.md}): acepta un access token ES256 válido y rechaza HS256,
 * {@code aud} incorrecta, {@code iss} incorrecto, expirado y firma inválida.
 */
class JwtDecoderTokenContractTest {

    private final JwtProperties props = JwtTestSupport.properties();
    private final JwtKeys keys = new JwtKeys(props);
    private final JwtDecoder decoder = new SecurityConfig(keys, props, null).jwtDecoder();

    private JwtBuilder validClaims() {
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId(JwtTestSupport.KEY_ID).type(props.getTyp()).and()
                .issuer(JwtTestSupport.ISSUER)
                .audience().add(JwtTestSupport.AUDIENCE).and()
                .subject("1")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(900)));
    }

    @Test
    void acceptsValidEs256Token() {
        String token = validClaims().signWith(keys.privateKey(), Jwts.SIG.ES256).compact();

        Jwt jwt = decoder.decode(token);

        assertThat(jwt.getSubject()).isEqualTo("1");
        assertThat(jwt.getAudience()).contains(JwtTestSupport.AUDIENCE);
    }

    @Test
    void rejectsNonEs256Algorithm() {
        SecretKey hmac = Jwts.SIG.HS256.key().build();
        String token = validClaims().signWith(hmac, Jwts.SIG.HS256).compact();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsWrongAudience() {
        Instant now = Instant.now();
        String token = Jwts.builder()
                .header().keyId(JwtTestSupport.KEY_ID).type(props.getTyp()).and()
                .issuer(JwtTestSupport.ISSUER)
                .audience().add("otra-api").and()
                .subject("1").issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(900)))
                .signWith(keys.privateKey(), Jwts.SIG.ES256).compact();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsWrongIssuer() {
        Instant now = Instant.now();
        String token = Jwts.builder()
                .header().keyId(JwtTestSupport.KEY_ID).type(props.getTyp()).and()
                .issuer("https://evil.example")
                .audience().add(JwtTestSupport.AUDIENCE).and()
                .subject("1").issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(900)))
                .signWith(keys.privateKey(), Jwts.SIG.ES256).compact();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsExpiredToken() {
        Instant past = Instant.now().minusSeconds(3600);
        String token = Jwts.builder()
                .header().keyId(JwtTestSupport.KEY_ID).type(props.getTyp()).and()
                .issuer(JwtTestSupport.ISSUER)
                .audience().add(JwtTestSupport.AUDIENCE).and()
                .subject("1").issuedAt(Date.from(past)).expiration(Date.from(past.plusSeconds(60)))
                .signWith(keys.privateKey(), Jwts.SIG.ES256).compact();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsInvalidSignature() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        ECPrivateKey otherKey = (ECPrivateKey) kpg.generateKeyPair().getPrivate();
        String token = validClaims().signWith(otherKey, Jwts.SIG.ES256).compact();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }
}
