package com.igspharma.iam.user;

import com.igspharma.iam.Role;
import com.igspharma.iam.User;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class UserDtos {

    private UserDtos() {
    }

    public record RoleSummary(UUID id, String code, String name) {
        public static RoleSummary of(Role r) {
            return new RoleSummary(r.getId(), r.getCode(), r.getName());
        }
    }

    public record RoleResponse(UUID id, String code, String name, String templateCode, boolean systemRole,
                               BigDecimal maxDiscountPct, Long maxCreditAmount, Long maxOfflineAmount,
                               Set<String> permissions) {
        public static RoleResponse of(Role r) {
            return new RoleResponse(r.getId(), r.getCode(), r.getName(), r.getTemplateCode(), r.isSystemRole(),
                    r.getMaxDiscountPct(), r.getMaxCreditAmount(), r.getMaxOfflineAmount(), Set.copyOf(r.getPermissions()));
        }
    }

    public record UserResponse(UUID id, String username, String firstName, String lastName, String email,
                               String phone, String whatsapp, String matricule, String jobTitle, String team,
                               String language, User.Status status, boolean mustChangePassword,
                               boolean pinDefined, Instant lastLoginAt, UUID avatarMediaId, List<RoleSummary> roles,
                               Instant createdAt) {
        public static UserResponse of(User u) {
            return new UserResponse(u.getId(), u.getUsername(), u.getFirstName(), u.getLastName(), u.getEmail(),
                    u.getPhone(), u.getWhatsapp(), u.getMatricule(), u.getJobTitle(), u.getTeam(), u.getLanguage(),
                    u.getStatus(), u.isMustChangePassword(), u.getPinHash() != null, u.getLastLoginAt(),
                    u.getAvatarMediaId(), u.getRoles().stream().map(RoleSummary::of).toList(), u.getCreatedAt());
        }
    }

    @Schema(description = "Création d'un utilisateur. Un mot de passe provisoire est généré et envoyé par email.")
    public record CreateUserRequest(
            @NotBlank @Size(min = 3, max = 60) @Pattern(regexp = "^[A-Za-z0-9._-]+$",
                    message = "lettres, chiffres, point, tiret ou souligné uniquement") String username,
            @NotBlank @Size(max = 80) String firstName,
            @NotBlank @Size(max = 80) String lastName,
            @Email @Size(max = 160) String email,
            @Size(max = 40) String phone,
            @Size(max = 40) String whatsapp,
            @Size(max = 40) String matricule,
            @Size(max = 80) String jobTitle,
            @Size(max = 20) String team,
            @Size(max = 5) String language,
            @NotEmpty Set<UUID> roleIds) {
    }

    public record UpdateUserRequest(
            @NotBlank @Size(max = 80) String firstName,
            @NotBlank @Size(max = 80) String lastName,
            @Email @Size(max = 160) String email,
            @Size(max = 40) String phone,
            @Size(max = 40) String whatsapp,
            @Size(max = 40) String matricule,
            @Size(max = 80) String jobTitle,
            @Size(max = 20) String team,
            @Size(max = 5) String language) {
    }

    public record AssignRolesRequest(@NotEmpty Set<UUID> roleIds) {
    }

    @Schema(description = "Le mot de passe provisoire n'est renvoyé que si l'utilisateur n'a pas d'email.")
    /** @param whatsappSent accès envoyés automatiquement par WhatsApp (modèle igs_acces_compte) */
    public record CreatedUserResponse(UserResponse user, String temporaryPassword, Instant temporaryPasswordExpiresAt,
                                      boolean emailSent, boolean whatsappSent) {
    }

    public record PermissionOverrideRequest(@NotBlank String permissionCode, @NotNull Boolean granted,
                                            Instant expiresAt) {
    }

    public record PermissionOverrideResponse(UUID id, String permissionCode, boolean granted, Instant expiresAt) {
    }
}
