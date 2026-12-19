package com.igspharma.stock;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.scanner.ScannerService;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Ajustement du stock par téléphone (Gestion des stocks › Ajuster le stock) : un responsable qui a le droit d'ajuster
 * le stock affiche un QR code (4 h, un seul ouvert à la fois, fermé depuis le poste) ; le téléphone qui le scanne cherche
 * un produit, saisit ce qu'il compte au rayon, voit l'écart avec le stock du logiciel puis valide : le stock devient ce
 * compte (mêmes règles qu'une régularisation d'inventaire). Chaque ajustement est gardé et tracé au nom du téléphone.
 */
@Service
@RequiredArgsConstructor
public class StockAdjustPhoneService {

    private static final Duration VALIDITY = Duration.ofHours(4);
    public static final List<String> REASONS = List.of("Ajustement après comptage en rayon", "Correction du stock",
            "Ajustement après inventaire", "Casse ou perte constatée");

    public record LinkResponse(UUID id, String token, Instant expiresAt, List<String> lanUrls) {
    }

    public record EntryRow(UUID id, String productName, String phoneName, int unitsPerBox, int beforeUnits, int afterUnits,
                           int deltaUnits, String reason, Instant at) {
    }

    public record LinkState(UUID id, String openedBy, Instant createdAt, Instant expiresAt, boolean open, String closedBy,
                            List<EntryRow> entries) {
    }

    public record JoinRequest(@Size(max = 200) String token, @Size(max = 120) String name) {
    }

    /** @param dryRun vrai : renvoie l'écart avec le stock du logiciel sans rien changer (étape « vérifier ») */
    public record AdjustRequest(@NotNull UUID productId, @Min(0) int boxes, @Min(0) Integer units,
                                @Size(max = 160) String reason, @Size(max = 120) String name, boolean dryRun) {
    }

    record Link(UUID id, UUID tenantId) {
    }

    private final JdbcTemplate jdbc;
    private final StockService stock;
    private final AuditService audit;

    // ================================================================== côté poste (connecté, droit stock:adjust)

    /** Nouveau QR code : celui qui était ouvert est fermé (un seul lien d'ajustement actif par pharmacie). */
    @Transactional
    public LinkResponse open() {
        jdbc.update("update stock_adjust_links set closed_at = now(), closed_by = ? where closed_at is null",
                TenantContext.actorName());
        UUID id = UUID.randomUUID();
        String token = StockControlLiveService.newToken();
        Instant expires = Instant.now().plus(VALIDITY);
        jdbc.update("""
                insert into stock_adjust_links (id, tenant_id, token_hash, opened_by_id, opened_by_name, expires_at)
                values (?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), StockControlLiveService.hash(token), TenantContext.actorId(),
                TenantContext.actorName(), Timestamp.from(expires));
        audit.record("STOCK_ADJUST_QR_OPENED", "StockAdjustLink", id, Map.of("expiresAt", expires.toString()));
        return new LinkResponse(id, token, expires, ScannerService.lanUrls());
    }

    /** Dernier lien des 24 dernières heures et ses ajustements (le poste suit ce que font les téléphones). */
    @Transactional(readOnly = true)
    public LinkState current() {
        List<LinkState> links = jdbc.query("""
                select id, opened_by_name, created_at, expires_at, closed_at, closed_by from stock_adjust_links
                where created_at > now() - interval '24 hours' order by created_at desc limit 1
                """, (rs, i) -> {
            Instant expires = rs.getTimestamp("expires_at").toInstant();
            boolean open = rs.getTimestamp("closed_at") == null && expires.isAfter(Instant.now());
            UUID id = rs.getObject("id", UUID.class);
            return new LinkState(id, rs.getString("opened_by_name"), rs.getTimestamp("created_at").toInstant(), expires, open,
                    rs.getString("closed_by"), List.of());
        });
        if (links.isEmpty()) {
            return null;
        }
        LinkState l = links.get(0);
        List<EntryRow> entries = jdbc.query("""
                select id, product_name, phone_name, units_per_box, before_units, after_units, delta_units, reason, created_at
                from stock_adjust_entries where link_id = ? order by created_at desc limit 200
                """, (rs, i) -> new EntryRow(rs.getObject("id", UUID.class), rs.getString("product_name"),
                rs.getString("phone_name"), rs.getInt("units_per_box"), rs.getInt("before_units"), rs.getInt("after_units"),
                rs.getInt("delta_units"), rs.getString("reason"), rs.getTimestamp("created_at").toInstant()), l.id());
        return new LinkState(l.id(), l.openedBy(), l.createdAt(), l.expiresAt(), l.open(), l.closedBy(), entries);
    }

    @Transactional
    public LinkState close(UUID id) {
        if (jdbc.update("update stock_adjust_links set closed_at = now(), closed_by = ? where id = ? and closed_at is null",
                TenantContext.actorName(), id) > 0) {
            audit.record("STOCK_ADJUST_QR_CLOSED", "StockAdjustLink", id, Map.of());
        } else if (jdbc.queryForObject("select count(*) from stock_adjust_links where id = ?", Integer.class, id) == 0) {
            throw ApiException.notFound("QR code d'ajustement"); // lien d'une autre pharmacie (invisible sous RLS) ou inconnu
        }
        return current();
    }

    // ================================================================== côté téléphone (sans compte, jeton du QR code)

    private Link link(String token) {
        List<Map<String, Object>> found = TenantContext.asPlatform(() -> jdbc.queryForList(
                "select id, tenant_id, expires_at, closed_at from stock_adjust_links where token_hash = ?",
                StockControlLiveService.hash(token == null ? "" : token)));
        if (found.isEmpty()) {
            throw closed("QR code inconnu : scannez celui affiché dans Gestion des stocks › Ajuster le stock");
        }
        Map<String, Object> f = found.get(0);
        if (f.get("closed_at") != null) {
            throw closed("Ajustement fermé depuis le poste : ce téléphone est déconnecté.");
        }
        if (((Timestamp) f.get("expires_at")).toInstant().isBefore(Instant.now())) {
            throw closed("QR code expiré : demandez au poste d'en afficher un nouveau.");
        }
        return new Link((UUID) f.get("id"), (UUID) f.get("tenant_id"));
    }

    private static ApiException closed(String message) {
        return new ApiException(ErrorCode.UNAUTHORIZED, message, Map.of("reason", "LINK_CLOSED"));
    }

    private static String cleanName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.length() < 2) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Tapez votre prénom et votre nom");
        }
        return n.substring(0, Math.min(120, n.length()));
    }

    private <T> T as(Link l, String name, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(l.tenantId(), null, false, TenantContext.ActorType.SYSTEM, null,
                name + " (téléphone)"), action);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> join(JoinRequest req) {
        String name = cleanName(req.name());
        Link l = link(req.token());
        return as(l, name, () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("name", name);
            m.put("pharmacy", jdbc.queryForObject("select name from tenants where id = ?", String.class, l.tenantId()));
            m.put("expiresAt", jdbc.queryForObject("select expires_at from stock_adjust_links where id = ?", Timestamp.class,
                    l.id()).toInstant());
            m.put("reasons", REASONS);
            return m;
        });
    }

    /** Recherche d'un produit (nom, code, code-barres) : 15 au plus ; le stock n'est montré qu'à l'étape « vérifier ». */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> search(String token, String q) {
        Link l = link(token);
        String t = q == null ? "" : q.trim();
        if (t.length() < 2) {
            return List.of();
        }
        return as(l, "recherche", () -> jdbc.query("""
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

    /**
     * Vérifier ({@code dryRun}) puis valider : le stock total devient le compte saisi (boîtes entières + unités de la boîte
     * entamée), avec le motif choisi. Rend le stock avant, après et l'écart, en unités (boîtes sans vente au détail).
     */
    @Transactional
    public Map<String, Object> adjust(String token, AdjustRequest req) {
        String name = cleanName(req.name());
        Link l = link(token);
        String reason = req.reason() != null && REASONS.contains(req.reason()) ? req.reason() : REASONS.get(0);
        return as(l, name, () -> {
            StockDtos.ProductStock ps = stock.productStock(req.productId());
            int upb = ps.retailEnabled() && ps.unitsPerBox() > 1 ? ps.unitsPerBox() : 1;
            int units = req.units() == null || upb == 1 ? 0 : req.units();
            if (units >= upb && upb > 1) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Boîte entamée : " + (upb - 1) + " au plus, sinon comptez une boîte entière");
            }
            int target = req.boxes() * upb + units;
            int before;
            int delta;
            if (req.dryRun()) {
                before = ps.totalUnits();
                delta = target - before;
            } else {
                delta = stock.setTotalUnits(req.productId(), cur -> target, reason, "Compté au rayon par " + name
                        + " (téléphone)", "STOCK_ADJUST_PHONE", l.id().toString());
                before = target - delta;
                jdbc.update("""
                        insert into stock_adjust_entries (id, tenant_id, link_id, product_id, product_name, phone_name,
                                                          units_per_box, before_units, after_units, delta_units, reason)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, UUID.randomUUID(), l.tenantId(), l.id(), req.productId(), ps.productName(), name, upb, before,
                        target, delta, reason);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("applied", !req.dryRun());
            m.put("productName", ps.productName());
            m.put("unitsPerBox", upb);
            m.put("beforeUnits", before);
            m.put("afterUnits", target);
            m.put("deltaUnits", delta);
            m.put("reason", reason);
            return m;
        });
    }
}
