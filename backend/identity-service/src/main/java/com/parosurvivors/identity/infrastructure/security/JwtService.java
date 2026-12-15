package com.parosurvivors.identity.infrastructure.security;

import com.parosurvivors.identity.application.dto.result.IssuedToken;
import com.parosurvivors.identity.application.ports.output.TokenProviderPort;
import com.parosurvivors.identity.domain.RoleName;
import io.jsonwebtoken.Jwts;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Adaptador de salida que implementa {@link TokenProviderPort} emitiendo access tokens <b>ES256</b>
 * (jjwt; Fase 8A — Slice 1 de {@code guia-implementacion-auth.md}). SOLO {@code identity-service} firma
 * con la clave privada de {@link JwtKeys}; los verificadores (gateway, monolito, notif, chat) usan la
 * clave pública publicada en {@code /.well-known/jwks.json}.
 *
 * <p>El token lleva los claims del contrato (§4.1): header {@code kid}+{@code typ}, y
 * {@code iss}/{@code aud}/{@code sub}/{@code roles}/{@code email_verified}/{@code jti}/{@code iat}/{@code exp}.
 */
@Component
public class JwtService implements TokenProviderPort {

    private final JwtKeys keys;
    private final JwtProperties properties;

    public JwtService(JwtKeys keys, JwtProperties properties) {
        this.keys = keys;
        this.properties = properties;
    }

    @Override
    public IssuedToken issue(Long userId, List<RoleName> roles, boolean emailVerified) {
        Instant now = Instant.now();
        Instant expiration = now.plus(properties.getAccessTtl());
        List<String> roleNames = roles == null ? List.of() : roles.stream().map(Enum::name).toList();

        String token = Jwts.builder()
                .header().keyId(keys.keyId()).type(properties.getTyp()).and()
                .issuer(properties.getIssuer())
                .audience().add(properties.getAudience()).and()
                .subject(String.valueOf(userId))
                .claim("roles", roleNames)
                .claim("email_verified", emailVerified)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiration))
                .signWith(keys.privateKey(), Jwts.SIG.ES256)
                .compact();

        return new IssuedToken(token, LocalDateTime.ofInstant(expiration, ZoneId.systemDefault()));
    }
}
