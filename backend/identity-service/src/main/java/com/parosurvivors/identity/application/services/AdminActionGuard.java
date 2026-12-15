package com.parosurvivors.identity.application.services;

import com.parosurvivors.identity.application.ports.output.UserPersistencePort;
import com.parosurvivors.identity.domain.RoleName;
import com.parosurvivors.identity.shared.exceptions.InvalidStateException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Guardas del panel admin (BUG B5, preservadas en {@code identity-service} en Fase 8A Slice 3 / I8A-08):
 * <ul>
 *   <li><b>Auto-acción:</b> un admin no puede banearse ni eliminarse a sí mismo.</li>
 *   <li><b>Último admin:</b> ninguna acción (baneo, borrado, revocación de rol ADMIN) puede dejar al
 *       sistema sin al menos otro administrador activo (no baneado ni eliminado).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class AdminActionGuard {

    private final UserPersistencePort userPersistencePort;

    public void requireNotSelf(Long actorId, Long targetUserId) {
        if (actorId != null && actorId.equals(targetUserId)) {
            throw new InvalidStateException(
                    "No puedes realizar esta acción sobre tu propia cuenta de administrador");
        }
    }

    public void requireAnotherActiveAdmin(Long targetUserId) {
        if (!userPersistencePort.hasRole(targetUserId, RoleName.ADMIN)) {
            return;
        }
        boolean anotherActiveAdmin = userPersistencePort.findUserIdsByRole(RoleName.ADMIN).stream()
                .filter(id -> !id.equals(targetUserId))
                .anyMatch(this::isActiveUser);
        if (!anotherActiveAdmin) {
            throw new InvalidStateException(
                    "La acción dejaría al sistema sin ningún administrador activo");
        }
    }

    private boolean isActiveUser(Long userId) {
        return userPersistencePort.findById(userId)
                .map(user -> !user.isBanned() && !user.isDeleted())
                .orElse(false);
    }
}
