package com.igspharma.whatsapp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.Product;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.audit.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Produits surveillés à la vente : liste réglée par le titulaire (stupéfiants, produits chers, produits souvent
 * volés…), prévenu à chaque vente ou à partir d'une quantité, plus l'option « tous les produits sur liste ».
 * Le contrôle des ventes est fait par la caisse ({@code SaleService}) via {@link #matches}.
 */
@Service
@RequiredArgsConstructor
public class WatchedProductService {

    private static final Set<DrugSchedule> LISTED = Set.of(DrugSchedule.A, DrugSchedule.B, DrugSchedule.C);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final WhatsAppService whatsapp;

    public record Item(@NotNull UUID productId, @Min(0) int minQty) {
    }

    public record Request(boolean listed, @NotNull @Size(max = 300) List<@Valid Item> items) {
    }

    public record ItemRow(UUID productId, String name, String code, long price, String schedule, int minQty) {
    }

    public record Watched(boolean listed, List<ItemRow> items) {
    }

    /** Configuration brute (aucune ligne = rien de surveillé). */
    record Config(boolean listed, Map<UUID, Integer> minQty) {
        boolean empty() {
            return !listed && minQty.isEmpty();
        }
    }

    @Transactional(readOnly = true)
    public Watched get() {
        Config c = config();
        List<ItemRow> rows = new ArrayList<>();
        if (!c.minQty().isEmpty()) {
            Map<UUID, Map<String, Object>> byId = new LinkedHashMap<>();
            jdbc.queryForList("select id, name, internal_code, sale_price_box, drug_schedule from products where id = any(?::uuid[])",
                            "{" + String.join(",", c.minQty().keySet().stream().map(UUID::toString).toList()) + "}")
                    .forEach(r -> byId.put((UUID) r.get("id"), r));
            c.minQty().forEach((id, q) -> {
                Map<String, Object> r = byId.get(id);
                if (r != null) {
                    rows.add(new ItemRow(id, (String) r.get("name"), (String) r.get("internal_code"),
                            ((Number) r.get("sale_price_box")).longValue(), (String) r.get("drug_schedule"), q));
                }
            });
        }
        return new Watched(c.listed(), rows);
    }

    @Transactional
    public Watched save(Request req) {
        UUID tenant = TenantContext.requireTenantId();
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("listed", req.listed());
        List<Map<String, Object>> items = new ArrayList<>();
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        for (Item i : req.items()) {
            if (seen.add(i.productId())) {
                items.add(Map.of("productId", i.productId().toString(), "minQty", Math.max(0, i.minQty())));
            }
        }
        v.put("items", items);
        String json;
        try {
            json = mapper.writeValueAsString(v);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        whatsapp.ensureSettingsRow(tenant);
        jdbc.update("update whatsapp_settings set watched_products = ?::jsonb, updated_at = now(), updated_by = ? where tenant_id = ?",
                json, TenantContext.actorName(), tenant);
        audit.record("WATCHED_PRODUCTS_UPDATED", "Tenant", tenant, Map.of("products", items.size(), "listed", req.listed()));
        return get();
    }

    /**
     * Lignes d'une vente qui déclenchent l'alerte : produit de la liste (quantité ≥ seuil, 0 = à chaque vente) ou
     * produit sur liste si l'option est active. Rend « libellé ×quantité » pour chaque ligne concernée.
     */
    public List<String> matches(Map<UUID, Integer> qtyByProduct, Map<UUID, Product> products) {
        Config c = config();
        if (c.empty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        qtyByProduct.forEach((id, qty) -> {
            Product p = products.get(id);
            if (p == null) {
                return;
            }
            Integer min = c.minQty().get(id);
            boolean hit = (min != null && qty >= Math.max(1, min)) || (c.listed() && LISTED.contains(p.getDrugSchedule()));
            if (hit) {
                out.add(p.getName() + " ×" + qty);
            }
        });
        return out;
    }

    @SuppressWarnings("unchecked")
    Config config() {
        List<String> raw = jdbc.queryForList("select watched_products::text from whatsapp_settings where tenant_id = ?",
                String.class, TenantContext.requireTenantId());
        Map<UUID, Integer> min = new LinkedHashMap<>();
        boolean listed = false;
        if (!raw.isEmpty() && raw.get(0) != null) {
            try {
                Map<String, Object> m = mapper.readValue(raw.get(0), Map.class);
                listed = Boolean.TRUE.equals(m.get("listed"));
                Object items = m.get("items");
                if (items instanceof List<?> l) {
                    for (Object o : l) {
                        if (o instanceof Map<?, ?> i && i.get("productId") != null) {
                            min.put(UUID.fromString(i.get("productId").toString()),
                                    i.get("minQty") instanceof Number n ? n.intValue() : 0);
                        }
                    }
                }
            } catch (Exception e) {
                // configuration illisible : rien de surveillé
            }
        }
        return new Config(listed, min);
    }
}
