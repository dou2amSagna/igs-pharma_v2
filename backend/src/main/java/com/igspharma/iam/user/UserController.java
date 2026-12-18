package com.igspharma.iam.user;

import com.igspharma.common.api.PageResponse;
import com.igspharma.iam.Permission;
import com.igspharma.iam.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Équipe de la pharmacie. Le titulaire (ou un délégué users:manage, dans la limite de ses droits) crée les comptes, affecte
 * chaque personne à un profil, change son profil, lui accorde ou retire des droits individuels, la suspend ou réinitialise
 * son mot de passe. L'équipe IGS peut aussi créer des comptes depuis la console.
 * Les droits changés s'appliquent à la prochaine connexion ou au prochain renouvellement de session (quelques minutes).
 */
@Tag(name = "Utilisateurs (pharmacie)", description = "Le titulaire crée les comptes de son équipe, les affecte aux profils et ajuste les droits de chacun")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('PERM_users:manage')")
public class UserController {

    private final UserManagementService service;
    private final RoleAdminService roles;

    @Operation(summary = "Rechercher les utilisateurs")
    @GetMapping("/users")
    public PageResponse<UserDtos.UserResponse> search(@RequestParam(required = false) String q,
                                                      @RequestParam(required = false) User.Status status,
                                                      @PageableDefault(size = 20, sort = "lastName") Pageable pageable) {
        return service.search(q, status, pageable);
    }

    @GetMapping("/users/{id}")
    public UserDtos.UserResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @Operation(summary = "Créer un compte (mot de passe provisoire rendu à l'auteur et envoyé par e-mail)")
    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserDtos.CreatedUserResponse create(@Valid @RequestBody UserDtos.CreateUserRequest req) {
        return service.create(req);
    }

    @PutMapping("/users/{id}")
    public UserDtos.UserResponse update(@PathVariable UUID id, @Valid @RequestBody UserDtos.UpdateUserRequest req) {
        return service.update(id, req);
    }

    @Operation(summary = "Affecter l'utilisateur à des profils existants")
    @PutMapping("/users/{id}/roles")
    public UserDtos.UserResponse assignRoles(@PathVariable UUID id, @Valid @RequestBody UserDtos.AssignRolesRequest req) {
        return service.assignRoles(id, req.roleIds());
    }

    @Operation(summary = "Réinitialiser le mot de passe (nouveau mot de passe provisoire)")
    @PostMapping("/users/{id}/reset-password")
    public UserDtos.CreatedUserResponse resetPassword(@PathVariable UUID id) {
        return service.resetPassword(id);
    }

    @PostMapping("/users/{id}/suspend")
    public UserDtos.UserResponse suspend(@PathVariable UUID id) {
        return service.setStatus(id, User.Status.SUSPENDED);
    }

    @PostMapping("/users/{id}/activate")
    public UserDtos.UserResponse activate(@PathVariable UUID id) {
        return service.setStatus(id, User.Status.ACTIVE);
    }

    @Operation(summary = "Catalogue des droits (libellés de l'écran Équipe et droits)")
    @GetMapping("/permissions")
    public List<Permission> permissions() {
        return service.permissionCatalog();
    }

    @Operation(summary = "Droits individuels d'un utilisateur (accordés / retirés par rapport à son profil)")
    @GetMapping("/users/{id}/permission-overrides")
    public List<UserDtos.PermissionOverrideResponse> overrides(@PathVariable UUID id) {
        return service.listOverrides(id);
    }

    @Operation(summary = "Accorder ou retirer un droit à un utilisateur")
    @PostMapping("/users/{id}/permission-overrides")
    public UserDtos.PermissionOverrideResponse setOverride(@PathVariable UUID id,
                                                           @Valid @RequestBody UserDtos.PermissionOverrideRequest req) {
        return service.setOverride(id, req);
    }

    @Operation(summary = "Revenir au droit du profil")
    @DeleteMapping("/users/{id}/permission-overrides/{overrideId}")
    public ResponseEntity<Void> removeOverride(@PathVariable UUID id, @PathVariable UUID overrideId) {
        service.removeOverride(id, overrideId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Profils disponibles (leurs droits sont réglés par l'équipe IGS dans la console)")
    @GetMapping("/roles")
    public List<UserDtos.RoleResponse> roles() {
        return roles.list();
    }
}
