package com.parosurvivors.serviya.config;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import com.parosurvivors.serviya.shared.exception.handlers.RestAccessErrorHandler;
import com.parosurvivors.serviya.users.infrastructure.security.JwtAudienceValidator;
import com.parosurvivors.serviya.users.infrastructure.security.JwtKeys;
import com.parosurvivors.serviya.users.infrastructure.security.JwtProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Seguridad del monolito como <b>resource server estándar</b> (Fase 4): valida el access token ES256 con la
 * clave pública del emisor (ES256 + {@code iss}/{@code aud}/{@code typ}/timestamps), igual que el gateway.
 * Sustituye la verificación propia ({@code JwtAuthenticationFilter}/{@code JwtService.resolve}).
 *
 * <p><b>Lo que ya NO vive aquí</b> (decisión #8, lo aplica el gateway): la autorización por rol por ruta
 * (los antiguos {@code hasRole("ADMIN")} pasan a {@code authenticated()}), la revalidación de roles/estado
 * por petición (M34: ahora la revocación es inmediata vía {@code min_iat} en el gateway), el CORS
 * (centralizado en el borde, T4.5) y TODO el rate limiting del borde: el techo global {@code api-default}
 * (T3.9) y las cuotas de auth por IP de {@code /api/v1/auth/**} (login/registro/reset) — ambos viven ahora
 * en el gateway (T4.9/P3.7; el {@code RateLimitingFilter} propio se eliminó). Control compensatorio: los
 * servicios solo son alcanzables a través del gateway (P3.8).</p>
 *
 * <p>En el monolito queda solo el rate limiting <b>domain-aware</b>: la cuota por CORREO de recuperación
 * ({@code reset-email}) en {@code AuthController} y el interceptor {@code @RateLimit} por endpoint.</p>
 */
@Configuration
// M1: habilita @PreAuthorize/@PostAuthorize para la autorización fina futura (p. ej. un OwnershipChecker
// vía @PreAuthorize). Inerte mientras no haya anotaciones; hoy la propiedad se valida en los servicios.
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtKeys jwtKeys;
    private final JwtProperties jwtProperties;
    private final RestAccessErrorHandler restAccessErrorHandler;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * Decoder ES256 construido con la clave pública local del emisor (sin auto-llamada HTTP al JWKS): el
     * monolito ES el emisor y ya tiene la clave en {@link JwtKeys}. Acepta {@code typ=at+jwt} y valida
     * {@code iss}/{@code aud}/timestamps. Configuración equivalente a la del gateway (que sí lee el JWKS).
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        ECKey jwk = new ECKey.Builder(Curve.P_256, jwtKeys.publicKey()).keyID(jwtKeys.keyId()).build();
        JWKSource<SecurityContext> jwkSource = new ImmutableJWKSet<>(new JWKSet(jwk));
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(
                new JOSEObjectType(jwtProperties.getTyp()), JOSEObjectType.JWT, null));
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.ES256, jwkSource));

        NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
        OAuth2TokenValidator<Jwt> validators = new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(),
                new JwtIssuerValidator(jwtProperties.getIssuer()),
                new JwtAudienceValidator(jwtProperties.getAudience()));
        decoder.setJwtValidator(validators);
        return decoder;
    }

    /** Mapea el claim {@code roles} a authorities {@code ROLE_*} (para {@code CurrentUser.isAdmin()} y futuros gates). */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            // Sin CORS: lo resuelve el gateway (T4.5). REST stateless: sin cookies de sesión.
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // M1 (2026-12-14): el DEFAULT pasó de permitAll() a authenticated(). Solo se declara PÚBLICO lo
            // que un visitante sin JWT debe poder ver (abajo); todo lo demás exige sesión válida. El gate de
            // ROL lo aplica el gateway (decisión #8) y la verificación de PROPIEDAD va en los servicios
            // (requireOwnership/requireParticipant). Así ningún endpoint queda abierto "por olvido" y los
            // endpoints nuevos nacen cerrados salvo que se declaren públicos a propósito.
            .authorizeHttpRequests(auth -> auth
                // --- Público: autenticación (login/registro/recuperación) — RF-001/RF-002 ---
                .requestMatchers("/api/v1/auth/**").permitAll()
                // --- Público: documentación OpenAPI/Swagger ---
                .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                // --- Público: JWKS (clave pública ES256; la consumen gateway y servicios por la red interna) ---
                .requestMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()

                // Área propia del oferente: SIEMPRE login. ANTES de la regla pública de abajo para que "me"
                // no haga match con el comodín del id.
                .requestMatchers("/api/v1/offerers/me/**").authenticated()

                // --- Público (solo GET): catálogo y reputación visibles por un visitante ---
                // Perfil público del oferente + sus servicios/métricas/feedback — RF-027.
                .requestMatchers(HttpMethod.GET, "/api/v1/offerers/*", "/api/v1/offerers/*/**").permitAll()
                // Catálogo de servicios: listado, búsqueda, detalle, reseñas y métricas del servicio.
                .requestMatchers(HttpMethod.GET, "/api/v1/services", "/api/v1/services/**").permitAll()
                // Estadísticas de plataforma (contadores de la landing pública).
                .requestMatchers(HttpMethod.GET, "/api/v1/platform/stats").permitAll()
                // Categorías y catálogos de tags (listas públicas de referencia).
                .requestMatchers(HttpMethod.GET, "/api/v1/categories", "/api/v1/categories/**").permitAll()
                .requestMatchers(HttpMethod.GET,
                        "/api/v1/client-feedback-tags", "/api/v1/service-feedback-tags").permitAll()
                // NOTA M1 (2026-12-14): la reputación del CLIENTE (`/api/v1/clients/*/**` y
                // `/api/v1/users/*/client-feedback`) NO es pública — queda autenticada por el default de
                // abajo. A diferencia del oferente/servicio (catálogo público), la reputación de un cliente
                // solo es relevante en flujos autenticados (p. ej. un oferente evaluando una solicitud).

                // --- DEFAULT: todo lo demás exige sesión válida (M1) ---
                .anyRequest().authenticated()
            )
            // Sin token valido -> 401; token valido sin permiso -> 403. Cuerpo uniforme via RestAccessErrorHandler.
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(restAccessErrorHandler)
                .accessDeniedHandler(restAccessErrorHandler))
            // Resource server: valida el JWT con el decoder ES256 y mapea roles->authorities.
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                .decoder(jwtDecoder())
                .jwtAuthenticationConverter(jwtAuthenticationConverter())));

        return http.build();
    }
}
