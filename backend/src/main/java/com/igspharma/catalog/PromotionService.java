package com.igspharma.catalog;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.DocumentNumberService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Promotions : remise en pourcentage ou prix promo par produit, sur une période, pour les produits sans ordonnance.
 * La caisse, la boutique en ligne et les avoirs clients appliquent la meilleure promotion en cours de chaque produit ;
 * le prix promo n'est pas un « prix modifié à la caisse » (il ne déclenche ni contrôle ni alerte).
 */
@Service
@RequiredArgsConstructor
public class PromotionService {

    public record ItemRequest(@NotNull UUID productId, @Positive Long promoPrice) {
    }

    /** kind PCT : value = pourcentage (1 à 90) ; PRICE : prix promo par produit (promoPrice de chaque article). */
    public record PromotionRequest(@NotBlank @Size(max = 120) String name, @NotBlank @Pattern(regexp = "PCT|PRICE") String kind,
                                   @DecimalMin("1") @DecimalMax("90") BigDecimal pct, LocalDate startsOn, LocalDate endsOn,
                                   Boolean active, Boolean shop, @NotEmpty List<@Valid ItemRequest> items) {
    }

    public record ActiveRequest(boolean active) {
    }

    /** Ligne d'une promotion : prix normal, prix promo, % de remise, coût d'achat (marge), stock. */
    public record ItemResponse(UUID productId, String name, String category, long basePrice, Long promoPrice, long price,
                               int pct, long cost, double stock, boolean loss) {
    }

    public record Stats(long quantity, long amount, long discount, int sales) {
    }

    /** state : LIVE (en cours), NEXT (à venir), DONE (terminée), OFF (suspendue). */
    public record PromotionResponse(UUID id, String number, String name, String kind, BigDecimal pct, LocalDate startsOn,
                                    LocalDate endsOn, boolean active, boolean shop, String state, List<ItemResponse> items,
                                    Stats stats, Instant createdAt, String createdBy, Instant updatedAt, String updatedBy) {
    }

    /** Meilleure promotion en cours d'un produit (prix d'une boîte). */
    public record PromoPrice(UUID promotionId, String number, String name, long price, long base, int pct,
                             LocalDate endsOn, boolean shop) {
    }

    private final JdbcTemplate jdbc;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final OwnerAlertService ownerAlerts;
    private final TenantRepository tenants;

    /** Arrondi du prix promo en % : au multiple de 5 FCFA le plus proche, 5 FCFA au moins. */
    public static long promoRound(double v) {
        return Math.max(5, Math.round(v / 5) * 5);
    }

    @Transactional(readOnly = true)
    public List<PromotionResponse> list() {
        LocalDate today = today();
        Map<UUID, List<ItemResponse>> items = items(null);
        Map<UUID, Stats> stats = stats(null);
        return jdbc.query("""
                select id, number, name, kind, pct, starts_on, ends_on, active, shop, created_at, created_by, updated_at, updated_by
                from promotions order by created_at desc
                """, (rs, i) -> map(rs, today, items, stats));
    }

    @Transactional(readOnly = true)
    public PromotionResponse get(UUID id) {
        LocalDate today = today();
        List<PromotionResponse> l = jdbc.query("""
                select id, number, name, kind, pct, starts_on, ends_on, active, shop, created_at, created_by, updated_at, updated_by
                from promotions where id = ?
                """, (rs, i) -> map(rs, today, items(id), stats(id)), id);
        if (l.isEmpty()) {
            throw ApiException.notFound("Promotion");
        }
        return l.get(0);
    }

    @Transactional
    public PromotionResponse save(UUID id, PromotionRequest req) {
        boolean pct = "PCT".equals(req.kind());
        if (pct && req.pct() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le pourcentage de remise (1 à 90 %).");
        }
        if (req.startsOn() != null && req.endsOn() != null && req.endsOn().isBefore(req.startsOn())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin est avant la date de début.");
        }
        // produits : sans ordonnance, avec un prix de vente ; prix promo sous le prix normal
        Map<UUID, ItemRequest> wanted = new LinkedHashMap<>();
        req.items().forEach(it -> wanted.put(it.productId(), it));
        Map<UUID, Map<String, Object>> prods = new HashMap<>();
        for (Map<String, Object> p : jdbc.queryForList(
                "select p.id, p.name, p.sale_price_box, " + RX + " as rx from products p where p.id = any(?)",
                (Object) wanted.keySet().toArray(new UUID[0]))) {
            prods.put((UUID) p.get("id"), p);
        }
        for (ItemRequest it : wanted.values()) {
            Map<String, Object> p = prods.get(it.productId());
            if (p == null) {
                throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND);
            }
            if (Boolean.TRUE.equals(p.get("rx"))) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, p.get("name") + " : produit sur ordonnance, pas de promotion.");
            }
            long base = ((Number) p.get("sale_price_box")).longValue();
            if (base <= 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, p.get("name") + " : pas de prix de vente.");
            }
            if (!pct && (it.promoPrice() == null || it.promoPrice() >= base)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        p.get("name") + " : le prix promo doit être inférieur au prix normal (" + base + ").");
            }
        }
        String by = TenantContext.actorName();
        boolean active = req.active() == null || req.active();
        boolean shop = req.shop() == null || req.shop();
        UUID pid = id;
        if (id == null) {
            pid = UUID.randomUUID();
            String number = numbers.next(DocumentNumberService.DocType.PR);
            jdbc.update("""
                    insert into promotions (id, tenant_id, number, name, kind, pct, starts_on, ends_on, active, shop, created_by, updated_by)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, pid, TenantContext.requireTenantId(), number, req.name().trim(), req.kind(), pct ? req.pct() : null,
                    date(req.startsOn()), date(req.endsOn()), active, shop, by, by);
        } else {
            int n = jdbc.update("""
                    update promotions set name = ?, kind = ?, pct = ?, starts_on = ?, ends_on = ?, active = ?, shop = ?,
                        updated_at = now(), updated_by = ?
                    where id = ?
                    """, req.name().trim(), req.kind(), pct ? req.pct() : null, date(req.startsOn()), date(req.endsOn()),
                    active, shop, by, id);
            if (n == 0) {
                throw ApiException.notFound("Promotion");
            }
            jdbc.update("delete from promotion_items where promotion_id = ?", id);
        }
        UUID tenant = TenantContext.requireTenantId();
        for (ItemRequest it : wanted.values()) {
            jdbc.update("insert into promotion_items (promotion_id, tenant_id, product_id, promo_price) values (?, ?, ?, ?)",
                    pid, tenant, it.productId(), pct ? null : it.promoPrice());
        }
        PromotionResponse r = get(pid);
        audit.record(id == null ? "PROMOTION_CREATED" : "PROMOTION_UPDATED", "Promotion", pid,
                Map.of("number", r.number(), "name", r.name(), "items", r.items().size()));
        long losses = r.items().stream().filter(ItemResponse::loss).count();
        try {
            ownerAlerts.alert("PROMOTION", "Promotion " + (id == null ? "créée" : "modifiée") + " : " + r.name(),
                    r.items().size() + " produit(s)" + (pct ? ", -" + r.pct().stripTrailingZeros().toPlainString() + " %" : "")
                            + (losses > 0 ? " ; " + losses + " vendu(s) sous le prix d'achat" : "") + " (" + by + ").",
                    "/promotions", null, com.igspharma.security.CurrentUser.id(), "Promotion", pid.toString());
        } catch (RuntimeException ignored) {
            // la notification est un plus
        }
        return r;
    }

    @Transactional
    public PromotionResponse setActive(UUID id, boolean active) {
        if (jdbc.update("update promotions set active = ?, updated_at = now(), updated_by = ? where id = ?",
                active, TenantContext.actorName(), id) == 0) {
            throw ApiException.notFound("Promotion");
        }
        audit.record(active ? "PROMOTION_RESUMED" : "PROMOTION_SUSPENDED", "Promotion", id, Map.of());
        return get(id);
    }

    /** Suppression : les ventes faites au prix promo gardent la trace de la promotion (sans lien). */
    @Transactional
    public void delete(UUID id) {
        PromotionResponse p = get(id);
        jdbc.update("delete from promotions where id = ?", id);
        audit.record("PROMOTION_DELETED", "Promotion", id, Map.of("number", p.number(), "name", p.name()));
    }

    /** Meilleure promotion en cours pour chacun de ces produits (absent : pas de promotion). */
    @Transactional(readOnly = true)
    public Map<UUID, PromoPrice> activeFor(Collection<UUID> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Map.of();
        }
        return active(new LinkedHashSet<>(productIds).toArray(new UUID[0]));
    }

    /** Toutes les promotions en cours (meilleur prix par produit) : liste de la caisse, boutique en ligne. */
    @Transactional(readOnly = true)
    public Map<UUID, PromoPrice> activeAll() {
        return active(null);
    }

    // ------------------------------------------------------------------------------------------------- interne

    static final String RX = "(p.rx_required or p.drug_schedule in ('A', 'B', 'C'))";
    static final String STOCK = """
            coalesce((select sum(b.sealed_boxes + b.loose_units::numeric / greatest(p.units_per_box, 1)) from batches b
                      where b.product_id = p.id and not b.blocked and (b.expiry_date is null or b.expiry_date >= current_date)), 0)
            """;

    private Map<UUID, PromoPrice> active(UUID[] ids) {
        Map<UUID, PromoPrice> out = new HashMap<>();
        String sql = """
                select i.product_id, i.promo_price, p.sale_price_box, pr.id, pr.number, pr.name, pr.kind, pr.pct, pr.ends_on, pr.shop
                from promotion_items i
                join promotions pr on pr.id = i.promotion_id
                join products p on p.id = i.product_id
                where pr.active and (pr.starts_on is null or pr.starts_on <= ?) and (pr.ends_on is null or pr.ends_on >= ?)
                  and p.sale_price_box > 0 and p.status = 'ACTIVE' and not %s
                """.formatted(RX) + (ids == null ? "" : " and i.product_id = any(?)");
        Date d = Date.valueOf(today());
        Object[] args = ids == null ? new Object[]{d, d} : new Object[]{d, d, ids};
        jdbc.query(sql, rs -> {
            long base = rs.getLong(3);
            long price = price(rs.getString(7), rs.getBigDecimal(8), (Long) rs.getObject(2), base);
            if (price >= base) {
                return;
            }
            UUID pid = rs.getObject(1, UUID.class);
            PromoPrice cur = out.get(pid);
            if (cur == null || price < cur.price()) {
                Date end = rs.getDate(9);
                out.put(pid, new PromoPrice(rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6), price, base,
                        pctOf(price, base), end == null ? null : end.toLocalDate(), rs.getBoolean(10)));
            }
        }, args);
        return out;
    }

    static long price(String kind, BigDecimal pct, Long promoPrice, long base) {
        if ("PRICE".equals(kind)) {
            return promoPrice == null ? base : Math.min(base, promoPrice);
        }
        return pct == null ? base : promoRound(base * (1 - pct.doubleValue() / 100));
    }

    private static int pctOf(long price, long base) {
        return base <= 0 ? 0 : (int) Math.round((1 - (double) price / base) * 100);
    }

    private Map<UUID, List<ItemResponse>> items(UUID promotionId) {
        Map<UUID, List<ItemResponse>> out = new HashMap<>();
        String sql = """
                select i.promotion_id, i.product_id, p.name, c.name, p.sale_price_box, i.promo_price, pr.kind, pr.pct,
                       p.purchase_price_box, %s as stock
                from promotion_items i
                join promotions pr on pr.id = i.promotion_id
                join products p on p.id = i.product_id
                left join categories c on c.id = p.category_id
                """.formatted(STOCK) + (promotionId == null ? "" : " where i.promotion_id = ?") + " order by p.name";
        jdbc.query(sql, rs -> {
            long base = rs.getLong(5);
            Long promo = (Long) rs.getObject(6);
            long price = price(rs.getString(7), rs.getBigDecimal(8), promo, base);
            long cost = rs.getLong(9);
            out.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(new ItemResponse(
                    rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), base, promo, price, pctOf(price, base),
                    cost, rs.getDouble(10), cost > 0 && price < cost));
        }, promotionId == null ? new Object[0] : new Object[]{promotionId});
        return out;
    }

    /** Ventes faites au prix de la promotion (ventes validées, retours déduits). */
    private Map<UUID, Stats> stats(UUID promotionId) {
        Map<UUID, Stats> out = new HashMap<>();
        String sql = """
                select l.promotion_id, coalesce(sum(l.quantity - l.returned_qty), 0),
                       coalesce(sum(l.line_total), 0),
                       coalesce(sum(greatest(coalesce(l.promo_base_price, l.unit_price) - l.unit_price, 0) * (l.quantity - l.returned_qty)), 0),
                       count(distinct l.sale_id)
                from sale_lines l join sales s on s.id = l.sale_id
                where l.promotion_id is not null and s.status = 'COMPLETED'
                """ + (promotionId == null ? "" : " and l.promotion_id = ?") + " group by l.promotion_id";
        jdbc.query(sql, rs -> {
            out.put(rs.getObject(1, UUID.class), new Stats(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getInt(5)));
        }, promotionId == null ? new Object[0] : new Object[]{promotionId});
        return out;
    }

    private PromotionResponse map(java.sql.ResultSet rs, LocalDate today, Map<UUID, List<ItemResponse>> items,
                                  Map<UUID, Stats> stats) throws java.sql.SQLException {
        UUID id = rs.getObject(1, UUID.class);
        Date from = rs.getDate(6);
        Date to = rs.getDate(7);
        boolean active = rs.getBoolean(8);
        LocalDate f = from == null ? null : from.toLocalDate();
        LocalDate t = to == null ? null : to.toLocalDate();
        String state = !active ? "OFF" : f != null && today.isBefore(f) ? "NEXT" : t != null && today.isAfter(t) ? "DONE" : "LIVE";
        return new PromotionResponse(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), f, t,
                active, rs.getBoolean(9), state, items.getOrDefault(id, List.of()),
                stats.getOrDefault(id, new Stats(0, 0, 0, 0)), rs.getTimestamp(10).toInstant(), rs.getString(11),
                rs.getTimestamp(12).toInstant(), rs.getString(13));
    }

    private LocalDate today() {
        ZoneId zone = tenants.findById(TenantContext.requireTenantId()).map(t -> {
            try {
                return ZoneId.of(t.getTimezone());
            } catch (Exception e) {
                return ZoneId.of("Africa/Dakar");
            }
        }).orElse(ZoneId.of("Africa/Dakar"));
        return LocalDate.now(zone);
    }

    private static Date date(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }
}
