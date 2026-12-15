package com.parosurvivors.identity.application.ports.output;

import com.parosurvivors.identity.application.dto.result.IssuedToken;
import com.parosurvivors.identity.domain.RoleName;
import java.util.List;

/**
 * Puerto de salida para emitir tokens de autenticación. La capa de aplicación depende de esta
 * abstracción; el detalle concreto (JWT ES256 con jjwt) vive en infraestructura ({@code JwtService}).
 */
public interface TokenProviderPort {

    /**
     * @param emailVerified M27: viaja como claim {@code email_verified} para que el gate de acciones
     *        sensibles (verificación de correo) se resuelva en el borde sin consultar la BD.
     */
    IssuedToken issue(Long userId, List<RoleName> roles, boolean emailVerified);
}
