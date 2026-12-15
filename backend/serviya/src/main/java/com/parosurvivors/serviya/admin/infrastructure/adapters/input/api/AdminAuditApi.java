package com.parosurvivors.serviya.admin.infrastructure.adapters.input.api;

import com.parosurvivors.serviya.shared.audit.AuditEventType;
import com.parosurvivors.serviya.shared.audit.SecurityAuditRecord;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;

/** Documentación OpenAPI de la consulta del audit log transversal (M28). Solo ADMIN. */
@Tag(name = "Administración - Auditoría", description = "Consulta del registro transversal de auditoría (solo ADMIN)")
@SecurityRequirement(name = "bearerAuth")
public interface AdminAuditApi {

    @Operation(summary = "Consultar registros de auditoría",
            description = "Lista paginada ordenada por fecha descendente, filtrable por tipo de evento, actor, sujeto y tipo de recurso.")
    @ApiResponse(responseCode = "200", description = "Página de eventos de auditoría")
    ResponseEntity<Page<SecurityAuditRecord>> searchAuditLogs(
            AuditEventType eventType, Long actorId, Long userId, String targetType, int page, int size);
}
