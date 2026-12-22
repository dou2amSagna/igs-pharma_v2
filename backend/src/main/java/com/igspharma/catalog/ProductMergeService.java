package com.igspharma.catalog;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.catalog.CatalogDtos.ProductResponse;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Fusion d'articles en double (bouton « Fusionner » d'IGS v1). Tout ce qui référence les doublons
 * est rattaché à l'article conservé : lots (donc le stock), mouvements, ventes, achats, retours,
 * inventaires, codes-barres, historique de prix. Les doublons sont désactivés et pointent vers
 * l'article conservé ; l'opération est tracée dans le journal d'audit.
 */
@Service
@RequiredArgsConstructor
public class ProductMergeService {

    /**
     * Tables qui référencent products(id) par product_id. Toute nouvelle clé étrangère vers products
     * doit être ajoutée ici (vérifié par ProductMergeIT).
     */
    public static final List<String> REFERENCING_TABLES = List.of(
            "batches", "stock_movements", "product_barcodes", "price_history", "catalog_contributions",
            "sale_lines", "purchase_order_lines", "delivery_lines", "supplier_return_lines", "demand_items",
            "inventory_counts", "inventory_results", "reserve_transfers", "stock_control_lines", "depot_transfer_lines",
            "depot_sale_lines", "stock_adjust_entries");

    /**
     * Tables à une ligne par article (product_id = clé primaire) : les lignes des doublons sont cumulées sur l'article
     * conservé (réserve : boîtes additionnées, emplacement et minimum au rayon gardés s'ils existent déjà), ou une ligne
     * par article et par fournisseur (codes grossistes : celui de l'article conservé l'emporte), ou une ligne par dépôt
     * et par lot (stock des dépôts : quantités additionnées sur le lot de même numéro et même date), ou une ligne par
     * promotion (articles d'une promotion : celle de l'article conservé l'emporte), ou une ligne par contrôle de stock
     * à plusieurs (liste à compter : une seule ligne ; comptages : un compteur qui a compté les deux fiches garde la somme),
     * ou un signalement ouvert par article et par pièce (produits à retourner : celui de l'article conservé l'emporte),
     * ou une ligne par article et par type d'alerte (journal anti-répétition : celui de l'article conservé est gardé).
     */
    public static final List<String> CUMULATED_TABLES = List.of("product_reserves", "product_supplier_codes", "depot_stock",
            "promotion_items", "shop_items", "stock_control_items", "stock_control_counts", "product_flags", "product_alert_log");

    /**
     * Tables liées aux articles volontairement non déplacées : registres réglementaires figés (l'ordonnancier garde
     * l'article délivré tel qu'il était ; la fiche fusionnée reste en base, désactivée).
     */
    public static final List<String> HISTORICAL_TABLES = List.of("rx_register_entries");

    static final int MAX_SOURCES = 20;

    public record MergeRequest(@NotEmpty @Size(max = MAX_SOURCES) List<UUID> sourceIds,
                               @Size(max = 500) String reason) {
    }

    public record MergeResponse(ProductResponse target, List<UUID> mergedIds, Map<String, Integer> moved) {
    }

    private final ProductRepository products;
    private final CatalogService catalog;
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final AuditService audit;

    @Transactional
    public MergeResponse merge(UUID targetId, MergeRequest req) {
        Set<UUID> sourceIds = new LinkedHashSet<>(req.sourceIds());
        if (sourceIds.contains(targetId)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "L'article conservé ne peut pas être fusionné avec lui-même");
        }
        // Verrou des fiches concernées (ordre stable) : pas de fusion croisée simultanée
        List<UUID> all = new ArrayList<>(sourceIds);
        all.add(targetId);
        all.sort(null);
        jdbc.queryForList("select id from products where id = any(?::uuid[]) order by id for update", UUID.class,
                uuidArray(all));

        Product target = catalog.load(targetId);
        if (target.getMergedIntoId() != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "L'article conservé a lui-même été fusionné");
        }
        List<Product> sources = new ArrayList<>();
        for (UUID id : sourceIds) {
            Product s = catalog.load(id);
            if (s.getMergedIntoId() != null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "« " + s.getName() + " » a déjà été fusionné");
            }
            checkCompatible(target, s);
            sources.add(s);
        }
        Long openInventories = jdbc.queryForObject(
                "select count(*) from inventory_campaigns where status = 'IN_PROGRESS'", Long.class);
        if (openInventories != null && openInventories > 0) {
            throw new ApiException(ErrorCode.INVENTORY_STATE, "Fusion impossible pendant un inventaire en cours");
        }

        // Rattachement de toutes les références (SQL direct : volumes potentiellement importants)
        em.flush();
        String ids = uuidArray(sourceIds);
        // stock négatif (lot « à régulariser ») : un seul par article ; ceux des doublons sont cumulés sur un seul lot,
        // les autres deviennent des lots vides ordinaires (le total de l'article ne change pas)
        List<Map<String, Object>> deficits = jdbc.queryForList("""
                select id, product_id from batches where deficit and product_id = any(?::uuid[])
                order by case when product_id = ? then 0 else 1 end, id""", uuidArray(all), targetId);
        if (deficits.size() > 1) {
            UUID keep = (UUID) deficits.getFirst().get("id");
            String others = uuidArray(deficits.stream().skip(1).map(m -> (UUID) m.get("id")).toList());
            jdbc.update("""
                    update batches set sealed_boxes = sealed_boxes + (select coalesce(sum(sealed_boxes), 0) from batches where id = any(?::uuid[])),
                                       loose_units = loose_units + (select coalesce(sum(loose_units), 0) from batches where id = any(?::uuid[]))
                    where id = ?""", others, others, keep);
            jdbc.update("update batches set sealed_boxes = 0, loose_units = 0, deficit = false where id = any(?::uuid[])", others);
        }
        Map<String, Integer> moved = new LinkedHashMap<>();
        for (String table : REFERENCING_TABLES) {
            int n = jdbc.update("update " + table + " set product_id = ? where product_id = any(?::uuid[])", targetId, ids);
            if (n > 0) {
                moved.put(table, n);
            }
        }
        // réserve : le stock des doublons rejoint l'article conservé, leurs boîtes en réserve aussi
        int reserves = jdbc.update("""
                insert into product_reserves (product_id, tenant_id, reserve_boxes, location, shelf_min, updated_at, updated_by)
                select ?, tenant_id, sum(reserve_boxes), max(location), max(shelf_min), now(), ?
                from product_reserves where product_id = any(?::uuid[]) group by tenant_id
                on conflict (product_id) do update set
                    reserve_boxes = product_reserves.reserve_boxes + excluded.reserve_boxes,
                    location = coalesce(product_reserves.location, excluded.location),
                    shelf_min = coalesce(product_reserves.shelf_min, excluded.shelf_min),
                    updated_at = now(), updated_by = excluded.updated_by
                """, targetId, TenantContext.actorName(), ids);
        jdbc.update("delete from product_reserves where product_id = any(?::uuid[])", ids);
        if (reserves > 0) {
            moved.put("product_reserves", reserves);
        }
        // codes grossistes : ceux des doublons rejoignent l'article conservé, sauf chez un fournisseur où il en a déjà un
        // (le sien est gardé ; entre doublons, le premier code enregistré)
        jdbc.update("""
                delete from product_supplier_codes s where s.product_id = any(?::uuid[]) and exists (
                    select 1 from product_supplier_codes o where o.supplier_id = s.supplier_id
                      and (o.product_id = ? or (o.product_id = any(?::uuid[]) and (o.updated_at, o.id) < (s.updated_at, s.id))))
                """, ids, targetId, ids);
        int supplierCodes = jdbc.update("update product_supplier_codes set product_id = ? where product_id = any(?::uuid[])",
                targetId, ids);
        if (supplierCodes > 0) {
            moved.put("product_supplier_codes", supplierCodes);
        }
        // stock des dépôts : les lots des doublons rejoignent ceux de l'article conservé (même dépôt, même lot et même
        // date : quantités additionnées)
        int depotStock = jdbc.update("""
                insert into depot_stock (id, tenant_id, depot_id, product_id, lot_number, expiry_date, quantity, unit_cost, updated_at)
                select gen_random_uuid(), tenant_id, depot_id, ?, lot_number, expiry_date, sum(quantity), max(unit_cost), now()
                from depot_stock where product_id = any(?::uuid[])
                group by tenant_id, depot_id, lot_number, expiry_date
                on conflict (depot_id, product_id, coalesce(lot_number, ''), coalesce(expiry_date, DATE '1900-01-01'))
                do update set quantity = depot_stock.quantity + excluded.quantity, updated_at = now()
                """, targetId, ids);
        jdbc.update("delete from depot_stock where product_id = any(?::uuid[])", ids);
        if (depotStock > 0) {
            moved.put("depot_stock", depotStock);
        }
        // promotions : l'article conservé rejoint les promotions des doublons (son prix promo est gardé s'il y est déjà)
        int promoItems = jdbc.update("""
                insert into promotion_items (promotion_id, tenant_id, product_id, promo_price)
                select distinct on (promotion_id) promotion_id, tenant_id, ?, promo_price
                from promotion_items where product_id = any(?::uuid[])
                order by promotion_id, promo_price nulls last
                on conflict (promotion_id, product_id) do nothing
                """, targetId, ids);
        jdbc.update("delete from promotion_items where product_id = any(?::uuid[])", ids);
        if (promoItems > 0) {
            moved.put("promotion_items", promoItems);
        }
        // boutiques en ligne : l'article conservé prend la place des doublons (son prix promo et sa description s'il y est déjà)
        int shopItems = jdbc.update("""
                insert into shop_items (shop_id, product_id, tenant_id, promo_price, description, added_at, added_by)
                select distinct on (shop_id) shop_id, ?, tenant_id, promo_price, description, added_at, added_by
                from shop_items where product_id = any(?::uuid[])
                order by shop_id, added_at
                on conflict (shop_id, product_id) do nothing
                """, targetId, ids);
        jdbc.update("delete from shop_items where product_id = any(?::uuid[])", ids);
        if (shopItems > 0) {
            moved.put("shop_items", shopItems);
        }
        // contrôle de stock à plusieurs en cours : l'article conservé prend la place des doublons dans la liste à compter,
        // et le comptage d'un compteur qui avait compté plusieurs de ces fiches devient leur somme
        int ctlItems = jdbc.update("""
                insert into stock_control_items (id, tenant_id, control_id, product_id, product_name, added_by, created_at)
                select gen_random_uuid(), i.tenant_id, i.control_id, ?, p.name, max(i.added_by), min(i.created_at)
                from stock_control_items i join products p on p.id = ?
                where i.product_id = any(?::uuid[])
                group by i.tenant_id, i.control_id, p.name
                on conflict (control_id, product_id) do nothing
                """, targetId, targetId, ids);
        jdbc.update("delete from stock_control_items where product_id = any(?::uuid[])", ids);
        int ctlCounts = jdbc.update("""
                insert into stock_control_counts (id, tenant_id, control_id, product_id, counter_id, counter_name, counted_boxes,
                                                  counted_units, elsewhere, counted_at)
                select gen_random_uuid(), tenant_id, control_id, ?, counter_id, max(counter_name), sum(counted_boxes),
                       sum(counted_units), bool_or(elsewhere), max(counted_at)
                from stock_control_counts where product_id = any(?::uuid[])
                group by tenant_id, control_id, counter_id
                on conflict (control_id, product_id, counter_id) do update set
                    counted_boxes = stock_control_counts.counted_boxes + excluded.counted_boxes,
                    counted_units = stock_control_counts.counted_units + excluded.counted_units,
                    elsewhere = stock_control_counts.elsewhere or excluded.elsewhere,
                    counted_at = greatest(stock_control_counts.counted_at, excluded.counted_at)
                """, targetId, ids);
        jdbc.update("delete from stock_control_counts where product_id = any(?::uuid[])", ids);
        if (ctlItems + ctlCounts > 0) {
            moved.put("stock_control_items", ctlItems);
            moved.put("stock_control_counts", ctlCounts);
        }
        // produits à retourner : un signalement ouvert par article, type et pièce (celui de l'article conservé, puis le premier)
        jdbc.update("""
                delete from product_flags f where f.product_id = any(?::uuid[]) and f.resolved_at is null and exists (
                    select 1 from product_flags o where o.kind = f.kind and o.ref_id is not distinct from f.ref_id
                      and o.resolved_at is null and o.id <> f.id
                      and (o.product_id = ? or (o.product_id = any(?::uuid[]) and (o.created_at, o.id) < (f.created_at, f.id))))
                """, ids, targetId, ids);
        int flags = jdbc.update("update product_flags set product_id = ? where product_id = any(?::uuid[])", targetId, ids);
        if (flags > 0) {
            moved.put("product_flags", flags);
        }
        // journal des alertes envoyées (ruptures, dormants) : celui de l'article conservé suffit
        jdbc.update("delete from product_alert_log where product_id = any(?::uuid[])", ids);
        em.clear();

        // Fiche conservée : complétée avec les informations absentes, prises sur les doublons
        target = catalog.load(targetId);
        Map<String, Object> attributes = new HashMap<>();
        for (Product s : sources) {
            fill(target::getGlobalProductId, target::setGlobalProductId, s.getGlobalProductId());
            fill(target::getDci, target::setDci, s.getDci());
            fill(target::getDosage, target::setDosage, s.getDosage());
            fill(target::getForm, target::setForm, s.getForm());
            fill(target::getPackaging, target::setPackaging, s.getPackaging());
            fill(target::getLaboratory, target::setLaboratory, s.getLaboratory());
            fill(target::getCategoryId, target::setCategoryId, s.getCategoryId());
            fill(target::getShelfId, target::setShelfId, s.getShelfId());
            fill(target::getImageMediaId, target::setImageMediaId, s.getImageMediaId());
            s.getAttributes().forEach(attributes::putIfAbsent);
        }
        attributes.putAll(target.getAttributes());
        target.setAttributes(attributes);
        catalog.updateCompleteness(target);

        Instant now = Instant.now();
        List<String> names = new ArrayList<>();
        for (UUID id : sourceIds) {
            Product s = catalog.load(id);
            s.setStatus(ProductStatus.INACTIVE);
            s.setMergedIntoId(targetId);
            s.setMergedAt(now);
            products.save(s);
            names.add(s.getName());
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sources", sourceIds.stream().map(UUID::toString).toList());
        details.put("sourceNames", names);
        details.put("moved", moved);
        details.put("reason", req.reason() == null ? "" : req.reason());
        audit.record("PRODUCT_MERGED", "Product", targetId, details);
        em.flush();
        return new MergeResponse(catalog.get(targetId), List.copyOf(sourceIds), moved);
    }

    /**
     * Les unités ouvertes (détail CH) d'un lot n'ont de sens qu'avec le même nombre d'unités par
     * boîte : sinon le stock converti serait faux.
     */
    private void checkCompatible(Product target, Product source) {
        if (source.effectiveUnitsPerBox() == target.effectiveUnitsPerBox()) {
            return;
        }
        Long looseUnits = jdbc.queryForObject("select coalesce(sum(loose_units), 0) from batches where product_id = ?",
                Long.class, source.getId());
        if (looseUnits != null && looseUnits > 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "« " + source.getName() + " » a des unités au détail ouvertes et un conditionnement différent ("
                            + source.effectiveUnitsPerBox() + " au lieu de " + target.effectiveUnitsPerBox() + ")",
                    GlobalExceptionHandler.details("productId", source.getId(), "looseUnits", looseUnits));
        }
    }

    private static <T> void fill(Supplier<T> current, Consumer<T> setter, T candidate) {
        if (current.get() == null && candidate != null) {
            setter.accept(candidate);
        }
    }

    private static String uuidArray(Iterable<UUID> ids) {
        StringBuilder b = new StringBuilder("{");
        for (UUID id : ids) {
            b.append(b.length() > 1 ? "," : "").append(id);
        }
        return b.append("}").toString();
    }
}
