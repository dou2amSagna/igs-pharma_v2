package com.igspharma.audit;

import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Audit (pharmacie)", description = "Journal d'audit de la pharmacie")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/audit")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('PERM_audit:read')")
public class AuditController {

    public record AuditResponse(Long id, String actorType, UUID actorId, String actorName, String action,
                                String entityType, String entityId, Map<String, Object> details, String ipAddress,
                                String requestId, Instant createdAt, String hash, UUID tenantId) {
        public static AuditResponse of(AuditEntry a) {
            return new AuditResponse(a.getId(), a.getActorType(), a.getActorId(), a.getActorName(), a.getAction(),
                    a.getEntityType(), a.getEntityId(), a.getDetails(), a.getIpAddress(), a.getRequestId(),
                    a.getCreatedAt(), a.getHash(), a.getTenantId());
        }
    }

    private final AuditEntryRepository repository;
    private final AuditService service;

    @Operation(summary = "Rechercher dans le journal d'audit")
    @GetMapping
    @Transactional(readOnly = true)
    public PageResponse<AuditResponse> search(@RequestParam(required = false) String action,
                                              @RequestParam(required = false) UUID actorId,
                                              @RequestParam(required = false) String entityType,
                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "50") int size) {
        return PageResponse.of(repository.search(TenantContext.requireTenantId(), action, actorId, entityType, from, to,
                PageRequest.of(page, Math.min(size, 200))), AuditResponse::of);
    }

    @Operation(summary = "Vérifier l'intégrité du journal (chaînage)")
    @GetMapping("/verify")
    public Map<String, Object> verify() {
        List<Long> broken = service.verify(TenantContext.requireTenantId());
        return Map.of("intact", broken.isEmpty(), "brokenEntries", broken);
    }
}
