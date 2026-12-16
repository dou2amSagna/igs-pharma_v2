package com.igspharma.shop;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Boutique en ligne, côté pharmacie : réglages et apparence, produits mis en ligne, commandes des clients (confirmer,
 * préparer, livrer ou faire retirer, refuser, paiement reçu, encaissement à la caisse). Même traitement qu'IGS en ligne.
 */
@Service
@RequiredArgsConstructor
public class ShopService {

    /** Statuts d'une commande et leur libellé (celui de la page client et du message WhatsApp). */
    static final Map<String, String> STATUS = Map.of("NEW", "Nouvelle", "CONFIRMED", "Confirmée", "READY", "Prête",
            "DELIVERED", "Livrée", "COLLECTED", "Retirée", "CANCELLED", "Annulée");
    private static final Pattern COVER = Pattern.compile("^data:image/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+$");
    /** Article de service des frais de livraison (prix saisi à chaque vente). */
    static final String DELIVERY_CODE = "LIVRAISON-BOUTIQUE";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final TenantRepository tenants;
    private final com.igspharma.catalog.PromotionService promotions;

    // ================================================================== réglages

    public record Settings(String slug, boolean open, Map<String, Object> config, String cover, boolean configured,
                           long newOrders, String pharmacy) {
    }

    /** cover : null = inchangée, "" = retirée, data URL = nouvelle photo. */
    public record SettingsRequest(String slug, Boolean open, Map<String, Object> config, String cover) {
    }

    @Transactional(readOnly = true)
    public Settings settings() {
        Tenant t = tenant();
        Map<String, Object> d = ShopConfig.defaults(t.getName(), t.getPhone());
        List<Settings> found = jdbc.query("select slug, open, config::text, cover from shop_settings where tenant_id = ?",
                (rs, i) -> new Settings(rs.getString(1), rs.getBoolean(2), ShopConfig.clean(json(rs.getString(3)), d),
                        rs.getString(4) == null ? "" : rs.getString(4), true, 0, t.getName()), t.getId());
        long fresh = jdbc.queryForObject("select count(*) from shop_orders where status = 'NEW'", Long.class);
        if (found.isEmpty()) {
            return new Settings(ShopConfig.slug(t.getName()), false, d, "", false, fresh, t.getName());
        }
        Settings s = found.get(0);
        return new Settings(s.slug(), s.open(), s.config(), s.cover(), true, fresh, t.getName());
    }

    @Transactional
    public Settings save(SettingsRequest req) {
        Tenant t = tenant();
        Settings cur = settings();
        String slug = ShopConfig.slug(req.slug() == null ? cur.slug() : req.slug());
        Long taken = TenantContext.asPlatform(() -> jdbc.queryForObject(
                "select count(*) from shop_settings where slug = ? and tenant_id <> ?", Long.class, slug, t.getId()));
        if (taken != null && taken > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "L'adresse « " + slug + " » est déjà prise par une autre pharmacie : choisissez-en une autre");
        }
        Map<String, Object> merged = new LinkedHashMap<>(cur.config());
        if (req.config() != null) {
            merged.putAll(req.config());
        }
        Map<String, Object> cfg = ShopConfig.clean(merged, ShopConfig.defaults(t.getName(), t.getPhone()));
        String cover = req.cover() == null ? cur.cover() : req.cover().trim();
        if (!cover.isEmpty() && (cover.length() >= 800_000 || !COVER.matcher(cover).matches())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Photo de couverture trop lourde ou illisible (JPEG, PNG ou WebP, moins de 600 Ko)");
        }
        boolean open = req.open() == null ? cur.open() : req.open();
        jdbc.update("""
                insert into shop_settings (tenant_id, slug, open, config, cover, updated_at, updated_by)
                values (?, ?, ?, ?::jsonb, ?, now(), ?)
                on conflict (tenant_id) do update set slug = excluded.slug, open = excluded.open, config = excluded.config,
                    cover = excluded.cover, updated_at = now(), updated_by = excluded.updated_by
                """, t.getId(), slug, open, write(cfg), cover.isEmpty() ? null : cover, TenantContext.actorName());
        if (open != cur.open() || !slug.equals(cur.slug())) {
            audit.record("SHOP_SETTINGS", "Shop", t.getId(), Map.of("open", open, "slug", slug));
        }
        return settings();
    }

    // ================================================================== produits mis en ligne

    public record ShopProduct(UUID id, String name, String category, UUID categoryId, double stock, long price, Long promoPrice,
                              String description, boolean published, boolean rx, boolean photo) {
    }

    public record ProductPage(List<ShopProduct> items, long total, long published, List<Map<String, Object>> categories) {
    }

    public record ProductRequest(Boolean published, Long promoPrice, String description) {
    }

    public record BulkRequest(List<UUID> ids, boolean published) {
    }

    /** Médicament sur ordonnance ou d'une liste : jamais vendu en ligne. */
    static final String RX = "(p.rx_required or p.drug_schedule <> 'NONE')";
    /** Stock vendable en boîtes (lots non bloqués et non périmés). */
    static final String STOCK = """
            coalesce((select sum(b.sealed_boxes + b.loose_units::numeric / greatest(p.units_per_box, 1)) from batches b
                      where b.product_id = p.id and not b.blocked and (b.expiry_date is null or b.expiry_date >= current_date)), 0)
            """;

    @Transactional(readOnly = true)
    public ProductPage products(String q, String filter, UUID categoryId, int page, int size) {
        StringBuilder where = new StringBuilder("p.status = 'ACTIVE' and coalesce(p.internal_code, '') <> '" + DELIVERY_CODE + "'");
        List<Object> args = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            where.append(" and (p.name ilike ? or p.dci ilike ? or p.internal_code ilike ?)");
            String like = "%" + q.trim().replace("%", "") + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if ("pub".equals(filter)) {
            where.append(" and p.shop_published");
        } else if ("sellable".equals(filter)) {
            where.append(" and not ").append(RX);
        }
        if (categoryId != null) {
            where.append(" and p.category_id = ?");
            args.add(categoryId);
        }
        long total = jdbc.queryForObject("select count(*) from products p where " + where, Long.class, args.toArray());
        long published = jdbc.queryForObject("select count(*) from products p where p.shop_published and p.status = 'ACTIVE'", Long.class);
        int sz = Math.max(1, Math.min(size, 200));
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(sz);
        pageArgs.add((long) Math.max(0, page) * sz);
        List<ShopProduct> items = jdbc.query("""
                select p.id, p.name, c.name, p.category_id, %s as stock, p.sale_price_box, p.shop_promo_price, p.shop_description,
                       p.shop_published, %s as rx, p.image_media_id is not null
                from products p left join categories c on c.id = p.category_id
                where %s order by p.shop_published desc, p.name limit ? offset ?
                """.formatted(STOCK, RX, where), (rs, i) -> new ShopProduct(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getObject(4, UUID.class), rs.getDouble(5), rs.getLong(6), (Long) rs.getObject(7),
                rs.getString(8), rs.getBoolean(9), rs.getBoolean(10), rs.getBoolean(11)), pageArgs.toArray());
        List<Map<String, Object>> cats = jdbc.query("""
                select c.id, c.name, count(p.id) from categories c join products p on p.category_id = c.id and p.status = 'ACTIVE'
                group by c.id, c.name order by c.name
                """, (rs, i) -> Map.of("id", rs.getObject(1, UUID.class), "name", rs.getString(2), "count", rs.getLong(3)));
        return new ProductPage(items, total, published, cats);
    }

    @Transactional
    public ShopProduct updateProduct(UUID id, ProductRequest req) {
        Map<String, Object> p = productRow(id);
        boolean rx = (Boolean) p.get("rx");
        boolean pub = req.published() == null ? (Boolean) p.get("shop_published") : req.published();
        if (pub && rx) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Médicament sur ordonnance ou d'une liste : il ne peut pas être vendu en ligne");
        }
        Long promo = req.promoPrice() == null || req.promoPrice() <= 0 ? null : req.promoPrice();
        String desc = req.description() == null ? null : ShopConfig.text(req.description(), 120, "");
        jdbc.update("update products set shop_published = ?, shop_promo_price = ?, shop_description = ? where id = ?",
                pub, promo, desc == null || desc.isEmpty() ? null : desc, id);
        return one(id);
    }

    @Transactional
    public Map<String, Object> publish(BulkRequest req) {
        if (req.ids() == null || req.ids().isEmpty()) {
            return Map.of("updated", 0, "skipped", 0);
        }
        if (req.ids().size() > 2000) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "2 000 produits au plus à la fois");
        }
        UUID[] ids = req.ids().toArray(UUID[]::new);
        int n = jdbc.update("update products p set shop_published = ? where p.id = any(?) and p.shop_published <> ?"
                + (req.published() ? " and not " + RX : ""), req.published(), ids, req.published());
        long skipped = req.published() ? jdbc.queryForObject("select count(*) from products p where p.id = any(?) and " + RX,
                Long.class, (Object) ids) : 0;
        return Map.of("updated", n, "skipped", skipped);
    }

    private ShopProduct one(UUID id) {
        return jdbc.query("""
                select p.id, p.name, c.name, p.category_id, %s as stock, p.sale_price_box, p.shop_promo_price, p.shop_description,
                       p.shop_published, %s as rx, p.image_media_id is not null
                from products p left join categories c on c.id = p.category_id where p.id = ?
                """.formatted(STOCK, RX), (rs, i) -> new ShopProduct(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getObject(4, UUID.class), rs.getDouble(5), rs.getLong(6), (Long) rs.getObject(7),
                rs.getString(8), rs.getBoolean(9), rs.getBoolean(10), rs.getBoolean(11)), id).stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
    }

    private Map<String, Object> productRow(UUID id) {
        List<Map<String, Object>> r = jdbc.queryForList("select p.shop_published, " + RX + " as rx from products p where p.id = ?", id);
        if (r.isEmpty()) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND);
        }
        return r.get(0);
    }

    // ================================================================== commandes

    @Transactional(readOnly = true)
    public Map<String, Object> orders(String filter) {
        String where = switch (filter == null ? "cours" : filter) {
            case "all" -> "true";
            case "fin" -> "status in ('DELIVERED', 'COLLECTED')";
            case "ann" -> "status = 'CANCELLED'";
            default -> "status in ('NEW', 'CONFIRMED', 'READY')";
        };
        List<Map<String, Object>> list = jdbc.query("select * from shop_orders where " + where
                + " order by created_at desc limit 300", (rs, i) -> order(rs));
        Map<String, Object> counts = new LinkedHashMap<>();
        jdbc.query("select status, count(*) from shop_orders group by status", rs -> {
            counts.put(STATUS.get(rs.getString(1)), rs.getLong(2));
        });
        return Map.of("orders", list, "counts", counts);
    }

    public record StatusRequest(String status, String reason) {
    }

    public record PaidRequest(String reference) {
    }

    public record SaleLink(UUID saleId) {
    }

    @Transactional
    public Map<String, Object> setStatus(UUID id, StatusRequest req) {
        Map<String, Object> o = load(id);
        String from = code((String) o.get("status"));
        String to = code(req.status());
        boolean delivery = "Livraison".equals(o.get("mode"));
        boolean ok = switch (to) {
            case "CONFIRMED" -> from.equals("NEW");
            case "READY" -> from.equals("CONFIRMED") || from.equals("NEW");
            case "DELIVERED" -> delivery && (from.equals("READY") || from.equals("CONFIRMED"));
            case "COLLECTED" -> !delivery && (from.equals("READY") || from.equals("CONFIRMED"));
            case "CANCELLED" -> !from.equals("CANCELLED") && !from.equals("DELIVERED") && !from.equals("COLLECTED");
            default -> false;
        };
        if (!ok) {
            throw new ApiException(ErrorCode.CONFLICT, "Commande " + o.get("id") + " : passage de « " + STATUS.get(from)
                    + " » à « " + STATUS.getOrDefault(to, to) + " » impossible");
        }
        String reason = "CANCELLED".equals(to) ? ShopConfig.text(req.reason(), 200, "") : null;
        jdbc.update("""
                update shop_orders set status = ?, cancel_reason = ?, history = history || ?::jsonb, updated_at = now() where id = ?
                """, to, reason == null || reason.isEmpty() ? null : reason, write(List.of(hist(STATUS.get(to), TenantContext.actorName()))), id);
        audit.record("SHOP_ORDER_" + to, "ShopOrder", id, Map.of("number", o.get("id"), "from", from));
        return load(id);
    }

    @Transactional
    public Map<String, Object> markPaid(UUID id, PaidRequest req) {
        Map<String, Object> o = load(id);
        if (Boolean.TRUE.equals(o.get("paid"))) {
            return o;
        }
        if ("Annulée".equals(o.get("status"))) {
            throw new ApiException(ErrorCode.CONFLICT, "Commande annulée");
        }
        String ref = ShopConfig.text(req == null ? null : req.reference(), 40, "");
        jdbc.update("""
                update shop_orders set paid = true, paid_at = now(), paid_ref = ?, paid_by = ?, history = history || ?::jsonb,
                    updated_at = now() where id = ?
                """, ref.isEmpty() ? null : ref, TenantContext.actorName(), write(List.of(hist("Paiement reçu", TenantContext.actorName()))), id);
        audit.record("SHOP_ORDER_PAID", "ShopOrder", id, Map.of("number", o.get("id"), "total", o.get("total"),
                "payment", o.get("pay"), "reference", ref));
        return load(id);
    }

    /**
     * Commande encaissée à la caisse : rattachée à la vente (une seule fois) et marquée payée. Le panier de la caisse est
     * préparé par {@link #checkout} (prix de la boutique en remise sur le prix catalogue, frais de livraison).
     */
    @Transactional
    public Map<String, Object> linkSale(UUID id, SaleLink req) {
        Map<String, Object> o = load(id);
        if (req == null || req.saleId() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Vente manquante");
        }
        if (o.get("saleId") != null && !req.saleId().equals(o.get("saleId"))) {
            throw new ApiException(ErrorCode.CONFLICT, "Commande déjà encaissée (" + o.get("bill") + ")");
        }
        List<String> number = jdbc.queryForList("select number from sales where id = ? and status = 'COMPLETED'", String.class, req.saleId());
        if (number.isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Vente introuvable");
        }
        jdbc.update("""
                update shop_orders set sale_id = ?, sale_number = ?, paid = true, paid_at = coalesce(paid_at, now()),
                    paid_ref = coalesce(paid_ref, ?), paid_by = coalesce(paid_by, ?), history = history || ?::jsonb, updated_at = now()
                where id = ?
                """, req.saleId(), number.get(0), number.get(0), TenantContext.actorName(),
                write(List.of(hist("Encaissée à la caisse (" + number.get(0) + ")", TenantContext.actorName()))), id);
        audit.record("SHOP_ORDER_BILLED", "ShopOrder", id, Map.of("number", o.get("id"), "sale", number.get(0)));
        return load(id);
    }

    /**
     * Panier de caisse d'une commande : lignes au prix catalogue, écart avec le prix de la boutique en remise de ligne,
     * frais de livraison sur l'article de service « Frais de livraison » (créé au premier besoin, prix libre).
     */
    @Transactional
    public Map<String, Object> checkout(UUID id) {
        Map<String, Object> o = load(id);
        if ("Annulée".equals(o.get("status"))) {
            throw new ApiException(ErrorCode.CONFLICT, "Commande annulée");
        }
        if (o.get("saleId") != null) {
            throw new ApiException(ErrorCode.CONFLICT, "Commande déjà encaissée (" + o.get("bill") + ")");
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        int missing = 0;
        // promotion en cours : la caisse vend au prix promo, la remise de la boutique ne porte que sur le reste
        Map<UUID, com.igspharma.catalog.PromotionService.PromoPrice> promos = promotions.activeAll();
        for (Object x : (List<?>) o.get("items")) {
            Map<?, ?> l = (Map<?, ?>) x;
            UUID pid;
            try {
                pid = UUID.fromString(String.valueOf(l.get("id")));
            } catch (IllegalArgumentException e) {
                missing++;
                continue;
            }
            List<Map<String, Object>> p = jdbc.queryForList("select sale_price_box from products where id = ? and status = 'ACTIVE'", pid);
            if (p.isEmpty()) {
                missing++;
                continue;
            }
            long list = ((Number) p.get(0).get("sale_price_box")).longValue();
            if (promos.containsKey(pid) && promos.get(pid).price() < list) {
                list = promos.get(pid).price();
            }
            long price = ((Number) l.get("price")).longValue();
            long q = ((Number) l.get("q")).longValue();
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", pid);
            line.put("name", l.get("name"));
            line.put("qty", q);
            line.put("price", list);
            line.put("itemDiscount", Math.max(0, (list - price) * q));
            lines.add(line);
        }
        long fee = ((Number) o.get("fee")).longValue();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order", o);
        out.put("lines", lines);
        out.put("missing", missing);
        if (fee > 0) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("productId", deliveryProduct());
            f.put("name", "Frais de livraison" + (o.get("zone") == null || "".equals(o.get("zone")) ? "" : " · " + o.get("zone")));
            f.put("qty", 1);
            f.put("price", fee);
            f.put("itemDiscount", 0);
            f.put("freePrice", true);
            out.put("fee", f);
        }
        return out;
    }

    /** Article de service des frais de livraison : hors stock, prix libre saisi à chaque vente. */
    UUID deliveryProduct() {
        List<UUID> found = jdbc.queryForList("select id from products where internal_code = ?", UUID.class, DELIVERY_CODE);
        if (!found.isEmpty()) {
            jdbc.update("update products set status = 'ACTIVE' where id = ? and status <> 'ACTIVE'", found.get(0));
            return found.get(0);
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into products (id, tenant_id, name, internal_code, sale_price_box, track_stock, status, attributes, created_by)
                values (?, ?, 'Frais de livraison', ?, 0, false, 'ACTIVE', '{"freePrice": true, "service": "SHOP_DELIVERY"}'::jsonb, ?)
                """, id, TenantContext.requireTenantId(), DELIVERY_CODE, TenantContext.actorName());
        return id;
    }

    Map<String, Object> load(UUID id) {
        return jdbc.query("select * from shop_orders where id = ?", (rs, i) -> order(rs), id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Commande"));
    }

    /** Commande au format de la page « Boutique en ligne » (mêmes clés qu'IGS en ligne). */
    Map<String, Object> order(ResultSet rs) throws SQLException {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("uuid", rs.getObject("id", UUID.class));
        o.put("id", rs.getString("number"));
        o.put("at", rs.getTimestamp("created_at").toInstant().toEpochMilli());
        o.put("name", rs.getString("customer_name"));
        o.put("phone", rs.getString("phone"));
        o.put("addr", nz(rs.getString("address")));
        o.put("zone", nz(rs.getString("zone")));
        String mode = "DELIVERY".equals(rs.getString("mode")) ? "Livraison" : "Retrait";
        o.put("mode", mode);
        o.put("pay", payLabel(rs.getString("payment"), mode));
        o.put("note", nz(rs.getString("note")));
        o.put("items", read(rs.getString("lines")));
        o.put("sub", rs.getLong("subtotal"));
        o.put("fee", rs.getLong("fee"));
        o.put("total", rs.getLong("total"));
        o.put("status", STATUS.get(rs.getString("status")));
        o.put("why", nz(rs.getString("cancel_reason")));
        o.put("paid", rs.getBoolean("paid"));
        o.put("paidRef", nz(rs.getString("paid_ref")));
        Timestamp sig = rs.getTimestamp("pay_signal_at");
        if (sig != null) {
            Map<String, Object> ps = new LinkedHashMap<>();
            ps.put("at", sig.toInstant().toEpochMilli());
            ps.put("ref", nz(rs.getString("pay_signal_ref")));
            o.put("paySig", ps);
        } else {
            o.put("paySig", null);
        }
        o.put("hist", read(rs.getString("history")));
        o.put("saleId", rs.getObject("sale_id", UUID.class));
        o.put("bill", nz(rs.getString("sale_number")));
        return o;
    }

    static String payLabel(String code, String mode) {
        return switch (code) {
            case "CASH" -> "Livraison".equals(mode) ? "Espèces à la livraison" : "Espèces au retrait";
            case "WAVE" -> "Wave";
            case "ORANGE_MONEY" -> "Orange Money";
            default -> "À voir avec la pharmacie";
        };
    }

    /** Statut donné par son code (NEW...) ou son libellé (Nouvelle...). */
    static String code(String status) {
        if (status == null) {
            return "";
        }
        if (STATUS.containsKey(status)) {
            return status;
        }
        return STATUS.entrySet().stream().filter(e -> e.getValue().equalsIgnoreCase(status.trim())).map(Map.Entry::getKey)
                .findFirst().orElse(status);
    }

    static Map<String, Object> hist(String what, String by) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("at", Instant.now().toEpochMilli());
        h.put("s", what);
        h.put("by", by == null ? "" : by);
        return h;
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    Map<String, Object> json(String s) {
        try {
            return s == null ? Map.of() : mapper.readValue(s, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            return Map.of();
        }
    }

    List<Object> read(String s) {
        try {
            return s == null ? List.of() : mapper.readValue(s, new TypeReference<List<Object>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    String write(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
