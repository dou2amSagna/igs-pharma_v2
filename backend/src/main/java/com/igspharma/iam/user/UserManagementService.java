package com.igspharma.iam.user;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.Tokens;
import com.igspharma.config.AppProperties;
import com.igspharma.iam.PermissionRepository;
import com.igspharma.iam.RefreshToken;
import com.igspharma.iam.RefreshTokenService;
import com.igspharma.iam.Role;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserPermissionOverride;
import com.igspharma.iam.UserPermissionOverrideRepository;
import com.igspharma.iam.UserRepository;
import com.igspharma.iam.user.UserDtos.CreatedUserResponse;
import com.igspharma.iam.user.UserDtos.UserResponse;
import com.igspharma.notification.NotificationService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Gestion des utilisateurs d'une pharmacie (utilisée par le gérant et par la console, dans le
 * contexte RLS de la pharmacie). La modification des droits des profils est réservée à la console
 * ({@link RoleAdminService}).
 */
@Service
@RequiredArgsConstructor
public class UserManagementService {

    public static final String TITULAIRE = "TITULAIRE";

    private final UserRepository users;
    private final RoleRepository roles;
    private final TenantRepository tenants;
    private final UserPermissionOverrideRepository overrides;
    private final PermissionRepository permissions;
    private final RefreshTokenService refreshTokens;
    private final NotificationService notifications;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final AppProperties props;

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> search(String q, User.Status status, Pageable pageable) {
        return PageResponse.of(users.search(blankToNull(q), status, pageable), UserResponse::of);
    }

    @Transactional(readOnly = true)
    public UserResponse get(UUID id) {
        return UserResponse.of(load(id));
    }

    @Transactional
    public CreatedUserResponse create(UserDtos.CreateUserRequest req) {
        Tenant tenant = currentTenant();
        if (tenant.getMaxUsers() != null && users.count() >= tenant.getMaxUsers()) {
            throw new ApiException(ErrorCode.USER_LIMIT_REACHED);
        }
        if (users.existsByUsernameIgnoreCase(req.username())) {
            throw new ApiException(ErrorCode.USERNAME_TAKEN);
        }
        User u = new User();
        u.setUsername(req.username().trim().toLowerCase());
        applyProfile(u, req.firstName(), req.lastName(), req.email(), req.phone(), req.whatsapp(), req.matricule(),
                req.jobTitle(), req.team(), req.language());
        u.setRoles(resolveRoles(req.roleIds()));
        String temp = Tokens.temporaryPassword();
        Instant expires = Instant.now().plus(props.security().tempPasswordTtl());
        u.setPasswordHash(passwordEncoder.encode(temp));
        u.setMustChangePassword(true);
        u.setTempPasswordExpiresAt(expires);
        users.save(u);
        boolean emailSent = sendCredentials(tenant, u, temp, "USER_CREATED");
        audit.record("USER_CREATED", "User", u.getId(), Map.of("username", u.getUsername(),
                "roles", u.getRoles().stream().map(Role::getCode).toList()));
        // le mot de passe provisoire est aussi rendu à l'auteur de l'action : il peut le transmettre par WhatsApp si l'e-mail n'arrive pas
        return new CreatedUserResponse(UserResponse.of(u), temp, expires, emailSent);
    }

    /** Création du compte titulaire lors de la création d'une pharmacie (console). */
    @Transactional
    public CreatedUserResponse createInitialOwner(Tenant tenant, String username, String firstName, String lastName,
                                                  String email, String phone) {
        Role titulaire = roles.findByCode(TITULAIRE).orElseThrow(() -> new ApiException(ErrorCode.ROLE_NOT_FOUND));
        return create(new UserDtos.CreateUserRequest(username, firstName, lastName, email, phone, phone, null,
                "Pharmacien titulaire", null, tenant.getDefaultLanguage(), Set.of(titulaire.getId())));
    }

    @Transactional
    public UserResponse update(UUID id, UserDtos.UpdateUserRequest req) {
        User u = load(id);
        applyProfile(u, req.firstName(), req.lastName(), req.email(), req.phone(), req.whatsapp(), req.matricule(),
                req.jobTitle(), req.team(), req.language());
        users.save(u);
        audit.record("USER_UPDATED", "User", u.getId(), Map.of("username", u.getUsername()));
        return UserResponse.of(u);
    }

    /** Affectation à des profils existants (sans modifier leurs droits). */
    @Transactional
    public UserResponse assignRoles(UUID id, Set<UUID> roleIds) {
        User u = load(id);
        Set<Role> newRoles = resolveRoles(roleIds);
        boolean self = id.equals(TenantContext.actorId())
                && TenantContext.get().actorType() == TenantContext.ActorType.USER;
        boolean hadOwner = u.getRoles().stream().anyMatch(r -> TITULAIRE.equals(r.getCode()));
        boolean keepsOwner = newRoles.stream().anyMatch(r -> TITULAIRE.equals(r.getCode()));
        if (self && hadOwner && !keepsOwner) {
            throw new ApiException(ErrorCode.SELF_LOCKOUT);
        }
        List<String> before = u.getRoles().stream().map(Role::getCode).sorted().toList();
        u.setRoles(newRoles);
        users.save(u);
        audit.record("USER_ROLES_CHANGED", "User", u.getId(), Map.of("before", before,
                "after", newRoles.stream().map(Role::getCode).sorted().toList()));
        return UserResponse.of(u);
    }

    @Transactional
    public CreatedUserResponse resetPassword(UUID id) {
        User u = load(id);
        String temp = Tokens.temporaryPassword();
        Instant expires = Instant.now().plus(props.security().tempPasswordTtl());
        u.setPasswordHash(passwordEncoder.encode(temp));
        u.setMustChangePassword(true);
        u.setTempPasswordExpiresAt(expires);
        u.setFailedAttempts(0);
        u.setLockedUntil(null);
        users.save(u);
        refreshTokens.revokeSubject(RefreshToken.Realm.TENANT, u.getId(), "PASSWORD_RESET");
        boolean emailSent = sendCredentials(currentTenant(), u, temp, "PASSWORD_RESET");
        audit.record("USER_PASSWORD_RESET", "User", u.getId(), Map.of("username", u.getUsername()));
        // le mot de passe provisoire est aussi rendu à l'auteur de l'action : il peut le transmettre par WhatsApp si l'e-mail n'arrive pas
        return new CreatedUserResponse(UserResponse.of(u), temp, expires, emailSent);
    }

    @Transactional
    public UserResponse setStatus(UUID id, User.Status status) {
        User u = load(id);
        if (status == User.Status.SUSPENDED && id.equals(TenantContext.actorId())) {
            throw new ApiException(ErrorCode.SELF_LOCKOUT, "Impossible de suspendre son propre compte");
        }
        u.setStatus(status);
        users.save(u);
        if (status == User.Status.SUSPENDED) {
            refreshTokens.revokeSubject(RefreshToken.Realm.TENANT, u.getId(), "USER_SUSPENDED");
        }
        audit.record(status == User.Status.SUSPENDED ? "USER_SUSPENDED" : "USER_ACTIVATED", "User", u.getId(),
                Map.of("username", u.getUsername()));
        return UserResponse.of(u);
    }

    // ------------------------------------------------- console uniquement

    @Transactional(readOnly = true)
    public List<UserDtos.PermissionOverrideResponse> listOverrides(UUID userId) {
        load(userId);
        return overrides.findByUserId(userId).stream()
                .map(o -> new UserDtos.PermissionOverrideResponse(o.getId(), o.getPermissionCode(), o.isGranted(),
                        o.getExpiresAt()))
                .toList();
    }

    @Transactional
    public UserDtos.PermissionOverrideResponse setOverride(UUID userId, UserDtos.PermissionOverrideRequest req) {
        load(userId);
        if (!permissions.existsById(req.permissionCode())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Droit inconnu : " + req.permissionCode());
        }
        UserPermissionOverride o = overrides.findByUserIdAndPermissionCode(userId, req.permissionCode())
                .orElseGet(UserPermissionOverride::new);
        o.setUserId(userId);
        o.setPermissionCode(req.permissionCode());
        o.setGranted(req.granted());
        o.setExpiresAt(req.expiresAt());
        o.setCreatedBy(TenantContext.actorName());
        overrides.save(o);
        audit.record("USER_PERMISSION_OVERRIDE", "User", userId, Map.of("permission", req.permissionCode(),
                "granted", req.granted(), "expiresAt", String.valueOf(req.expiresAt())));
        return new UserDtos.PermissionOverrideResponse(o.getId(), o.getPermissionCode(), o.isGranted(), o.getExpiresAt());
    }

    @Transactional
    public void removeOverride(UUID userId, UUID overrideId) {
        UserPermissionOverride o = overrides.findById(overrideId)
                .filter(x -> x.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Droit individuel"));
        overrides.delete(o);
        audit.record("USER_PERMISSION_OVERRIDE_REMOVED", "User", userId, Map.of("permission", o.getPermissionCode()));
    }

    // ------------------------------------------------- utilitaires

    private boolean sendCredentials(Tenant tenant, User u, String temp, String messageType) {
        if (u.getEmail() == null || u.getEmail().isBlank()) {
            return false;
        }
        long hours = props.security().tempPasswordTtl().toHours();
        String subject = "PASSWORD_RESET".equals(messageType)
                ? "IGS Pharma - Réinitialisation de votre mot de passe"
                : "IGS Pharma - Votre compte " + tenant.getName();
        notifications.queueEmail(tenant.getId(), messageType, u.getEmail(), subject,
                NotificationService.accountCreatedEmail(tenant.getName(), u.fullName(), tenant.getCode(),
                        u.getUsername(), temp, props.publicUrl() + "/login", hours));
        return true;
    }

    private Set<Role> resolveRoles(Set<UUID> roleIds) {
        Set<Role> result = new HashSet<>();
        for (UUID id : roleIds) {
            result.add(roles.findById(id).orElseThrow(() -> new ApiException(ErrorCode.ROLE_NOT_FOUND)));
        }
        return result;
    }

    private static void applyProfile(User u, String firstName, String lastName, String email, String phone,
                                     String whatsapp, String matricule, String jobTitle, String team, String language) {
        u.setFirstName(firstName.trim());
        u.setLastName(lastName.trim());
        u.setEmail(blankToNull(email));
        u.setPhone(blankToNull(phone));
        u.setWhatsapp(blankToNull(whatsapp));
        u.setMatricule(blankToNull(matricule));
        u.setJobTitle(blankToNull(jobTitle));
        u.setTeam(blankToNull(team));
        u.setLanguage(blankToNull(language));
    }

    private User load(UUID id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("Utilisateur"));
    }

    private Tenant currentTenant() {
        return tenants.findById(TenantContext.requireTenantId())
                .orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
