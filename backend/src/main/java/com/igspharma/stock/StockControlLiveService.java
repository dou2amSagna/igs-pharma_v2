package com.igspharma.stock;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.scanner.ScannerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Contrôle de stock après caisse à plusieurs.
 * <ul>
 *   <li>Le contrôle reste ouvert (OPEN) tant que l'équipe compte : la liste des produits à compter est commune (produits
 *       vendus pendant une caisse, ou ajoutés à la main).</li>
 *   <li>On ajoute des compteurs par QR code (téléphone, sans compte, nom tapé ; valable 12 h) ou depuis un autre poste
 *       (utilisateur connecté). Le même nom retrouve le même compteur et ses comptages.</li>
 *   <li>Un compteur a un comptage par produit (le recompter remplace le sien). Le second compteur d'un produit doit
 *       choisir : remplacer le comptage de l'autre, ou ajouter (boîtes rangées ailleurs). Rien ne s'additionne sans ce
 *       choix : c'est le garde-fou contre les doubles comptages.</li>
 *   <li>On compte à l'aveugle : le stock du logiciel n'est jamais montré aux compteurs.</li>
 *   <li>La validation (une seule fois) additionne les comptages de chaque produit et crée les lignes du contrôle,
 *       comme un contrôle fait seul (écarts au titulaire). Les téléphones sont alors déconnectés.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class StockControlLiveService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration QR_VALIDITY = Duration.ofHours(12);
    /** Nom de compteur comparé sans casse ni espaces en trop. */
    private static final String NORM = "lower(regexp_replace(trim(%s), '\\s+', ' ', 'g'))";

    public record CountEntry(@NotNull UUID productId, @Min(0) int boxes, @Min(0) Integer units) {
    }

    public record OpenRequest(StockControlService.Scope scope, UUID sessionId, UUID referenceSessionId,
                              @Size(max = 300) List<UUID> productIds, @Size(max = 300) List<@Valid CountEntry> counts) {
    }

    /** @param mode REPLACE : remplace le comptage des autres compteurs ; ADD : boîtes rangées ailleurs, s'ajoutent */
    public record CountRequest(@NotNull UUID productId, @Min(0) int boxes, @Min(0) Integer units,
                               @Pattern(regexp = "REPLACE|ADD") String mode) {
    }

    public record ItemsRequest(@NotEmpty @Size(max = 300) List<UUID> productIds) {
    }

    public record CloseRequest(Boolean dropUncounted) {
    }

    public record JoinRequest(@Size(max = 200) String token, @Size(max = 120) String name) {
    }

    public record QrResponse(String token, Instant expiresAt, List<String> lanUrls) {
    }

    public record CountRow(UUID id, UUID counterId, String counterName, Integer boxes, Integer units, boolean elsewhere,
                           Instant countedAt, boolean mine) {
    }

    public record ItemRow(UUID productId, String productName, String rack, int unitsPerBox, String unitName,
                          List<CountRow> counts) {
    }

    public record CounterRow(UUID id, String name, String via, boolean finished, boolean disconnected, Instant lastSeen,
                             int entries, boolean me) {
    }

    public record LiveResponse(UUID id, String number, StockControlService.Scope scope, String status, String openedBy,
                               Instant createdAt, UUID referenceSessionId, String referenceSession, boolean qrActive,
                               Instant qrExpiresAt, int itemsCount, int countedCount, List<CounterRow> counters,
                               List<ItemRow> items, String me) {
    }

    public record OpenSummary(UUID id, String number, StockControlService.Scope scope, String openedBy, Instant createdAt,
                              String referenceSession, int itemsCount, int countedCount, int counters) {
    }

    /** Compteur identifié (téléphone par son jeton, poste par l'utilisateur connecté). */
    record Counter(UUID id, UUID tenantId, UUID controlId, String name, String via) {
    }

    private final JdbcTemplate jdbc;
    private final StockControlService controls;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    private static String newToken() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String clean(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        return n.substring(0, Math.min(120, n.length()));
    }

    private void requireOpen(UUID controlId) {
        List<String> st = jdbc.queryForList("select status from stock_controls where id = ?", String.class, controlId);
        if (st.isEmpty()) {
            throw ApiException.notFound("Contrôle de stock");
        }
        if (!"OPEN".equals(st.get(0))) {
            throw new ApiException(ErrorCode.CONFLICT, "Ce contrôle est déjà validé ou annulé");
        }
    }

    // ================================================================== côté postes (connecté)

    /** Ouvre un contrôle à plusieurs avec la liste en cours ; le poste qui l'ouvre en est le premier compteur. */
    @Transactional
    public LiveResponse open(OpenRequest req) {
        List<String> already = jdbc.queryForList("select number from stock_controls where status = 'OPEN' order by created_at limit 1",
                String.class);
        if (!already.isEmpty()) {
            throw new ApiException(ErrorCode.CONFLICT, "Un contrôle à plusieurs est déjà en cours (" + already.get(0)
                    + ") : rejoignez-le ou validez-le d'abord", Map.of("number", already.get(0)));
        }
        if (req.referenceSessionId() != null && jdbc.queryForObject("select count(*) from cash_sessions where id = ?",
                Integer.class, req.referenceSessionId()) == 0) {
            throw ApiException.notFound("Caisse");
        }
        StockControlService.Scope scope = req.scope() == null ? StockControlService.Scope.SHELF : req.scope();
        UUID id = UUID.randomUUID();
        String number = numbers.next(DocumentNumberService.DocType.CTL);
        jdbc.update("""
                insert into stock_controls (id, tenant_id, number, scope, status, session_id, user_id, user_name, reference_session_id)
                values (?, ?, ?, ?, 'OPEN', ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), number, scope.name(), req.sessionId(), TenantContext.actorId(),
                TenantContext.actorName(), req.referenceSessionId());
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        if (req.productIds() != null) {
            ids.addAll(req.productIds());
        }
        if (req.counts() != null) {
            req.counts().forEach(c -> ids.add(c.productId()));
        }
        addItemsInternal(id, new ArrayList<>(ids), TenantContext.actorName());
        Counter me = pcCounter(id);
        if (req.counts() != null) {
            for (CountEntry c : req.counts()) {
                count(me, new CountRequest(c.productId(), c.boxes(), c.units(), null));
            }
        }
        audit.record("STOCK_CONTROL_OPENED", "StockControl", id, Map.of("number", number, "items", ids.size()));
        return live(id);
    }

    /** Contrôles à plusieurs en cours (un autre poste propose de les rejoindre). */
    @Transactional(readOnly = true)
    public List<OpenSummary> openList() {
        return jdbc.query("""
                select c.id, c.number, c.scope, c.user_name, c.created_at, s.number, s.team, s.cashier_name, s.closed_at,
                       (select count(*) from stock_control_items i where i.control_id = c.id),
                       (select count(distinct k.product_id) from stock_control_counts k where k.control_id = c.id),
                       (select count(*) from stock_control_counters n where n.control_id = c.id and not n.disconnected)
                from stock_controls c left join cash_sessions s on s.id = c.reference_session_id
                where c.status = 'OPEN' order by c.created_at
                """, (rs, i) -> new OpenSummary(rs.getObject(1, UUID.class), rs.getString(2),
                StockControlService.Scope.valueOf(rs.getString(3)), rs.getString(4), rs.getTimestamp(5).toInstant(),
                rs.getString(6) == null ? null : StockControlService.label(rs.getString(6), rs.getString(7), rs.getString(8),
                        rs.getTimestamp(9)), rs.getInt(10), rs.getInt(11), rs.getInt(12)));
    }

    @Transactional(readOnly = true)
    public LiveResponse live(UUID id) {
        UUID me = TenantContext.actorId();
        List<UUID> mine = me == null ? List.of() : jdbc.queryForList(
                "select id from stock_control_counters where control_id = ? and user_id = ? and via = 'pc'", UUID.class, id, me);
        return view(id, mine.isEmpty() ? null : mine.get(0), true);
    }

    @Transactional
    public LiveResponse addItems(UUID id, ItemsRequest req) {
        requireOpen(id);
        addItemsInternal(id, req.productIds(), TenantContext.actorName());
        return live(id);
    }

    @Transactional
    public LiveResponse removeItem(UUID id, UUID productId) {
        requireOpen(id);
        int counts = jdbc.update("delete from stock_control_counts where control_id = ? and product_id = ?", id, productId);
        jdbc.update("delete from stock_control_items where control_id = ? and product_id = ?", id, productId);
        audit.record("STOCK_CONTROL_ITEM_REMOVED", "StockControl", id, Map.of("product", productId.toString(), "counts", counts));
        return live(id);
    }

    /** Comptage saisi sur un poste : compteur au nom de l'utilisateur connecté. */
    @Transactional
    public Map<String, Object> countHere(UUID id, CountRequest req) {
        requireOpen(id);
        return count(pcCounter(id), req);
    }

    /** Comptage retiré par un responsable (erreur de saisie) : le produit redevient à compter s'il n'en a plus. */
    @Transactional
    public LiveResponse removeCount(UUID id, UUID countId) {
        requireOpen(id);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select k.counter_name, k.counted_boxes, k.counted_units, i.product_name
                from stock_control_counts k join stock_control_items i on i.control_id = k.control_id and i.product_id = k.product_id
                where k.id = ? and k.control_id = ?
                """, countId, id);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Comptage");
        }
        jdbc.update("delete from stock_control_counts where id = ?", countId);
        Map<String, Object> r = rows.get(0);
        audit.record("STOCK_CONTROL_COUNT_REMOVED", "StockControl", id, Map.of("count", countId.toString(),
                "product", String.valueOf(r.get("product_name")), "counter", String.valueOf(r.get("counter_name")),
                "boxes", r.get("counted_boxes"), "units", r.get("counted_units")));
        return live(id);
    }

    /** QR code commun pour relier des téléphones (12 h, désactivé à la validation ou à l'annulation). */
    @Transactional
    public QrResponse qr(UUID id) {
        requireOpen(id);
        String token = newToken();
        Instant expires = Instant.now().plus(QR_VALIDITY);
        jdbc.update("update stock_controls set qr_token_hash = ?, qr_expires_at = ? where id = ?", hash(token),
                Timestamp.from(expires), id);
        audit.record("STOCK_CONTROL_QR_OPENED", "StockControl", id, Map.of("expiresAt", expires.toString()));
        return new QrResponse(token, expires, ScannerService.lanUrls());
    }

    @Transactional
    public LiveResponse disconnect(UUID id, UUID counterId) {
        if (jdbc.update("update stock_control_counters set disconnected = true, token_hash = null where id = ? and control_id = ?",
                counterId, id) == 0) {
            throw ApiException.notFound("Compteur");
        }
        return live(id);
    }

    /**
     * Validation : comptages additionnés par produit (boîtes + unités de la boîte entamée), lignes et écarts comme un
     * contrôle fait seul. Les produits de la liste restés sans comptage bloquent la validation, sauf s'ils sont retirés
     * ({@code dropUncounted}).
     */
    @Transactional
    public StockControlService.ControlResponse close(UUID id, CloseRequest req) {
        requireOpen(id);
        List<String> uncounted = jdbc.queryForList("""
                select i.product_name from stock_control_items i
                where i.control_id = ? and not exists (select 1 from stock_control_counts k where k.control_id = i.control_id
                                                                                       and k.product_id = i.product_id)
                order by i.product_name
                """, String.class, id);
        if (!uncounted.isEmpty() && !(req != null && Boolean.TRUE.equals(req.dropUncounted()))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, uncounted.size() + " produit(s) pas encore compté(s) : "
                    + String.join(", ", uncounted.stream().limit(5).toList()) + (uncounted.size() > 5 ? "…" : ""),
                    Map.of("uncounted", uncounted));
        }
        Map<UUID, BigDecimal> counted = new LinkedHashMap<>();
        jdbc.query("""
                select k.product_id, sum(k.counted_boxes) as b, sum(k.counted_units) as u,
                       case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end as upb
                from stock_control_counts k join products p on p.id = k.product_id
                where k.control_id = ? group by k.product_id, p.retail_enabled, p.units_per_box
                """, rs -> {
            int upb = rs.getInt("upb");
            long units = rs.getLong("b") * upb + rs.getLong("u");
            counted.put(rs.getObject("product_id", UUID.class),
                    BigDecimal.valueOf(units).divide(BigDecimal.valueOf(upb), 2, RoundingMode.HALF_UP));
        }, id);
        if (counted.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucun produit compté : comptez au moins un produit ou annulez le contrôle");
        }
        String names = String.join(", ", jdbc.queryForList("""
                select distinct n.name from stock_control_counters n
                where n.control_id = ? and exists (select 1 from stock_control_counts k where k.counter_id = n.id)
                order by n.name
                """, String.class, id));
        jdbc.update("delete from stock_control_items i where i.control_id = ? and not exists (select 1 from stock_control_counts k "
                + "where k.control_id = i.control_id and k.product_id = i.product_id)", id);
        // le jeton est gardé : le téléphone affiche « contrôle validé » (ou annulé) au lieu de redemander le QR code
        jdbc.update("update stock_control_counters set disconnected = true where control_id = ?", id);
        return controls.closeOpen(id, counted, names);
    }

    @Transactional
    public void cancel(UUID id) {
        requireOpen(id);
        jdbc.update("update stock_controls set status = 'CANCELLED', closed_at = now(), closed_by = ?, qr_token_hash = null where id = ?",
                TenantContext.actorName(), id);
        // le jeton est gardé : le téléphone affiche « contrôle validé » (ou annulé) au lieu de redemander le QR code
        jdbc.update("update stock_control_counters set disconnected = true where control_id = ?", id);
        audit.record("STOCK_CONTROL_CANCELLED", "StockControl", id, Map.of());
    }

    private void addItemsInternal(UUID id, List<UUID> productIds, String by) {
        if (productIds == null || productIds.isEmpty()) {
            return;
        }
        List<UUID> distinct = new ArrayList<>(new LinkedHashSet<>(productIds));
        List<Map<String, Object>> found = jdbc.queryForList("select id, name from products where id in ("
                + String.join(", ", java.util.Collections.nCopies(distinct.size(), "?")) + ") and track_stock and status <> 'MERGED'",
                distinct.toArray());
        if (found.size() < distinct.size()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Article introuvable ou sans suivi de stock");
        }
        UUID tenant = TenantContext.requireTenantId();
        for (Map<String, Object> p : found) {
            jdbc.update("""
                    insert into stock_control_items (id, tenant_id, control_id, product_id, product_name, added_by)
                    values (?, ?, ?, ?, ?, ?) on conflict (control_id, product_id) do nothing
                    """, UUID.randomUUID(), tenant, id, p.get("id"), p.get("name"), by);
        }
    }

    /** Compteur du poste : un par utilisateur connecté et par contrôle. */
    private Counter pcCounter(UUID id) {
        UUID me = TenantContext.actorId();
        String name = clean(TenantContext.actorName() == null ? "Poste" : TenantContext.actorName());
        if (me != null) {
            List<UUID> found = jdbc.queryForList("select id from stock_control_counters where control_id = ? and user_id = ? and via = 'pc'",
                    UUID.class, id, me);
            if (!found.isEmpty()) {
                jdbc.update("update stock_control_counters set last_seen = now(), disconnected = false where id = ?", found.get(0));
                return new Counter(found.get(0), TenantContext.requireTenantId(), id, name, "pc");
            }
        }
        UUID cid = UUID.randomUUID();
        jdbc.update("""
                insert into stock_control_counters (id, tenant_id, control_id, via, user_id, name, last_seen)
                values (?, ?, ?, 'pc', ?, ?, now())
                """, cid, TenantContext.requireTenantId(), id, me, name);
        return new Counter(cid, TenantContext.requireTenantId(), id, name, "pc");
    }

    /**
     * Enregistre le comptage d'un compteur. Si un autre compteur a déjà compté ce produit, il faut choisir : REPLACE
     * (le comptage de l'autre est retiré) ou ADD (boîtes rangées ailleurs) ; sinon refus ALREADY_COUNTED avec ses chiffres.
     */
    private Map<String, Object> count(Counter c, CountRequest req) {
        List<Map<String, Object>> prod = jdbc.queryForList("""
                select name, case when retail_enabled then greatest(units_per_box, 1) else 1 end as upb
                from products where id = ? and track_stock and status <> 'MERGED'
                """, req.productId());
        if (prod.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Article introuvable ou sans suivi de stock");
        }
        int upb = ((Number) prod.get(0).get("upb")).intValue();
        long total = (long) req.boxes() * upb + (req.units() == null || upb == 1 ? 0 : req.units());
        int boxes = (int) (total / upb);
        int units = (int) (total % upb);
        addItemsInternal(c.controlId(), List.of(req.productId()), c.name());
        List<Map<String, Object>> others = jdbc.queryForList("""
                select id, counter_name, counted_boxes, counted_units, counted_at from stock_control_counts
                where control_id = ? and product_id = ? and counter_id <> ? order by counted_at
                """, c.controlId(), req.productId(), c.id());
        boolean mineExists = jdbc.queryForObject("select count(*) from stock_control_counts where control_id = ? and product_id = ? and counter_id = ?",
                Integer.class, c.controlId(), req.productId(), c.id()) > 0;
        boolean elsewhere = false;
        if (!others.isEmpty() && !mineExists && req.mode() == null) {
            List<Map<String, Object>> list = others.stream().map(o -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", o.get("counter_name"));
                m.put("boxes", o.get("counted_boxes"));
                m.put("units", o.get("counted_units"));
                m.put("at", ((Timestamp) o.get("counted_at")).toInstant());
                return m;
            }).toList();
            throw new ApiException(ErrorCode.ALREADY_COUNTED, prod.get(0).get("name") + " déjà compté par "
                    + others.stream().map(o -> String.valueOf(o.get("counter_name"))).collect(Collectors.joining(", ")),
                    Map.of("others", list, "unitsPerBox", upb));
        }
        if ("REPLACE".equals(req.mode()) && !others.isEmpty()) {
            for (Map<String, Object> o : others) {
                jdbc.update("delete from stock_control_counts where id = ?", o.get("id"));
            }
            audit.record("STOCK_CONTROL_COUNT_REPLACED", "StockControl", c.controlId(), Map.of("product", String.valueOf(prod.get(0).get("name")),
                    "by", c.name(), "replaced", others.stream().map(o -> o.get("counter_name") + " " + o.get("counted_boxes") + "/"
                            + o.get("counted_units")).collect(Collectors.joining(", "))));
        } else if ("ADD".equals(req.mode()) && !others.isEmpty()) {
            elsewhere = true;
        }
        jdbc.update("""
                insert into stock_control_counts (id, tenant_id, control_id, product_id, counter_id, counter_name, counted_boxes,
                                                  counted_units, elsewhere)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (control_id, product_id, counter_id) do update
                    set counted_boxes = excluded.counted_boxes, counted_units = excluded.counted_units, counted_at = now(),
                        elsewhere = stock_control_counts.elsewhere or excluded.elsewhere
                """, UUID.randomUUID(), c.tenantId(), c.controlId(), req.productId(), c.id(), c.name(), boxes, units, elsewhere);
        jdbc.update("update stock_control_counters set last_seen = now(), finished = false where id = ?", c.id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("productId", req.productId());
        out.put("boxes", boxes);
        out.put("units", units);
        out.put("elsewhere", elsewhere);
        return out;
    }

    /**
     * Vue commune du contrôle. {@code full} : quantités de tous les compteurs (poste) ; sinon (téléphone) seulement les
     * siennes, et le nom des autres compteurs du produit.
     */
    private LiveResponse view(UUID id, UUID meCounter, boolean full) {
        List<Map<String, Object>> h = jdbc.queryForList("""
                select c.number, c.scope, c.status, c.user_name, c.created_at, c.reference_session_id, c.qr_token_hash,
                       c.qr_expires_at, s.number as s_number, s.team, s.cashier_name, s.closed_at
                from stock_controls c left join cash_sessions s on s.id = c.reference_session_id where c.id = ?
                """, id);
        if (h.isEmpty()) {
            throw ApiException.notFound("Contrôle de stock");
        }
        Map<String, Object> r = h.get(0);
        Map<UUID, List<CountRow>> counts = new LinkedHashMap<>();
        jdbc.query("""
                select id, product_id, counter_id, counter_name, counted_boxes, counted_units, elsewhere, counted_at
                from stock_control_counts where control_id = ? order by counted_at
                """, rs -> {
            UUID counter = rs.getObject("counter_id", UUID.class);
            boolean mine = counter.equals(meCounter);
            boolean show = full || mine;
            counts.computeIfAbsent(rs.getObject("product_id", UUID.class), k -> new ArrayList<>()).add(new CountRow(
                    rs.getObject("id", UUID.class), counter, rs.getString("counter_name"),
                    show ? rs.getInt("counted_boxes") : null, show ? rs.getInt("counted_units") : null, rs.getBoolean("elsewhere"),
                    rs.getTimestamp("counted_at").toInstant(), mine));
        }, id);
        List<ItemRow> items = jdbc.query("""
                select i.product_id, i.product_name, sh.name as rack,
                       case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end as upb, p.retail_unit_label
                from stock_control_items i join products p on p.id = i.product_id left join shelves sh on sh.id = p.shelf_id
                where i.control_id = ? order by sh.sort_order nulls last, sh.name nulls last, i.product_name
                """, (rs, i) -> new ItemRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getInt(4),
                rs.getString(5), counts.getOrDefault(rs.getObject(1, UUID.class), List.of())), id);
        List<CounterRow> counters = jdbc.query("""
                select n.id, n.name, n.via, n.finished, n.disconnected, n.last_seen,
                       (select count(*) from stock_control_counts k where k.counter_id = n.id)
                from stock_control_counters n where n.control_id = ? order by n.created_at
                """, (rs, i) -> new CounterRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4),
                rs.getBoolean(5), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), rs.getInt(7),
                rs.getObject(1, UUID.class).equals(meCounter)), id);
        Timestamp qrExp = (Timestamp) r.get("qr_expires_at");
        boolean qr = r.get("qr_token_hash") != null && qrExp != null && qrExp.toInstant().isAfter(Instant.now());
        String ref = r.get("s_number") == null ? null : StockControlService.label((String) r.get("s_number"), (String) r.get("team"),
                (String) r.get("cashier_name"), (Timestamp) r.get("closed_at"));
        String meName = counters.stream().filter(CounterRow::me).map(CounterRow::name).findFirst().orElse(null);
        return new LiveResponse(id, (String) r.get("number"), StockControlService.Scope.valueOf((String) r.get("scope")),
                (String) r.get("status"), (String) r.get("user_name"), ((Timestamp) r.get("created_at")).toInstant(),
                (UUID) r.get("reference_session_id"), ref, qr, qr ? qrExp.toInstant() : null, items.size(),
                (int) items.stream().filter(x -> !x.counts().isEmpty()).count(), counters, items, meName);
    }

    // ================================================================== côté téléphone (sans connexion)

    private Counter phone(String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Téléphone non relié : scannez à nouveau le QR code");
        }
        List<Map<String, Object>> found = TenantContext.asPlatform(() -> jdbc.queryForList("""
                select n.id, n.tenant_id, n.control_id, n.name, n.via, n.disconnected, c.status
                from stock_control_counters n join stock_controls c on c.id = n.control_id where n.token_hash = ?
                """, hash(token)));
        if (found.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Téléphone déconnecté du contrôle : scannez à nouveau le QR code",
                    Map.of("reason", "CONTROL_CLOSED"));
        }
        Map<String, Object> f = found.get(0);
        if (!"OPEN".equals(f.get("status"))) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "CANCELLED".equals(f.get("status")) ? "Contrôle annulé : ce téléphone est déconnecté."
                    : "Contrôle validé : ce téléphone est déconnecté. Merci pour vos comptages !", Map.of("reason", "CONTROL_CLOSED"));
        }
        if (Boolean.TRUE.equals(f.get("disconnected"))) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Ce téléphone a été déconnecté du contrôle : scannez à nouveau le QR code",
                    Map.of("reason", "CONTROL_CLOSED"));
        }
        return new Counter((UUID) f.get("id"), (UUID) f.get("tenant_id"), (UUID) f.get("control_id"), (String) f.get("name"),
                (String) f.get("via"));
    }

    private <T> T as(Counter c, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(c.tenantId(), null, false, TenantContext.ActorType.SYSTEM, null,
                c.name() + " (téléphone)"), action);
    }

    /** Relie un téléphone : même nom (casse et espaces ignorés) = même compteur, ses comptages restent les siens. */
    @Transactional
    public Map<String, Object> join(JoinRequest req) {
        String name = clean(req.name());
        if (name.length() < 2) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Tapez votre prénom et votre nom");
        }
        List<Map<String, Object>> s = TenantContext.asPlatform(() -> jdbc.queryForList("""
                select id, tenant_id from stock_controls where qr_token_hash = ? and status = 'OPEN' and qr_expires_at > now()
                """, hash(req.token() == null ? "" : req.token())));
        if (s.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "QR code expiré ou contrôle terminé : demandez à la caisse d'en afficher un nouveau");
        }
        UUID tenant = (UUID) s.get(0).get("tenant_id");
        UUID control = (UUID) s.get(0).get("id");
        String token = newToken();
        Integer already = TenantContext.call(TenantContext.system(tenant, null), () -> {
            List<UUID> same = jdbc.queryForList("select id from stock_control_counters where control_id = ? and via = 'phone' and "
                    + NORM.formatted("name") + " = " + NORM.formatted("?"), UUID.class, control, name);
            UUID id;
            if (same.isEmpty()) {
                id = UUID.randomUUID();
                jdbc.update("""
                        insert into stock_control_counters (id, tenant_id, control_id, via, name, token_hash, last_seen)
                        values (?, ?, ?, 'phone', ?, ?, now())
                        """, id, tenant, control, name, hash(token));
            } else {
                id = same.get(0);
                jdbc.update("update stock_control_counters set token_hash = ?, disconnected = false, last_seen = now() where id = ?",
                        hash(token), id);
            }
            return jdbc.queryForObject("select count(*) from stock_control_counts where counter_id = ?", Integer.class, id);
        });
        return Map.of("ok", true, "counterToken", token, "name", name, "alreadyCounted", already == null ? 0 : already);
    }

    @Transactional
    public LiveResponse phoneState(String token) {
        Counter c = phone(token);
        return as(c, () -> {
            jdbc.update("update stock_control_counters set last_seen = now() where id = ?", c.id());
            return view(c.controlId(), c.id(), false);
        });
    }

    /** Recherche d'un produit à compter (nom, code, code-barres) : 15 au plus, sans le stock. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> phoneSearch(String token, String q) {
        Counter c = phone(token);
        String t = q == null ? "" : q.trim();
        if (t.length() < 2) {
            return List.of();
        }
        return as(c, () -> jdbc.query("""
                select p.id, p.name, sh.name as rack, case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end as upb,
                       p.retail_unit_label
                from products p left join shelves sh on sh.id = p.shelf_id
                where p.track_stock and p.status = 'ACTIVE'
                  and (p.name ilike ? or p.internal_code = ? or exists (select 1 from product_barcodes b where b.product_id = p.id and b.code = ?))
                order by (p.internal_code = ? or exists (select 1 from product_barcodes b where b.product_id = p.id and b.code = ?)) desc,
                         (p.name ilike ?) desc, p.name
                limit 15
                """, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("productId", rs.getObject(1, UUID.class));
            m.put("productName", rs.getString(2));
            m.put("rack", rs.getString(3));
            m.put("unitsPerBox", rs.getInt(4));
            m.put("unitName", rs.getString(5));
            return m;
        }, "%" + t.replace("%", "").replace("_", "\\_") + "%", t, t, t, t, t.replace("%", "") + "%"));
    }

    @Transactional
    public Map<String, Object> phoneCount(String token, CountRequest req) {
        Counter c = phone(token);
        return as(c, () -> count(c, req));
    }

    @Transactional
    public Map<String, Object> phoneFinish(String token, boolean done) {
        Counter c = phone(token);
        return as(c, () -> {
            jdbc.update("update stock_control_counters set finished = ?, last_seen = now() where id = ?", done, c.id());
            return Map.of("ok", true, "finished", done);
        });
    }
}
