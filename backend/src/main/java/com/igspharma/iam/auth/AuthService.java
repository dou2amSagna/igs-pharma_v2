package com.igspharma.iam.auth;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.PasswordPolicy;
import com.igspharma.config.AppProperties;
import com.igspharma.device.DeviceRepository;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.RefreshToken;
import com.igspharma.iam.RefreshTokenRepository;
import com.igspharma.iam.RefreshTokenService;
import com.igspharma.iam.Role;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.iam.auth.AuthDtos.ApprovalResponse;
import com.igspharma.iam.auth.AuthDtos.MeResponse;
import com.igspharma.iam.auth.AuthDtos.SessionInfo;
import com.igspharma.iam.auth.AuthDtos.TenantInfo;
import com.igspharma.iam.auth.AuthDtos.TokenResponse;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Authentification des utilisateurs de pharmacie. Toutes les méthodes s'exécutent dans le
 * contexte RLS de la pharmacie concernée (positionné par le contrôleur).
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    public record LoginOutcome(TokenResponse response, String refreshToken) {
    }

    private final UserRepository users;
    private final PermissionResolver permissionResolver;
    private final RefreshTokenService refreshTokens;
    private final RefreshTokenRepository refreshTokenRepository;
    private final DeviceRepository devices;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService audit;
    private final AppProperties props;
    private final com.igspharma.notification.NotificationService notifications;
    private final com.igspharma.platform.tenant.TenantRepository tenants;
    private volatile String dummyHash;

    private String dummyHash() {
        if (dummyHash == null) {
            dummyHash = passwordEncoder.encode("igs-timing-protection");
        }
        return dummyHash;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public LoginOutcome login(Tenant tenant, AuthDtos.LoginRequest req, RefreshTokenService.Context ctx) {
        Instant now = Instant.now();
        User user = users.findByUsernameIgnoreCase(req.username().trim()).orElse(null);
        if (user == null) {
            // Calcul factice pour ne pas révéler l'existence du compte par le temps de réponse
            passwordEncoder.matches(req.password(), dummyHash());
            audit.record("AUTH_LOGIN_FAILED", "User", null, Map.of("username", req.username()));
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            throw new ApiException(ErrorCode.ACCOUNT_LOCKED, ErrorCode.ACCOUNT_LOCKED.defaultMessage(),
                    Map.of("lockedUntil", user.getLockedUntil()));
        }
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            user.setFailedAttempts(user.getFailedAttempts() + 1);
            if (user.getFailedAttempts() >= props.security().maxFailedAttempts()) {
                user.setLockedUntil(now.plus(props.security().lockDuration()));
                user.setFailedAttempts(0);
                audit.record("AUTH_ACCOUNT_LOCKED", "User", user.getId(), Map.of("username", user.getUsername()));
            }
            users.save(user);
            audit.record("AUTH_LOGIN_FAILED", "User", user.getId(), Map.of("username", user.getUsername()));
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        if (user.getStatus() != User.Status.ACTIVE) {
            throw new ApiException(ErrorCode.ACCOUNT_SUSPENDED);
        }
        if (user.isMustChangePassword() && user.getTempPasswordExpiresAt() != null
                && user.getTempPasswordExpiresAt().isBefore(now)) {
            throw new ApiException(ErrorCode.TEMP_PASSWORD_EXPIRED);
        }
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(now);
        users.save(user);

        PermissionResolver.Channel channel = req.channel() == null ? PermissionResolver.Channel.WEB : req.channel();
        UUID deviceId = req.deviceId() != null && devices.existsById(req.deviceId()) ? req.deviceId() : null;
        if (deviceId != null) {
            devices.findById(deviceId).ifPresent(d -> {
                d.setLastSeenAt(now);
                devices.save(d);
            });
        }
        RefreshTokenService.Issued rt = refreshTokens.create(RefreshToken.Realm.TENANT, tenant.getId(), user.getId(),
                null, props.jwt().refreshTokenTtl(),
                new RefreshTokenService.Context(channel.name(), deviceId, ctx.userAgent(), ctx.ip()));
        TokenResponse response = buildTokens(tenant, user, channel, rt.token().getFamilyId());
        audit.record("AUTH_LOGIN", "User", user.getId(), Map.of("channel", channel.name()));
        return new LoginOutcome(response, rt.rawToken());
    }

    /** Nouveau jeton d'accès après rotation du jeton de renouvellement (droits relus en base). */
    @Transactional
    public TokenResponse reissue(Tenant tenant, RefreshToken token) {
        User user = users.findById(token.getSubjectId())
                .orElseThrow(() -> new ApiException(ErrorCode.REFRESH_TOKEN_INVALID));
        if (user.getStatus() != User.Status.ACTIVE) {
            refreshTokens.revokeFamily(token.getFamilyId(), "USER_SUSPENDED");
            throw new ApiException(ErrorCode.ACCOUNT_SUSPENDED);
        }
        PermissionResolver.Channel channel = PermissionResolver.Channel.valueOf(token.getChannel());
        return buildTokens(tenant, user, channel, token.getFamilyId());
    }

    private TokenResponse buildTokens(Tenant tenant, User user, PermissionResolver.Channel channel, UUID sessionId) {
        Set<String> perms = user.isMustChangePassword() ? Set.of() : permissionResolver.effective(user, channel);
        List<String> roleCodes = user.getRoles().stream().map(Role::getCode).sorted().toList();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put(Claims.TENANT_ID, tenant.getId().toString());
        claims.put(Claims.TENANT_CODE, tenant.getCode());
        claims.put(Claims.PERMISSIONS, List.copyOf(perms));
        claims.put(Claims.ROLES, roleCodes);
        claims.put(Claims.CHANNEL, channel.name());
        claims.put(Claims.SESSION, sessionId.toString());
        claims.put(Claims.NAME, user.fullName());
        if (user.isMustChangePassword()) {
            claims.put("pwd_change", true);
        }
        JwtService.IssuedToken access = jwtService.issue(JwtService.AUD_APP, user.getId(), claims);
        MeResponse me = toMe(tenant, user, roleCodes, perms, channel);
        return new TokenResponse(access.value(), "Bearer", access.expiresAt(), sessionId, user.isMustChangePassword(), me);
    }

    public static MeResponse toMe(Tenant tenant, User user, List<String> roles, Set<String> perms,
                                  PermissionResolver.Channel channel) {
        String language = user.getLanguage() != null && tenant.isAllowUserLanguage()
                ? user.getLanguage() : tenant.getDefaultLanguage();
        return new MeResponse(user.getId(), user.getUsername(), user.getFirstName(), user.getLastName(), user.getEmail(),
                user.getPhone(), language, user.getTeam(), user.getAvatarMediaId(),
                new TenantInfo(tenant.getId(), tenant.getCode(), tenant.getName(), tenant.getCurrencyCode(),
                        tenant.getDefaultLanguage(), tenant.getTimezone()),
                roles, perms, channel, user.isMustChangePassword());
    }

    @Transactional
    public void changePassword(UUID userId, UUID currentSession, AuthDtos.ChangePasswordRequest req) {
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "Mot de passe actuel incorrect");
        }
        if (req.currentPassword().equals(req.newPassword())) {
            throw new ApiException(ErrorCode.WEAK_PASSWORD, "Le nouveau mot de passe doit être différent");
        }
        PasswordPolicy.check(req.newPassword());
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        user.setMustChangePassword(false);
        user.setTempPasswordExpiresAt(null);
        users.save(user);
        // Déconnecte les autres sessions de l'utilisateur
        for (RefreshToken t : refreshTokenRepository.findActiveSessions(RefreshToken.Realm.TENANT, userId, Instant.now())) {
            if (!t.getFamilyId().equals(currentSession)) {
                refreshTokens.revokeFamily(t.getFamilyId(), "PASSWORD_CHANGED");
            }
        }
        audit.record("AUTH_PASSWORD_CHANGED", "User", userId, Map.of());
        passwordChangedEmail(user);
    }

    /** Avis de sécurité : le mot de passe du compte vient d'être changé (sans jamais rappeler le mot de passe). */
    private void passwordChangedEmail(User user) {
        if (user.getEmail() == null || user.getEmail().isBlank() || TenantContext.tenantId() == null) {
            return;
        }
        Tenant t = tenants.findById(TenantContext.tenantId()).orElse(null);
        String pharmacy = t == null ? "IGS Pharma" : t.getName();
        String when = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm")
                .format(Instant.now().atZone(zone(t)));
        String base = props.publicUrl() == null ? "" : props.publicUrl().replaceAll("/$", "");
        notifications.queueEmail(TenantContext.tenantId(), "PASSWORD_CHANGED", user.getEmail(),
                "IGS Pharma - Votre mot de passe a été modifié",
                com.igspharma.notification.MailTemplates.card(pharmacy, "Mot de passe modifié")
                        .hello(user.getFirstName())
                        .para("Le mot de passe de votre compte IGS Pharma a été modifié le " + when + ".")
                        .row("Pharmacie", pharmacy)
                        .row("Identifiant", user.getUsername())
                        .para("Vos autres sessions ouvertes ont été déconnectées.")
                        .warn("Ce n'était pas vous ?", "Prévenez tout de suite le titulaire de la pharmacie : il peut "
                                + "réinitialiser votre mot de passe et suspendre le compte.")
                        .button("Se connecter", base.isBlank() ? null : base + "/login")
                        .html());
    }

    private static java.time.ZoneId zone(Tenant t) {
        try {
            return java.time.ZoneId.of(t == null || t.getTimezone() == null ? "Africa/Dakar" : t.getTimezone());
        } catch (Exception e) {
            return java.time.ZoneId.of("Africa/Dakar");
        }
    }

    @Transactional
    public void setPin(UUID userId, AuthDtos.SetPinRequest req) {
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "Mot de passe incorrect");
        }
        PasswordPolicy.checkPin(req.pin());
        user.setPinHash(passwordEncoder.encode(req.pin()));
        users.save(user);
        audit.record("AUTH_PIN_SET", "User", userId, Map.of());
    }

    /** Validation d'une action sensible par un responsable (identifiant + code PIN + droit requis). */
    @Transactional(noRollbackFor = ApiException.class)
    public ApprovalResponse approve(AuthDtos.ApprovalRequest req) {
        User approver = users.findByUsernameIgnoreCase(req.username().trim())
                .orElseThrow(() -> new ApiException(ErrorCode.PIN_INVALID));
        if (approver.getStatus() != User.Status.ACTIVE) {
            throw new ApiException(ErrorCode.PIN_INVALID);
        }
        if (approver.getPinHash() == null) {
            throw new ApiException(ErrorCode.PIN_NOT_SET);
        }
        if (!passwordEncoder.matches(req.pin(), approver.getPinHash())) {
            audit.record("AUTH_APPROVAL_FAILED", "User", approver.getId(), Map.of("permission", req.permission()));
            throw new ApiException(ErrorCode.PIN_INVALID);
        }
        if (!permissionResolver.effective(approver, PermissionResolver.Channel.WEB).contains(req.permission())) {
            throw new ApiException(ErrorCode.APPROVER_NOT_ALLOWED);
        }
        Map<String, Object> claims = Map.of("typ", "approval", "perm", req.permission(),
                Claims.TENANT_ID, TenantContext.requireTenantId().toString(),
                "requested_by", String.valueOf(TenantContext.actorId()));
        JwtService.IssuedToken token = jwtService.issue("igs-approval", approver.getId(), claims);
        audit.record("AUTH_APPROVAL_GRANTED", "User", approver.getId(),
                Map.of("permission", req.permission(), "requestedBy", String.valueOf(TenantContext.actorId())));
        return new ApprovalResponse(approver.getId(), approver.fullName(), req.permission(), token.value(), token.expiresAt());
    }

    @Transactional(readOnly = true)
    public MeResponse me(Tenant tenant, UUID userId, PermissionResolver.Channel channel) {
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        Set<String> perms = user.isMustChangePassword() ? Set.of() : permissionResolver.effective(user, channel);
        return toMe(tenant, user, user.getRoles().stream().map(Role::getCode).sorted().toList(), perms, channel);
    }

    @Transactional(readOnly = true)
    public List<SessionInfo> sessions(UUID userId, UUID currentSession) {
        return refreshTokenRepository.findActiveSessions(RefreshToken.Realm.TENANT, userId, Instant.now()).stream()
                .map(t -> new SessionInfo(t.getFamilyId(), t.getChannel(), t.getDeviceId(), t.getUserAgent(),
                        t.getIpAddress(), t.getCreatedAt(), t.getLastActivityAt(), t.getExpiresAt(),
                        t.getFamilyId().equals(currentSession)))
                .toList();
    }

    @Transactional
    public void revokeOwnSession(UUID userId, UUID familyId) {
        boolean owned = refreshTokenRepository.findActiveSessions(RefreshToken.Realm.TENANT, userId, Instant.now())
                .stream().anyMatch(t -> t.getFamilyId().equals(familyId));
        if (!owned) {
            throw ApiException.notFound("Session");
        }
        refreshTokens.revokeFamily(familyId, "USER_REVOKED");
        audit.record("AUTH_SESSION_REVOKED", "Session", familyId, Map.of());
    }
}
