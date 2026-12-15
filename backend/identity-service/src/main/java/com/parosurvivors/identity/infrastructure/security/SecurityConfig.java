package com.parosurvivors.identity.infrastructure.security;

import com.parosurvivors.identity.shared.exception.handlers.RestAccessErrorHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Seguridad de {@code identity-service} (Fase 8A — Slice 1).
 *
 * <p>Permite explícitamente el JWKS ({@code GET /.well-known/jwks.json}), los endpoints internos de Actuator
 * (puerto 9090 no publicado) y OpenAPI/Swagger (controlado por {@code SWAGGER_ENABLED}). Todo lo demás nace
 * cerrado ({@code authenticated()}) y responde con el formato uniforme 4.4 vía {@link RestAccessErrorHandler}.
 * En Slice 2 se añadirán el {@code JwtDecoder} local (resource server) y las rutas públicas de
 * {@code /api/v1/auth/**}.
 */
@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    private final RestAccessErrorHandler restAccessErrorHandler;

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(restAccessErrorHandler)
                        .accessDeniedHandler(restAccessErrorHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                        .requestMatchers("/actuator/**").permitAll()
                        .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                        .anyRequest().authenticated());
        return http.build();
    }
}
