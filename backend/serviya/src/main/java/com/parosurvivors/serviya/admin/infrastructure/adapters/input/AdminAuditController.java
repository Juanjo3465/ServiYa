package com.parosurvivors.serviya.admin.infrastructure.adapters.input;

import com.parosurvivors.serviya.admin.infrastructure.adapters.input.api.AdminAuditApi;
import com.parosurvivors.serviya.shared.audit.AuditEventType;
import com.parosurvivors.serviya.shared.audit.SecurityAuditQueryPort;
import com.parosurvivors.serviya.shared.audit.SecurityAuditRecord;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Adaptador REST para consulta del audit log transversal (M28). Protegido por {@code /api/v1/admin/**} (ADMIN). */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@RequiredArgsConstructor
public class AdminAuditController implements AdminAuditApi {

    private static final int MAX_PAGE_SIZE = 100;

    private final SecurityAuditQueryPort auditQueryPort;

    @Override
    @GetMapping
    public ResponseEntity<Page<SecurityAuditRecord>> searchAuditLogs(
            @Parameter(description = "Tipo de evento") @RequestParam(required = false) AuditEventType eventType,
            @Parameter(description = "ID del actor (p. ej. admin)") @RequestParam(required = false) Long actorId,
            @Parameter(description = "ID del usuario sujeto") @RequestParam(required = false) Long userId,
            @Parameter(description = "Tipo de recurso objetivo (USER, SERVICE, REPORT, REQUEST)")
            @RequestParam(required = false) String targetType,
            @Parameter(description = "Página (0-based)") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Tamaño de página (max 100)") @RequestParam(defaultValue = "20") int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        String normalizedTarget = (targetType == null || targetType.isBlank()) ? null : targetType.strip().toUpperCase();
        return ResponseEntity.ok(auditQueryPort.search(
                eventType, actorId, userId, normalizedTarget, PageRequest.of(safePage, safeSize)));
    }
}
