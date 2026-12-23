package com.igspharma.dico;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.security.CurrentUser;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Accès à IGS Dico (menu « IGS Dico » de l'application), réglé par la console IGS (onglet IGS Dico).
 * <p>Règle, dans l'ordre : pharmacie suspendue ou utilisateur suspendu = pas d'accès ; échéance de la pharmacie passée
 * = formule Gratuit ; sinon formule propre de l'utilisateur, à défaut celle de la pharmacie, à défaut Pro (accès ouvert
 * d'office). Le niveau d'un contenu (FREE, PREMIUM, PRO) peut être changé par IGS ; IGS Dico ouvre un contenu quand
 * le niveau de l'utilisateur l'atteint.</p>
 */
@Service
@RequiredArgsConstructor
public class DicoAccessService {

    /** Formules d'IGS Dico, du plus petit au plus grand niveau (0, 1, 2). */
    public enum Plan {
        FREE("Gratuit"), PREMIUM("Grand public Premium"), PRO("Professionnel");

        private final String label;

        Plan(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public int level() {
            return ordinal();
        }

        static Plan of(String code) {
            return code == null ? null : Plan.valueOf(code);
        }
    }

    /** Formule d'une pharmacie sans réglage dans la console. */
    public static final Plan DEFAULT_PLAN = Plan.PRO;
    static final ZoneId ZONE = ZoneId.of("Africa/Dakar");
    private static final DateTimeFormatter FR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    // ------------------------------------------------------------------------------------------------------ réponses

    /** Accès de l'utilisateur connecté, lu à l'ouverture d'IGS Dico. */
    public record Access(boolean enabled, String plan, String planLabel, int level, String reason, String message,
                         String pharmacyPlan, String userPlan, LocalDate expiresOn, boolean expired,
                         Map<String, String> contentAccess) {
    }

    public record TenantRow(UUID tenantId, String code, String name, String status, boolean demo, boolean configured,
                            String plan, boolean suspended, String reason, LocalDate expiresOn, boolean expired,
                            long users, long usersSuspended, long usersOwnPlan, Instant updatedAt, String updatedBy) {
    }

    public record UserRow(UUID userId, String username, String name, String status, List<String> roles,
                          String plan, boolean suspended, boolean enabled, String effectivePlan, String reason,
                          Instant lastLoginAt, Instant updatedAt, String updatedBy) {
    }

    public record ContentRow(String contentId, String access, String title, String kind, Instant updatedAt,
                             String updatedBy) {
    }

    /** Vue d'ensemble de la console : pharmacies, utilisateurs par formule effective, contenus dont le niveau a changé. */
    public record Overview(List<TenantRow> tenants, Map<String, Long> pharmaciesByPlan, long pharmaciesSuspended,
                           long pharmaciesExpired, Map<String, Long> usersByPlan, long usersWithoutAccess,
                           List<ContentRow> contents) {
    }

    // ------------------------------------------------------------------------------------------------------ demandes

    public record TenantRequest(@NotNull Plan plan, boolean suspended, @Size(max = 300) String reason,
                                LocalDate expiresOn) {
    }

    /** plan vide = formule de la pharmacie. */
    public record UserRequest(Plan plan, boolean suspended) {
    }

    public record ContentRequest(@NotNull Plan access, @Size(max = 300) String title,
                                 @Size(max = 30) @Pattern(regexp = "[a-z]*") String kind) {
    }

    // ------------------------------------------------------------------------------------------------------- règle

    record Effective(boolean enabled, Plan plan, String reason, boolean expired) {
    }

    static Effective effective(Plan pharmacyPlan, boolean pharmacySuspended, LocalDate expiresOn, Plan userPlan,
                               boolean userSuspended, LocalDate today) {
        if (pharmacySuspended) {
            return new Effective(false, null, "PHARMACY_SUSPENDED", false);
        }
        if (userSuspended) {
            return new Effective(false, null, "USER_SUSPENDED", false);
        }
        if (expiresOn != null && expiresOn.isBefore(today)) {
            return new Effective(true, Plan.FREE, "EXPIRED", true);
        }
        Plan p = userPlan != null ? userPlan : pharmacyPlan != null ? pharmacyPlan : DEFAULT_PLAN;
        return new Effective(true, p, null, false);
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    // --------------------------------------------------------------------------------------- utilisateur connecté

    @Transactional(readOnly = true)
    public Access forCurrentUser() {
        UUID tenantId = TenantContext.requireTenantId();
        UUID userId = CurrentUser.id();
        Map<String, Object> t = first(jdbc.queryForList(
                "select plan, suspended, reason, expires_on from dico_tenant_access where tenant_id = ?", tenantId));
        Map<String, Object> u = userId == null ? null : first(jdbc.queryForList(
                "select plan, suspended from dico_user_access where user_id = ?", userId));
        Plan pharmacyPlan = t == null ? DEFAULT_PLAN : Plan.of((String) t.get("plan"));
        LocalDate expiresOn = t == null ? null : toDate(t.get("expires_on"));
        Plan userPlan = u == null ? null : Plan.of((String) u.get("plan"));
        Effective e = effective(pharmacyPlan, t != null && Boolean.TRUE.equals(t.get("suspended")), expiresOn,
                userPlan, u != null && Boolean.TRUE.equals(u.get("suspended")), LocalDate.now(ZONE));
        String message = switch (e.reason() == null ? "" : e.reason()) {
            case "PHARMACY_SUSPENDED" -> "IGS Dico est suspendu pour votre pharmacie"
                    + (t.get("reason") == null || String.valueOf(t.get("reason")).isBlank() ? "." : " : " + t.get("reason"));
            case "USER_SUSPENDED" -> "IGS Dico est suspendu pour votre compte. Le titulaire peut demander sa réouverture à IGS Pharma.";
            case "EXPIRED" -> "La formule IGS Dico de la pharmacie a pris fin le " + FR.format(expiresOn)
                    + " : seuls les contenus gratuits restent ouverts.";
            default -> null;
        };
        return new Access(e.enabled(), e.plan() == null ? null : e.plan().name(),
                e.plan() == null ? null : e.plan().label(), e.plan() == null ? -1 : e.plan().level(), e.reason(),
                message, pharmacyPlan.name(), userPlan == null ? null : userPlan.name(), expiresOn, e.expired(),
                contentAccess());
    }

    /** Niveau des contenus changé par IGS : identifiant IGS Dico → FREE, PREMIUM ou PRO. */
    Map<String, String> contentAccess() {
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("select content_id, access from dico_content_access order by content_id",
                rs -> {
                    out.put(rs.getString(1), rs.getString(2));
                });
        return out;
    }

    // ------------------------------------------------------------------------------- console (toutes pharmacies)

    @Transactional(readOnly = true)
    public Overview overview() {
        LocalDate today = LocalDate.now(ZONE);
        List<TenantRow> tenants = jdbc.query("""
                select t.id, t.code, t.name, t.status, coalesce(t.subscription_plan, '') = 'DEMO' as demo,
                       a.tenant_id is not null as configured, coalesce(a.plan, ?) as plan, coalesce(a.suspended, false) as suspended,
                       a.reason, a.expires_on, a.updated_at, a.updated_by,
                       (select count(*) from users u where u.tenant_id = t.id and u.status = 'ACTIVE') as users,
                       (select count(*) from dico_user_access d join users u on u.id = d.user_id
                         where d.tenant_id = t.id and u.status = 'ACTIVE' and d.suspended) as users_suspended,
                       (select count(*) from dico_user_access d join users u on u.id = d.user_id
                         where d.tenant_id = t.id and u.status = 'ACTIVE' and not d.suspended and d.plan is not null) as users_own_plan
                from tenants t left join dico_tenant_access a on a.tenant_id = t.id
                order by lower(t.name)
                """, (rs, i) -> {
            LocalDate exp = toDate(rs.getObject("expires_on"));
            return new TenantRow(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                    rs.getString("status"), rs.getBoolean("demo"), rs.getBoolean("configured"), rs.getString("plan"),
                    rs.getBoolean("suspended"), rs.getString("reason"), exp, exp != null && exp.isBefore(today),
                    rs.getLong("users"), rs.getLong("users_suspended"), rs.getLong("users_own_plan"),
                    instant(rs, "updated_at"), rs.getString("updated_by"));
        }, DEFAULT_PLAN.name());

        Map<String, Long> pharmaciesByPlan = byPlan();
        long suspended = 0;
        long expired = 0;
        for (TenantRow t : tenants) {
            if (t.demo() || !active(t.status())) {
                continue;
            }
            if (t.suspended()) {
                suspended++;
            } else if (t.expired()) {
                expired++;
                pharmaciesByPlan.merge(Plan.FREE.name(), 1L, Long::sum);
            } else {
                pharmaciesByPlan.merge(t.plan(), 1L, Long::sum);
            }
        }

        // utilisateurs actifs des pharmacies réelles en activité, par formule effective (même règle que l'application)
        Map<String, Long> usersByPlan = byPlan();
        long[] without = {0};
        jdbc.query("""
                select a.plan as tenant_plan, coalesce(a.suspended, false) as tenant_suspended, a.expires_on,
                       d.plan as user_plan, coalesce(d.suspended, false) as user_suspended
                from users u join tenants t on t.id = u.tenant_id
                left join dico_tenant_access a on a.tenant_id = u.tenant_id
                left join dico_user_access d on d.user_id = u.id
                where u.status = 'ACTIVE' and t.status in ('ACTIVE', 'TRIAL') and coalesce(t.subscription_plan, '') <> 'DEMO'
                """, rs -> {
            Effective e = effective(Plan.of(rs.getString("tenant_plan")), rs.getBoolean("tenant_suspended"),
                    toDate(rs.getObject("expires_on")), Plan.of(rs.getString("user_plan")), rs.getBoolean("user_suspended"), today);
            if (e.enabled()) {
                usersByPlan.merge(e.plan().name(), 1L, Long::sum);
            } else {
                without[0]++;
            }
        });
        return new Overview(tenants, pharmaciesByPlan, suspended, expired, usersByPlan, without[0], contents());
    }

    @Transactional(readOnly = true)
    public List<UserRow> users(UUID tenantId) {
        Map<String, Object> t = tenantAccess(tenantId);
        Plan pharmacyPlan = t == null ? DEFAULT_PLAN : Plan.of((String) t.get("plan"));
        boolean pharmacySuspended = t != null && Boolean.TRUE.equals(t.get("suspended"));
        LocalDate expiresOn = t == null ? null : toDate(t.get("expires_on"));
        LocalDate today = LocalDate.now(ZONE);
        return jdbc.query("""
                select u.id, u.username, trim(u.first_name || ' ' || u.last_name) as name, u.status, u.last_login_at,
                       d.plan, coalesce(d.suspended, false) as suspended, d.updated_at, d.updated_by,
                       (select string_agg(r.name, '|' order by r.name) from user_roles ur join roles r on r.id = ur.role_id
                         where ur.user_id = u.id) as roles
                from users u left join dico_user_access d on d.user_id = u.id
                where u.tenant_id = ?
                order by u.status, lower(u.last_name), lower(u.first_name)
                """, (rs, i) -> {
            Plan own = Plan.of(rs.getString("plan"));
            boolean userSuspended = rs.getBoolean("suspended");
            Effective e = effective(pharmacyPlan, pharmacySuspended, expiresOn, own, userSuspended, today);
            String roles = rs.getString("roles");
            return new UserRow(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("name"),
                    rs.getString("status"), roles == null ? List.of() : Arrays.asList(roles.split("\\|")),
                    own == null ? null : own.name(), userSuspended, e.enabled() && "ACTIVE".equals(rs.getString("status")),
                    e.plan() == null ? null : e.plan().name(), e.reason(), instant(rs, "last_login_at"),
                    instant(rs, "updated_at"), rs.getString("updated_by"));
        }, tenantId);
    }

    @Transactional
    public TenantRow saveTenant(UUID tenantId, TenantRequest req) {
        String code = tenantCode(tenantId);
        Map<String, Object> before = tenantAccess(tenantId);
        String reason = req.reason() == null || req.reason().isBlank() ? null : req.reason().trim();
        jdbc.update("""
                insert into dico_tenant_access (tenant_id, plan, suspended, reason, expires_on, updated_at, updated_by)
                values (?, ?, ?, ?, ?, now(), ?)
                on conflict (tenant_id) do update set plan = excluded.plan, suspended = excluded.suspended,
                    reason = excluded.reason, expires_on = excluded.expires_on, updated_at = now(), updated_by = excluded.updated_by
                """, tenantId, req.plan().name(), req.suspended(), req.suspended() ? reason : null,
                req.expiresOn() == null ? null : Date.valueOf(req.expiresOn()), TenantContext.actorName());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("pharmacie", code);
        details.put("formule", req.plan().name());
        details.put("suspendu", req.suspended());
        details.put("echeance", req.expiresOn() == null ? "" : req.expiresOn().toString());
        details.put("motif", req.suspended() && reason != null ? reason : "");
        details.put("avant", before == null ? "formule " + DEFAULT_PLAN.name() + " d'office" : before.get("plan")
                + (Boolean.TRUE.equals(before.get("suspended")) ? " suspendu" : ""));
        audit.record(tenantId, "DICO_PHARMACY_ACCESS_UPDATED", "DicoAccess", tenantId, details);
        return overview().tenants().stream().filter(x -> x.tenantId().equals(tenantId)).findFirst().orElseThrow();
    }

    @Transactional
    public UserRow saveUser(UUID tenantId, UUID userId, UserRequest req) {
        tenantCode(tenantId);
        Map<String, Object> user = first(jdbc.queryForList(
                "select username from users where id = ? and tenant_id = ?", userId, tenantId));
        if (user == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Utilisateur introuvable dans cette pharmacie");
        }
        if (req.plan() == null && !req.suspended()) {
            jdbc.update("delete from dico_user_access where user_id = ?", userId);
        } else {
            jdbc.update("""
                    insert into dico_user_access (user_id, tenant_id, plan, suspended, updated_at, updated_by)
                    values (?, ?, ?, ?, now(), ?)
                    on conflict (user_id) do update set plan = excluded.plan, suspended = excluded.suspended,
                        updated_at = now(), updated_by = excluded.updated_by
                    """, userId, tenantId, req.plan() == null ? null : req.plan().name(), req.suspended(),
                    TenantContext.actorName());
        }
        Map<String, Object> details = new HashMap<>();
        details.put("utilisateur", user.get("username"));
        details.put("formule", req.plan() == null ? "celle de la pharmacie" : req.plan().name());
        details.put("suspendu", req.suspended());
        audit.record(tenantId, "DICO_USER_ACCESS_UPDATED", "User", userId, details);
        return users(tenantId).stream().filter(u -> u.userId().equals(userId)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<ContentRow> contents() {
        return jdbc.query("select content_id, access, title, kind, updated_at, updated_by from dico_content_access order by content_id",
                (rs, i) -> new ContentRow(rs.getString("content_id"), rs.getString("access"), rs.getString("title"),
                        rs.getString("kind"), instant(rs, "updated_at"), rs.getString("updated_by")));
    }

    @Transactional
    public ContentRow saveContent(String contentId, ContentRequest req) {
        checkContentId(contentId);
        jdbc.update("""
                insert into dico_content_access (content_id, access, title, kind, updated_at, updated_by)
                values (?, ?, ?, ?, now(), ?)
                on conflict (content_id) do update set access = excluded.access, title = excluded.title,
                    kind = excluded.kind, updated_at = now(), updated_by = excluded.updated_by
                """, contentId, req.access().name(), req.title(), req.kind(), TenantContext.actorName());
        audit.record(null, "DICO_CONTENT_ACCESS_UPDATED", "DicoContent", contentId,
                Map.of("niveau", req.access().name(), "titre", req.title() == null ? "" : req.title()));
        return contents().stream().filter(c -> c.contentId().equals(contentId)).findFirst().orElseThrow();
    }

    @Transactional
    public void resetContent(String contentId) {
        checkContentId(contentId);
        if (jdbc.update("delete from dico_content_access where content_id = ?", contentId) > 0) {
            audit.record(null, "DICO_CONTENT_ACCESS_RESET", "DicoContent", contentId, Map.of("niveau", "celui d'IGS Dico"));
        }
    }

    // -------------------------------------------------------------------------------------------------- outils

    private static void checkContentId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_.:-]{1,120}")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Identifiant de contenu IGS Dico invalide");
        }
    }

    private String tenantCode(UUID tenantId) {
        Map<String, Object> t = first(jdbc.queryForList("select code from tenants where id = ?", tenantId));
        if (t == null) {
            throw new ApiException(ErrorCode.TENANT_NOT_FOUND, "Pharmacie introuvable");
        }
        return (String) t.get("code");
    }

    private Map<String, Object> tenantAccess(UUID tenantId) {
        return first(jdbc.queryForList(
                "select plan, suspended, reason, expires_on from dico_tenant_access where tenant_id = ?", tenantId));
    }

    private static boolean active(String status) {
        return "ACTIVE".equals(status) || "TRIAL".equals(status);
    }

    private static Map<String, Long> byPlan() {
        Map<String, Long> m = new LinkedHashMap<>();
        for (Plan p : Plan.values()) {
            m.put(p.name(), 0L);
        }
        return m;
    }

    private static Map<String, Object> first(List<Map<String, Object>> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static LocalDate toDate(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Date d) {
            return d.toLocalDate();
        }
        if (v instanceof LocalDate d) {
            return d;
        }
        return LocalDate.parse(v.toString());
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp ts = rs.getTimestamp(col);
        return ts == null ? null : ts.toInstant();
    }
}
