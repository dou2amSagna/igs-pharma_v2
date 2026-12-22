package com.igspharma.console;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.web.RequestTracingFilter;
import com.igspharma.config.AppProperties;
import com.igspharma.iam.RefreshToken;
import com.igspharma.iam.RefreshTokenService;
import com.igspharma.platform.user.PlatformAuthService;
import com.igspharma.security.AuthCookies;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Console - Authentification", description = "Connexion de l'équipe backoffice (double authentification)")
@RestController
@RequestMapping("/api/console/v1/auth")
@RequiredArgsConstructor
public class ConsoleAuthController {

    public record TotpCode(@NotBlank String code) {
    }

    /** @param password redemandé seulement pour remplacer un appareil déjà enrôlé */
    public record TotpSetupRequest(String password) {
    }

    private final PlatformAuthService service;
    private final RefreshTokenService refreshTokens;
    private final AuthCookies cookies;
    private final AppProperties props;

    @Operation(summary = "Connexion console (email + mot de passe + code TOTP si activé)")
    @PostMapping("/login")
    public PlatformAuthService.TokenResponse login(@Valid @RequestBody PlatformAuthService.LoginRequest req,
                                                   HttpServletRequest request, HttpServletResponse response) {
        PlatformAuthService.Outcome outcome = service.login(req, ctx(request));
        cookies.set(response, AuthCookies.CONSOLE_COOKIE, AuthCookies.CONSOLE_PATH, outcome.refreshToken(),
                props.jwt().consoleRefreshTokenTtl());
        return outcome.response();
    }

    @PostMapping("/refresh")
    public PlatformAuthService.TokenResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        RefreshTokenService.Issued issued;
        try {
            issued = refreshTokens.rotate(AuthCookies.read(request, AuthCookies.CONSOLE_COOKIE),
                    RefreshToken.Realm.PLATFORM, props.jwt().consoleRefreshTokenTtl(), props.security().idleTimeout(),
                    ctx(request));
        } catch (ApiException e) {
            cookies.clear(response, AuthCookies.CONSOLE_COOKIE, AuthCookies.CONSOLE_PATH);
            throw e;
        }
        PlatformAuthService.TokenResponse body = service.reissue(issued.token());
        cookies.set(response, AuthCookies.CONSOLE_COOKIE, AuthCookies.CONSOLE_PATH, issued.rawToken(),
                props.jwt().consoleRefreshTokenTtl());
        return body;
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        refreshTokens.revokeByRaw(AuthCookies.read(request, AuthCookies.CONSOLE_COOKIE), "LOGOUT");
        cookies.clear(response, AuthCookies.CONSOLE_COOKIE, AuthCookies.CONSOLE_PATH);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Keepalive console", security = @SecurityRequirement(name = "bearer-console"))
    @GetMapping("/ping")
    public PlatformAuthService.PlatformMe ping() {
        refreshTokens.touch(CurrentUser.sessionId());
        return service.me(CurrentUser.id(), CurrentUser.sessionId());
    }

    @Operation(summary = "Enrôler une application Authenticator, ou changer d'appareil (mot de passe redemandé)",
            security = @SecurityRequirement(name = "bearer-console"))
    @PostMapping("/totp/setup")
    public PlatformAuthService.TotpSetup totpSetup(@RequestBody(required = false) TotpSetupRequest body) {
        return service.startTotpSetup(CurrentUser.id(), body == null ? null : body.password());
    }

    @Operation(summary = "Continuer avec un code par défaut (renouveler ensuite le jeton)",
            security = @SecurityRequirement(name = "bearer-console"))
    @PostMapping("/totp/default-code")
    public PlatformAuthService.PlatformMe totpDefaultCode(@Valid @RequestBody TotpCode body) {
        return service.useDefaultCode(CurrentUser.id(), CurrentUser.sessionId(), body.code());
    }

    @Operation(summary = "Confirmer la double authentification avec un premier code",
            security = @SecurityRequirement(name = "bearer-console"))
    @PostMapping("/totp/confirm")
    public PlatformAuthService.PlatformMe totpConfirm(@Valid @RequestBody TotpCode body) {
        return service.confirmTotp(CurrentUser.id(), body.code());
    }

    private static RefreshTokenService.Context ctx(HttpServletRequest request) {
        return new RefreshTokenService.Context("WEB", null, request.getHeader("User-Agent"),
                RequestTracingFilter.clientIp(request));
    }
}
