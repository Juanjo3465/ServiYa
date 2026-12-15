package com.parosurvivors.identity.infrastructure.adapters.input;

import com.parosurvivors.identity.application.dto.command.ConfirmPasswordResetCommand;
import com.parosurvivors.identity.application.dto.command.LoginCommand;
import com.parosurvivors.identity.application.dto.command.RegisterUserCommand;
import com.parosurvivors.identity.application.dto.command.RequestPasswordResetCommand;
import com.parosurvivors.identity.application.dto.result.AuthResult;
import com.parosurvivors.identity.application.ports.input.SessionRevocationServicePort;
import com.parosurvivors.identity.application.ports.input.TokenSessionServicePort;
import com.parosurvivors.identity.application.ports.input.UserAuthenticationServicePort;
import com.parosurvivors.identity.infrastructure.dto.form.ConfirmPasswordResetForm;
import com.parosurvivors.identity.infrastructure.dto.form.LoginForm;
import com.parosurvivors.identity.infrastructure.dto.form.RegisterUserForm;
import com.parosurvivors.identity.infrastructure.dto.form.RequestPasswordResetForm;
import com.parosurvivors.identity.infrastructure.dto.form.ValidatePasswordResetTokenForm;
import com.parosurvivors.identity.infrastructure.dto.form.VerifyEmailForm;
import com.parosurvivors.identity.infrastructure.dto.response.AuthResponse;
import com.parosurvivors.identity.infrastructure.security.JwtProperties;
import com.parosurvivors.identity.shared.audit.AuditEventType;
import com.parosurvivors.identity.shared.audit.SecurityAuditServicePort;
import com.parosurvivors.identity.shared.exceptions.RateLimitExceededException;
import com.parosurvivors.identity.shared.ratelimit.RateLimitDecision;
import com.parosurvivors.identity.shared.ratelimit.RateLimiter;
import com.parosurvivors.identity.shared.security.CurrentUser;
import jakarta.validation.Valid;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Adaptador REST de autenticación en {@code identity-service} (Fase 8A — Slice 2).
 * Sirve todos los endpoints {@code /api/v1/auth/**} (RF-001/002/003, Fase 2 refresh/min_iat, M27, M28).
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserAuthenticationServicePort authService;
    private final TokenSessionServicePort tokenSessionService;
    private final SessionRevocationServicePort sessionRevocationService;
    private final SecurityAuditServicePort auditService;
    private final RateLimiter rateLimiter;
    private final JwtProperties jwtProperties;

    private static String normalized(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    private void enforceQuota(String policy, String scope, String identifier) {
        RateLimitDecision decision = rateLimiter.tryConsume(policy, scope, identifier);
        if (!decision.allowed()) {
            throw new RateLimitExceededException(decision.retryAfterSeconds());
        }
    }

    private ResponseEntity.BodyBuilder withRefreshCookie(ResponseEntity.BodyBuilder builder, AuthResult result) {
        if (result.refreshToken() != null) {
            builder.header(HttpHeaders.SET_COOKIE,
                    buildRefreshCookie(result.refreshToken(), result.refreshExpiresAt()).toString());
        }
        return builder;
    }

    private ResponseCookie buildRefreshCookie(String rawRefresh, LocalDateTime expiresAt) {
        long maxAgeSeconds = expiresAt == null
                ? jwtProperties.getRefreshTtl().getSeconds()
                : Math.max(0, Duration.between(LocalDateTime.now(), expiresAt).getSeconds());
        return refreshCookie(rawRefresh, maxAgeSeconds);
    }

    private ResponseCookie clearedRefreshCookie() {
        return refreshCookie("", 0);
    }

    private ResponseCookie refreshCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(jwtProperties.getRefreshCookieName(), value)
                .httpOnly(true)
                .secure(jwtProperties.isRefreshCookieSecure())
                .path(jwtProperties.getRefreshCookiePath())
                .maxAge(maxAgeSeconds)
                .sameSite(jwtProperties.getRefreshCookieSameSite())
                .build();
    }

    private static AuthResponse toResponse(AuthResult r) {
        return AuthResponse.bearer(r.token(), r.userId(), r.roles(), r.expiresAt());
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterUserForm form) {
        AuthResult result = authService.register(new RegisterUserCommand(
                form.email(), form.password(), form.fullName(), form.role(),
                form.documentType(), form.documentNumber(), form.phone(), form.acceptedTerms(),
                form.addressLine(), form.city(), form.latitude(), form.longitude()));
        return withRefreshCookie(ResponseEntity.status(HttpStatus.CREATED), result)
                .body(toResponse(result));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginForm form) {
        AuthResult result = authService.login(new LoginCommand(form.email(), form.password()));
        return withRefreshCookie(ResponseEntity.ok(), result).body(toResponse(result));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = "${serviya.security.jwt.refresh-cookie-name:serviya_refresh}", required = false)
            String refreshCookie,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent) {
        AuthResult result = tokenSessionService.refresh(refreshCookie, userAgent, null);
        return withRefreshCookie(ResponseEntity.ok(), result).body(toResponse(result));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = "${serviya.security.jwt.refresh-cookie-name:serviya_refresh}", required = false)
            String refreshCookie) {
        tokenSessionService.logout(refreshCookie);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearedRefreshCookie().toString())
                .build();
    }

    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll() {
        Long userId = CurrentUser.id();
        sessionRevocationService.revokeAllSessions(userId);
        auditService.record(AuditEventType.LOGOUT_ALL, userId);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearedRefreshCookie().toString())
                .build();
    }

    @PostMapping("/password-reset")
    public ResponseEntity<Void> requestPasswordReset(@Valid @RequestBody RequestPasswordResetForm form) {
        enforceQuota("reset-email", "email", normalized(form.email()));
        authService.requestPasswordReset(new RequestPasswordResetCommand(form.email()));
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/password-reset/validate")
    public ResponseEntity<Void> validatePasswordResetToken(@Valid @RequestBody ValidatePasswordResetTokenForm form) {
        authService.validatePasswordResetToken(form.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> confirmPasswordReset(@Valid @RequestBody ConfirmPasswordResetForm form) {
        authService.confirmPasswordReset(new ConfirmPasswordResetCommand(form.token(), form.newPassword()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/verify-email")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailForm form) {
        authService.verifyEmail(form.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/verify-email/resend")
    public ResponseEntity<Void> resendVerificationEmail() {
        Long userId = CurrentUser.id();
        enforceQuota("verify-email-resend", "user", String.valueOf(userId));
        authService.resendVerificationEmail(userId);
        return ResponseEntity.accepted().build();
    }
}
