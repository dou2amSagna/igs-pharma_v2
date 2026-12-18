package com.igspharma.stock;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.NotificationService;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Alertes produits :
 * <ul>
 *   <li>à zéro et non commandés : produit suivi en stock, épuisé depuis plus de 24 h, sur aucune commande en cours
 *       (envoyée ou reçue en partie) ;</li>
 *   <li>dormants : en stock et non vendus depuis {@code tenants.dormant_months} mois (6 par défaut) ;</li>
 *   <li>à retourner : BL reçu avec une péremption à moins de {@code tenants.return_expiry_months} mois, produit
 *       dormant commandé (BC envoyé) ou reçu (BL). Le signalement garde une pastille sur le produit jusqu'à ce qu'il
 *       soit traité.</li>
 * </ul>
 * Les ruptures et les produits à retourner sont signalés au titulaire (application + WhatsApp) et aux utilisateurs
 * qui gèrent le stock ou les achats (application) ; les dormants au titulaire.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductAlertService {

    public static final String SHORT_EXPIRY = "RETURN_SHORT_EXPIRY";
    public static final String DORMANT_ORDERED = "RETURN_DORMANT_ORDERED";
    /** Ruptures signalées au plus tard une semaine après le passage à zéro (les plus anciennes restent sur la page). */
    static final int ZERO_ALERT_WINDOW_DAYS = 7;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Set<String> STOCK_PERMS = Set.of("stock:read", "stock:adjust", "purchase:manage", "purchase:read");

    public record ZeroRow(UUID productId, String name, String code, String shelf, Instant zeroSince, Instant lastSaleAt,
                          Instant lastReceivedAt, String lastSupplier, String draftOrder) {
    }

    public record DormantRow(UUID productId, String name, String code, String shelf, long units, int unitsPerBox,
                             long stockValue, Instant lastSaleAt, Instant firstReceivedAt, Instant lastReceivedAt,
                             boolean toReturn) {
    }

    public record FlagRow(UUID id, UUID productId, String productName, String code, String kind, String detail,
                          String refType, UUID refId, String refNumber, String supplier, String lotNumber,
                          LocalDate expiryDate, Integer quantity, Instant createdAt, String createdBy) {
    }

    public record Summary(int zeroNotOrdered, int dormant, long dormantValue, int toReturn, int dormantMonths,
                          int returnExpiryMonths) {
    }

    public record ResolveRequest(@Size(max = 300) String note) {
    }

    /** Ligne reçue (BL validé) : produit, lot, péremption, boîtes. */
    public record ReceivedLine(UUID productId, String lotNumber, LocalDate expiryDate, int quantity) {
    }

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final UserRepository users;
    private final NotificationService notifications;
    private final OwnerAlertService ownerAlerts;
    private final AuditService audit;

    // ------------------------------------------------------------------------------------------------ lectures

    @Transactional(readOnly = true)
    public Summary summary() {
        Tenant t = tenant();
        List<DormantRow> d = dormant();
        Integer flags = jdbc.queryForObject("select count(distinct product_id) from product_flags where resolved_at is null",
                Integer.class);
        return new Summary(zeroNotOrdered().size(), d.size(), d.stream().mapToLong(DormantRow::stockValue).sum(),
                flags == null ? 0 : flags, t.getDormantMonths(), t.getReturnExpiryMonths());
    }

    /** Produits épuisés depuis plus de 24 h et sur aucune commande en cours, la rupture la plus récente d'abord. */
    @Transactional(readOnly = true)
    public List<ZeroRow> zeroNotOrdered() {
        return jdbc.query("""
                with st as (
                    select b.product_id,
                           sum(b.sealed_boxes * (case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end)
                               + b.loose_units) as units
                    from batches b join products p on p.id = b.product_id
                    where not b.blocked and (b.expiry_date is null or b.expiry_date >= ?)
                    group by b.product_id),
                mv as (select product_id, max(created_at) as last_move from stock_movements group by product_id),
                ls as (select l.product_id, max(s.completed_at) as last_sale
                       from sale_lines l join sales s on s.id = l.sale_id
                       where s.status = 'COMPLETED' and l.product_id is not null group by l.product_id)
                select p.id, p.name, p.internal_code, sh.name as shelf, mv.last_move, ls.last_sale,
                       (select max(b.received_at) from batches b where b.product_id = p.id) as last_received,
                       (select b.supplier_name from batches b where b.product_id = p.id and b.supplier_name is not null
                        order by b.received_at desc nulls last limit 1) as supplier,
                       (select o.number from purchase_order_lines ol join purchase_orders o on o.id = ol.order_id
                        where ol.product_id = p.id and o.status = 'DRAFT' order by o.created_at desc limit 1) as draft
                from products p
                join mv on mv.product_id = p.id
                left join st on st.product_id = p.id
                left join ls on ls.product_id = p.id
                left join shelves sh on sh.id = p.shelf_id
                where p.status = 'ACTIVE' and p.track_stock and p.merged_into_id is null
                  and coalesce(st.units, 0) <= 0
                  and mv.last_move < ?
                  and not exists (select 1 from purchase_order_lines ol join purchase_orders o on o.id = ol.order_id
                                  where ol.product_id = p.id and o.status in ('SENT', 'PARTIAL')
                                    and ol.received_qty < ol.quantity)
                order by mv.last_move desc, p.name
                """, (rs, i) -> new ZeroRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                instant(rs, 5), instant(rs, 6), instant(rs, 7), rs.getString(8), rs.getString(9)),
                Date.valueOf(today()), Timestamp.from(Instant.now().minus(24, ChronoUnit.HOURS)));
    }

    /** Produits en stock non vendus depuis la durée réglée, la plus grosse valeur de stock d'abord. */
    @Transactional(readOnly = true)
    public List<DormantRow> dormant() {
        return dormantQuery("", List.of());
    }

    /** Parmi ces produits, ceux qui sont dormants (avant la réception d'un BL, à l'envoi d'un BC). */
    @Transactional(readOnly = true)
    public Set<UUID> dormantAmong(Collection<UUID> productIds) {
        List<UUID> ids = productIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Set.of();
        }
        String in = ids.stream().map(x -> "?").collect(Collectors.joining(","));
        return dormantQuery(" and p.id in (" + in + ")", new ArrayList<>(ids)).stream()
                .map(DormantRow::productId).collect(Collectors.toSet());
    }

    private List<DormantRow> dormantQuery(String extraWhere, List<Object> extraArgs) {
        Tenant t = tenant();
        Instant cutoff = LocalDate.now(zone(t)).minusMonths(t.getDormantMonths()).atStartOfDay(zone(t)).toInstant();
        List<Object> args = new ArrayList<>();
        args.add(Date.valueOf(today()));
        args.add(Timestamp.from(cutoff));
        args.addAll(extraArgs);
        return jdbc.query("""
                with st as (
                    select b.product_id,
                           sum(b.sealed_boxes * (case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end)
                               + b.loose_units) as units,
                           sum(b.sealed_boxes * b.purchase_price_box
                               + b.loose_units * b.purchase_price_box / greatest(p.units_per_box, 1)) as value
                    from batches b join products p on p.id = b.product_id
                    where not b.blocked and (b.expiry_date is null or b.expiry_date >= ?)
                    group by b.product_id),
                ls as (select l.product_id, max(s.completed_at) as last_sale
                       from sale_lines l join sales s on s.id = l.sale_id
                       where s.status = 'COMPLETED' and l.product_id is not null group by l.product_id),
                rc as (select product_id, min(received_at) as first_received, max(received_at) as last_received
                       from batches group by product_id)
                select p.id, p.name, p.internal_code, sh.name as shelf, st.units,
                       case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end as upb,
                       st.value, ls.last_sale, rc.first_received, rc.last_received,
                       exists (select 1 from product_flags f where f.product_id = p.id and f.resolved_at is null) as flagged
                from products p
                join st on st.product_id = p.id
                left join ls on ls.product_id = p.id
                left join rc on rc.product_id = p.id
                left join shelves sh on sh.id = p.shelf_id
                where p.status = 'ACTIVE' and p.track_stock and p.merged_into_id is null and st.units > 0
                  and coalesce(ls.last_sale, rc.first_received, p.created_at) < ?
                """ + extraWhere + " order by st.value desc, p.name",
                (rs, i) -> new DormantRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getInt(6), rs.getLong(7), instant(rs, 8), instant(rs, 9), instant(rs, 10),
                        rs.getBoolean(11)), args.toArray());
    }

    /** Produits à retourner : signalements ouverts, le plus récent d'abord. */
    @Transactional(readOnly = true)
    public List<FlagRow> flags() {
        return jdbc.query("""
                select f.id, f.product_id, p.name, p.internal_code, f.kind, f.detail, f.ref_type, f.ref_id, f.ref_number,
                       f.supplier, f.lot_number, f.expiry_date, f.quantity, f.created_at, f.created_by
                from product_flags f join products p on p.id = f.product_id
                where f.resolved_at is null
                order by f.created_at desc, p.name
                """, (rs, i) -> new FlagRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getObject(8, UUID.class),
                rs.getString(9), rs.getString(10), rs.getString(11),
                rs.getDate(12) == null ? null : rs.getDate(12).toLocalDate(), (Integer) rs.getObject(13), instant(rs, 14),
                rs.getString(15)));
    }

    @Transactional
    public void resolve(UUID flagId, ResolveRequest req) {
        String note = req == null || req.note() == null || req.note().isBlank() ? "Traité" : req.note().trim();
        List<Map<String, Object>> f = jdbc.queryForList("""
                select f.kind, f.ref_number, p.name from product_flags f join products p on p.id = f.product_id
                where f.id = ? and f.resolved_at is null
                """, flagId);
        if (f.isEmpty()) {
            throw ApiException.notFound("Signalement");
        }
        jdbc.update("update product_flags set resolved_at = now(), resolved_by = ?, resolution = ? where id = ?",
                TenantContext.actorName(), note, flagId);
        audit.record("PRODUCT_FLAG_RESOLVED", "ProductFlag", flagId, Map.of("product", String.valueOf(f.get(0).get("name")),
                "kind", String.valueOf(f.get(0).get("kind")), "ref", String.valueOf(f.get(0).get("ref_number")), "note", note));
    }

    // ----------------------------------------------------------------------------------- produits à retourner

    /**
     * BL validé : lignes dont la péremption est trop proche, produits dormants juste avant la réception.
     *
     * @param wasDormant produits dormants avant l'entrée en stock (voir {@link #dormantAmong})
     */
    @Transactional
    public int onDeliveryValidated(UUID deliveryId, String number, String supplier, List<ReceivedLine> received,
                                   Set<UUID> wasDormant) {
        Tenant t = tenant();
        LocalDate limit = today().plusMonths(t.getReturnExpiryMonths());
        List<String> names = new ArrayList<>();
        Map<UUID, String> label = productNames(received.stream().map(ReceivedLine::productId).toList());
        for (ReceivedLine l : received) {
            if (l.expiryDate() != null && l.expiryDate().isBefore(limit) && l.quantity() > 0
                    && flag(l.productId(), SHORT_EXPIRY, "Péremption le " + DAY.format(l.expiryDate()) + " (moins de "
                            + t.getReturnExpiryMonths() + " mois) à la réception du BL " + number,
                    "DELIVERY", deliveryId, number, supplier, l.lotNumber(), l.expiryDate(), l.quantity())) {
                names.add(label.get(l.productId()) + " (pér. " + DAY.format(l.expiryDate()) + ")");
            }
        }
        Set<UUID> done = new HashSet<>();
        for (ReceivedLine l : received) {
            if (wasDormant.contains(l.productId()) && done.add(l.productId()) && !openFlag(l.productId(), DORMANT_ORDERED)
                    && flag(l.productId(), DORMANT_ORDERED, "Produit dormant (non vendu depuis " + t.getDormantMonths()
                            + " mois) reçu sur le BL " + number, "DELIVERY", deliveryId, number, supplier, l.lotNumber(),
                    l.expiryDate(), l.quantity())) {
                names.add(label.get(l.productId()) + " (dormant)");
            }
        }
        if (!names.isEmpty()) {
            alertReturns(names, "BL " + number + (supplier == null ? "" : " · " + supplier), "DELIVERY", deliveryId);
        }
        return names.size();
    }

    /** BC envoyé : les produits dormants commandés sont signalés « à retourner » dès la commande. */
    @Transactional
    public int onOrderSent(UUID orderId, String number, String supplier, Map<UUID, Integer> quantities) {
        Set<UUID> dormant = dormantAmong(quantities.keySet());
        if (dormant.isEmpty()) {
            return 0;
        }
        Tenant t = tenant();
        Map<UUID, String> label = productNames(dormant);
        List<String> names = new ArrayList<>();
        for (UUID pid : dormant) {
            if (!openFlag(pid, DORMANT_ORDERED) && flag(pid, DORMANT_ORDERED, "Produit dormant (non vendu depuis "
                    + t.getDormantMonths() + " mois) commandé sur le BC " + number, "PURCHASE_ORDER", orderId, number,
                    supplier, null, null, quantities.get(pid))) {
                names.add(label.get(pid) + " (dormant)");
            }
        }
        if (!names.isEmpty()) {
            alertReturns(names, "BC " + number + (supplier == null ? "" : " · " + supplier), "PURCHASE_ORDER", orderId);
        }
        return names.size();
    }

    private boolean flag(UUID productId, String kind, String detail, String refType, UUID refId, String refNumber,
                         String supplier, String lot, LocalDate expiry, Integer quantity) {
        int n = jdbc.update("""
                insert into product_flags (id, tenant_id, product_id, kind, detail, ref_type, ref_id, ref_number, supplier,
                                           lot_number, expiry_date, quantity, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, product_id, kind, ref_id) where resolved_at is null do nothing
                """, UUID.randomUUID(), TenantContext.requireTenantId(), productId, kind, cut(detail, 500), refType, refId,
                cut(refNumber, 40), cut(supplier, 200), cut(lot, 60), expiry == null ? null : Date.valueOf(expiry), quantity,
                cut(TenantContext.actorName(), 160));
        return n > 0;
    }

    private boolean openFlag(UUID productId, String kind) {
        Integer n = jdbc.queryForObject("select count(*) from product_flags where product_id = ? and kind = ? and resolved_at is null",
                Integer.class, productId, kind);
        return n != null && n > 0;
    }

    private void alertReturns(List<String> names, String source, String refType, UUID refId) {
        String title = names.size() + " produit(s) à retourner";
        String body = source + " : " + list(names, 8);
        String wa = "*" + ownerAlerts.pharmacyName() + "* · Produits à retourner\n" + source + "\n" + list(names, 15)
                + "\nÀ voir : " + ownerAlerts.link("/product-alerts?tab=returns");
        notifyTeam("PRODUCT_TO_RETURN", title, body, "/product-alerts?tab=returns", wa, refType, refId);
    }

    // ------------------------------------------------------------------------------------- alertes planifiées

    /** Nouvelles ruptures non commandées (une alerte par passage à zéro). */
    @Transactional
    public int alertZeroNotOrdered() {
        Instant window = Instant.now().minus(ZERO_ALERT_WINDOW_DAYS, ChronoUnit.DAYS);
        List<ZeroRow> fresh = new ArrayList<>();
        for (ZeroRow r : zeroNotOrdered()) {
            if (r.zeroSince() != null && r.zeroSince().isAfter(window) && newEpisode(r.productId(), "ZERO_NOT_ORDERED", r.zeroSince())) {
                fresh.add(r);
            }
        }
        if (fresh.isEmpty()) {
            return 0;
        }
        List<String> names = fresh.stream().map(ZeroRow::name).toList();
        String title = fresh.size() + " produit(s) à zéro non commandé(s)";
        String body = "Épuisés depuis plus de 24 h et sur aucune commande en cours : " + list(names, 10);
        String wa = "*" + ownerAlerts.pharmacyName() + "* · Ruptures non commandées\nÉpuisés depuis plus de 24 h, sur aucune "
                + "commande en cours :\n" + list(names, 20) + "\nÀ commander : " + ownerAlerts.link("/product-alerts?tab=zero");
        notifyTeam("PRODUCT_ZERO_NOT_ORDERED", title, body, "/product-alerts?tab=zero", wa, null, null);
        fresh.forEach(r -> logEpisode(r.productId(), "ZERO_NOT_ORDERED", r.zeroSince()));
        return fresh.size();
    }

    /** Nouveaux produits dormants : titulaire prévenu (une alerte par période sans vente). */
    @Transactional
    public int alertDormant() {
        Tenant t = tenant();
        List<DormantRow> fresh = new ArrayList<>();
        for (DormantRow r : dormant()) {
            Instant episode = r.lastSaleAt() != null ? r.lastSaleAt() : r.firstReceivedAt();
            if (newEpisode(r.productId(), "DORMANT", episode)) {
                fresh.add(r);
            }
        }
        if (fresh.isEmpty()) {
            return 0;
        }
        long value = fresh.stream().mapToLong(DormantRow::stockValue).sum();
        List<String> names = fresh.stream().map(DormantRow::name).toList();
        String title = fresh.size() + " produit(s) dormant(s)";
        String body = "Non vendus depuis " + t.getDormantMonths() + " mois, stock de " + OwnerAlertService.money(value)
                + " : " + list(names, 10);
        String wa = "*" + ownerAlerts.pharmacyName() + "* · Produits dormants\nNon vendus depuis " + t.getDormantMonths()
                + " mois (stock : " + OwnerAlertService.money(value) + ") :\n" + list(names, 20) + "\nÀ voir : "
                + ownerAlerts.link("/product-alerts?tab=dormant");
        ownerAlerts.alert("PRODUCT_DORMANT", title, body, "/product-alerts?tab=dormant", wa, null, null, null);
        fresh.forEach(r -> logEpisode(r.productId(), "DORMANT", r.lastSaleAt() != null ? r.lastSaleAt() : r.firstReceivedAt()));
        return fresh.size();
    }

    private boolean newEpisode(UUID productId, String kind, Instant episode) {
        Integer n = jdbc.queryForObject("""
                select count(*) from product_alert_log where product_id = ? and kind = ? and episode_at is not distinct from ?
                """, Integer.class, productId, kind, episode == null ? null : Timestamp.from(episode));
        return n == null || n == 0;
    }

    private void logEpisode(UUID productId, String kind, Instant episode) {
        jdbc.update("""
                insert into product_alert_log (tenant_id, product_id, kind, episode_at) values (?, ?, ?, ?)
                on conflict (tenant_id, product_id, kind) do update set episode_at = excluded.episode_at, sent_at = now()
                """, TenantContext.requireTenantId(), productId, kind, episode == null ? null : Timestamp.from(episode));
    }

    // ------------------------------------------------------------------------------------------------ envoi

    /**
     * Titulaire : application + WhatsApp ; autres utilisateurs actifs qui gèrent le stock ou les achats : application.
     * Celui qui a fait l'opération n'est pas prévenu de sa propre action.
     */
    private void notifyTeam(String type, String title, String body, String link, String whatsapp, String refType, UUID refId) {
        UUID actor = TenantContext.actorId();
        ownerAlerts.alert(type, title, body, link, whatsapp, actor, refType, refId == null ? null : refId.toString());
        Set<UUID> owners = ownerAlerts.owners().stream().map(User::getId).collect(Collectors.toSet());
        for (User u : users.findAll()) {
            if (u.getStatus() != User.Status.ACTIVE || owners.contains(u.getId()) || u.getId().equals(actor)) {
                continue;
            }
            boolean stockUser = u.getRoles().stream().anyMatch(r -> r.getPermissions().stream().anyMatch(STOCK_PERMS::contains));
            if (stockUser) {
                try {
                    notifications.notifyUser(u.getId(), type, title, cut(body, 1000), link);
                } catch (RuntimeException e) {
                    log.warn("Alerte {} non envoyée à {} : {}", type, u.getUsername(), e.getMessage());
                }
            }
        }
    }

    // --------------------------------------------------------------------------------------------- outils

    private Map<UUID, String> productNames(Collection<UUID> ids) {
        Map<UUID, String> out = new LinkedHashMap<>();
        Set<UUID> set = new LinkedHashSet<>(ids);
        set.remove(null);
        if (set.isEmpty()) {
            return out;
        }
        String in = set.stream().map(x -> "?").collect(Collectors.joining(","));
        jdbc.query("select id, name from products where id in (" + in + ")",
                rs -> { out.put(rs.getObject(1, UUID.class), rs.getString(2)); }, set.toArray());
        return out;
    }

    private static String list(List<String> names, int max) {
        String s = names.stream().limit(max).collect(Collectors.joining(", "));
        return names.size() > max ? s + " et " + (names.size() - max) + " autre(s)" : s;
    }

    private static Instant instant(ResultSet rs, int i) throws SQLException {
        Timestamp t = rs.getTimestamp(i);
        return t == null ? null : t.toInstant();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max) : s;
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    private LocalDate today() {
        return LocalDate.now(zone(tenant()));
    }

    private static ZoneId zone(Tenant t) {
        try {
            return ZoneId.of(t.getTimezone());
        } catch (RuntimeException e) {
            return ZoneId.of("Africa/Dakar");
        }
    }
}
