package com.igspharma.iam.auth;

import com.igspharma.iam.PermissionResolver;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Contrats d'échange de l'authentification (application pharmacie). */
public final class AuthDtos {

    private AuthDtos() {
    }

    @Schema(description = "Connexion : code pharmacie + identifiant + mot de passe")
    public record LoginRequest(
            @NotBlank @Size(max = 30) @Schema(example = "PH-DEMO") String tenantCode,
            @NotBlank @Size(max = 60) @Schema(example = "titulaire") String username,
            @NotBlank @Size(max = 128) @Schema(example = "demo1234") String password,
            @Schema(description = "WEB (défaut) ou MOBILE (PWA : droits restreints)") PermissionResolver.Channel channel,
            @Schema(description = "Identifiant de l'appareil enregistré, si connu") UUID deviceId) {
    }

    public record TenantInfo(UUID id, String code, String name, String currencyCode, String defaultLanguage,
                             String timezone) {
    }

    public record MeResponse(UUID id, String username, String firstName, String lastName, String email,
                             String phone, String language, String team, UUID avatarMediaId, TenantInfo tenant,
                             List<String> roles, Set<String> permissions, PermissionResolver.Channel channel,
                             boolean mustChangePassword) {
    }

    @Schema(description = "Jeton d'accès (15 min). Le jeton de renouvellement est posé dans un cookie HttpOnly.")
    public record TokenResponse(String accessToken, String tokenType, Instant expiresAt, UUID sessionId,
                                boolean mustChangePassword, MeResponse user) {
    }

    public record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank @Size(min = 8, max = 128) String newPassword) {
    }

    public record SetPinRequest(@NotBlank String currentPassword, @NotBlank @Size(min = 4, max = 6) String pin) {
    }

    @Schema(description = "Validation par un responsable (code PIN) pour une action sensible")
    public record ApprovalRequest(@NotBlank String username, @NotBlank String pin,
                                  @NotBlank @Schema(example = "pos:void") String permission) {
    }

    public record ApprovalResponse(UUID approverId, String approverName, String permission, String approvalToken,
                                   Instant expiresAt) {
    }

    public record PingResponse(Instant serverTime, Instant accessTokenExpiresAt, UUID sessionId) {
    }

    public record SessionInfo(UUID sessionId, String channel, UUID deviceId, String userAgent, String ipAddress,
                              Instant startedAt, Instant lastActivityAt, Instant expiresAt, boolean current) {
    }
}
