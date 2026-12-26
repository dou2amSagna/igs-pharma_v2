package com.igspharma.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.dashboard.DashboardService;
import com.igspharma.finance.PayablesService;
import com.igspharma.purchasing.PurchaseOrderService;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Outils que l'IA peut appeler pour répondre : lecture seule, réservés selon les droits de l'utilisateur, et limités à
 * sa pharmacie (requêtes sous la RLS de la session, et filtre explicite sur la pharmacie). Les calculs restent dans le
 * code (mêmes chiffres que le tableau de bord, même proposition que l'assistant de commande) : l'IA les explique.
 */
@Component
@RequiredArgsConstructor
public class AssistantTools {

    /** Contexte auquel appartient un outil : données de la pharmacie, réapprovisionnement, aide, IGS Dico. */
    public enum Topic { DATA, REORDER, HELP, DICO }

    public record Def(String name, Topic topic, Set<String> perms, AiTypes.Tool tool, Function<ObjectNode, Object> run) {
        boolean allowed(Collection<String> granted) {
            return perms.isEmpty() || perms.stream().anyMatch(granted::contains);
        }
    }

    private static final int MAX_DAYS = 400;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final DashboardService dashboard;
    private final PurchaseOrderService orders;
    private final PayablesService payables;
    private final AiKnowledgeService knowledge;

    // ------------------------------------------------------------------ catalogue des outils

    public List<Def> all() {
        List<Def> d = new ArrayList<>();
        d.add(new Def("ventes", Topic.DATA, Set.of("finance:read", "cash:validate"), tool("ventes",
                "Chiffres des ventes de la pharmacie sur une période : chiffre d'affaires net TTC, nombre de ventes, panier "
                        + "moyen, marge brute, remises, part tiers payant, crédit accordé, avoirs, annulations, dépenses et achats. "
                        + "detail = jour, semaine, mois (évolution), moyen (moyens de paiement), caissier ou heure.",
                props(p -> {
                    date(p, "du", "Premier jour (AAAA-MM-JJ)");
                    date(p, "au", "Dernier jour inclus (AAAA-MM-JJ)");
                    p.putObject("detail").put("type", "string").put("description", "Détail facultatif")
                            .putArray("enum").add("aucun").add("jour").add("semaine").add("mois").add("moyen").add("caissier").add("heure");
                }, "du", "au")), this::sales));
        d.add(new Def("top_produits", Topic.DATA, Set.of("finance:read", "cash:validate"), tool("top_produits",
                "Produits les plus vendus sur une période, classés par chiffre d'affaires, quantité (boîtes) ou marge.",
                props(p -> {
                    date(p, "du", "Premier jour (AAAA-MM-JJ)");
                    date(p, "au", "Dernier jour inclus (AAAA-MM-JJ)");
                    p.putObject("par").put("type", "string").putArray("enum").add("montant").add("quantite").add("marge");
                    p.putObject("nombre").put("type", "integer").put("description", "Nombre de produits (10 par défaut, 50 au plus)");
                }, "du", "au")), this::topProducts));
        d.add(new Def("stock_produit", Topic.DATA, Set.of("stock:read", "catalog:read", "pos:sell"), tool("stock_produit",
                "Recherche des produits par nom, DCI ou code : stock vendable (boîtes et unités), lots et péremptions, prix de "
                        + "vente, seuils minimum et maximum, ventes des 30 derniers jours.",
                props(p -> p.putObject("recherche").put("type", "string").put("description", "Nom, DCI, code interne ou code-barres"),
                        "recherche")), this::stock));
        d.add(new Def("peremptions", Topic.DATA, Set.of("stock:read"), tool("peremptions",
                "Lots en stock qui périment dans les N prochains jours (ou déjà périmés), avec quantité et valeur au prix d'achat.",
                props(p -> p.putObject("jours").put("type", "integer").put("description",
                        "Horizon en jours (réglage de la pharmacie par défaut)"))), this::expiries));
        d.add(new Def("ruptures", Topic.DATA, Set.of("stock:read"), tool("ruptures",
                "Produits en rupture ou sous leur seuil minimum, avec leurs ventes des 30 derniers jours.",
                props(p -> p.putObject("type").put("type", "string").putArray("enum").add("rupture").add("sous_seuil").add("tous"))),
                this::shortages));
        d.add(new Def("valeur_stock", Topic.DATA, Set.of("finance:read", "stock:read"), tool("valeur_stock",
                "Valeur du stock (au prix d'achat et au prix de vente), valeur des périmés, produits dormants (sans vente depuis N jours).",
                props(p -> p.putObject("jours_dormant").put("type", "integer").put("description", "90 par défaut"))), this::stockValue));
        d.add(new Def("suggestion_commande", Topic.REORDER, Set.of("purchase:manage"), tool("suggestion_commande",
                "Proposition de commande calculée par IGS (seuils, ventes récentes, stock vendable, déjà commandé) : produits, "
                        + "quantités proposées, coût estimé, dernier fournisseur. L'IA explique et priorise, elle ne recalcule pas.",
                props(p -> {
                    p.putObject("jours_couverture").put("type", "integer").put("description", "Jours de ventes à couvrir (réglage de la pharmacie par défaut)");
                    p.putObject("fournisseur").put("type", "string").put("description", "Nom du fournisseur (facultatif)");
                })), this::reorder));
        d.add(new Def("dettes_fournisseurs", Topic.DATA, Set.of("finance:read", "purchase:manage"), tool("dettes_fournisseurs",
                "Dettes envers chaque fournisseur : factures restant dues, dont en retard, et BL validés pas encore facturés.",
                props(p -> {
                })), in -> debts()));
        d.add(new Def("caisses", Topic.DATA, Set.of("cash:validate", "finance:read"), tool("caisses",
                "Sessions de caisse d'une période : caissier, ouverture, clôture, espèces attendues et comptées, écart.",
                props(p -> {
                    date(p, "du", "Premier jour (AAAA-MM-JJ)");
                    date(p, "au", "Dernier jour inclus (AAAA-MM-JJ)");
                }, "du", "au")), this::sessions));
        d.add(new Def("recherche_aide", Topic.HELP, Set.of(), tool("recherche_aide",
                "Recherche dans l'aide d'IGS Pharma : où trouver une fonction, comment faire une action, questions fréquentes.",
                props(p -> p.putObject("question").put("type", "string"), "question")), in -> help("HELP", in)));
        d.add(new Def("recherche_dico", Topic.DICO, Set.of(), tool("recherche_dico",
                "Recherche dans IGS Dico (cours, fiches médicaments, pathologies, substitution), commun à toutes les pharmacies.",
                props(p -> p.putObject("question").put("type", "string"), "question")), in -> help("DICO", in)));
        return d;
    }

    /** Outils permis à l'utilisateur courant parmi les contextes retenus. */
    public List<Def> forTopics(Collection<Topic> topics) {
        List<String> granted = CurrentUser.permissions();
        return all().stream().filter(t -> topics.contains(t.topic()) && t.allowed(granted)).toList();
    }

    /** Exécute un appel d'outil ; une erreur est rendue à l'IA sous forme de texte. */
    public AiTypes.ToolResult run(Def def, AiTypes.ToolCall call) {
        try {
            if (!def.allowed(CurrentUser.permissions())) {
                return new AiTypes.ToolResult(call.id(), "Votre rôle n'a pas accès à ces données.", true);
            }
            Object out = def.run().apply(call.input());
            String json = mapper.writeValueAsString(out);
            if (json.length() > 24_000) {
                json = json.substring(0, 24_000) + "…(tronqué)";
            }
            return new AiTypes.ToolResult(call.id(), json, false);
        } catch (IllegalArgumentException e) {
            return new AiTypes.ToolResult(call.id(), e.getMessage(), true);
        } catch (Exception e) {
            return new AiTypes.ToolResult(call.id(), "Données indisponibles pour le moment.", true);
        }
    }

    // ------------------------------------------------------------------ outils

    private Object sales(ObjectNode in) {
        LocalDate[] r = period(in);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("periode", r[0] + " au " + r[1]);
        out.put("unite", "FCFA");
        out.put("chiffres", dashboard.kpis(r[0], r[1]));
        switch (in.path("detail").asText("aucun")) {
            case "jour" -> out.put("detail", dashboard.series(r[0], r[1], DashboardService.Granularity.DAY));
            case "semaine" -> out.put("detail", dashboard.series(r[0], r[1], DashboardService.Granularity.WEEK));
            case "mois" -> out.put("detail", dashboard.series(r[0], r[1], DashboardService.Granularity.MONTH));
            case "moyen" -> out.put("detail", dashboard.payments(r[0], r[1]));
            case "caissier" -> out.put("detail", dashboard.cashiers(r[0], r[1]));
            case "heure" -> out.put("detail", dashboard.hourly(r[0], r[1]));
            default -> {
            }
        }
        out.put("note", "revenue = chiffre d'affaires net des avoirs ; grossMargin = marge brute ; sales = nombre de ventes");
        return out;
    }

    private Object topProducts(ObjectNode in) {
        LocalDate[] r = period(in);
        DashboardService.TopBy by = switch (in.path("par").asText("montant")) {
            case "quantite" -> DashboardService.TopBy.QUANTITY;
            case "marge" -> DashboardService.TopBy.MARGIN;
            default -> DashboardService.TopBy.REVENUE;
        };
        int n = Math.max(1, Math.min(in.path("nombre").asInt(10), 50));
        return Map.of("periode", r[0] + " au " + r[1], "produits", dashboard.topProducts(r[0], r[1], by, n));
    }

    private Object stock(ObjectNode in) {
        String q = in.path("recherche").asText("").trim();
        if (q.length() < 2) {
            throw new IllegalArgumentException("Donnez au moins 2 lettres du produit.");
        }
        UUID t = TenantContext.requireTenantId();
        String like = "%" + AiKnowledgeService.normalize(q) + "%";
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select p.id, p.name, p.dci, p.internal_code as code, p.sale_price_box as prix_vente, p.units_per_box as unites_par_boite,
                       p.reorder_min as seuil_min, p.reorder_max as stock_max, p.status as statut,
                       coalesce((select sum(b.sealed_boxes) from batches b where b.product_id = p.id and not b.blocked
                                 and (b.expiry_date is null or b.expiry_date >= current_date)), 0) as boites,
                       coalesce((select sum(b.loose_units) from batches b where b.product_id = p.id and not b.blocked
                                 and (b.expiry_date is null or b.expiry_date >= current_date)), 0) as unites_detail,
                       round(coalesce((select sum(case when l.mode = 'UNIT' then (l.quantity - l.returned_qty)::numeric / greatest(p.units_per_box, 1)
                                            else l.quantity - l.returned_qty end)
                                 from sale_lines l join sales s on s.id = l.sale_id
                                 where l.product_id = p.id and s.status = 'COMPLETED' and s.completed_at >= now() - interval '30 days'), 0), 1) as ventes_30j_boites
                from products p
                where p.tenant_id = ?
                  and (translate(lower(p.name), 'àâäéèêëîïôöùûüç', 'aaaeeeeiioouuuc') like ?
                       or translate(lower(coalesce(p.dci, '')), 'àâäéèêëîïôöùûüç', 'aaaeeeeiioouuuc') like ?
                       or lower(coalesce(p.internal_code, '')) = lower(?)
                       or exists (select 1 from product_barcodes c where c.product_id = p.id and c.code = ?)
                       or p.name % ?)
                order by (translate(lower(p.name), 'àâäéèêëîïôöùûüç', 'aaaeeeeiioouuuc') like ?) desc, similarity(p.name, ?) desc
                limit 8""", t, like, like, q, q, q, like, q);
        for (Map<String, Object> r : rows) {
            r.put("lots", jdbc.queryForList("""
                    select lot_number as lot, expiry_date as peremption, sealed_boxes as boites, loose_units as unites, blocked as bloque
                    from batches where product_id = ? and (sealed_boxes > 0 or loose_units > 0)
                    order by expiry_date nulls last limit 6""", r.get("id")));
            r.remove("id");
        }
        if (rows.isEmpty()) {
            return Map.of("resultat", "Aucun produit trouvé pour « " + q + " »");
        }
        return rows;
    }

    private Object expiries(ObjectNode in) {
        UUID t = TenantContext.requireTenantId();
        int days = in.path("jours").asInt(0);
        if (days <= 0) {
            Integer d = jdbc.queryForObject("select expiry_warning_days from tenants where id = ?", Integer.class, t);
            days = d == null ? 90 : d;
        }
        days = Math.min(days, 720);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select p.name as produit, b.lot_number as lot, b.expiry_date as peremption, b.sealed_boxes as boites,
                       b.loose_units as unites, (b.expiry_date - current_date) as jours_restants,
                       round(b.purchase_price_box * (b.sealed_boxes + b.loose_units::numeric / greatest(p.units_per_box, 1))) as valeur_achat,
                       b.supplier_name as fournisseur
                from batches b join products p on p.id = b.product_id
                where b.tenant_id = ? and (b.sealed_boxes > 0 or b.loose_units > 0) and b.expiry_date is not null
                  and b.expiry_date <= current_date + ?
                order by b.expiry_date, p.name limit 80""", t, days);
        long value = rows.stream().mapToLong(r -> ((Number) r.get("valeur_achat")).longValue()).sum();
        return Map.of("horizon_jours", days, "lots", rows, "nombre_lots", rows.size(), "valeur_achat_totale", value,
                "note", rows.size() == 80 ? "liste limitée aux 80 premiers lots" : "");
    }

    private Object shortages(ObjectNode in) {
        UUID t = TenantContext.requireTenantId();
        String kind = in.path("type").asText("tous");
        String cond = switch (kind) {
            case "rupture" -> "stock <= 0";
            case "sous_seuil" -> "stock > 0 and stock < seuil_min";
            default -> "(stock <= 0 or stock < seuil_min)";
        };
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select produit, stock, seuil_min, ventes_30j from (
                  select p.name as produit, p.reorder_min as seuil_min,
                         round(coalesce((select sum(b.sealed_boxes + b.loose_units::numeric / greatest(p.units_per_box, 1)) from batches b
                                   where b.product_id = p.id and not b.blocked and (b.expiry_date is null or b.expiry_date >= current_date)), 0), 1) as stock,
                         coalesce((select round(sum(case when l.mode = 'UNIT' then (l.quantity - l.returned_qty)::numeric / greatest(p.units_per_box, 1)
                                              else l.quantity - l.returned_qty end), 1)
                                   from sale_lines l join sales s on s.id = l.sale_id
                                   where l.product_id = p.id and s.status = 'COMPLETED' and s.completed_at >= now() - interval '30 days'), 0) as ventes_30j
                  from products p where p.tenant_id = ? and p.status = 'ACTIVE' and p.track_stock
                ) x where\s""" + cond + " and (ventes_30j > 0 or seuil_min > 0) order by ventes_30j desc, produit limit 60", t);
        return Map.of("produits", rows, "nombre", rows.size(),
                "note", "stock en boîtes vendables (hors lots périmés ou bloqués) ; seuls les produits vendus ces 30 jours ou avec un seuil sont listés");
    }

    private Object stockValue(ObjectNode in) {
        int dormant = Math.max(30, Math.min(in.path("jours_dormant").asInt(90), 720));
        return dashboard.stockValue(dormant);
    }

    private Object reorder(ObjectNode in) {
        UUID t = TenantContext.requireTenantId();
        Map<String, Object> cfg = jdbc.queryForMap("select order_cover_days, order_history_days from tenants where id = ?", t);
        int cover = in.path("jours_couverture").asInt(0);
        cover = cover > 0 ? Math.min(cover, 180) : ((Number) cfg.get("order_cover_days")).intValue();
        int history = ((Number) cfg.get("order_history_days")).intValue();
        UUID supplier = null;
        String name = in.path("fournisseur").asText("").trim();
        if (!name.isEmpty()) {
            List<UUID> ids = jdbc.queryForList("""
                    select id from suppliers where tenant_id = ? and translate(lower(name), 'àâäéèêëîïôöùûüç', 'aaaeeeeiioouuuc') like ?
                    order by length(name) limit 1""", UUID.class, t, "%" + AiKnowledgeService.normalize(name) + "%");
            if (ids.isEmpty()) {
                throw new IllegalArgumentException("Fournisseur « " + name + " » introuvable.");
            }
            supplier = ids.get(0);
        }
        List<PurchasingDtos.Suggestion> s = orders.suggestions(cover, history, supplier);
        long total = s.stream().mapToLong(PurchasingDtos.Suggestion::estimatedCost).sum();
        List<Map<String, Object>> lines = new ArrayList<>();
        for (PurchasingDtos.Suggestion x : s.stream().limit(60).toList()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("produit", x.productName());
            m.put("stock", x.stockBoxes());
            m.put("seuil_min", x.reorderMin());
            m.put("stock_max", x.reorderMax());
            m.put("ventes_par_jour", x.dailySales());
            m.put("a_commander", x.suggestedBoxes());
            m.put("prix_achat", x.unitPrice());
            m.put("cout", x.estimatedCost());
            m.put("dernier_fournisseur", x.lastSupplierName());
            lines.add(m);
        }
        return Map.of("jours_couverture", cover, "historique_jours", history, "lignes", lines, "nombre_lignes", s.size(),
                "cout_total", total, "note", s.size() > 60 ? "60 premières lignes sur " + s.size() : "");
    }

    private Object debts() {
        return payables.debts();
    }

    private Object sessions(ObjectNode in) {
        LocalDate[] r = period(in);
        UUID t = TenantContext.requireTenantId();
        return jdbc.queryForList("""
                select number as numero, cashier_name as caissier, status as statut, opened_at as ouverture, closed_at as cloture,
                       expected_cash as especes_attendues, counted_cash as especes_comptees, cash_difference as ecart
                from cash_sessions where tenant_id = ? and opened_at >= ?::date and opened_at < ?::date + 1
                order by opened_at desc limit 60""", t, r[0], r[1]);
    }

    private Object help(String source, ObjectNode in) {
        String q = in.path("question").asText("");
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiKnowledgeService.Hit h : knowledge.search(source, q, 5)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("titre", h.title());
            m.put("page", h.path());
            m.put("texte", h.body());
            out.add(m);
        }
        return out.isEmpty() ? Map.of("resultat", "Rien trouvé dans " + ("HELP".equals(source) ? "l'aide" : "IGS Dico")) : out;
    }

    // ------------------------------------------------------------------ utilitaires

    private LocalDate[] period(ObjectNode in) {
        LocalDate from = parse(in.path("du").asText(""));
        LocalDate to = parse(in.path("au").asText(""));
        LocalDate today = LocalDate.now(AiUsageService.DAKAR);
        if (from == null && to == null) {
            from = today;
            to = today;
        } else if (from == null) {
            from = to;
        } else if (to == null) {
            to = from;
        }
        if (to.isBefore(from)) {
            LocalDate x = from;
            from = to;
            to = x;
        }
        if (from.plusDays(MAX_DAYS).isBefore(to)) {
            throw new IllegalArgumentException("Période trop longue : " + MAX_DAYS + " jours au plus.");
        }
        return new LocalDate[]{from, to};
    }

    private static LocalDate parse(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim().substring(0, Math.min(10, s.trim().length())));
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Date invalide : " + s + " (AAAA-MM-JJ attendu)");
        }
    }

    private AiTypes.Tool tool(String name, String description, ObjectNode schema) {
        return new AiTypes.Tool(name, description, schema);
    }

    private ObjectNode props(java.util.function.Consumer<ObjectNode> fill, String... required) {
        ObjectNode s = mapper.createObjectNode().put("type", "object");
        fill.accept(s.putObject("properties"));
        if (required.length > 0) {
            ArrayNode r = s.putArray("required");
            for (String x : required) {
                r.add(x);
            }
        }
        return s;
    }

    private static void date(ObjectNode p, String name, String description) {
        p.putObject(name).put("type", "string").put("description", description);
    }
}
