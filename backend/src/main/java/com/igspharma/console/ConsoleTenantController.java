package com.igspharma.console;

import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.device.Device;
import com.igspharma.device.DeviceService;
import com.igspharma.iam.User;
import com.igspharma.iam.user.RoleAdminService;
import com.igspharma.iam.user.UserDtos;
import com.igspharma.iam.user.UserManagementService;
import com.igspharma.platform.branding.BrandingService;
import com.igspharma.platform.currency.CurrencyService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Console : création, configuration et supervision des pharmacies. Les opérations sur les données
 * d'une pharmacie s'exécutent dans son contexte RLS ({@link TenantContext#asTenant}).
 */
@Tag(name = "Console - Pharmacies", description = "Création, configuration, abonnement, utilisateurs, profils et droits")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/tenants")
@RequiredArgsConstructor
public class ConsoleTenantController {

    private final TenantAdminService tenants;
    private final UserManagementService users;
    private final RoleAdminService roles;
    private final BrandingService branding;
    private final CurrencyService currencies;
    private final DeviceService devices;

    private <T> T inTenant(UUID tenantId, Supplier<T> action) {
        Tenant t = tenants.load(tenantId);
        return TenantContext.asTenant(t.getId(), t.getCode(), action);
    }

    // --------------------------------------------------------------- pharmacies

    @Operation(summary = "Rechercher les pharmacies")
    @GetMapping
    public PageResponse<TenantDtos.TenantResponse> search(@RequestParam(required = false) String q,
                                                          @RequestParam(required = false) Tenant.Status status,
                                                          @PageableDefault(size = 20, sort = "name") Pageable pageable) {
        return tenants.search(q, status, pageable);
    }

    @Operation(summary = "Créer une pharmacie (profils, coupures, identité et compte titulaire inclus)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TenantDtos.CreatedTenantResponse create(@Valid @RequestBody TenantDtos.CreateTenantRequest req) {
        return tenants.create(req);
    }

    @GetMapping("/{id}")
    public TenantDtos.TenantResponse get(@PathVariable UUID id) {
        return tenants.get(id);
    }

    @Operation(summary = "Modifier les informations et coordonnées")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/info")
    public TenantDtos.TenantResponse updateInfo(@PathVariable UUID id, @Valid @RequestBody TenantDtos.TenantInfoRequest req) {
        return tenants.updateInfo(id, req);
    }

    @Operation(summary = "Paramètres : langue par défaut, devise, fuseau, modules, limites, rayon de pointage")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/settings")
    public TenantDtos.TenantResponse updateSettings(@PathVariable UUID id, @Valid @RequestBody TenantDtos.SettingsRequest req) {
        return tenants.updateSettings(id, req);
    }

    @Operation(summary = "Ajuster l'abonnement (gestion manuelle)")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PutMapping("/{id}/subscription")
    public TenantDtos.TenantResponse updateSubscription(@PathVariable UUID id,
                                                        @Valid @RequestBody TenantDtos.SubscriptionRequest req) {
        return tenants.updateSubscription(id, req);
    }

    @Operation(summary = "Activer la pharmacie")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PostMapping("/{id}/activate")
    public TenantDtos.TenantResponse activate(@PathVariable UUID id) {
        return tenants.activate(id);
    }

    @Operation(summary = "Désactiver la pharmacie (coupe les sessions en cours)")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PostMapping("/{id}/deactivate")
    public TenantDtos.TenantResponse deactivate(@PathVariable UUID id, @Valid @RequestBody TenantDtos.StatusRequest req) {
        return tenants.deactivate(id, req.reason());
    }

    @Operation(summary = "Alerte : abonnements échus non mis à jour")
    @GetMapping("/alerts/expired-subscriptions")
    public List<TenantDtos.SubscriptionAlert> expired() {
        return tenants.expiredSubscriptions();
    }

    @Operation(summary = "Abonnements arrivant à échéance")
    @GetMapping("/alerts/expiring-subscriptions")
    public List<TenantDtos.SubscriptionAlert> expiring(@RequestParam(defaultValue = "15") int days) {
        return tenants.expiringSubscriptions(days);
    }

    // ------------------------------------------------------- identité / devises

    @GetMapping("/{id}/branding")
    public BrandingService.BrandingResponse getBranding(@PathVariable UUID id) {
        return inTenant(id, branding::get);
    }

    @Operation(summary = "Couleurs et mentions légales")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/branding")
    public BrandingService.BrandingResponse updateBranding(@PathVariable UUID id,
                                                           @Valid @RequestBody BrandingService.ConsoleBrandingRequest req) {
        return inTenant(id, () -> branding.updateByConsole(req));
    }

    @Operation(summary = "Téléverser le logo (couleur ou monochrome pour l'imprimante thermique)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping(value = "/{id}/branding/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BrandingService.BrandingResponse uploadLogo(@PathVariable UUID id, @RequestPart("file") MultipartFile file,
                                                       @RequestParam(defaultValue = "false") boolean monochrome) {
        return inTenant(id, () -> branding.setLogo(file, monochrome));
    }

    @Operation(summary = "Coupures de la devise et leur activation pour cette pharmacie")
    @GetMapping("/{id}/denominations")
    public List<CurrencyService.TenantDenominationResponse> denominations(@PathVariable UUID id) {
        return inTenant(id, currencies::tenantDenominations);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/denominations")
    public List<CurrencyService.TenantDenominationResponse> updateDenominations(
            @PathVariable UUID id, @Valid @RequestBody List<CurrencyService.TenantDenominationSetting> settings) {
        return inTenant(id, () -> currencies.updateTenantDenominations(settings));
    }

    // --------------------------------------------------- utilisateurs et droits

    @GetMapping("/{id}/users")
    public PageResponse<UserDtos.UserResponse> users(@PathVariable UUID id, @RequestParam(required = false) String q,
                                                     @RequestParam(required = false) User.Status status,
                                                     @PageableDefault(size = 20, sort = "lastName") Pageable pageable) {
        return inTenant(id, () -> users.search(q, status, pageable));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserDtos.CreatedUserResponse createUser(@PathVariable UUID id, @Valid @RequestBody UserDtos.CreateUserRequest req) {
        return inTenant(id, () -> users.create(req));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/users/{userId}")
    public UserDtos.UserResponse updateUser(@PathVariable UUID id, @PathVariable UUID userId,
                                            @Valid @RequestBody UserDtos.UpdateUserRequest req) {
        return inTenant(id, () -> users.update(userId, req));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/users/{userId}/roles")
    public UserDtos.UserResponse assignRoles(@PathVariable UUID id, @PathVariable UUID userId,
                                             @Valid @RequestBody UserDtos.AssignRolesRequest req) {
        return inTenant(id, () -> users.assignRoles(userId, req.roleIds()));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/users/{userId}/reset-password")
    public UserDtos.CreatedUserResponse resetPassword(@PathVariable UUID id, @PathVariable UUID userId) {
        return inTenant(id, () -> users.resetPassword(userId));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/users/{userId}/suspend")
    public UserDtos.UserResponse suspendUser(@PathVariable UUID id, @PathVariable UUID userId) {
        return inTenant(id, () -> users.setStatus(userId, User.Status.SUSPENDED));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/users/{userId}/activate")
    public UserDtos.UserResponse activateUser(@PathVariable UUID id, @PathVariable UUID userId) {
        return inTenant(id, () -> users.setStatus(userId, User.Status.ACTIVE));
    }

    @Operation(summary = "Droits individuels d'un utilisateur (accordés / retirés)")
    @GetMapping("/{id}/users/{userId}/permission-overrides")
    public List<UserDtos.PermissionOverrideResponse> overrides(@PathVariable UUID id, @PathVariable UUID userId) {
        return inTenant(id, () -> users.listOverrides(userId));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/users/{userId}/permission-overrides")
    public UserDtos.PermissionOverrideResponse setOverride(@PathVariable UUID id, @PathVariable UUID userId,
                                                           @Valid @RequestBody UserDtos.PermissionOverrideRequest req) {
        return inTenant(id, () -> users.setOverride(userId, req));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @DeleteMapping("/{id}/users/{userId}/permission-overrides/{overrideId}")
    public ResponseEntity<Void> removeOverride(@PathVariable UUID id, @PathVariable UUID userId,
                                               @PathVariable UUID overrideId) {
        inTenant(id, () -> {
            users.removeOverride(userId, overrideId);
            return null;
        });
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Profils de la pharmacie et leurs droits")
    @GetMapping("/{id}/roles")
    public List<UserDtos.RoleResponse> roles(@PathVariable UUID id) {
        return inTenant(id, roles::list);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/roles")
    @ResponseStatus(HttpStatus.CREATED)
    public UserDtos.RoleResponse createRole(@PathVariable UUID id, @Valid @RequestBody RoleAdminService.CreateRoleRequest req) {
        return inTenant(id, () -> roles.create(req));
    }

    @Operation(summary = "Définir les droits d'un profil (console uniquement)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/roles/{roleId}/permissions")
    public UserDtos.RoleResponse setRolePermissions(@PathVariable UUID id, @PathVariable UUID roleId,
                                                    @RequestBody Set<String> permissions) {
        return inTenant(id, () -> roles.updatePermissions(roleId, permissions));
    }

    @Operation(summary = "Plafonds du profil (remise, crédit, ventes hors ligne)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/roles/{roleId}/limits")
    public UserDtos.RoleResponse setRoleLimits(@PathVariable UUID id, @PathVariable UUID roleId,
                                               @RequestBody RoleAdminService.RoleLimitsRequest req) {
        return inTenant(id, () -> roles.updateLimits(roleId, req));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @DeleteMapping("/{id}/roles/{roleId}")
    public ResponseEntity<Void> deleteRole(@PathVariable UUID id, @PathVariable UUID roleId) {
        inTenant(id, () -> {
            roles.delete(roleId);
            return null;
        });
        return ResponseEntity.noContent().build();
    }

    // ----------------------------------------------------------------- appareils

    @GetMapping("/{id}/devices")
    public List<DeviceService.DeviceResponse> devices(@PathVariable UUID id) {
        return inTenant(id, devices::list);
    }

    @Operation(summary = "Générer un QR d'enregistrement d'appareil pour la pharmacie")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/devices/enrollments")
    @ResponseStatus(HttpStatus.CREATED)
    public DeviceService.EnrollmentResponse enrollment(@PathVariable UUID id,
                                                       @RequestParam(required = false) Device.Kind kind) {
        return inTenant(id, () -> devices.createEnrollment(kind));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/{id}/devices/{deviceId}/reference")
    public DeviceService.DeviceResponse setReference(@PathVariable UUID id, @PathVariable UUID deviceId,
                                                     @Valid @RequestBody DeviceService.ReferenceLocationRequest req) {
        return inTenant(id, () -> devices.setReference(deviceId, req));
    }
}
