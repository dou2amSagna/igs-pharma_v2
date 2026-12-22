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
                               @Schema(description = "Code de l'application Authenticator ou code par défaut (obligatoire si la 2FA est activée)") String totpCode) {
    }

    /**
     * {@code totpSetupRequired} : le serveur exige la double authentification, ce compte ne l'a pas encore activée et la
     * session n'a pas été ouverte avec un code par défaut.
     */
    public record PlatformMe(UUID id, String email, String fullName, PlatformUser.PlatformRole role,
                             boolean totpEnabled, boolean totpSetupRequired, boolean active, Instant createdAt,
                             Instant lastLoginAt) {
    }

    private PlatformMe me(PlatformUser u, boolean defaultCode) {
        return new PlatformMe(u.getId(), u.getEmail(), u.getFullName(), u.getRole(), u.isTotpEnabled(),
                setupRequired(u, defaultCode), u.isActive(), u.getCreatedAt(), u.getLastLoginAt());
    }

    private PlatformMe me(PlatformUser u) {
        return me(u, false);
    }

    private boolean setupRequired(PlatformUser u, boolean defaultCode) {
        return props.security().consoleMfaRequired() && !u.isTotpEnabled() && !defaultCode;
    }

    /** {@code defaultCode} : connexion faite avec un code par défaut (proposer d'enrôler l'application). */
    public record TokenResponse(String accessToken, String tokenType, Instant expiresAt, UUID sessionId,
                                boolean totpSetupRequired, boolean defaultCode, PlatformMe user) {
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
    private final ConsoleDefaultCodes defaultCodes;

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
        boolean given = req.totpCode() != null && !req.totpCode().isBlank();
        boolean byDefaultCode = false;
        if (u.isTotpEnabled() && !given) {
            throw new ApiException(ErrorCode.TOTP_REQUIRED);
        }
        if (given && !(u.isTotpEnabled() && Totp.verify(u.getTotpSecret(), req.totpCode().trim(), now))) {
            byDefaultCode = defaultCodes.matches(req.totpCode());
            if (!byDefaultCode) {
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
        rt.token().setDefaultCode(byDefaultCode);
        audit.record(null, "CONSOLE_LOGIN", "PlatformUser", u.getId(),
                Map.of("email", u.getEmail(), "defaultCode", byDefaultCode));
        return new Outcome(tokens(u, rt.token().getFamilyId(), byDefaultCode), rt.rawToken());
    }

    @Transactional
    public TokenResponse reissue(RefreshToken token) {
        PlatformUser u = users.findById(token.getSubjectId())
                .filter(PlatformUser::isActive)
                .orElseThrow(() -> new ApiException(ErrorCode.REFRESH_TOKEN_INVALID));
        return tokens(u, token.getFamilyId(), token.isDefaultCode());
    }

    private TokenResponse tokens(PlatformUser u, UUID sessionId, boolean defaultCode) {
        JwtService.IssuedToken access = jwtService.issue(JwtService.AUD_CONSOLE, u.getId(), Map.of(
                Claims.PLATFORM_ROLE, u.getRole().name(), Claims.NAME, u.getFullName(),
                Claims.SESSION, sessionId.toString(), "mfa", u.isTotpEnabled() || defaultCode));
        return new TokenResponse(access.value(), "Bearer", access.expiresAt(), sessionId, setupRequired(u, defaultCode),
                defaultCode, me(u, defaultCode));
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

    /**
     * Étape 1 de la 2FA : génère un secret (à scanner dans l'application d'authentification). Compte déjà enrôlé : le mot
     * de passe est redemandé, et l'ancien appareil reste valable jusqu'à la confirmation du nouveau.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TotpSetup startTotpSetup(UUID userId, String password) {
        PlatformUser u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (u.isTotpEnabled()) {
            requireNotLocked(u);
            if (password == null || password.isBlank()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Saisissez votre mot de passe pour changer d'appareil");
            }
            if (!passwordEncoder.matches(password, u.getPasswordHash())) {
                registerFailure(u, Instant.now());
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mot de passe incorrect");
            }
        }
        String secret = Totp.newSecret();
        u.setTotpPendingSecret(secret);
        users.save(u);
        return new TotpSetup(secret, Totp.otpauthUri("IGS Pharma Console", u.getEmail(), secret));
    }

    /** Étape 2 : active la 2FA après vérification d'un premier code. */
    @Transactional
    public PlatformMe confirmTotp(UUID userId, String code) {
        PlatformUser u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (u.getTotpPendingSecret() == null) {
            throw new ApiException(ErrorCode.CONFLICT, "Affichez d'abord le QR code à scanner");
        }
        if (!Totp.verify(u.getTotpPendingSecret(), code == null ? null : code.trim(), Instant.now())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Code incorrect : saisissez le code affiché par l'application après avoir scanné ce QR code");
        }
        boolean replaced = u.isTotpEnabled();
        u.setTotpSecret(u.getTotpPendingSecret());
        u.setTotpPendingSecret(null);
        u.setTotpEnabled(true);
        users.save(u);
        audit.record(null, replaced ? "CONSOLE_TOTP_REPLACED" : "CONSOLE_TOTP_ENABLED", "PlatformUser", u.getId(), Map.of());
        return me(u);
    }

    /** Double authentification exigée mais pas d'application sous la main : un code par défaut ouvre la session. */
    @Transactional(noRollbackFor = ApiException.class)
    public PlatformMe useDefaultCode(UUID userId, UUID sessionId, String code) {
        PlatformUser u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        requireNotLocked(u);
        if (!defaultCodes.matches(code)) {
            registerFailure(u, Instant.now());
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Code par défaut incorrect");
        }
        refreshTokens.markDefaultCode(sessionId);
        audit.record(null, "CONSOLE_DEFAULT_CODE_USED", "PlatformUser", userId, Map.of("email", u.getEmail()));
        return me(u, true);
    }

    /** Remet un membre de l'équipe à zéro (téléphone perdu) : le QR code lui est proposé à sa prochaine connexion. */
    @Transactional
    public PlatformMe resetTotp(UUID id, UUID by) {
        if (id.equals(by)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Pour votre propre compte, utilisez « Changer d'appareil »");
        }
        PlatformUser u = users.findById(id).orElseThrow(() -> ApiException.notFound("Compte console"));
        u.setTotpEnabled(false);
        u.setTotpSecret(null);
        u.setTotpPendingSecret(null);
        u.setFailedAttempts(0);
        u.setLockedUntil(null);
        users.save(u);
        refreshTokens.revokeSubject(RefreshToken.Realm.PLATFORM, id, "TOTP_RESET");
        audit.record(null, "CONSOLE_TOTP_RESET", "PlatformUser", id, Map.of("email", u.getEmail()));
        return me(u);
    }

    @Transactional
    public ConsoleDefaultCodes.View defaultCodes(UUID userId) {
        audit.record(null, "CONSOLE_DEFAULT_CODES_VIEWED", "PlatformUser", userId, Map.of());
        return defaultCodes.view();
    }

    @Transactional
    public ConsoleDefaultCodes.View regenerateDefaultCodes(UUID userId, String name) {
        audit.record(null, "CONSOLE_DEFAULT_CODES_RENEWED", "PlatformUser", userId, Map.of());
        return defaultCodes.regenerate(name);
    }

    private static void requireNotLocked(PlatformUser u) {
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(Instant.now())) {
            throw new ApiException(ErrorCode.ACCOUNT_LOCKED);
        }
    }

    @Transactional(readOnly = true)
    public PlatformMe me(UUID userId, UUID sessionId) {
        return me(users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED)),
                refreshTokens.hasDefaultCode(sessionId));
    }

    @Transactional(readOnly = true)
    public List<PlatformMe> list() {
        return users.findAllByOrderByFullName().stream().map(u -> me(u)).toList();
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
