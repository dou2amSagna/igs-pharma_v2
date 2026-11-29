package com.igspharma.iam.auth;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.web.RequestTracingFilter;
import com.igspharma.config.AppProperties;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.RefreshToken;
import com.igspharma.iam.RefreshTokenService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.AuthCookies;
import com.igspharma.security.Claims;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Tag(name = "Authentification", description = "Connexion, renouvellement, keepalive, mot de passe, PIN, sessions")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenService refreshTokens;
    private final TenantRepository tenants;
    private final AuthCookies cookies;
    private final AppProperties props;

    @Operation(summary = "Connexion (code pharmacie + identifiant + mot de passe)")
    @PostMapping("/login")
    public AuthDtos.TokenResponse login(@Valid @RequestBody AuthDtos.LoginRequest req, HttpServletRequest request,
                                        HttpServletResponse response) {
        Tenant tenant = tenants.findByCodeIgnoreCase(req.tenantCode().trim())
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_CREDENTIALS));
        if (!tenant.isOperational()) {
            throw new ApiException(ErrorCode.TENANT_INACTIVE);
        }
        AuthService.LoginOutcome outcome = TenantContext.asTenant(tenant.getId(), tenant.getCode(),
                () -> authService.login(tenant, req, context(request)));
        cookies.set(response, AuthCookies.APP_COOKIE, AuthCookies.APP_PATH, outcome.refreshToken(),
                props.jwt().refreshTokenTtl());
        return outcome.response();
    }

    @Operation(summary = "Renouvellement silencieux du jeton d'accès (cookie HttpOnly, rotation)")
    @PostMapping("/refresh")
    public AuthDtos.TokenResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        String raw = AuthCookies.read(request, AuthCookies.APP_COOKIE);
        RefreshTokenService.Issued issued;
        try {
            issued = refreshTokens.rotate(raw, RefreshToken.Realm.TENANT, props.jwt().refreshTokenTtl(),
                    props.security().idleTimeout(), context(request));
        } catch (ApiException e) {
            cookies.clear(response, AuthCookies.APP_COOKIE, AuthCookies.APP_PATH);
            throw e;
        }
        RefreshToken token = issued.token();
        Tenant tenant = tenants.findById(token.getTenantId())
                .orElseThrow(() -> new ApiException(ErrorCode.REFRESH_TOKEN_INVALID));
        if (!tenant.isOperational()) {
            refreshTokens.revokeFamily(token.getFamilyId(), "TENANT_INACTIVE");
            cookies.clear(response, AuthCookies.APP_COOKIE, AuthCookies.APP_PATH);
            throw new ApiException(ErrorCode.TENANT_INACTIVE);
        }
        TenantContext.State state = new TenantContext.State(tenant.getId(), tenant.getCode(), false,
                TenantContext.ActorType.USER, token.getSubjectId(), null);
        AuthDtos.TokenResponse body = TenantContext.call(state, () -> authService.reissue(tenant, token));
        cookies.set(response, AuthCookies.APP_COOKIE, AuthCookies.APP_PATH, issued.rawToken(),
                props.jwt().refreshTokenTtl());
        return body;
    }

    @Operation(summary = "Déconnexion (révoque la session et efface le cookie)")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        refreshTokens.revokeByRaw(AuthCookies.read(request, AuthCookies.APP_COOKIE), "LOGOUT");
        cookies.clear(response, AuthCookies.APP_COOKIE, AuthCookies.APP_PATH);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Keepalive : maintient la session active et sert de test de connexion",
            security = @SecurityRequirement(name = "bearer"))
    @GetMapping("/ping")
    public AuthDtos.PingResponse ping() {
        UUID sid = CurrentUser.sessionId();
        refreshTokens.touch(sid);
        return new AuthDtos.PingResponse(Instant.now(), CurrentUser.jwt().getExpiresAt(), sid);
    }

    @Operation(summary = "Profil de l'utilisateur connecté et droits effectifs", security = @SecurityRequirement(name = "bearer"))
    @GetMapping("/me")
    public AuthDtos.MeResponse me() {
        Tenant tenant = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        PermissionResolver.Channel channel = PermissionResolver.Channel.valueOf(
                CurrentUser.jwt().getClaimAsString(Claims.CHANNEL));
        return authService.me(tenant, CurrentUser.id(), channel);
    }

    @Operation(summary = "Changer son mot de passe (obligatoire à la première connexion)",
            security = @SecurityRequirement(name = "bearer"))
    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody AuthDtos.ChangePasswordRequest req) {
        authService.changePassword(CurrentUser.id(), CurrentUser.sessionId(), req);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Définir son code PIN (changement rapide d'utilisateur, validations)",
            security = @SecurityRequirement(name = "bearer"))
    @PutMapping("/pin")
    public ResponseEntity<Void> setPin(@Valid @RequestBody AuthDtos.SetPinRequest req) {
        authService.setPin(CurrentUser.id(), req);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Obtenir la validation d'un responsable (PIN) pour une action sensible",
            security = @SecurityRequirement(name = "bearer"))
    @PostMapping("/approvals")
    public AuthDtos.ApprovalResponse approve(@Valid @RequestBody AuthDtos.ApprovalRequest req) {
        return authService.approve(req);
    }

    @Operation(summary = "Mes sessions actives", security = @SecurityRequirement(name = "bearer"))
    @GetMapping("/sessions")
    public List<AuthDtos.SessionInfo> sessions() {
        return authService.sessions(CurrentUser.id(), CurrentUser.sessionId());
    }

    @Operation(summary = "Fermer une de mes sessions (autre appareil)", security = @SecurityRequirement(name = "bearer"))
    @DeleteMapping("/sessions/{sessionId}")
    public ResponseEntity<Void> revokeSession(@PathVariable UUID sessionId) {
        authService.revokeOwnSession(CurrentUser.id(), sessionId);
        return ResponseEntity.noContent().build();
    }

    static RefreshTokenService.Context context(HttpServletRequest request) {
        return new RefreshTokenService.Context(null, null, request.getHeader("User-Agent"),
                RequestTracingFilter.clientIp(request));
    }
}
