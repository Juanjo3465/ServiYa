package com.parosurvivors.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.parosurvivors.identity.application.dto.result.IssuedToken;
import com.parosurvivors.identity.domain.RoleName;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwts;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * El access token emitido por {@code identity-service} se firma con ES256 y lleva los claims del
 * contrato §4.1 ({@code kid}, {@code typ=at+jwt}, {@code iss}, {@code aud}, {@code sub}, {@code roles},
 * {@code email_verified}, {@code jti}, {@code iat}, {@code exp}).
 */
class JwtServiceTest {

    private JwtKeys keys;
    private JwtService service;

    @BeforeEach
    void setUp() {
        JwtProperties props = JwtTestSupport.properties();
        keys = new JwtKeys(props);
        service = new JwtService(keys, props);
    }

    @Test
    @SuppressWarnings("unchecked")
    void issuedTokenCarriesContractClaims() {
        IssuedToken issued = service.issue(42L, List.of(RoleName.CLIENT, RoleName.OFFERER), true);

        Jws<Claims> jws = Jwts.parser()
                .verifyWith(keys.publicKey())
                .build()
                .parseSignedClaims(issued.token());
        JwsHeader header = jws.getHeader();
        Claims claims = jws.getPayload();

        assertThat(header.getAlgorithm()).isEqualTo("ES256");
        assertThat(header.getKeyId()).isEqualTo(JwtTestSupport.KEY_ID);
        assertThat(header.getType()).isEqualTo("at+jwt");
        assertThat(claims.getIssuer()).isEqualTo(JwtTestSupport.ISSUER);
        assertThat(claims.getAudience()).contains(JwtTestSupport.AUDIENCE);
        assertThat(claims.getSubject()).isEqualTo("42");
        assertThat(claims.getId()).isNotBlank();
        assertThat(claims.getIssuedAt()).isNotNull();
        assertThat(claims.getExpiration()).isAfter(claims.getIssuedAt());
        assertThat((List<String>) claims.get("roles", List.class)).containsExactly("CLIENT", "OFFERER");
        assertThat(claims.get("email_verified", Boolean.class)).isTrue();
    }
}
