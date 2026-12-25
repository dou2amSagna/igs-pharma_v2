package com.igspharma.datareset;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.datareset.DataResetPlan.Category;
import com.igspharma.datareset.DataResetPlan.Group;
import com.igspharma.datareset.DataResetPlan.Step;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.iam.user.UserManagementService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.igspharma.datareset.DataResetPlan.GROUPS;
import static com.igspharma.datareset.DataResetPlan.group;

/**
 * Réinitialisation des données d'une pharmacie (titulaire seulement) et restauration pendant la durée de conservation.
 * <p>
 * Réinitialiser : pour chaque groupe coché, chaque ligne est copiée en JSON dans {@code data_reset_rows} puis retirée
 * (ou remise à zéro : lots encore cités par une pièce gardée, réserve). Une ligne gardée qui pointe vers une ligne
 * retirée par une colonne facultative garde la trace du lien (op L) et la colonne est mise à vide ; une ligne qui en
 * dépend obligatoirement part avec elle (même groupe). Tout se fait dans une seule transaction.
 * <p>
 * Restaurer : les lignes reviennent dans l'ordre inverse (parents d'abord), avec les colonnes actuelles de la table
 * (une colonne ajoutée depuis prend sa valeur par défaut) ; un lien vers une ligne encore archivée est mis à vide et
 * noté pour être rétabli quand elle reviendra. La restauration est refusée sans rien changer si un document créé depuis
 * porte un numéro de l'archive (numérotation repartie à 1) ou, pour le stock, si le stock a bougé depuis.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DataResetService {

    static final String OWNER_ONLY = "Réservé au pharmacien titulaire";
    private static final Pattern IDENT = Pattern.compile("^[a-z_][a-z0-9_]*$");
    private static final int MAX_DEPTH = 8;
    private static final Pattern CONSTRAINT = Pattern.compile("constraint \"([a-z0-9_]+)\"");
    private static final String INSERT_ROWS =
            "insert into data_reset_rows (reset_id, tenant_id, category, table_name, op, step, row_id, row_data) ";

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final PlatformTransactionManager txManager;
    private final ObjectMapper mapper;

    @Value("${igs.data-reset.retention-days:30}")
    private int retentionDays;

    // ------------------------------------------------------------------------------------------------- réponses

    public record Headline(String label, String kind, Object value) {
    }

    public record CategoryView(String code, String label, String description, boolean defaultOn, List<String> requires,
                               long rows, List<Headline> headlines, String blocker) {
    }

    public record ArchiveCategory(String code, String label, String state, long rows, JsonNode headlines,
                                  List<String> restoreWith) {
    }

    public record ArchiveView(UUID id, String status, Instant createdAt, String createdBy, String reason,
                              boolean restartNumbering, Instant expiresAt, Instant purgedAt,
                              List<ArchiveCategory> categories, JsonNode restores) {
    }

    public record Overview(int retentionDays, List<CategoryView> categories, List<ArchiveView> archives) {
    }

    public record ResetRequest(@NotEmpty @Size(max = 20) List<String> categories, boolean restartNumbering,
                               @Size(max = 300) String reason, @NotBlank @Size(max = 200) String password) {
    }

    public record RestoreRequest(@NotEmpty @Size(max = 20) List<String> categories,
                                 @NotBlank @Size(max = 200) String password) {
    }

    // -------------------------------------------------------------------------------------------------- lecture

    /** Ce que chaque groupe retirerait aujourd'hui, ce qui empêche de le faire, et les archives de la pharmacie. */
    @Transactional(readOnly = true)
    public Overview overview() {
        requireOwner();
        UUID tenant = TenantContext.requireTenantId();
        Map<Category, String> blockers = blockers(tenant);
        List<CategoryView> out = new ArrayList<>();
        for (Group g : GROUPS) {
            out.add(new CategoryView(g.code().name(), g.label(), g.description(), g.defaultOn(),
                    g.requires().stream().map(Enum::name).toList(), rowCount(g, tenant), headlines(g, tenant),
                    blockers.get(g.code())));
        }
        return new Overview(retentionDays, out, archives(tenant));
    }

    // ------------------------------------------------------------------------------------------ réinitialisation

    @Transactional
    public ArchiveView reset(ResetRequest req) {
        User me = requireOwner();
        checkPassword(me, req.password());
        UUID tenant = TenantContext.requireTenantId();
        EnumSet<Category> chosen = parseAll(req.categories());
        for (Category c : chosen) {
            for (Category needed : group(c).requires()) {
                if (!chosen.contains(needed)) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "« " + group(c).label() + " » ne s'efface qu'avec « "
                            + group(needed).label() + " » : cochez aussi ce groupe.");
                }
            }
        }
        lock(tenant);
        Map<Category, String> blockers = blockers(tenant);
        List<String> blocked = chosen.stream().map(blockers::get).filter(Objects::nonNull).distinct().toList();
        if (!blocked.isEmpty()) {
            throw new ApiException(ErrorCode.CONFLICT, String.join(" ", blocked));
        }
        String reason = req.reason() == null || req.reason().isBlank() ? null : req.reason().trim();
        UUID id = UUID.randomUUID();
        Map<String, Object> summary = new LinkedHashMap<>();
        for (Category c : chosen) {
            summary.put(c.name(), new LinkedHashMap<>(Map.of("rows", 0L, "headlines", headlines(group(c), tenant))));
        }
        jdbc.update("""
                insert into data_resets (id, tenant_id, categories, restart_numbering, reason, summary, created_by,
                                         created_by_name, expires_at)
                values (?, ?, ?::text[], ?, ?, ?::jsonb, ?, ?, now() + make_interval(days => ?))
                """, id, tenant, pgArray(names(chosen)), req.restartNumbering(), reason, json(summary), me.getId(),
                me.fullName(), retentionDays);

        // les registres protégés (ordonnancier, écritures) ne laissent sortir que les lignes copiées dans CETTE archive
        jdbc.queryForObject("select set_config('igs.data_reset', ?, true)", String.class, id.toString());
        Ctx ctx = new Ctx(id, tenant);
        for (Group g : GROUPS) {
            if (!chosen.contains(g.code())) {
                continue;
            }
            for (Step s : g.steps()) {
                switch (s.mode()) {
                    case DELETE -> archiveDelete(ctx, g.code(), s.table(), "t.tenant_id = ?", List.of(tenant), 0);
                    case ZERO -> zero(ctx, g.code(), s, "t.tenant_id = ? and " + s.zeroWhere(), List.of(tenant));
                    case STOCK_LOTS -> stockLots(ctx, g.code(), s, tenant);
                }
            }
            if (req.restartNumbering() && !g.docTypes().isEmpty()) {
                archiveDelete(ctx, g.code(), "document_sequences", "t.tenant_id = ? and t.doc_type = any(?::text[])",
                        List.of(tenant, pgArray(g.docTypes())), 0);
            }
        }
        jdbc.queryForObject("select set_config('igs.data_reset', '', true)", String.class);

        Map<String, Long> rows = new LinkedHashMap<>();
        jdbc.query("""
                select category, count(*) as n from data_reset_rows
                where reset_id = ? and op in ('D', 'U') and table_name <> 'document_sequences' group by category
                """, rs -> {
            rows.put(rs.getString("category"), rs.getLong("n"));
        }, id);
        for (Category c : chosen) {
            @SuppressWarnings("unchecked")
            Map<String, Object> s = (Map<String, Object>) summary.get(c.name());
            s.put("rows", rows.getOrDefault(c.name(), 0L));
        }
        jdbc.update("update data_resets set summary = ?::jsonb where id = ?", json(summary), id);
        audit.record("DATA_RESET", "DataReset", id, Map.of("categories", names(chosen), "rows", rows,
                "restartNumbering", req.restartNumbering(), "reason", reason == null ? "" : reason,
                "expiresInDays", retentionDays));
        log.info("Réinitialisation {} : pharmacie {}, groupes {}, lignes {}", id, tenant, names(chosen), rows);
        return archive(tenant, id);
    }

    /** Étape courante de la réinitialisation (ordre d'effacement, inversé à la restauration). */
    private static final class Ctx {
        final UUID id;
        final UUID tenant;
        int step;

        Ctx(UUID id, UUID tenant) {
            this.id = id;
            this.tenant = tenant;
        }

        int next() {
            return ++step;
        }
    }

    /**
     * Copie puis retire les lignes de {@code table} qui répondent à {@code cond} (alias t). Avant : les lignes qui en
     * dépendent obligatoirement (colonne non facultative ou suppression en cascade) sont archivées avec elles ; celles
     * qui les citent par une colonne facultative gardent la trace du lien, colonne mise à vide.
     */
    private void archiveDelete(Ctx c, Category cat, String table, String cond, List<Object> args, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalStateException("Réinitialisation : dépendances trop profondes depuis " + table);
        }
        if (!exists(table, cond, args)) {
            return;
        }
        for (Fk fk : childrenOf(table)) {
            if (fk.child().equals(table)) {
                continue; // lien vers une ligne de la même table : retirées ensemble
            }
            String childCond = "t." + fk.column() + " in (select t." + fk.parentColumn() + " from " + table + " t where " + cond + ")";
            if (!exists(fk.child(), childCond, args)) {
                continue;
            }
            if (fk.onDelete() == 'c' || !fk.nullable()) {
                archiveDelete(c, cat, fk.child(), childCond, args, depth + 1);
            } else {
                link(c, cat, fk, childCond, args);
            }
        }
        int step = c.next();
        List<Object> head = List.of(c.id, c.tenant, cat.name(), table, step);
        if (DataResetPlan.GUARDED_TABLES.contains(table)) {
            // le déclencheur du registre vérifie que la ligne est dans l'archive avant de la laisser sortir
            int copied = jdbc.update(INSERT_ROWS + "select ?, ?, ?, ?, 'D', ?, t.id::text, to_jsonb(t) from " + table
                    + " t where " + cond, concat(head, args).toArray());
            int deleted = jdbc.update("delete from " + table + " t where " + cond + " and exists (select 1 from data_reset_rows r "
                    + "where r.reset_id = ? and r.table_name = ? and r.op = 'D' and r.row_id = t.id::text)",
                    concat(args, List.of(c.id, table)).toArray());
            if (copied != deleted) {
                throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                        "Des données ont changé pendant la réinitialisation : recommencez.");
            }
        } else {
            String rowId = hasColumn(table, "id") ? "d.id::text" : "null";
            jdbc.update("with d as (delete from " + table + " t where " + cond + " returning t.*) " + INSERT_ROWS
                    + "select ?, ?, ?, ?, 'D', ?, " + rowId + ", to_jsonb(d) from d", concat(args, head).toArray());
        }
    }

    /** Ligne gardée qui cite une ligne retirée par une colonne facultative : trace du lien, puis colonne à vide. */
    private void link(Ctx c, Category cat, Fk fk, String childCond, List<Object> args) {
        if (!hasColumn(fk.child(), "id")) {
            throw new IllegalStateException("Réinitialisation : " + fk.child() + " sans colonne id cite " + fk.parent());
        }
        int step = c.next();
        jdbc.update(INSERT_ROWS + "select ?, ?, ?, ?, 'L', ?, t.id::text, jsonb_build_object('column', ?::text, 'value', to_jsonb(t."
                        + fk.column() + ")) from " + fk.child() + " t where " + childCond,
                concat(List.of(c.id, c.tenant, cat.name(), fk.child(), step, fk.column()), args).toArray());
        jdbc.update("update " + fk.child() + " t set " + fk.column() + " = null where " + childCond, args.toArray());
    }

    /** Lignes gardées remises à zéro (copie de la ligne d'avant, op U). */
    private void zero(Ctx c, Category cat, Step s, String cond, List<Object> args) {
        int step = c.next();
        jdbc.update("with o as (select t." + s.key() + " as k, to_jsonb(t) as j from " + s.table() + " t where " + cond
                        + " for update), u as (update " + s.table() + " t set " + s.zeroSet() + " from o where t." + s.key()
                        + " = o.k) " + INSERT_ROWS + "select ?, ?, ?, ?, 'U', ?, o.k::text, o.j from o",
                concat(args, List.of(c.id, c.tenant, cat.name(), s.table(), step)).toArray());
    }

    /** Lots : retirés, sauf ceux qu'une pièce gardée cite encore (BL, inventaire, retour), gardés à zéro. */
    private void stockLots(Ctx c, Category cat, Step s, UUID tenant) {
        String referenced = childrenOf(s.table()).stream().filter(fk -> !fk.child().equals(s.table()))
                .map(fk -> "exists (select 1 from " + fk.child() + " x where x." + fk.column() + " = t." + fk.parentColumn() + ")")
                .collect(Collectors.joining(" or "));
        if (referenced.isEmpty()) {
            referenced = "false";
        }
        zero(c, cat, s, "t.tenant_id = ? and (" + referenced + ") and " + s.zeroWhere(), List.of(tenant));
        archiveDelete(c, cat, s.table(), "t.tenant_id = ? and not (" + referenced + ")", List.of(tenant), 0);
    }

    // ------------------------------------------------------------------------------------------------ restauration

    @Transactional
    public ArchiveView restore(UUID id, RestoreRequest req) {
        User me = requireOwner();
        checkPassword(me, req.password());
        UUID tenant = TenantContext.requireTenantId();
        lock(tenant);
        Map<String, Object> reset;
        try {
            reset = jdbc.queryForMap("select * from data_resets where id = ? and tenant_id = ? for update", id, tenant);
        } catch (EmptyResultDataAccessException e) {
            throw ApiException.notFound("Archive de réinitialisation");
        }
        Instant createdAt = instant(reset.get("created_at"));
        if (reset.get("purged_at") != null || instant(reset.get("expires_at")).isBefore(Instant.now())) {
            throw new ApiException(ErrorCode.CONFLICT, "Cette archive a dépassé sa durée de conservation : elle ne peut plus être restaurée.");
        }
        EnumSet<Category> archived = parseAll(strings(reset.get("categories")));
        archived.removeAll(parseAll(strings(reset.get("restored_categories"))));
        EnumSet<Category> wanted = parseAll(req.categories());
        for (Category c : wanted) {
            if (!archived.contains(c)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "« " + group(c).label() + " » n'est pas (ou plus) dans cette archive.");
            }
            for (Category with : DataResetPlan.neededToRestore(c)) {
                if (archived.contains(with) && !wanted.contains(with)) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Restaurez aussi « " + group(with).label()
                            + " » : « " + group(c).label() + " » en dépend.");
                }
            }
        }
        if (wanted.contains(Category.STOCK)) {
            stockGuard(tenant, createdAt);
        }
        String cats = pgArray(names(wanted));
        numberConflicts(id, cats);
        try {
            restoreRows(id, cats);
        } catch (DataIntegrityViolationException e) {
            throw conflict(e);
        }
        EnumSet<Category> remaining = EnumSet.copyOf(archived);
        remaining.removeAll(wanted);
        jdbc.update("""
                update data_resets set restored_categories = array(select distinct unnest(restored_categories || ?::text[])),
                       status = ?,
                       restores = restores || jsonb_build_array(jsonb_build_object('at', now(), 'by', ?::text,
                                                                                   'categories', to_jsonb(?::text[])))
                where id = ?""", cats, remaining.isEmpty() ? "RESTORED" : "PARTIAL", me.fullName(), cats, id);
        audit.record("DATA_RESTORE", "DataReset", id, Map.of("categories", names(wanted), "complete", remaining.isEmpty()));
        log.info("Restauration {} : pharmacie {}, groupes {}", id, tenant, names(wanted));
        return archive(tenant, id);
    }

    private void restoreRows(UUID id, String cats) {
        List<Map<String, Object>> groups = jdbc.queryForList("""
                select category, table_name, step, op from data_reset_rows
                where reset_id = ? and category = any(?::text[]) and op in ('D', 'U')
                group by category, table_name, step, op order by step desc""", id, cats);
        for (Map<String, Object> g : groups) {
            String category = (String) g.get("category");
            String table = safe((String) g.get("table_name"));
            int step = ((Number) g.get("step")).intValue();
            if ("U".equals(g.get("op"))) {
                restoreUpdated(id, category, table, step);
            } else if ("document_sequences".equals(table)) {
                jdbc.update("""
                        insert into document_sequences (tenant_id, doc_type, year, last_value)
                        select r.tenant_id, r.doc_type, r.year, r.last_value
                        from data_reset_rows d, jsonb_populate_record(null::document_sequences, d.row_data) r
                        where d.reset_id = ? and d.category = ? and d.table_name = 'document_sequences' and d.step = ? and d.op = 'D'
                        on conflict (tenant_id, doc_type, year)
                        do update set last_value = greatest(document_sequences.last_value, excluded.last_value)
                        """, id, category, step);
            } else {
                restoreDeleted(id, category, table, step);
            }
        }
        // liens des lignes gardées (ou revenues avant) vers les lignes qui viennent de revenir
        List<Map<String, Object>> links = jdbc.queryForList("""
                select table_name, row_data ->> 'column' as col from data_reset_rows
                where reset_id = ? and category = any(?::text[]) and op = 'L' group by 1, 2""", id, cats);
        for (Map<String, Object> l : links) {
            String table = safe((String) l.get("table_name"));
            String col = safe((String) l.get("col"));
            Fk fk = fkOf(table, col);
            if (fk == null || !hasColumn(table, "id")) {
                log.warn("Restauration {} : lien {}.{} ignoré (clé étrangère disparue)", id, table, col);
                continue;
            }
            jdbc.update("update " + table + " t set " + col + " = r." + col
                    + " from data_reset_rows d, jsonb_populate_record(null::" + table + ", jsonb_build_object(?::text, d.row_data -> 'value')) r"
                    + " where d.reset_id = ? and d.category = any(?::text[]) and d.op = 'L' and d.table_name = ?"
                    + " and d.row_data ->> 'column' = ? and t.id = d.row_id::" + type(table, "id") + " and t." + col + " is null"
                    + " and exists (select 1 from " + fk.parent() + " x where x." + fk.parentColumn() + " = r." + col + ")",
                    col, id, cats, table, col);
        }
        jdbc.update("delete from data_reset_rows where reset_id = ? and category = any(?::text[])", id, cats);
    }

    /** Lignes retirées remises en place ; un lien facultatif vers une ligne encore archivée est mis à vide et noté. */
    private void restoreDeleted(UUID id, String category, String table, int step) {
        List<String> keys = jdbc.queryForList("""
                select jsonb_object_keys(row_data) from (select row_data from data_reset_rows
                where reset_id = ? and category = ? and table_name = ? and step = ? and op = 'D' limit 1) x""",
                String.class, id, category, table, step);
        List<String> cols = columns(table).keySet().stream().filter(keys::contains).toList();
        if (cols.isEmpty()) {
            return;
        }
        List<String> exprs = new ArrayList<>();
        for (String col : cols) {
            Fk fk = fkOf(table, col);
            if (fk == null || fk.parent().equals(table)) {
                exprs.add("r." + col);
                continue;
            }
            Step lots = lotStep(fk.parent());
            if (lots != null) {
                reviveLotsAtZero(id, category, table, step, col, fk, lots);
            }
            if (!fk.nullable()) {
                requireParents(id, category, table, step, col, fk);
                exprs.add("r." + col);
                continue;
            }
            if (hasColumn(table, "id")) {
                jdbc.update(INSERT_ROWS + "select p.reset_id, p.tenant_id, p.category, ?, 'L', p.step, d.row_id, "
                                + "jsonb_build_object('column', ?::text, 'value', d.row_data -> ?::text) "
                                + "from data_reset_rows d join data_reset_rows p on p.table_name = ? and p.op = 'D' and p.row_id = d.row_data ->> ?::text "
                                + "where d.reset_id = ? and d.category = ? and d.table_name = ? and d.step = ? and d.op = 'D' "
                                + "and d.row_id is not null and d.row_data ->> ?::text is not null "
                                + "and not exists (select 1 from " + fk.parent() + " x where x." + fk.parentColumn()
                                + " = (d.row_data ->> ?::text)::" + fk.parentType() + ")",
                        table, col, col, fk.parent(), col, id, category, table, step, col, col);
            }
            exprs.add("case when r." + col + " is null or exists (select 1 from " + fk.parent() + " x where x."
                    + fk.parentColumn() + " = r." + col + ") then r." + col + " end");
        }
        jdbc.update("insert into " + table + " (" + String.join(", ", cols) + ") select " + String.join(", ", exprs)
                + " from data_reset_rows d, jsonb_populate_record(null::" + table + ", d.row_data) r"
                + " where d.reset_id = ? and d.category = ? and d.table_name = ? and d.step = ? and d.op = 'D' order by d.id",
                id, category, table, step);
    }

    private static Step lotStep(String table) {
        return GROUPS.stream().flatMap(g -> g.steps().stream())
                .filter(s -> s.mode() == DataResetPlan.Mode.STOCK_LOTS && s.table().equals(table)).findFirst().orElse(null);
    }

    /**
     * Pièce qui revient sans le stock (BL, retour, inventaire) : les lots archivés qu'elle cite reviennent à zéro (le
     * stock reste à zéro) ; leur copie passe en « ligne modifiée » pour que la restauration du stock leur rende leurs
     * quantités au lieu de les recréer.
     */
    private void reviveLotsAtZero(UUID id, String category, String table, int step, String col, Fk fk, Step lots) {
        String parent = fk.parent();
        List<String> keys = jdbc.queryForList("select jsonb_object_keys(row_data) from (select row_data from data_reset_rows "
                + "where table_name = ? and op = 'D' limit 1) x", String.class, parent);
        List<String> cols = columns(parent).keySet().stream().filter(keys::contains).toList();
        if (cols.isEmpty()) {
            return;
        }
        String values = cols.stream().map(c -> lots.revivedAtZero().getOrDefault(c, "r." + c)).collect(Collectors.joining(", "));
        jdbc.update("with need as (select distinct p.id as aid from data_reset_rows d join data_reset_rows p on p.reset_id = d.reset_id and p.table_name = ? "
                        + "and p.op = 'D' and p.row_id = d.row_data ->> ?::text where d.reset_id = ? and d.category = ? "
                        + "and d.table_name = ? and d.step = ? and d.op = 'D'), "
                        + "ins as (insert into " + parent + " (" + String.join(", ", cols) + ") select " + values
                        + " from data_reset_rows p join need on need.aid = p.id, jsonb_populate_record(null::" + parent
                        + ", p.row_data) r where not exists (select 1 from " + parent + " x where x." + lots.key() + " = r." + lots.key() + ")) "
                        + "update data_reset_rows p set op = 'U' from need where p.id = need.aid",
                parent, col, id, category, table, step);
    }

    /** Lien obligatoire vers une ligne encore archivée (ou disparue) : on dit quel groupe restaurer avec. */
    private void requireParents(UUID id, String category, String table, int step, String col, Fk fk) {
        List<Map<String, Object>> missing = jdbc.queryForList("select coalesce(p.category, '') as category, count(*) as n "
                        + "from data_reset_rows d left join data_reset_rows p on p.table_name = ? and p.op = 'D' "
                        + "and p.row_id = d.row_data ->> ?::text where d.reset_id = ? and d.category = ? and d.table_name = ? "
                        + "and d.step = ? and d.op = 'D' and d.row_data ->> ?::text is not null and not exists (select 1 from "
                        + fk.parent() + " x where x." + fk.parentColumn() + " = (d.row_data ->> ?::text)::" + fk.parentType()
                        + ") group by 1",
                fk.parent(), col, id, category, table, step, col, col);
        if (missing.isEmpty()) {
            return;
        }
        Category mine = DataResetPlan.parse(category);
        Category needed = DataResetPlan.parse((String) missing.getFirst().get("category"));
        String what = mine == null ? table : group(mine).label();
        throw new ApiException(ErrorCode.CONFLICT, needed == null
                ? "Restauration impossible : « " + what + " » cite des données qui n'existent plus (" + fk.parent() + ")."
                : "Restauration impossible : « " + what + " » dépend de « " + group(needed).label()
                + " », encore archivé : restaurez-les ensemble.");
    }

    /** Lignes remises à zéro : valeurs d'avant reprises (quantités du lot, boîtes en réserve). */
    private void restoreUpdated(UUID id, String category, String table, int step) {
        Step s = GROUPS.stream().flatMap(g -> g.steps().stream()).filter(x -> x.table().equals(table) && x.key() != null)
                .findFirst().orElseThrow(() -> new IllegalStateException("Restauration : " + table + " sans remise à zéro prévue"));
        String sets = s.restoreColumns().stream().filter(col -> hasColumn(table, col)).map(col -> col + " = r." + col)
                .collect(Collectors.joining(", "));
        jdbc.update("update " + table + " t set " + sets + " from data_reset_rows d, jsonb_populate_record(null::" + table
                        + ", d.row_data) r where d.reset_id = ? and d.category = ? and d.table_name = ? and d.step = ?"
                        + " and d.op = 'U' and t." + s.key() + " = r." + s.key(),
                id, category, table, step);
    }

    /** Stock : on ne remet pas l'ancien stock par-dessus un stock qui a bougé depuis (inventaire, BL, vente...). */
    private void stockGuard(UUID tenant, Instant since) {
        Timestamp at = Timestamp.from(since);
        Long moved = jdbc.queryForObject("""
                select (select count(*) from stock_movements where tenant_id = ? and created_at > ?)
                     + (select count(*) from batches where tenant_id = ? and (created_at > ? or updated_at > ?))
                     + (select count(*) from reserve_transfers where tenant_id = ? and created_at > ?)
                """, Long.class, tenant, at, tenant, at, at, tenant, at);
        if (moved != null && moved > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "Le stock a changé depuis la réinitialisation (inventaire, BL, vente ou "
                    + "ajustement) : remettre l'ancien stock fausserait le stock actuel. Les autres groupes peuvent être restaurés.");
        }
    }

    /** Numérotation repartie à 1 : un document créé depuis peut porter un numéro de l'archive. */
    private void numberConflicts(UUID id, String cats) {
        List<String> tables = jdbc.queryForList("""
                select distinct table_name from data_reset_rows where reset_id = ? and category = any(?::text[]) and op = 'D'
                """, String.class, id, cats);
        List<String> found = new ArrayList<>();
        for (String table : tables) {
            if (!IDENT.matcher(table).matches() || !hasColumn(table, "number") || !hasColumn(table, "tenant_id")) {
                continue;
            }
            found.addAll(jdbc.queryForList("select d.row_data ->> 'number' from data_reset_rows d where d.reset_id = ? "
                    + "and d.category = any(?::text[]) and d.table_name = ? and d.op = 'D' and exists (select 1 from " + table
                    + " x where x.tenant_id = d.tenant_id and x.number = (d.row_data ->> 'number')::" + type(table, "number") + ") limit 3", String.class, id, cats, table));
        }
        if (!found.isEmpty()) {
            throw new ApiException(ErrorCode.CONFLICT, "Restauration impossible : la numérotation a repris à 1 depuis la "
                    + "réinitialisation et des documents récents portent déjà des numéros de l'archive (ex. "
                    + String.join(", ", found.subList(0, Math.min(5, found.size()))) + "). Rien n'a été restauré.");
        }
    }

    private ApiException conflict(DataIntegrityViolationException e) {
        // message PostgreSQL : ... violates unique constraint "ux_..." / on table "..." / Detail: Key (...)=(...)
        String text = Objects.toString(e.getMostSpecificCause().getMessage(), "");
        Matcher m = CONSTRAINT.matcher(text);
        String where = m.find() ? " (" + m.group(1) + ")" : "";
        log.warn("Restauration refusée : {}", text);
        return new ApiException(ErrorCode.CONFLICT, "Restauration impossible : une donnée créée depuis la réinitialisation "
                + "entre en conflit avec l'archive" + where + ". Rien n'a été restauré.");
    }

    // ------------------------------------------------------------------------------------------------ conservation

    /** Chaque nuit : copies effacées au-delà de la durée de conservation (toutes pharmacies). */
    @Scheduled(cron = "${igs.data-reset.purge-cron:0 45 3 * * *}", zone = "Africa/Dakar")
    public void purgeExpired() {
        Integer n = TenantContext.call(TenantContext.system(null, null),
                () -> new TransactionTemplate(txManager).execute(s -> purge(Instant.now())));
        if (n != null && n > 0) {
            log.info("Réinitialisations : {} archive(s) arrivée(s) à échéance effacée(s)", n);
        }
    }

    int purge(Instant now) {
        Timestamp at = Timestamp.from(now);
        jdbc.update("""
                delete from data_reset_rows r using data_resets d
                where r.reset_id = d.id and d.purged_at is null and d.expires_at < ?""", at);
        return jdbc.update("""
                update data_resets set purged_at = ?, status = case when status = 'RESTORED' then status else 'EXPIRED' end
                where purged_at is null and expires_at < ?""", at, at);
    }

    // ------------------------------------------------------------------------------------------------ outils

    private User requireOwner() {
        if (TenantContext.get().actorType() != TenantContext.ActorType.USER || TenantContext.actorId() == null) {
            throw new ApiException(ErrorCode.FORBIDDEN, OWNER_ONLY);
        }
        User me = users.findById(TenantContext.actorId()).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, OWNER_ONLY));
        if (me.getRoles().stream().noneMatch(r -> UserManagementService.TITULAIRE.equals(r.getCode()))) {
            throw new ApiException(ErrorCode.FORBIDDEN, OWNER_ONLY);
        }
        return me;
    }

    private void checkPassword(User me, String password) {
        if (password == null || !passwordEncoder.matches(password, me.getPasswordHash())) {
            // pas INVALID_CREDENTIALS (401) : l'application croirait la session expirée
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mot de passe incorrect : rien n'a été fait.");
        }
    }

    /** Une seule réinitialisation ou restauration à la fois par pharmacie. */
    private void lock(UUID tenant) {
        jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?, 0))::text", String.class, "data-reset:" + tenant);
    }

    private Map<Category, String> blockers(UUID tenant) {
        Map<Category, String> out = new EnumMap<>(Category.class);
        long tills = count("select count(*) from cash_sessions where tenant_id = ? and status = 'OPEN'", tenant);
        if (tills > 0) {
            String m = tills + " caisse(s) encore ouverte(s) : fermez-les (Caisse & sessions) avant de réinitialiser.";
            out.put(Category.SALES, m);
            out.put(Category.SESSIONS, m);
        }
        long inventories = count("select count(*) from inventory_campaigns where tenant_id = ? and status = 'IN_PROGRESS'", tenant);
        if (inventories > 0) {
            String m = "Un inventaire est en cours : validez-le ou annulez-le d'abord.";
            out.put(Category.INVENTORIES, m);
            out.put(Category.STOCK, m);
        }
        long controls = count("select count(*) from stock_controls where tenant_id = ? and status = 'OPEN'", tenant);
        if (controls > 0) {
            String m = "Un contrôle de stock est en cours : terminez-le d'abord.";
            out.merge(Category.INVENTORIES, m, (a, b) -> a + " " + b);
            out.merge(Category.STOCK, m, (a, b) -> a + " " + b);
        }
        long depots = count("select count(*) from depot_sessions where tenant_id = ? and closed_at is null", tenant);
        if (depots > 0) {
            out.put(Category.DEPOTS, depots + " caisse(s) de dépôt encore ouverte(s) : fermez-les d'abord.");
        }
        return out;
    }

    private long rowCount(Group g, UUID tenant) {
        long n = 0;
        for (Step s : g.steps()) {
            String where = s.mode() == DataResetPlan.Mode.ZERO ? " and " + s.zeroWhere() : "";
            n += count("select count(*) from " + s.table() + " t where t.tenant_id = ?" + where, tenant);
        }
        return n;
    }

    private List<Headline> headlines(Group g, UUID tenant) {
        List<Headline> out = new ArrayList<>();
        for (DataResetPlan.Headline h : g.headlines()) {
            Object v = jdbc.queryForObject(h.sql(), Object.class, tenant);
            if (v instanceof Timestamp ts) {
                v = ts.toInstant();
            } else if (v instanceof OffsetDateTime odt) {
                v = odt.toInstant();
            } else if (v instanceof Number num) {
                v = num.longValue();
            }
            out.add(new Headline(h.label(), h.kind(), v));
        }
        return out;
    }

    private List<ArchiveView> archives(UUID tenant) {
        List<UUID> ids = jdbc.queryForList("select id from data_resets where tenant_id = ? order by created_at desc limit 20",
                UUID.class, tenant);
        return ids.stream().map(id -> archive(tenant, id)).toList();
    }

    private ArchiveView archive(UUID tenant, UUID id) {
        Map<String, Object> r = jdbc.queryForMap("select * from data_resets where id = ? and tenant_id = ?", id, tenant);
        EnumSet<Category> cats = parseAll(strings(r.get("categories")));
        EnumSet<Category> restored = parseAll(strings(r.get("restored_categories")));
        boolean purged = r.get("purged_at") != null;
        JsonNode summary = tree(r.get("summary"));
        EnumSet<Category> stillArchived = EnumSet.copyOf(cats);
        stillArchived.removeAll(restored);
        List<ArchiveCategory> out = new ArrayList<>();
        for (Category c : cats) {
            String state = restored.contains(c) ? "RESTORED" : purged ? "EXPIRED" : "ARCHIVED";
            List<String> with = "ARCHIVED".equals(state) ? DataResetPlan.neededToRestore(c).stream()
                    .filter(stillArchived::contains).map(Enum::name).toList() : List.of();
            JsonNode s = summary.path(c.name());
            out.add(new ArchiveCategory(c.name(), group(c).label(), state, s.path("rows").asLong(0), s.path("headlines"), with));
        }
        return new ArchiveView(id, (String) r.get("status"), instant(r.get("created_at")), (String) r.get("created_by_name"),
                (String) r.get("reason"), Boolean.TRUE.equals(r.get("restart_numbering")), instant(r.get("expires_at")),
                r.get("purged_at") == null ? null : instant(r.get("purged_at")), out, tree(r.get("restores")));
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private boolean exists(String table, String cond, List<Object> args) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from " + table + " t where " + cond + ")",
                Boolean.class, args.toArray()));
    }

    private static EnumSet<Category> parseAll(Collection<String> codes) {
        EnumSet<Category> out = EnumSet.noneOf(Category.class);
        for (String code : codes == null ? List.<String>of() : codes) {
            Category c = DataResetPlan.parse(code);
            if (c == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Groupe de données inconnu : " + code);
            }
            out.add(c);
        }
        return out;
    }

    private static List<String> names(Collection<Category> cats) {
        return cats.stream().map(Enum::name).toList();
    }

    private static String pgArray(Collection<String> values) {
        return values.stream().map(v -> {
            if (!v.matches("^[A-Za-z0-9_]+$")) {
                throw new IllegalArgumentException(v);
            }
            return v;
        }).collect(Collectors.joining(",", "{", "}"));
    }

    private static List<Object> concat(List<Object> a, List<Object> b) {
        List<Object> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static List<String> strings(Object pgArray) {
        if (pgArray == null) {
            return List.of();
        }
        try {
            Object a = pgArray instanceof Array arr ? arr.getArray() : pgArray;
            return a instanceof String[] s ? List.of(s) : List.of();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Instant instant(Object v) {
        if (v instanceof Timestamp ts) {
            return ts.toInstant();
        }
        if (v instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (v instanceof Instant i) {
            return i;
        }
        return null;
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode tree(Object pg) {
        try {
            return pg == null ? mapper.createObjectNode() : mapper.readTree(pg.toString());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String safe(String ident) {
        if (ident == null || !IDENT.matcher(ident).matches()) {
            throw new IllegalStateException("Nom de table ou de colonne inattendu : " + ident);
        }
        return ident;
    }

    // ------------------------------------------------------------------------------------- schéma (mis en cache)

    /** Clé étrangère à une colonne : table qui cite, colonne, table citée, colonne et type cités, cascade, facultative. */
    record Fk(String child, String column, String parent, String parentColumn, String parentType, char onDelete,
              boolean nullable) {
    }

    private volatile List<Fk> fkCache;
    private volatile Map<String, Map<String, String>> columnCache;

    private List<Fk> fks() {
        List<Fk> f = fkCache;
        if (f == null) {
            f = jdbc.query("""
                    select c.conrelid::regclass::text as child, a.attname::text as col, c.confrelid::regclass::text as parent,
                           pa.attname::text as pcol, format_type(pa.atttypid, pa.atttypmod) as ptype,
                           c.confdeltype::text as del, not a.attnotnull as nullable
                    from pg_constraint c
                    join pg_attribute a on a.attrelid = c.conrelid and a.attnum = c.conkey[1]
                    join pg_attribute pa on pa.attrelid = c.confrelid and pa.attnum = c.confkey[1]
                    where c.contype = 'f' and cardinality(c.conkey) = 1 and c.connamespace = 'public'::regnamespace
                    """, (rs, i) -> new Fk(rs.getString("child"), rs.getString("col"), rs.getString("parent"),
                    rs.getString("pcol"), rs.getString("ptype"), rs.getString("del").charAt(0), rs.getBoolean("nullable")))
                    .stream().filter(k -> IDENT.matcher(k.child()).matches() && IDENT.matcher(k.parent()).matches()
                            && IDENT.matcher(k.column()).matches() && IDENT.matcher(k.parentColumn()).matches()
                            && k.parentType().matches("^[a-z ]+(\\(\\d+(,\\d+)?\\))?$"))
                    .toList();
            fkCache = f;
        }
        return f;
    }

    private List<Fk> childrenOf(String table) {
        return fks().stream().filter(k -> k.parent().equals(table)).toList();
    }

    private Fk fkOf(String table, String column) {
        return fks().stream().filter(k -> k.child().equals(table) && k.column().equals(column)).findFirst().orElse(null);
    }

    /** Colonnes de la table dans l'ordre, avec leur type. */
    private Map<String, String> columns(String table) {
        Map<String, Map<String, String>> c = columnCache;
        if (c == null) {
            Map<String, Map<String, String>> all = new LinkedHashMap<>();
            jdbc.query("""
                    select c.relname::text as t, a.attname::text as col, format_type(a.atttypid, a.atttypmod) as type
                    from pg_attribute a join pg_class c on c.oid = a.attrelid
                    where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p') and a.attnum > 0 and not a.attisdropped
                    order by c.relname, a.attnum
                    """, rs -> {
                all.computeIfAbsent(rs.getString("t"), k -> new LinkedHashMap<>()).put(rs.getString("col"), rs.getString("type"));
            });
            c = all;
            columnCache = c;
        }
        return c.getOrDefault(table, Map.of());
    }

    private boolean hasColumn(String table, String column) {
        return columns(table).containsKey(column);
    }

    private String type(String table, String column) {
        String t = columns(table).get(column);
        if (t == null || !t.matches("^[a-z ]+(\\(\\d+(,\\d+)?\\))?$")) {
            throw new IllegalStateException("Type inattendu pour " + table + "." + column + " : " + t);
        }
        return t;
    }

    /** Tables des groupes (pour le test de classement). */
    static Set<String> planTables() {
        return new LinkedHashSet<>(DataResetPlan.resetTables());
    }
}
