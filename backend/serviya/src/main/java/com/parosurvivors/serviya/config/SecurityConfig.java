package com.parosurvivors.serviya.config;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.parosurvivors.serviya.shared.exception.handlers.RestAccessErrorHandler;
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
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Seguridad del monolito como <b>resource server estándar puro</b> (Fase 8A Slice 4): valida el access token
 * ES256 leyendo el JWKS privado de {@code identity-service} ({@code ES256} + {@code iss}/{@code aud}/{@code typ}
 * + timestamps con {@code clockSkew} configurable), idéntico a gateway, notifications-service y chat-service.
 *
 * <p><b>Lo que ya NO vive aquí</b>: la emisión de tokens y el JWKS viven exclusivamente en {@code identity-service}
 * (Fase 8A); la autorización por rol por ruta, la revocación inmediata vía {@code min_iat}, el CORS y el rate
 * limiting de borde ({@code api-default} y {@code /api/v1/auth/**}) los aplica {@code api-gateway}. Control
 * compensatorio: el monolito solo es alcanzable a través del gateway (y {@code /internal/**} exige
 * {@code X-Internal-Secret} mediante {@code InternalSecretFilter}).</p>
 *
 * <p>En el monolito queda solo el rate limiting <b>domain-aware</b> vía el interceptor {@code @RateLimit}.</p>
 */
@Configuration
// M1: habilita @PreAuthorize/@PostAuthorize para la autorización fina futura (p. ej. un OwnershipChecker
// vía @PreAuthorize). Inerte mientras no haya anotaciones; hoy la propiedad se valida en los servicios.
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final ResourceServerJwtProperties jwtProperties;
    private final RestAccessErrorHandler restAccessErrorHandler;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * Decoder ES256 que lee el JWKS de {@code identity-service} (carga perezosa: arranca aunque el emisor
     * no esté disponible aún, y soporta rotación de claves P1.2 sin redeploy). Acepta {@code typ=at+jwt}
     * y valida {@code iss}/{@code aud}/timestamps con {@code clockSkew} configurable.
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwtProperties.getJwksUri())
                .jwsAlgorithm(SignatureAlgorithm.ES256)
                .jwtProcessorCustomizer(processor -> processor.setJWSTypeVerifier(
                        new DefaultJOSEObjectTypeVerifier<>(
                                new JOSEObjectType(jwtProperties.getTyp()), JOSEObjectType.JWT, null)))
                .build();

        OAuth2TokenValidator<Jwt> validators = new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(jwtProperties.getClockSkew()),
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
                // --- Público: documentación OpenAPI/Swagger ---
                .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                // --- Interno (solo red privada; el gateway bloquea /internal/** con denyAll()) ---
                .requestMatchers("/internal/**").permitAll()
                // (JWKS movido a identity-service en Fase 8A — Slice 1; /api/v1/auth/** movido en Slice 2)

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
