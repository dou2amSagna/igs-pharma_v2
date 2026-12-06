package com.igspharma.platform.user;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.util.PasswordPolicy;
import com.igspharma.config.AppProperties;
import com.igspharma.iam.RefreshToken;
import com.igspharma.iam.RefreshTokenService;
import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;
import com.igspharma.security.Totp;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Authentification et comptes de l'équipe backoffice (console). Double authentification TOTP. */
@Service
@RequiredArgsConstructor
public class PlatformAuthService {

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password,
                               @Schema(description = "Code TOTP à 6 chiffres (obligatoire si la 2FA est activée)") String totpCode) {
    }

    /** {@code totpSetupRequired} : le serveur exige la double authentification et ce compte ne l'a pas encore activée. */
    public record PlatformMe(UUID id, String email, String fullName, PlatformUser.PlatformRole role,
                             boolean totpEnabled, boolean totpSetupRequired) {
    }

    private PlatformMe me(PlatformUser u) {
        return new PlatformMe(u.getId(), u.getEmail(), u.getFullName(), u.getRole(), u.isTotpEnabled(), setupRequired(u));
    }

    private boolean setupRequired(PlatformUser u) {
        return props.security().consoleMfaRequired() && !u.isTotpEnabled();
    }

    public record TokenResponse(String accessToken, String tokenType, Instant expiresAt, UUID sessionId,
                                boolean totpSetupRequired, PlatformMe user) {
    }

    public record Outcome(TokenResponse response, String refreshToken) {
    }

    public record TotpSetup(String secret, String otpauthUri) {
    }

    public record CreatePlatformUserRequest(@NotBlank @Email String email, @NotBlank String fullName,
                                            @NotNull PlatformUser.PlatformRole role, @NotBlank String password) {
    }

    private final PlatformUserRepository users;
    private final RefreshTokenService refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService audit;
    private final AppProperties props;

    @Transactional(noRollbackFor = ApiException.class)
    public Outcome login(LoginRequest req, RefreshTokenService.Context ctx) {
        Instant now = Instant.now();
        PlatformUser u = users.findByEmailIgnoreCase(req.email().trim())
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_CREDENTIALS));
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(now)) {
            throw new ApiException(ErrorCode.ACCOUNT_LOCKED);
        }
        if (!u.isActive() || !passwordEncoder.matches(req.password(), u.getPasswordHash())) {
            registerFailure(u, now);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        if (u.isTotpEnabled()) {
            if (req.totpCode() == null || req.totpCode().isBlank()) {
                throw new ApiException(ErrorCode.TOTP_REQUIRED);
            }
            if (!Totp.verify(u.getTotpSecret(), req.totpCode(), now)) {
                registerFailure(u, now);
                throw new ApiException(ErrorCode.TOTP_INVALID);
            }
        }
        u.setFailedAttempts(0);
        u.setLockedUntil(null);
        u.setLastLoginAt(now);
        users.save(u);
        RefreshTokenService.Issued rt = refreshTokens.create(RefreshToken.Realm.PLATFORM, null, u.getId(), null,
                props.jwt().consoleRefreshTokenTtl(), ctx);
        audit.record(null, "CONSOLE_LOGIN", "PlatformUser", u.getId(), Map.of("email", u.getEmail()));
        return new Outcome(tokens(u, rt.token().getFamilyId()), rt.rawToken());
    }

    @Transactional
    public TokenResponse reissue(RefreshToken token) {
        PlatformUser u = users.findById(token.getSubjectId())
                .filter(PlatformUser::isActive)
                .orElseThrow(() -> new ApiException(ErrorCode.REFRESH_TOKEN_INVALID));
        return tokens(u, token.getFamilyId());
    }

    private TokenResponse tokens(PlatformUser u, UUID sessionId) {
        JwtService.IssuedToken access = jwtService.issue(JwtService.AUD_CONSOLE, u.getId(), Map.of(
                Claims.PLATFORM_ROLE, u.getRole().name(), Claims.NAME, u.getFullName(),
                Claims.SESSION, sessionId.toString(), "mfa", u.isTotpEnabled()));
        return new TokenResponse(access.value(), "Bearer", access.expiresAt(), sessionId, setupRequired(u),
                me(u));
    }

    private void registerFailure(PlatformUser u, Instant now) {
        u.setFailedAttempts(u.getFailedAttempts() + 1);
        if (u.getFailedAttempts() >= props.security().maxFailedAttempts()) {
            u.setLockedUntil(now.plus(props.security().lockDuration()));
            u.setFailedAttempts(0);
        }
        users.save(u);
        audit.record(null, "CONSOLE_LOGIN_FAILED", "PlatformUser", u.getId(), Map.of("email", u.getEmail()));
    }

    /** Étape 1 de la 2FA : génère un secret (à scanner dans l'application d'authentification). */
    @Transactional
    public TotpSetup startTotpSetup(UUID userId) {
        PlatformUser u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (u.isTotpEnabled()) {
            throw new ApiException(ErrorCode.CONFLICT, "Double authentification déjà activée");
        }
        String secret = Totp.newSecret();
        u.setTotpSecret(secret);
        users.save(u);
        return new TotpSetup(secret, Totp.otpauthUri("IGS Pharma Console", u.getEmail(), secret));
    }

    /** Étape 2 : active la 2FA après vérification d'un premier code. */
    @Transactional
    public PlatformMe confirmTotp(UUID userId, String code) {
        PlatformUser u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!Totp.verify(u.getTotpSecret(), code, Instant.now())) {
            throw new ApiException(ErrorCode.TOTP_INVALID);
        }
        u.setTotpEnabled(true);
        users.save(u);
        audit.record(null, "CONSOLE_TOTP_ENABLED", "PlatformUser", u.getId(), Map.of());
        return me(u);
    }

    @Transactional(readOnly = true)
    public PlatformMe me(UUID userId) {
        return me(users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED)));
    }

    @Transactional(readOnly = true)
    public List<PlatformMe> list() {
        return users.findAllByOrderByFullName().stream().map(this::me).toList();
    }

    @Transactional
    public PlatformMe create(CreatePlatformUserRequest req) {
        if (users.existsByEmailIgnoreCase(req.email())) {
            throw new ApiException(ErrorCode.CONFLICT, "Email déjà utilisé");
        }
        PasswordPolicy.check(req.password());
        PlatformUser u = new PlatformUser();
        u.setEmail(req.email().trim().toLowerCase());
        u.setFullName(req.fullName().trim());
        u.setRole(req.role());
        u.setPasswordHash(passwordEncoder.encode(req.password()));
        users.save(u);
        audit.record(null, "CONSOLE_USER_CREATED", "PlatformUser", u.getId(),
                Map.of("email", u.getEmail(), "role", u.getRole().name()));
        return me(u);
    }

    @Transactional
    public PlatformMe setActive(UUID id, boolean active) {
        PlatformUser u = users.findById(id).orElseThrow(() -> ApiException.notFound("Compte console"));
        u.setActive(active);
        users.save(u);
        if (!active) {
            refreshTokens.revokeSubject(RefreshToken.Realm.PLATFORM, id, "DEACTIVATED");
        }
        audit.record(null, active ? "CONSOLE_USER_ACTIVATED" : "CONSOLE_USER_DEACTIVATED", "PlatformUser", id, Map.of());
        return me(u);
    }

    /** Crée le premier super-administrateur au démarrage s'il n'existe aucun compte console. */
    @Transactional
    public void bootstrapAdmin(String email, String password) {
        if (users.count() > 0 || email == null || password == null || password.isBlank()) {
            return;
        }
        PlatformUser u = new PlatformUser();
        u.setEmail(email.trim().toLowerCase());
        u.setFullName("Administrateur IGS");
        u.setRole(PlatformUser.PlatformRole.SUPER_ADMIN);
        u.setPasswordHash(passwordEncoder.encode(password));
        users.save(u);
    }
}
