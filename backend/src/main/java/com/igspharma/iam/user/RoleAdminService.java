package com.igspharma.iam.user;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.iam.PermissionRepository;
import com.igspharma.iam.Role;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.RoleTemplate;
import com.igspharma.iam.RoleTemplateRepository;
import com.igspharma.iam.UserRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Profils et droits d'une pharmacie : opérations réservées à la console (équipe backoffice),
 * exécutées dans le contexte RLS de la pharmacie ciblée.
 */
@Service
@RequiredArgsConstructor
public class RoleAdminService {

    @Schema(description = "Création d'un profil spécifique à une pharmacie")
    public record CreateRoleRequest(@NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Z0-9_]+$") String code,
                                    @NotBlank @Size(max = 100) String name, String templateCode,
                                    Set<String> permissions) {
    }

    public record RoleLimitsRequest(BigDecimal maxDiscountPct, Long maxCreditAmount, Long maxOfflineAmount) {
    }

    private final RoleRepository roles;
    private final RoleTemplateRepository templates;
    private final PermissionRepository permissions;
    private final UserRepository users;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<UserDtos.RoleResponse> list() {
        return roles.findAllByOrderByName().stream().map(UserDtos.RoleResponse::of).toList();
    }

    /** Copie des modèles de profils dans une nouvelle pharmacie. */
    @Transactional
    public void copyTemplates() {
        for (RoleTemplate t : templates.findAllByOrderBySortOrder()) {
            if (roles.existsByCode(t.getCode())) {
                continue;
            }
            Role r = new Role();
            r.setCode(t.getCode());
            r.setName(t.getName());
            r.setTemplateCode(t.getCode());
            r.setSystemRole(true);
            r.setPermissions(new HashSet<>(t.getPermissions()));
            if ("CAISSIER".equals(t.getCode()) || "ASSISTANT".equals(t.getCode())) {
                r.setMaxDiscountPct(new BigDecimal("10"));
            }
            roles.save(r);
        }
    }

    @Transactional
    public UserDtos.RoleResponse create(CreateRoleRequest req) {
        if (roles.existsByCode(req.code())) {
            throw new ApiException(ErrorCode.CONFLICT, "Code de profil déjà utilisé");
        }
        Set<String> perms = new HashSet<>();
        if (req.templateCode() != null) {
            perms.addAll(templates.findById(req.templateCode())
                    .orElseThrow(() -> ApiException.notFound("Modèle de profil")).getPermissions());
        }
        if (req.permissions() != null) {
            perms.addAll(validate(req.permissions()));
        }
        Role r = new Role();
        r.setCode(req.code());
        r.setName(req.name());
        r.setTemplateCode(req.templateCode());
        r.setPermissions(perms);
        roles.save(r);
        audit.record("ROLE_CREATED", "Role", r.getId(), Map.of("code", r.getCode(), "permissions", perms));
        return UserDtos.RoleResponse.of(r);
    }

    @Transactional
    public UserDtos.RoleResponse updatePermissions(UUID roleId, Set<String> newPermissions) {
        Role r = roles.findById(roleId).orElseThrow(() -> new ApiException(ErrorCode.ROLE_NOT_FOUND));
        Set<String> before = Set.copyOf(r.getPermissions());
        r.getPermissions().clear();
        r.getPermissions().addAll(validate(newPermissions));
        roles.save(r);
        audit.record("ROLE_PERMISSIONS_CHANGED", "Role", r.getId(), Map.of("code", r.getCode(),
                "before", before, "after", r.getPermissions()));
        return UserDtos.RoleResponse.of(r);
    }

    @Transactional
    public UserDtos.RoleResponse updateLimits(UUID roleId, RoleLimitsRequest req) {
        Role r = roles.findById(roleId).orElseThrow(() -> new ApiException(ErrorCode.ROLE_NOT_FOUND));
        r.setMaxDiscountPct(req.maxDiscountPct());
        r.setMaxCreditAmount(req.maxCreditAmount());
        r.setMaxOfflineAmount(req.maxOfflineAmount());
        roles.save(r);
        audit.record("ROLE_LIMITS_CHANGED", "Role", r.getId(), Map.of("code", r.getCode()));
        return UserDtos.RoleResponse.of(r);
    }

    @Transactional
    public void delete(UUID roleId) {
        Role r = roles.findById(roleId).orElseThrow(() -> new ApiException(ErrorCode.ROLE_NOT_FOUND));
        if (r.isSystemRole()) {
            throw new ApiException(ErrorCode.CONFLICT, "Un profil système ne peut pas être supprimé");
        }
        boolean used = users.findAll().stream().anyMatch(u -> u.getRoles().contains(r));
        if (used) {
            throw new ApiException(ErrorCode.CONFLICT, "Profil encore affecté à des utilisateurs");
        }
        roles.delete(r);
        audit.record("ROLE_DELETED", "Role", roleId, Map.of("code", r.getCode()));
    }

    private Set<String> validate(Set<String> codes) {
        for (String c : codes) {
            if (!permissions.existsById(c)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Droit inconnu : " + c);
            }
        }
        return codes;
    }
}
