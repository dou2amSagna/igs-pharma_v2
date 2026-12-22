package com.igspharma.console;

import com.igspharma.audit.AuditController;
import com.igspharma.audit.AuditEntryRepository;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.Permission;
import com.igspharma.iam.PermissionRepository;
import com.igspharma.iam.RefreshTokenRepository;
import com.igspharma.iam.RoleTemplate;
import com.igspharma.iam.RoleTemplateRepository;
import com.igspharma.platform.currency.CurrencyService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.platform.user.ConsoleDefaultCodes;
import com.igspharma.platform.user.PlatformAuthService;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Tag(name = "Console - Plateforme", description = "Tableau de bord, audit, devises, droits, modèles de profils, équipe")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1")
@RequiredArgsConstructor
public class ConsolePlatformController {

    public record DashboardResponse(Map<String, Long> tenantsByStatus, long totalUsers, long activeSessions,
                                    List<TenantDtos.SubscriptionAlert> expiredSubscriptions,
                                    List<TenantDtos.SubscriptionAlert> expiringSubscriptions,
                                    List<AuditController.AuditResponse> recentActivity,
                                    Map<String, Long> syncConflictsByTenant) {
    }

    public record RoleTemplateResponse(String code, String name, String description, Set<String> permissions) {
        static RoleTemplateResponse of(RoleTemplate t) {
            return new RoleTemplateResponse(t.getCode(), t.getName(), t.getDescription(), Set.copyOf(t.getPermissions()));
        }
    }

    private final TenantRepository tenants;
    private final TenantAdminService tenantAdmin;
    private final RefreshTokenRepository refreshTokens;
    private final AuditEntryRepository auditEntries;
    private final AuditService auditService;
    private final PermissionRepository permissions;
    private final RoleTemplateRepository templates;
    private final CurrencyService currencies;
    private final PlatformAuthService platformUsers;
    private final JdbcTemplate jdbc;

    // ----------------------------------------------------------- tableau de bord

    /** Supervision : opérations hors ligne en conflit, par pharmacie. */
    private Map<String, Long> syncConflicts() {
        Map<String, Long> out = new LinkedHashMap<>();
        TenantContext.asPlatform(() -> {
            jdbc.query("""
                select t.code, count(*) from sync_operations o join tenants t on t.id = o.tenant_id
                where o.status = 'CONFLICT' group by t.code order by count(*) desc
                """, rs -> {
                out.put(rs.getString(1), rs.getLong(2));
            });
            return null;
        });
        return out;
    }

    @Operation(summary = "Vue globale : pharmacies, utilisateurs, sessions, abonnements, activité récente")
    @GetMapping("/dashboard")
    public DashboardResponse dashboard() {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (Tenant.Status s : Tenant.Status.values()) {
            byStatus.put(s.name(), tenants.countByStatus(s));
        }
        Long totalUsers = TenantContext.asPlatform(() -> jdbc.queryForObject("select count(*) from users", Long.class));
        List<AuditController.AuditResponse> recent = TenantContext.asPlatform(() -> recentAudit());
        return new DashboardResponse(byStatus, totalUsers == null ? 0 : totalUsers,
                refreshTokens.countActiveTenantSessions(Instant.now()), tenantAdmin.expiredSubscriptions(),
                tenantAdmin.expiringSubscriptions(15), recent, syncConflicts());
    }

    @Transactional(readOnly = true)
    List<AuditController.AuditResponse> recentAudit() {
        return auditEntries.search(null, null, null, null, null, null, PageRequest.of(0, 20))
                .map(AuditController.AuditResponse::of).getContent();
    }

    // ------------------------------------------------------------------- audit

    @Operation(summary = "Audit et traçabilité de toutes les activités (filtrable par pharmacie)")
    @GetMapping("/audit")
    public PageResponse<AuditController.AuditResponse> audit(
            @RequestParam(required = false) UUID tenantId, @RequestParam(required = false) String action,
            @RequestParam(required = false) UUID actorId, @RequestParam(required = false) String entityType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return TenantContext.asPlatform(() -> PageResponse.of(auditEntries.search(tenantId, action, actorId, entityType,
                from, to, PageRequest.of(page, Math.min(size, 200))), AuditController.AuditResponse::of));
    }

    @Operation(summary = "Vérifier l'intégrité du journal d'une pharmacie (ou de la plateforme si absent)")
    @GetMapping("/audit/verify")
    public Map<String, Object> verify(@RequestParam(required = false) UUID tenantId) {
        List<Long> broken = auditService.verify(tenantId);
        return Map.of("intact", broken.isEmpty(), "brokenEntries", broken);
    }

    // ------------------------------------------------- droits et modèles de profils

    @Operation(summary = "Catalogue des droits")
    @GetMapping("/permissions")
    public List<Permission> permissions() {
        return permissions.findAllByOrderBySortOrder();
    }

    @Operation(summary = "Modèles de profils (copiés dans chaque nouvelle pharmacie)")
    @GetMapping("/role-templates")
    @Transactional(readOnly = true)
    public List<RoleTemplateResponse> templates() {
        return templates.findAllByOrderBySortOrder().stream().map(RoleTemplateResponse::of).toList();
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/role-templates/{code}/permissions")
    @Transactional
    public RoleTemplateResponse updateTemplate(@PathVariable String code, @RequestBody Set<String> perms) {
        RoleTemplate t = templates.findById(code).orElseThrow(() -> com.igspharma.common.api.ApiException.notFound("Modèle"));
        for (String p : perms) {
            if (!permissions.existsById(p)) {
                throw new com.igspharma.common.api.ApiException(com.igspharma.common.api.ErrorCode.VALIDATION_FAILED,
                        "Droit inconnu : " + p);
            }
        }
        t.getPermissions().clear();
        t.getPermissions().addAll(perms);
        templates.save(t);
        auditService.record(null, "ROLE_TEMPLATE_UPDATED", "RoleTemplate", code, Map.of("permissions", perms));
        return RoleTemplateResponse.of(t);
    }

    // ------------------------------------------------------------------- devises

    @Operation(summary = "Devises et coupures (billets / pièces)")
    @GetMapping("/currencies")
    public List<CurrencyService.CurrencyResponse> currencies() {
        return currencies.list();
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/currencies")
    @ResponseStatus(HttpStatus.CREATED)
    public CurrencyService.CurrencyResponse createCurrency(@Valid @RequestBody CurrencyService.CurrencyRequest req) {
        return currencies.create(req);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/currencies/{code}/denominations")
    @ResponseStatus(HttpStatus.CREATED)
    public CurrencyService.DenominationResponse addDenomination(@PathVariable String code,
                                                                @Valid @RequestBody CurrencyService.DenominationRequest req) {
        return currencies.addDenomination(code, req);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/denominations/{id}")
    public CurrencyService.DenominationResponse updateDenomination(@PathVariable UUID id,
                                                                   @Valid @RequestBody CurrencyService.DenominationRequest req) {
        return currencies.updateDenomination(id, req);
    }

    // ------------------------------------------------------- équipe backoffice

    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @GetMapping("/platform-users")
    public List<PlatformAuthService.PlatformMe> platformUsers() {
        return platformUsers.list();
    }

    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @PostMapping("/platform-users")
    @ResponseStatus(HttpStatus.CREATED)
    public PlatformAuthService.PlatformMe createPlatformUser(@Valid @RequestBody PlatformAuthService.CreatePlatformUserRequest req) {
        return platformUsers.create(req);
    }

    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @PostMapping("/platform-users/{id}/deactivate")
    public PlatformAuthService.PlatformMe deactivatePlatformUser(@PathVariable UUID id) {
        return platformUsers.setActive(id, false);
    }

    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @PostMapping("/platform-users/{id}/activate")
    public PlatformAuthService.PlatformMe activatePlatformUser(@PathVariable UUID id) {
        return platformUsers.setActive(id, true);
    }

    /** Téléphone perdu : le membre de l'équipe réenrôle son Authenticator à la prochaine connexion. */
    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @PostMapping("/platform-users/{id}/totp/reset")
    public PlatformAuthService.PlatformMe resetPlatformUserTotp(@PathVariable UUID id) {
        return platformUsers.resetTotp(id, CurrentUser.id());
    }

    /** Les 4 codes par défaut, valables pour tous les comptes de la console. */
    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @PostMapping("/platform-users/default-codes/view")
    public ConsoleDefaultCodes.View defaultCodes() {
        return platformUsers.defaultCodes(CurrentUser.id());
    }

    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @PostMapping("/platform-users/default-codes/renew")
    public ConsoleDefaultCodes.View renewDefaultCodes() {
        return platformUsers.regenerateDefaultCodes(CurrentUser.id(), CurrentUser.name());
    }
}
