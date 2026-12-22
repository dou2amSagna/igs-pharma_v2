package com.igspharma.shop;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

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
 * Boutiques en ligne, côté pharmacie (une ou plusieurs) : réglages et apparence, produits de chaque boutique, commandes des clients (confirmer,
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
    static final int MAX_SHOPS = 20;
    static final int MAX_BULK = 2000;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final TenantRepository tenants;
    private final com.igspharma.catalog.PromotionService promotions;
    private final CatalogService catalog;

    // ================================================================== réglages

    public record Settings(UUID id, String slug, boolean open, Map<String, Object> config, String cover, boolean configured,
                           long newOrders, String pharmacy) {
    }

    /** cover : null = inchangée, "" = retirée, data URL = nouvelle photo. */
    public record SettingsRequest(String slug, Boolean open, Map<String, Object> config, String cover) {
    }

    /** Une boutique dans la liste de la pharmacie. */
    public record ShopInfo(UUID id, String name, String slug, boolean open, String color, long products, long newOrders, long orders) {
    }

    /** slug vide : tiré du nom ; copyFrom : boutique dont on reprend l'apparence, la livraison et les paiements. */
    public record CreateRequest(String name, String slug, UUID copyFrom, Boolean open) {
    }

    @Transactional(readOnly = true)
    public List<ShopInfo> shops() {
        return jdbc.query("""
                select s.id, coalesce(nullif(s.config ->> 'title', ''), t.name), s.slug, s.open, s.config::text,
                       (select count(*) from shop_items i join products p on p.id = i.product_id
                        where i.shop_id = s.id and p.status = 'ACTIVE'),
                       (select count(*) from shop_orders o where o.shop_id = s.id and o.status = 'NEW'),
                       (select count(*) from shop_orders o where o.shop_id = s.id)
                from shop_settings s join tenants t on t.id = s.tenant_id
                where s.tenant_id = ? order by s.created_at, s.id
                """, (rs, i) -> new ShopInfo(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4),
                (String) ShopConfig.clean(json(rs.getString(5)), ShopConfig.defaults(null, null)).get("color"),
                rs.getLong(6), rs.getLong(7), rs.getLong(8)), TenantContext.requireTenantId());
    }

    /** Crée une boutique ; elle est fermée aux commandes sauf demande contraire, le temps d'y mettre des produits. */
    @Transactional
    public Settings create(CreateRequest req) {
        Tenant t = tenant();
        String name = ShopConfig.text(req.name(), 80, "");
        if (name.length() < 3) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Donnez un nom à la boutique (3 lettres au moins)");
        }
        Long count = jdbc.queryForObject("select count(*) from shop_settings where tenant_id = ?", Long.class, t.getId());
        if (count != null && count >= MAX_SHOPS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, MAX_SHOPS + " boutiques au plus par pharmacie");
        }
        String slug;
        if (req.slug() != null && !req.slug().isBlank()) {
            slug = ShopConfig.slug(req.slug());
            requireFreeSlug(slug, null);
        } else {
            slug = freeSlug(ShopConfig.slug(name));
        }
        Map<String, Object> cfg = new LinkedHashMap<>(req.copyFrom() == null ? Map.of() : settings(req.copyFrom()).config());
        cfg.put("title", name);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into shop_settings (id, tenant_id, slug, open, config, updated_by) values (?, ?, ?, ?, ?::jsonb, ?)
                """, id, t.getId(), slug, Boolean.TRUE.equals(req.open()),
                write(ShopConfig.clean(cfg, ShopConfig.defaults(t.getName(), t.getPhone()))), TenantContext.actorName());
        audit.record("SHOP_CREATED", "Shop", id, Map.of("name", name, "slug", slug));
        return settings(id);
    }

    /** Supprime une boutique qui n'a jamais reçu de commande ; sinon il faut la fermer (les commandes sont conservées). */
    @Transactional
    public void delete(UUID shopId) {
        Settings s = settings(shopId);
        Long orders = jdbc.queryForObject("select count(*) from shop_orders where shop_id = ?", Long.class, s.id());
        if (orders != null && orders > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "Cette boutique a reçu " + orders + " commande(s) : fermez-la au lieu de la supprimer");
        }
        jdbc.update("delete from shop_settings where id = ?", s.id());
        audit.record("SHOP_DELETED", "Shop", s.id(), Map.of("slug", s.slug()));
    }

    /** Réglages d'une boutique ; sans précision, la première ouverte (sinon la plus ancienne). */
    @Transactional(readOnly = true)
    public Settings settings(UUID shopId) {
        Tenant t = tenant();
        Map<String, Object> d = ShopConfig.defaults(t.getName(), t.getPhone());
        UUID id = shopId == null ? defaultShop() : shopId;
        long fresh = jdbc.queryForObject("select count(*) from shop_orders where status = 'NEW'", Long.class);
        if (id == null) {
            return new Settings(null, ShopConfig.slug(t.getName()), false, d, "", false, fresh, t.getName());
        }
        return jdbc.query("select id, slug, open, config::text, cover from shop_settings where id = ? and tenant_id = ?",
                (rs, i) -> new Settings(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3),
                        ShopConfig.clean(json(rs.getString(4)), d), nz(rs.getString(5)), true, fresh, t.getName()), id, t.getId())
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Boutique"));
    }

    @Transactional
    public Settings save(UUID shopId, SettingsRequest req) {
        Tenant t = tenant();
        Settings cur = settings(shopId);
        String slug = ShopConfig.slug(req.slug() == null ? cur.slug() : req.slug());
        requireFreeSlug(slug, cur.id());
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
        UUID id = cur.id() == null ? UUID.randomUUID() : cur.id();
        jdbc.update("""
                insert into shop_settings (id, tenant_id, slug, open, config, cover, updated_at, updated_by)
                values (?, ?, ?, ?, ?::jsonb, ?, now(), ?)
                on conflict (id) do update set slug = excluded.slug, open = excluded.open, config = excluded.config,
                    cover = excluded.cover, updated_at = now(), updated_by = excluded.updated_by
                """, id, t.getId(), slug, open, write(cfg), cover.isEmpty() ? null : cover, TenantContext.actorName());
        if (open != cur.open() || !slug.equals(cur.slug())) {
            audit.record("SHOP_SETTINGS", "Shop", id, Map.of("open", open, "slug", slug));
        }
        return settings(id);
    }

    private UUID defaultShop() {
        return jdbc.queryForList("select id from shop_settings where tenant_id = ? order by open desc, created_at, id limit 1",
                UUID.class, TenantContext.requireTenantId()).stream().findFirst().orElse(null);
    }

    /** Boutique visée par une modification : elle doit exister et appartenir à la pharmacie. */
    private UUID requireShop(UUID shopId) {
        UUID id = settings(shopId).id();
        if (id == null) {
            throw new ApiException(ErrorCode.CONFLICT, "Créez d'abord une boutique");
        }
        return id;
    }

    private boolean slugTaken(String slug, UUID except) {
        Long n = TenantContext.asPlatform(() -> jdbc.queryForObject(
                "select count(*) from shop_settings where slug = ? and id is distinct from ?::uuid", Long.class, slug,
                except == null ? null : except.toString()));
        return n != null && n > 0;
    }

    private void requireFreeSlug(String slug, UUID except) {
        if (slugTaken(slug, except)) {
            throw new ApiException(ErrorCode.CONFLICT, "L'adresse « " + slug + " » est déjà prise par une autre boutique : choisissez-en une autre");
        }
    }

    private String freeSlug(String base) {
        String s = base;
        for (int i = 2; slugTaken(s, null); i++) {
            String suffix = "-" + i;
            s = base.substring(0, Math.min(base.length(), 40 - suffix.length())).replaceAll("-+$", "") + suffix;
        }
        return s;
    }

    // ================================================================== produits mis en ligne

    /** published : proposé par la boutique consultée ; image : média de la fiche article (null = sans photo). */
    public record ShopProduct(UUID id, String name, String category, UUID categoryId, double stock, long price, Long promoPrice,
                              String description, boolean published, boolean rx, boolean medicine, UUID imageMediaId) {
    }

    public record ProductPage(List<ShopProduct> items, long total, long published, List<Map<String, Object>> categories,
                              List<Map<String, Object>> shelves) {
    }

    /**
     * Recherche de produits. filter : pub = dans la boutique, add = à ajouter (hors ordonnance, pas encore dans la boutique),
     * sellable = hors ordonnance, vide = tous.
     */
    public record ProductQuery(String q, String filter, UUID categoryId, UUID shelfId, boolean inStock) {
    }

    public record ProductRequest(Boolean published, Long promoPrice, String description) {
    }

    public record BulkRequest(List<UUID> ids, boolean published) {
    }

    /** Ligne de produits : une catégorie, un rayon ou une marque (mot du nom ou laboratoire) ; dryRun = compter seulement ;
     *  medicines = ajouter aussi les médicaments sans tableau. */
    public record LineRequest(String q, UUID categoryId, UUID shelfId, boolean inStock, boolean medicines, boolean dryRun) {
    }

    /**
     * Médicament sur ordonnance ou d'une liste (A, B, C) : jamais vendu en ligne. ST veut dire « sans tableau » (vente libre),
     * sauf pour une fiche reprise de Pilltrack, où ce code a servi aux stupéfiants : elle reste interdite tant que le
     * catalogue de référence ne la donne pas sans tableau.
     */
    static final String RX = """
            (p.rx_required or p.drug_schedule in ('A', 'B', 'C')
             or (p.drug_schedule = 'ST' and coalesce(p.legacy_ref, '') like 'pilltrack:%'
                 and not exists (select 1 from global_products g where g.id = p.global_product_id and g.drug_schedule = 'ST')))
            """;
    /**
     * Médicament sans tableau (ou fiche mal rangée), à vérifier par le pharmacien : le catalogue contient des erreurs de
     * classement (tramadol, amoxicilline... notés « sans tableau »). Ajouté un par un, ou avec sa ligne sur confirmation.
     */
    static final String MEDICINE = """
            (coalesce(p.product_family, 'MEDICAMENT') = 'MEDICAMENT'
             and coalesce(c.name, '') !~* 'parapharm|parfum|cosm[ée]t|beaut|hygi[èe]n|b[ée]b[ée]|pansement|accessoire|mat[ée]riel|orthop|consommable|trousse|dentaire|c[ée]r[ée]ale|petits pots')
            """;
    /** Stock vendable en boîtes (lots non bloqués et non périmés). */
    static final String STOCK = """
            coalesce((select sum(b.sealed_boxes + b.loose_units::numeric / greatest(p.units_per_box, 1)) from batches b
                      where b.product_id = p.id and not b.blocked and (b.expiry_date is null or b.expiry_date >= current_date)), 0)
            """;
    private static final String PRODUCT_COLUMNS = "p.id, p.name, c.name, p.category_id, " + STOCK + " as stock, p.sale_price_box, "
            + "si.promo_price, si.description, si.shop_id is not null, " + RX + " as rx, " + MEDICINE + " as medicine, p.image_media_id";
    /** Premier paramètre : la boutique. */
    private static final String PRODUCT_FROM = " from products p left join categories c on c.id = p.category_id "
            + "left join shop_items si on si.product_id = p.id and si.shop_id = ?::uuid ";

    /** Condition SQL (alias p et si) ; ajoute ses paramètres à args. */
    private static String where(ProductQuery f, List<Object> args) {
        StringBuilder w = new StringBuilder("p.status = 'ACTIVE' and coalesce(p.internal_code, '') <> '" + DELIVERY_CODE + "'");
        if (f.q() != null && !f.q().isBlank()) {
            w.append(" and (p.name ilike ? or p.dci ilike ? or p.internal_code ilike ? or p.laboratory ilike ?)");
            String like = "%" + f.q().trim().replaceAll("[%_\\\\]", "") + "%";
            args.addAll(List.of(like, like, like, like));
        }
        if ("pub".equals(f.filter())) {
            w.append(" and si.shop_id is not null");
        } else if ("sellable".equals(f.filter())) {
            w.append(" and not ").append(RX);
        } else if ("add".equals(f.filter())) {
            w.append(" and si.shop_id is null and not ").append(RX);
        }
        if (f.categoryId() != null) {
            w.append(" and p.category_id = ?");
            args.add(f.categoryId());
        }
        if (f.shelfId() != null) {
            w.append(" and p.shelf_id = ?");
            args.add(f.shelfId());
        }
        if (f.inStock()) {
            w.append(" and ").append(STOCK).append(" >= 1");
        }
        return w.toString();
    }

    private static ShopProduct product(ResultSet rs) throws SQLException {
        return new ShopProduct(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, UUID.class),
                rs.getDouble(5), rs.getLong(6), (Long) rs.getObject(7), rs.getString(8), rs.getBoolean(9), rs.getBoolean(10),
                rs.getBoolean(11), rs.getObject(12, UUID.class));
    }

    @Transactional(readOnly = true)
    public ProductPage products(UUID shopId, ProductQuery f, int page, int size) {
        UUID shop = settings(shopId).id();
        String shopArg = shop == null ? null : shop.toString();
        List<Object> args = new ArrayList<>();
        args.add(shopArg);
        String where = where(f, args);
        long total = jdbc.queryForObject("select count(*)" + PRODUCT_FROM + "where " + where, Long.class, args.toArray());
        long published = jdbc.queryForObject("""
                select count(*) from shop_items i join products p on p.id = i.product_id where i.shop_id = ?::uuid and p.status = 'ACTIVE'
                """, Long.class, shopArg);
        int sz = Math.max(1, Math.min(size, 200));
        args.add(sz);
        args.add((long) Math.max(0, page) * sz);
        List<ShopProduct> items = jdbc.query("select " + PRODUCT_COLUMNS + PRODUCT_FROM + "where " + where
                + " order by (si.shop_id is not null) desc, p.name, p.id limit ? offset ?", (rs, i) -> product(rs), args.toArray());
        return new ProductPage(items, total, published, facet("categories", "category_id"), facet("shelves", "shelf_id"));
    }

    /** Catégories ou rayons ayant au moins un produit vendable en ligne, avec leur nombre. */
    private List<Map<String, Object>> facet(String table, String column) {
        return jdbc.query("select c.id, c.name, count(p.id) from " + table + " c join products p on p." + column
                + " = c.id and p.status = 'ACTIVE' and not " + RX + " group by c.id, c.name order by c.name",
                (rs, i) -> Map.of("id", rs.getObject(1, UUID.class), "name", rs.getString(2), "count", rs.getLong(3)));
    }

    /** Ajoute (ou met à jour) un produit dans la boutique, ou l'en retire. */
    @Transactional
    public ShopProduct updateProduct(UUID shopId, UUID id, ProductRequest req) {
        UUID shop = requireShop(shopId);
        ShopProduct p = one(shop, id);
        boolean pub = req.published() == null ? p.published() : req.published();
        if (!pub) {
            jdbc.update("delete from shop_items where shop_id = ? and product_id = ?", shop, id);
            return one(shop, id);
        }
        if (p.rx()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Médicament sur ordonnance ou d'une liste : il ne peut pas être vendu en ligne");
        }
        Long promo = req.promoPrice() == null || req.promoPrice() <= 0 ? null : req.promoPrice();
        String desc = ShopConfig.text(req.description(), 120, "");
        jdbc.update("""
                insert into shop_items (shop_id, product_id, tenant_id, promo_price, description, added_by) values (?, ?, ?, ?, ?, ?)
                on conflict (shop_id, product_id) do update set promo_price = excluded.promo_price, description = excluded.description
                """, shop, id, TenantContext.requireTenantId(), promo, desc.isEmpty() ? null : desc, TenantContext.actorName());
        return one(shop, id);
    }

    @Transactional
    public Map<String, Object> publish(UUID shopId, BulkRequest req) {
        if (req.ids() == null || req.ids().isEmpty()) {
            return Map.of("updated", 0, "skipped", 0L);
        }
        if (req.ids().size() > MAX_BULK) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, MAX_BULK + " produits au plus à la fois");
        }
        UUID shop = requireShop(shopId);
        UUID[] ids = req.ids().toArray(UUID[]::new);
        if (!req.published()) {
            return Map.of("updated", jdbc.update("delete from shop_items where shop_id = ? and product_id = any(?)", shop, ids), "skipped", 0L);
        }
        int n = jdbc.update("""
                insert into shop_items (shop_id, product_id, tenant_id, added_by)
                select ?, p.id, p.tenant_id, ? from products p where p.id = any(?) and p.status = 'ACTIVE' and not %s
                on conflict (shop_id, product_id) do nothing
                """.formatted(RX), shop, TenantContext.actorName(), ids);
        long skipped = jdbc.queryForObject("select count(*) from products p where p.id = any(?) and " + RX, Long.class, (Object) ids);
        return Map.of("updated", n, "skipped", skipped);
    }

    /**
     * Ajoute toute une ligne de produits. matched : ceux qui seront ajoutés ; medicines : médicaments sans tableau de la
     * ligne (compris dans matched seulement s'ils sont demandés) ; rx : écartés (ordonnance ou liste) ;
     * noPrice : écartés faute de prix de vente (la page client ne les montrerait pas).
     */
    @Transactional
    public Map<String, Object> addLine(UUID shopId, LineRequest req) {
        if ((req.q() == null || req.q().trim().length() < 2) && req.categoryId() == null && req.shelfId() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez une catégorie, un rayon ou une marque");
        }
        UUID shop = requireShop(shopId);
        List<Object> args = new ArrayList<>();
        args.add(shop.toString());
        String where = where(new ProductQuery(req.q(), null, req.categoryId(), req.shelfId(), req.inStock()), args)
                + " and si.shop_id is null";
        String sellable = "not " + RX + " and p.sale_price_box > 0";
        String wanted = sellable + (req.medicines() ? "" : " and not " + MEDICINE);
        Map<String, Object> out = new LinkedHashMap<>(jdbc.queryForMap("select count(*) filter (where " + wanted
                + ") as matched, count(*) filter (where " + sellable + " and " + MEDICINE + ") as medicines, count(*) filter (where " + RX
                + ") as rx, count(*) filter (where not " + RX + " and p.sale_price_box <= 0) as \"noPrice\""
                + PRODUCT_FROM + "where " + where, args.toArray()));
        long matched = ((Number) out.get("matched")).longValue();
        out.put("added", 0);
        if (req.dryRun() || matched == 0) {
            return out;
        }
        if (matched > MAX_BULK) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, matched + " produits : c'est trop à la fois (" + MAX_BULK + " au plus). Précisez la ligne.");
        }
        List<Object> insertArgs = new ArrayList<>(List.of(shop, TenantContext.actorName()));
        insertArgs.addAll(args);
        int added = jdbc.update("insert into shop_items (shop_id, product_id, tenant_id, added_by) select ?, p.id, p.tenant_id, ?"
                + PRODUCT_FROM + "where " + where + " and " + wanted
                + " on conflict (shop_id, product_id) do nothing", insertArgs.toArray());
        out.put("added", added);
        audit.record("SHOP_LINE_ADDED", "Shop", shop, Map.of("added", added, "search", nz(req.q()), "medicines", req.medicines()));
        return out;
    }

    /** Photo de la fiche article, envoyée depuis la boutique : la même partout (caisse, produits, toutes les boutiques). */
    public ShopProduct setImage(UUID shopId, UUID id, MultipartFile file) {
        catalog.setImage(id, file);
        return one(settings(shopId).id(), id);
    }

    private ShopProduct one(UUID shop, UUID id) {
        return jdbc.query("select " + PRODUCT_COLUMNS + PRODUCT_FROM + "where p.id = ?", (rs, i) -> product(rs),
                shop == null ? null : shop.toString(), id).stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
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
        // nom, lien et paiements de chaque boutique : l'écran en a besoin pour écrire au client de la bonne boutique
        Map<String, Object> shops = new LinkedHashMap<>();
        for (ShopInfo s : shops()) {
            shops.put(s.id().toString(), Map.of("name", s.name(), "slug", s.slug(), "config", settings(s.id()).config()));
        }
        return Map.of("orders", list, "counts", counts, "shops", shops);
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
        o.put("shopId", rs.getObject("shop_id", UUID.class));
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
