package com.parosurvivors.serviya.shared.security;

import com.parosurvivors.serviya.shared.exceptions.EmailNotVerifiedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Hace cumplir {@link RequiresVerifiedEmail} (M27): antes de ejecutar un handler anotado, exige que el
 * correo del usuario autenticado esté verificado; si no, lanza {@link EmailNotVerifiedException} (403,
 * código {@code EMAIL_NOT_VERIFIED}).
 *
 * <p>Modelo "suave": el usuario SIN verificar puede iniciar sesión y usar el resto de la aplicación; solo se
 * bloquean las acciones marcadas. Si no hay usuario autenticado NO opina — de la autenticación se encarga la
 * capa de seguridad (estos endpoints ya exigen login); el gate solo añade la condición de verificación.</p>
 */
public class VerifiedEmailInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod hm) || hm.getMethodAnnotation(RequiresVerifiedEmail.class) == null) {
            return true;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return true; // sin identidad no opina: la autenticación la gobierna la capa de seguridad
        }
        if (!CurrentUser.isEmailVerified()) {
            throw new EmailNotVerifiedException(
                    "Debes verificar tu correo para realizar esta acción. Revisa tu bandeja o solicita un "
                            + "nuevo enlace en /api/v1/auth/verify-email/resend.");
        }
        return true;
    }
}
