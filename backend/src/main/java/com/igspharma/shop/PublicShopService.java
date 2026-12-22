package com.igspharma.shop;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.media.MediaService;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.platform.branding.TenantBranding;
import com.igspharma.platform.branding.TenantBrandingRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Page publique de la boutique (sans compte) : catalogue, commande, suivi par numéro + téléphone, « J'ai payé ».
 * Le lien (slug) désigne la pharmacie ; tout le reste se fait dans son contexte (RLS). Mêmes règles qu'IGS en ligne :
 * 6 commandes par demi-heure et par appareil, 40 suivis, 12 signalements de paiement.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublicShopService {

    private final JdbcTemplate jdbc;
    private final ShopService shop;
    private final TenantRepository tenants;
    private final TenantBrandingRepository brandings;
    private final MediaService media;
    private final OwnerAlertService ownerAlerts;
    private final AuditService audit;
    private final PlatformTransactionManager txManager;
    private final com.igspharma.catalog.PromotionService promotions;

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    record Shop(UUID id, UUID tenantId, String code, boolean open, Map<String, Object> config, String cover) {
    }

    // ================================================================== catalogue

    public Map<String, Object> get(String slug) {
        Shop s = shop(slug);
        return as(s, () -> data(s, slug));
    }

    private Map<String, Object> data(Shop s, String slug) {
        Tenant t = tenants.findById(s.tenantId()).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
        Map<String, Object> c = s.config();
        Map<String, Object> o = new LinkedHashMap<>(c);
        String base = "/api/v1/public/shop/" + slug;
        o.put("cover", s.cover() == null ? "" : s.cover());
        o.put("logo", brandings.findById(s.tenantId()).map(TenantBranding::getLogoMediaId).isPresent() ? base + "/logo" : "");
        o.put("address", ShopConfig.text(join(t.getAddress(), t.getCity()), 120, ""));
        o.put("phone", ShopConfig.text(t.getPhone(), 30, ""));
        o.put("open", s.open());
        o.put("map", t.getLatitude() != null && t.getLongitude() != null
                ? "https://www.google.com/maps/dir/?api=1&destination=" + t.getLatitude() + "," + t.getLongitude() : "");
        o.put("name", t.getName());
        // promotions en cours ouvertes à la boutique : le meilleur des deux prix (prix boutique ou promotion)
        Map<UUID, com.igspharma.catalog.PromotionService.PromoPrice> promos = promotions.activeAll();
        List<Map<String, Object>> items = jdbc.query("""
                select p.id, p.name, c.name, si.description, p.sale_price_box, si.promo_price, %s as stock,
                       p.image_media_id is not null, extract(epoch from p.updated_at)::bigint
                from shop_items si join products p on p.id = si.product_id left join categories c on c.id = p.category_id
                where si.shop_id = ? and p.status = 'ACTIVE' and not %s and p.sale_price_box > 0
                order by p.name
                """.formatted(ShopService.STOCK, ShopService.RX), (rs, i) -> {
            long price = rs.getLong(5);
            Long promo = (Long) rs.getObject(6);
            boolean onPromo = promo != null && promo > 0 && promo < price;
            long best = onPromo ? promo : price;
            var pm = promos.get(rs.getObject(1, UUID.class));
            if (pm != null && pm.shop() && pm.price() < best) {
                best = pm.price();
            }
            double q = rs.getDouble(7);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("id", rs.getObject(1, UUID.class));
            p.put("name", ShopConfig.text(rs.getString(2), 120, ""));
            p.put("cat", ShopConfig.text(rs.getString(3), 60, ""));
            p.put("desc", ShopConfig.text(rs.getString(4), 120, ""));
            p.put("price", best);
            p.put("was", best < price ? price : 0);
            p.put("av", q >= 6 ? "ok" : q >= 1 ? "low" : "out");
            p.put("img", rs.getBoolean(8) ? base + "/photo/" + rs.getObject(1, UUID.class) + "?v=" + rs.getLong(9) : "");
            return p;
        }, s.id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("shop", o);
        out.put("items", items);
        return out;
    }

    public MediaService.MediaContent photo(String slug, UUID productId) {
        Shop s = shop(slug);
        return as(s, () -> {
            List<UUID> m = jdbc.queryForList("select p.image_media_id from products p join shop_items si on si.product_id = p.id "
                    + "where p.id = ? and si.shop_id = ? and not "
                    + ShopService.RX + " and p.image_media_id is not null", UUID.class, productId, s.id());
            if (m.isEmpty()) {
                throw ApiException.notFound("Photo");
            }
            return media.open(m.get(0));
        });
    }

    public MediaService.MediaContent logo(String slug) {
        Shop s = shop(slug);
        return as(s, () -> {
            UUID id = brandings.findById(s.tenantId()).map(TenantBranding::getLogoMediaId).orElse(null);
            if (id == null) {
                throw ApiException.notFound("Logo");
            }
            return media.open(id);
        });
    }

    // ================================================================== commande

    public record OrderItem(String id, Integer q) {
    }

    public record OrderRequest(String name, String phone, String mode, String addr, String zone, String pay, String note,
                               List<OrderItem> items) {
    }

    public Map<String, Object> order(String slug, OrderRequest b, String ip) {
        if (limited("order|" + ip, 6)) {
            throw new ApiException(ErrorCode.TOO_MANY_REQUESTS, "Trop de commandes depuis cet appareil : réessayez plus tard ou appelez la pharmacie.");
        }
        Shop s = shop(slug);
        if (!s.open()) {
            throw new ApiException(ErrorCode.CONFLICT, "La boutique ne prend pas de commandes pour le moment.");
        }
        Map<String, Object> c = s.config();
        boolean delivery = "Livraison".equals(b.mode()) || "DELIVERY".equals(b.mode());
        String name = ShopConfig.text(b.name(), 60, "");
        String phone = ShopConfig.text(b.phone(), 25, "");
        String digits = phone.replaceAll("\\D", "");
        String addr = delivery ? ShopConfig.text(b.addr(), 200, "") : "";
        String zone = delivery ? ShopConfig.text(b.zone(), 40, "") : "";
        if (name.length() < 3) {
            throw bad("Indiquez votre prénom et votre nom.");
        }
        if (digits.length() < 9 || digits.length() > 15) {
            throw bad("Indiquez un numéro de téléphone valide.");
        }
        if (delivery && (!Boolean.TRUE.equals(c.get("delivery")) || addr.length() < 5)) {
            throw bad(Boolean.TRUE.equals(c.get("delivery")) ? "Indiquez l'adresse de livraison." : "La livraison n'est pas proposée.");
        }
        if (!delivery && !Boolean.TRUE.equals(c.get("pickup"))) {
            throw bad("Le retrait à la pharmacie n'est pas proposé.");
        }
        return as(s, () -> new TransactionTemplate(txManager).execute(tx -> {
            Map<String, Map<String, Object>> items = new LinkedHashMap<>();
            for (Object x : (List<?>) data(s, slug).get("items")) {
                Map<?, ?> p = (Map<?, ?>) x;
                items.put(String.valueOf(p.get("id")), new LinkedHashMap<>(cast(p)));
            }
            List<Map<String, Object>> lines = new ArrayList<>();
            List<OrderItem> want = b.items() == null ? List.of() : b.items().subList(0, Math.min(40, b.items().size()));
            for (OrderItem w : want) {
                Map<String, Object> p = w == null ? null : items.get(String.valueOf(w.id()));
                if (p == null) {
                    throw new ApiException(ErrorCode.CONFLICT, "Un produit n'est plus en vente : rechargez la page.");
                }
                if ("out".equals(p.get("av"))) {
                    throw new ApiException(ErrorCode.CONFLICT, p.get("name") + " n'est plus disponible : retirez-le du panier.");
                }
                int q = Math.max(1, Math.min(20, w.q() == null ? 0 : w.q()));
                if (lines.stream().noneMatch(l -> l.get("id").equals(p.get("id").toString()))) {
                    Map<String, Object> l = new LinkedHashMap<>();
                    l.put("id", p.get("id").toString());
                    l.put("name", p.get("name"));
                    l.put("q", q);
                    l.put("price", ((Number) p.get("price")).longValue());
                    lines.add(l);
                }
            }
            if (lines.isEmpty()) {
                throw bad("Votre panier est vide.");
            }
            long sub = lines.stream().mapToLong(l -> ((Number) l.get("q")).longValue() * ((Number) l.get("price")).longValue()).sum();
            long min = ((Number) c.get("minOrder")).longValue();
            if (min > 0 && sub < min) {
                throw bad("Commande minimum : " + String.format(Locale.FRANCE, "%,d", min).replaceAll("[  ]", " ") + " F CFA.");
            }
            Long fee = ShopConfig.fee(c, sub, delivery, zone);
            if (fee == null) {
                throw bad("Choisissez votre quartier de livraison.");
            }
            List<String> pays = new ArrayList<>();
            if (Boolean.TRUE.equals(c.get("cash"))) {
                pays.add("CASH");
            }
            if (Boolean.TRUE.equals(c.get("wave"))) {
                pays.add("WAVE");
            }
            if (Boolean.TRUE.equals(c.get("om"))) {
                pays.add("ORANGE_MONEY");
            }
            String asked = b.pay() == null ? "" : b.pay();
            String pay = asked.startsWith("Espèces") || "CASH".equals(asked) ? "CASH" : asked.contains("Wave") || "WAVE".equals(asked)
                    ? "WAVE" : asked.contains("Orange") || "ORANGE_MONEY".equals(asked) ? "ORANGE_MONEY" : "";
            if (!pays.contains(pay)) {
                pay = pays.isEmpty() ? "OTHER" : pays.get(0);
            }
            // numéros suivis sur toute la pharmacie, quelle que soit la boutique : une commande à la fois
            jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
            }, "shop-order|" + s.tenantId());
            Integer n = jdbc.queryForObject("""
                    update shop_settings set seq_order = greatest((select max(x.seq_order) from shop_settings x where x.tenant_id = ?),
                                                                   (select count(*) from shop_orders)) + 1
                    where id = ? returning seq_order
                    """, Integer.class, s.tenantId(), s.id());
            String number = "BTQ-" + String.format("%04d", n);
            UUID id = UUID.randomUUID();
            String note = ShopConfig.text(b.note(), 200, "");
            jdbc.update("""
                    insert into shop_orders (id, tenant_id, shop_id, number, customer_name, phone, phone_key, address, zone, mode, payment,
                                             note, lines, subtotal, fee, total, history)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?::jsonb)
                    """, id, s.tenantId(), s.id(), number, name, phone, digits.substring(digits.length() - 6), addr.isEmpty() ? null : addr,
                    zone.isEmpty() ? null : zone, delivery ? "DELIVERY" : "PICKUP", pay, note.isEmpty() ? null : note,
                    shop.write(lines), sub, fee, sub + fee, shop.write(List.of(ShopService.hist("Nouvelle", "client"))));
            audit.record(s.tenantId(), "SHOP_ORDER_NEW", "ShopOrder", id, Map.of("number", number, "total", sub + fee));
            alert(shop.shops().size() > 1 ? (String) c.get("title") : "", number, name, phone, delivery, zone, ShopService.payLabel(pay, delivery ? "Livraison" : "Retrait"), lines, fee, sub + fee);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", number);
            out.put("name", name);
            out.put("phone", phone);
            out.put("mode", delivery ? "Livraison" : "Retrait");
            out.put("addr", addr);
            out.put("zone", zone);
            out.put("pay", ShopService.payLabel(pay, delivery ? "Livraison" : "Retrait"));
            out.put("items", lines);
            out.put("sub", sub);
            out.put("fee", fee);
            out.put("total", sub + fee);
            out.put("status", "Nouvelle");
            out.put("paid", false);
            return out;
        }));
    }

    /** Alerte au titulaire (notification + WhatsApp) : la commande est à traiter dans « Boutique en ligne ». */
    private void alert(String shopName, String number, String name, String phone, boolean delivery, String zone, String pay,
                       List<Map<String, Object>> lines, long fee, long total) {
        try {
            StringBuilder detail = new StringBuilder();
            for (Map<String, Object> l : lines) {
                detail.append("\n• ").append(l.get("q")).append(" × ").append(l.get("name"));
            }
            String how = (delivery ? "Livraison" + (zone.isEmpty() ? "" : " · " + zone) : "Retrait à la pharmacie") + " · " + pay;
            String from = shopName.isEmpty() ? "" : " (" + shopName + ")";
            String body = name + " (" + phone + ") · " + how + " · " + OwnerAlertService.money(total);
            ownerAlerts.alert("SHOP_ORDER", "Nouvelle commande en ligne" + from + " · " + number, body, "/shop",
                    "🛒 " + ownerAlerts.pharmacyName() + "\nNouvelle commande en ligne" + from + " " + number + "\n" + name + " · " + phone
                            + "\n" + how + detail + (fee > 0 ? "\nLivraison : " + OwnerAlertService.money(fee) : "")
                            + "\nTotal : " + OwnerAlertService.money(total), null, "ShopOrder", number);
        } catch (RuntimeException e) {
            log.warn("Alerte de commande en ligne {} non envoyée : {}", number, e.getMessage());
        }
    }

    // ================================================================== suivi et paiement signalé

    public Map<String, Object> track(String slug, String number, String tel, String ip) {
        Shop s = shop(slug);
        return as(s, () -> pub(find(s, number, tel, "track|" + ip, 40)));
    }

    public record PaidSignal(String tel, String ref) {
    }

    /** « J'ai payé » : le client signale son paiement Wave ou Orange Money ; la pharmacie le vérifie puis le marque reçu. */
    public Map<String, Object> paid(String slug, String number, PaidSignal req, String ip) {
        Shop s = shop(slug);
        return as(s, () -> {
            Map<String, Object> o = find(s, number, req == null ? null : req.tel(), "paid|" + ip, 12);
            String pay = (String) o.get("pay");
            if ("Annulée".equals(o.get("status")) || Boolean.TRUE.equals(o.get("paid")) || !(pay.contains("Wave") || pay.contains("Orange"))) {
                return pub(o);
            }
            String ref = ShopConfig.text(req.ref(), 40, "");
            jdbc.update("""
                    update shop_orders set pay_signal_at = now(), pay_signal_ref = ?, history = history || ?::jsonb, updated_at = now()
                    where id = ?
                    """, ref.isEmpty() ? null : ref, shop.write(List.of(ShopService.hist("Paiement signalé" + (ref.isEmpty() ? "" : " (" + ref + ")"),
                    "client"))), o.get("uuid"));
            audit.record(s.tenantId(), "SHOP_ORDER_PAY_SIGNAL", "ShopOrder", o.get("uuid"), Map.of("number", o.get("id"), "reference", ref));
            return pub(shop.load((UUID) o.get("uuid")));
        });
    }

    private Map<String, Object> find(Shop s, String number, String tel, String key, int max) {
        if (limited(key, max)) {
            throw new ApiException(ErrorCode.TOO_MANY_REQUESTS, "Trop d'essais : réessayez plus tard.");
        }
        String t = tel == null ? "" : tel.replaceAll("\\D", "");
        t = t.length() > 6 ? t.substring(t.length() - 6) : t;
        String no = ShopConfig.text(number, 20, "").toUpperCase(Locale.ROOT);
        List<UUID> ids = t.length() < 6 ? List.of()
                : jdbc.queryForList("select id from shop_orders where shop_id = ? and number = ? and phone_key = ?", UUID.class, s.id(), no, t);
        if (ids.isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Commande introuvable : vérifiez le numéro et le téléphone.");
        }
        return shop.load(ids.get(0));
    }

    private static Map<String, Object> pub(Map<String, Object> o) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", o.get("id"));
        p.put("status", o.get("status"));
        p.put("mode", o.get("mode"));
        p.put("why", "Annulée".equals(o.get("status")) ? o.get("why") : "");
        p.put("pay", o.get("pay"));
        p.put("total", o.get("total"));
        p.put("fee", o.get("fee"));
        p.put("zone", o.get("zone"));
        p.put("paid", o.get("paid"));
        Object sig = o.get("paySig");
        p.put("paySig", sig instanceof Map<?, ?> m ? Map.of("at", m.get("at")) : null);
        return p;
    }

    // ================================================================== outils

    private Shop shop(String slug) {
        String sl = ShopConfig.text(slug, 60, "").toLowerCase(Locale.ROOT);
        List<Shop> found = TenantContext.asPlatform(() -> jdbc.query("""
                select s.id, s.tenant_id, t.code, s.open, s.config::text, s.cover from shop_settings s join tenants t on t.id = s.tenant_id
                where s.slug = ? and t.status in ('TRIAL', 'ACTIVE')
                """, (rs, i) -> new Shop(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getBoolean(4), Map.of("raw", rs.getString(5)), rs.getString(6)), sl));
        if (found.isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Boutique introuvable : vérifiez le lien.");
        }
        Shop f = found.get(0);
        Tenant t = TenantContext.asPlatform(() -> tenants.findById(f.tenantId()).orElseThrow());
        Map<String, Object> cfg = ShopConfig.clean(shop.json((String) f.config().get("raw")), ShopConfig.defaults(t.getName(), t.getPhone()));
        return new Shop(f.id(), f.tenantId(), f.code(), f.open(), cfg, f.cover());
    }

    private <T> T as(Shop s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(s.tenantId(), s.code(), false, TenantContext.ActorType.SYSTEM, null,
                "Boutique en ligne"), action);
    }

    /** max essais par demi-heure pour une clé (action + adresse IP). */
    boolean limited(String key, int max) {
        long now = System.currentTimeMillis();
        if (hits.size() > 5000) {
            hits.clear();
        }
        Deque<Long> d = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (d) {
            while (!d.isEmpty() && now - d.peekFirst() > 30 * 60_000L) {
                d.pollFirst();
            }
            if (d.size() >= max) {
                return true;
            }
            d.addLast(now);
            return false;
        }
    }

    private static ApiException bad(String msg) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, msg);
    }

    private static String join(String a, String b) {
        String x = a == null ? "" : a.trim();
        String y = b == null ? "" : b.trim();
        return x.isEmpty() ? y : y.isEmpty() || x.toLowerCase(Locale.ROOT).contains(y.toLowerCase(Locale.ROOT)) ? x : x + ", " + y;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }
}
