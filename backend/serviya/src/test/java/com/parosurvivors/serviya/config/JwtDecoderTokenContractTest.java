package com.parosurvivors.serviya.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.parosurvivors.serviya.users.infrastructure.security.JwtTestSupport;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Contrato del token en el RESOURCE SERVER puro del monolito (Fase 8A Slice 4 / S4-02, S4-04):
 * verifica contra {@link SecurityConfig#jwtDecoder()} vía JWKS HTTP real ({@code withJwkSetUri}),
 * desacoplado de {@code users.infrastructure.security.*}.
 */
class JwtDecoderTokenContractTest {

    private HttpServer jwksServer;
    private ResourceServerJwtProperties props;
    private JwtDecoder decoder;

    @BeforeEach
    void setUp() throws Exception {
        byte[] pubDer = Base64.getDecoder().decode(JwtTestSupport.PUBLIC_KEY);
        ECPublicKey publicKey = (ECPublicKey) KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(pubDer));
        ECKey jwk = new ECKey.Builder(Curve.P_256, publicKey).keyID(JwtTestSupport.KEY_ID).build();
        byte[] body = new JWKSet(jwk).toString().getBytes(StandardCharsets.UTF_8);

        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksServer.createContext("/.well-known/jwks.json", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        jwksServer.start();

        props = new ResourceServerJwtProperties();
        props.setJwksUri("http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/.well-known/jwks.json");
        props.setIssuer(JwtTestSupport.ISSUER);
        props.setAudience(JwtTestSupport.AUDIENCE);
        props.setTyp("at+jwt");
        props.setClockSkew(Duration.ofSeconds(60));
        decoder = new SecurityConfig(props, null).jwtDecoder();
    }

    @AfterEach
    void tearDown() {
        if (jwksServer != null) {
            jwksServer.stop(0);
        }
    }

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
    void acceptsValidEs256TokenViaJwks() {
        String token = validClaims().signWith(JwtTestSupport.testPrivateKey(), Jwts.SIG.ES256).compact();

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
                .signWith(JwtTestSupport.testPrivateKey(), Jwts.SIG.ES256).compact();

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
                .signWith(JwtTestSupport.testPrivateKey(), Jwts.SIG.ES256).compact();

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
                .signWith(JwtTestSupport.testPrivateKey(), Jwts.SIG.ES256).compact();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void respectsConfiguredClockSkew() {
        props.setClockSkew(Duration.ofSeconds(5));
        JwtDecoder strictDecoder = new SecurityConfig(props, null).jwtDecoder();
        Instant expiredTenSecondsAgo = Instant.now().minusSeconds(10);
        String token = Jwts.builder()
                .header().keyId(JwtTestSupport.KEY_ID).type(props.getTyp()).and()
                .issuer(JwtTestSupport.ISSUER)
                .audience().add(JwtTestSupport.AUDIENCE).and()
                .subject("1").issuedAt(Date.from(expiredTenSecondsAgo.minusSeconds(60)))
                .expiration(Date.from(expiredTenSecondsAgo))
                .signWith(JwtTestSupport.testPrivateKey(), Jwts.SIG.ES256).compact();

        assertThatThrownBy(() -> strictDecoder.decode(token)).isInstanceOf(JwtException.class);
        // Con el decoder por defecto (clockSkew = 60s), todavía entra dentro de la tolerancia.
        assertThat(decoder.decode(token).getSubject()).isEqualTo("1");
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
