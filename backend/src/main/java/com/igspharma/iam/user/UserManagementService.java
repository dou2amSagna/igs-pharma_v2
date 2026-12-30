package com.igspharma.iam.user;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.Tokens;
import com.igspharma.config.AppProperties;
import com.igspharma.iam.Permission;
import com.igspharma.iam.PermissionRepository;
import com.igspharma.iam.PermissionResolver;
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
    private final PermissionResolver resolver;
    private final org.springframework.beans.factory.ObjectProvider<com.igspharma.notification.OwnerAlertService> owners;
    private final org.springframework.beans.factory.ObjectProvider<com.igspharma.whatsapp.WhatsAppService> whatsapp;
    private final org.springframework.beans.factory.ObjectProvider<com.igspharma.hr.StaffFileService> staffFiles;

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
        Set<Role> wanted = resolveRoles(req.roleIds());
        if (byPharmacy()) {
            // le titulaire crée les comptes de son équipe ; un délégué (users:manage) ni titulaire ni profil plus large que lui
            Actor a = actor();
            if (!a.owner()) {
                if (wanted.stream().anyMatch(r -> TITULAIRE.equals(r.getCode()))) {
                    throw new ApiException(ErrorCode.FORBIDDEN, "Seul le titulaire peut créer un compte titulaire");
                }
                for (Role r : wanted) {
                    if (!a.permissions().containsAll(r.getPermissions())) {
                        throw new ApiException(ErrorCode.FORBIDDEN, "Le profil « " + r.getName()
                                + " » donne des droits que vous n'avez pas : demandez au titulaire");
                    }
                }
            }
        }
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
        u.setRoles(wanted);
        String temp = Tokens.temporaryPassword();
        Instant expires = Instant.now().plus(props.security().tempPasswordTtl());
        u.setPasswordHash(passwordEncoder.encode(temp));
        u.setMustChangePassword(true);
        u.setTempPasswordExpiresAt(expires);
        users.save(u);
        // fiche du personnel créée d'office (Mon espace, pointage) ; titulaires prévenus qu'elle est à compléter
        staffFiles.ifAvailable(s -> s.ensureFor(u));
        boolean emailSent = sendCredentials(tenant, u, temp, "USER_CREATED");
        boolean waSent = whatsappCredentials(tenant, u, temp, true);
        accountCreatedOwnerEmail(tenant, u);
        audit.record("USER_CREATED", "User", u.getId(), Map.of("username", u.getUsername(),
                "roles", u.getRoles().stream().map(Role::getCode).toList()));
        // le mot de passe provisoire est aussi rendu à l'auteur de l'action : il peut le transmettre lui-même si rien n'arrive
        return new CreatedUserResponse(UserResponse.of(u), temp, expires, emailSent, waSent);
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
        // un délégué (droit « users:manage » sans être titulaire) ne change pas les coordonnées du titulaire
        guardOwnerTarget(u);
        // langue absente de la demande (écran Équipe) : celle du compte est gardée
        applyProfile(u, req.firstName(), req.lastName(), req.email(), req.phone(), req.whatsapp(), req.matricule(),
                req.jobTitle(), req.team(), req.language() == null ? u.getLanguage() : req.language());
        users.save(u);
        audit.record("USER_UPDATED", "User", u.getId(), Map.of("username", u.getUsername()));
        // la fiche du personnel reliée suit (Mon espace, contrats, bulletins)
        staffFiles.ifAvailable(s -> s.syncFromAccount(u));
        return UserResponse.of(u);
    }

    /** Affectation à des profils existants (sans modifier leurs droits). */
    @Transactional
    public UserResponse assignRoles(UUID id, Set<UUID> roleIds) {
        User u = load(id);
        Set<Role> newRoles = resolveRoles(roleIds);
        boolean self = id.equals(TenantContext.actorId()) && byPharmacy();
        boolean hadOwner = isOwner(u);
        boolean keepsOwner = newRoles.stream().anyMatch(r -> TITULAIRE.equals(r.getCode()));
        if (self && hadOwner && !keepsOwner) {
            throw new ApiException(ErrorCode.SELF_LOCKOUT);
        }
        if (byPharmacy()) {
            Actor a = actor();
            if (self && !a.owner()) {
                throw new ApiException(ErrorCode.FORBIDDEN, "Vous ne pouvez pas changer votre propre profil");
            }
            if (!a.owner()) {
                if (hadOwner || keepsOwner) {
                    throw new ApiException(ErrorCode.FORBIDDEN, "Seul le titulaire peut attribuer ou retirer le profil titulaire");
                }
                for (Role r : newRoles) {
                    if (!a.permissions().containsAll(r.getPermissions())) {
                        throw new ApiException(ErrorCode.FORBIDDEN, "Le profil « " + r.getName()
                                + " » donne des droits que vous n'avez pas : demandez au titulaire");
                    }
                }
            }
        }
        List<String> before = u.getRoles().stream().map(Role::getCode).sorted().toList();
        String beforeNames = roleNames(u.getRoles());
        u.setRoles(newRoles);
        users.save(u);
        audit.record("USER_ROLES_CHANGED", "User", u.getId(), Map.of("before", before,
                "after", newRoles.stream().map(Role::getCode).sorted().toList()));
        if (!before.equals(newRoles.stream().map(Role::getCode).sorted().toList())) {
            profileChangedEmail(u, beforeNames, roleNames(newRoles));
        }
        return UserResponse.of(u);
    }

    private static String roleNames(Set<Role> rs) {
        return rs.stream().map(Role::getName).sorted().reduce((a, b) -> a + ", " + b).orElse("aucun");
    }

    /** La personne est prévenue par e-mail quand son profil change (ses droits changent avec). */
    private void profileChangedEmail(User u, String before, String after) {
        if (u.getEmail() == null || u.getEmail().isBlank()) {
            return;
        }
        Tenant tenant = currentTenant();
        notifications.queueEmail(tenant.getId(), "USER_PROFILE_CHANGED", u.getEmail(),
                "IGS Pharma - Votre profil a changé · " + tenant.getName(),
                com.igspharma.notification.MailTemplates.card(tenant.getName(), "Votre profil a changé")
                        .hello(u.getFirstName())
                        .para("Votre profil dans IGS Pharma a été modifié par " + TenantContext.actorName()
                                + ". Vos accès changent avec lui à votre prochaine connexion.")
                        .row("Ancien profil", before)
                        .row("Nouveau profil", after)
                        .button("Ouvrir IGS Pharma", props.publicUrl() == null ? null : props.publicUrl().replaceAll("/$", "") + "/login")
                        .html());
    }

    /** Le titulaire est prévenu par e-mail de chaque compte créé pour sa pharmacie (par l'équipe IGS ou un délégué). */
    private void accountCreatedOwnerEmail(Tenant tenant, User u) {
        if (u.getRoles().stream().anyMatch(r -> TITULAIRE.equals(r.getCode()))) {
            return;
        }
        boolean fromPharmacy = byPharmacy();
        if (fromPharmacy && actor().owner()) {
            return; // créé par le titulaire lui-même
        }
        String by = fromPharmacy ? TenantContext.actorName() : "l'équipe IGS";
        owners.ifAvailable(o -> {
            String html = com.igspharma.notification.MailTemplates.card(tenant.getName(), "Nouveau compte créé")
                    .para("Un compte IGS Pharma vient d'être créé pour votre pharmacie. La personne a reçu ses accès "
                            + (u.getEmail() == null || u.getEmail().isBlank() ? "par " + by + " (pas d'e-mail sur son compte)." : "par e-mail.")
                            + (fromPharmacy ? " Compte créé par " + by + "." : ""))
                    .row("Nom", u.fullName())
                    .row("Identifiant", u.getUsername())
                    .row("Profil", roleNames(u.getRoles()))
                    .row("E-mail", u.getEmail())
                    .row("Téléphone", u.getPhone())
                    .para("Vous pouvez changer son profil ou lui accorder des droits dans Administration › Équipe et droits.")
                    .button("Équipe et droits", props.publicUrl() == null ? null : props.publicUrl().replaceAll("/$", "") + "/users")
                    .html();
            o.email("USER_CREATED_OWNER", "Nouveau compte : " + u.fullName() + " · " + tenant.getName(), html,
                    List.of(), "User", u.getId().toString());
        });
    }

    @Transactional
    public CreatedUserResponse resetPassword(UUID id) {
        User u = load(id);
        guardOwnerTarget(u);
        String temp = Tokens.temporaryPassword();
        Instant expires = Instant.now().plus(props.security().tempPasswordTtl());
        u.setPasswordHash(passwordEncoder.encode(temp));
        u.setMustChangePassword(true);
        u.setTempPasswordExpiresAt(expires);
        u.setFailedAttempts(0);
        u.setLockedUntil(null);
        users.save(u);
        refreshTokens.revokeSubject(RefreshToken.Realm.TENANT, u.getId(), "PASSWORD_RESET");
        Tenant tenant = currentTenant();
        boolean emailSent = sendCredentials(tenant, u, temp, "PASSWORD_RESET");
        boolean waSent = whatsappCredentials(tenant, u, temp, false);
        audit.record("USER_PASSWORD_RESET", "User", u.getId(), Map.of("username", u.getUsername()));
        // le mot de passe provisoire est aussi rendu à l'auteur de l'action : il peut le transmettre lui-même si rien n'arrive
        return new CreatedUserResponse(UserResponse.of(u), temp, expires, emailSent, waSent);
    }

    @Transactional
    public UserResponse setStatus(UUID id, User.Status status) {
        User u = load(id);
        guardOwnerTarget(u);
        if (status == User.Status.SUSPENDED && id.equals(TenantContext.actorId())) {
            throw new ApiException(ErrorCode.SELF_LOCKOUT, "Impossible de suspendre son propre compte");
        }
        u.setStatus(status);
        users.save(u);
        if (status == User.Status.SUSPENDED) {
            refreshTokens.revokeSubject(RefreshToken.Realm.TENANT, u.getId(), "USER_SUSPENDED");
        } else {
            // compte suspendu lors de la reprise des fiches (V68) puis réactivé : il reçoit sa fiche à son tour
            staffFiles.ifAvailable(s -> s.ensureFor(u));
        }
        audit.record(status == User.Status.SUSPENDED ? "USER_SUSPENDED" : "USER_ACTIVATED", "User", u.getId(),
                Map.of("username", u.getUsername()));
        return UserResponse.of(u);
    }

    // ------------------------------------------------- droits individuels (console, et titulaire dans sa pharmacie)

    /** Catalogue des droits, pour l'écran Équipe et droits de la pharmacie. */
    @Transactional(readOnly = true)
    public List<Permission> permissionCatalog() {
        return permissions.findAllByOrderBySortOrder();
    }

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
        User u = load(userId);
        if (!permissions.existsById(req.permissionCode())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Droit inconnu : " + req.permissionCode());
        }
        guardOverride(u, req.permissionCode(), req.granted());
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
        // revenir au profil rend un droit retiré : mêmes garde-fous qu'une attribution
        guardOverride(load(userId), o.getPermissionCode(), !o.isGranted());
        overrides.delete(o);
        audit.record("USER_PERMISSION_OVERRIDE_REMOVED", "User", userId, Map.of("permission", o.getPermissionCode()));
    }

    // ------------------------------------------------- garde-fous (pharmacie)

    /** Auteur de l'action, dans sa pharmacie : titulaire ou non, et ses droits effectifs. */
    private record Actor(boolean owner, Set<String> permissions) {
    }

    /** Action faite depuis la pharmacie (et non par l'équipe IGS dans la console). */
    private static boolean byPharmacy() {
        return TenantContext.get().actorType() == TenantContext.ActorType.USER;
    }

    private static boolean isOwner(User u) {
        return u.getRoles().stream().anyMatch(r -> TITULAIRE.equals(r.getCode()));
    }

    private Actor actor() {
        User me = users.findById(TenantContext.actorId()).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN));
        return new Actor(isOwner(me), resolver.effective(me, PermissionResolver.Channel.WEB));
    }

    /** Un responsable délégué (droit « users:manage » sans être titulaire) ne touche pas au compte du titulaire. */
    private void guardOwnerTarget(User target) {
        if (byPharmacy() && isOwner(target) && !target.getId().equals(TenantContext.actorId()) && !actor().owner()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Seul le titulaire peut modifier le compte du titulaire");
        }
    }

    /**
     * Droits individuels donnés depuis la pharmacie : jamais sur son propre compte ni sur un titulaire (il a toujours
     * tous les droits de son profil) ; un responsable délégué n'accorde que des droits qu'il a lui-même.
     */
    private void guardOverride(User target, String permission, boolean granting) {
        if (!byPharmacy()) {
            return;
        }
        if (target.getId().equals(TenantContext.actorId())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Vous ne pouvez pas modifier vos propres droits");
        }
        if (isOwner(target)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Le titulaire a toujours tous les droits de son profil");
        }
        Actor a = actor();
        if (granting && !a.owner() && !a.permissions().contains(permission)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Vous ne pouvez accorder que des droits que vous avez vous-même");
        }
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
        String html = "PASSWORD_RESET".equals(messageType)
                ? NotificationService.passwordResetEmail(tenant.getName(), u.fullName(), tenant.getCode(),
                        u.getUsername(), temp, props.publicUrl() + "/login", hours)
                : NotificationService.accountCreatedEmail(tenant.getName(), u.fullName(), tenant.getCode(),
                        u.getUsername(), temp, props.publicUrl() + "/login", hours);
        notifications.queueEmail(tenant.getId(), messageType, u.getEmail(), subject, html);
        return true;
    }

    /**
     * Accès au compte par WhatsApp (modèle igs_acces_compte) au WhatsApp de l'utilisateur, sinon à son téléphone :
     * code pharmacie, identifiant et mot de passe provisoire. Le mot de passe est chiffré dans la file et effacé une
     * fois le message parti ; le journal des envois ne le montre pas.
     */
    /**
     * Accès par WhatsApp : à la création, un message avec l'identifiant, le code pharmacie et l'adresse (modèle
     * Utilitaire), puis le mot de passe provisoire seul (modèle Authentification : Meta refuse un mot de passe dans
     * un modèle Utilitaire). À la réinitialisation, le second message seul.
     */
    private boolean whatsappCredentials(Tenant tenant, User u, String temp, boolean created) {
        com.igspharma.whatsapp.WhatsAppService wa = whatsapp.getIfAvailable();
        String to = u.getWhatsapp() != null && !u.getWhatsapp().isBlank() ? u.getWhatsapp() : u.getPhone();
        if (wa == null || com.igspharma.whatsapp.WhatsAppService.normPhone(to) == null) {
            return false;
        }
        try {
            String login = props.publicUrl() == null ? "IGS Pharma" : props.publicUrl().replaceAll("/$", "") + "/login";
            if (created && !wa.queue("ACCOUNT_ACCESS", to, u.fullName(), com.igspharma.whatsapp.WaTemplates.msg(
                    com.igspharma.whatsapp.WaTemplates.ACCOUNT_ACCESS, u.getFirstName(), tenant.getName(), u.getUsername(),
                    tenant.getCode(), login, props.security().tempPasswordTtl().toHours()), "User", u.getId().toString())) {
                return false;
            }
            return wa.queue("ACCOUNT_ACCESS", to, u.fullName(), com.igspharma.whatsapp.WaTemplates.msg(
                    com.igspharma.whatsapp.WaTemplates.ACCOUNT_CODE, temp), "User", u.getId().toString());
        } catch (RuntimeException e) {
            // l'e-mail et l'écran gardent les accès : le WhatsApp est un plus
            return false;
        }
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
