package com.igspharma.inventory;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.documents.DocumentMailService;
import com.igspharma.documents.InventoryReportRenderer;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.inventory.domain.InventoryCampaignRepository;
import com.igspharma.inventory.domain.InventoryCount;
import com.igspharma.inventory.domain.InventoryCountRepository;
import com.igspharma.inventory.domain.InventoryResult;
import com.igspharma.inventory.domain.InventoryResultRepository;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rapport d'inventaire (PDF pour le comptable) : nombre de comptages, variétés et boîtes comptées, valeur au prix
 * public et au prix de cession, péremptions et marge estimée si tout le stock compté est vendu.
 * <ul>
 *   <li>Les chiffres sont figés à la validation ({@link #snapshot}), aux prix de ce moment-là. Un inventaire validé
 *       avant cette version est calculé à la demande, aux prix du jour.</li>
 *   <li>Inventaire global (sans restriction de rayon) : comparaison avec le dernier inventaire global validé avant
 *       lui ; s'il n'y en a pas (inventaire de démarrage), avec les chiffres notés dans l'ancien logiciel.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class InventoryReportService {

    /** Chiffres notés dans l'ancien logiciel de la pharmacie (tous facultatifs). */
    public record LegacyFigures(@Size(max = 80) String software, @PositiveOrZero Integer varieties,
                                @PositiveOrZero BigDecimal quantity, @PositiveOrZero Long publicValue,
                                @PositiveOrZero Long costValue, @Size(max = 500) String note) {

        boolean isEmpty() {
            return blank(software) == null && varieties == null && quantity == null && publicValue == null
                    && costValue == null && blank(note) == null;
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            put(m, "software", blank(software));
            put(m, "varieties", varieties);
            put(m, "quantity", quantity == null ? null : quantity.setScale(2, RoundingMode.HALF_UP).doubleValue());
            put(m, "publicValue", publicValue);
            put(m, "costValue", costValue);
            put(m, "note", blank(note));
            m.put("enteredBy", TenantContext.actorName());
            m.put("enteredAt", Instant.now().toString());
            return m;
        }
    }

    /**
     * Avant la validation : l'inventaire est-il global, avec quel inventaire sera-t-il comparé, et faut-il proposer
     * de noter les chiffres de l'ancien logiciel ({@code legacyAsked} : global, sans inventaire global avant lui).
     */
    public record Base(boolean global, Map<String, Object> previous, boolean legacyAsked, Map<String, Object> legacy,
                       boolean available) {
    }

    public record EmailRequest(@NotBlank @Email @Size(max = 160) String to, @Size(max = 2000) String message) {
    }

    public record Pdf(byte[] content, String fileName) {
    }

    static final int VERSION = 1;
    /** Lots à écouler en priorité (péremption dans les 6 mois) repris dans le rapport. */
    private static final int SOON_TOP = 15;
    private static final String[][] BUCKETS = {
            {"EXPIRED", "Périmés"}, {"M3", "Moins de 3 mois"}, {"M6", "3 à 6 mois"}, {"M12", "6 à 12 mois"},
            {"M24", "12 à 24 mois"}, {"LATER", "Plus de 24 mois"}, {"NONE", "Sans date"}};
    private static final Map<String, String> KIND_LABEL = Map.of("STOCK", "Inventaire de stock",
            "DISPENSATION", "Inventaire de dispensation", "OPENING", "Inventaire de démarrage");

    private final InventoryCampaignRepository campaigns;
    private final InventoryCountRepository counts;
    private final InventoryResultRepository results;
    private final ProductRepository products;
    private final BatchRepository batches;
    private final TenantRepository tenants;
    private final AuditService audit;
    private final InventoryReportRenderer renderer;
    private final DocumentMailService mail;

    /**
     * Inventaire global : tout le catalogue (inventaire de démarrage, ou de stock sans restriction de rayon). Un inventaire
     * repris d'un ancien logiciel garde le périmètre noté là-bas (global : FULL), il n'a pas de rayons.
     */
    static boolean global(InventoryCampaign c) {
        if (c.getScope() == InventoryCampaign.Scope.FULL) {
            return true;
        }
        if (imported(c)) {
            return false;
        }
        return !"DISPENSATION".equals(c.getKind()) && (c.getZones() == null || c.getZones().isBlank()) && !c.isIncludeNoZone();
    }

    /** Inventaire repris d'un ancien logiciel (PillTrack, Meditect, IGS v1) : des comptages, pas de résultat de validation. */
    static boolean imported(InventoryCampaign c) {
        return c.getLegacyRef() != null && !c.getLegacyRef().isBlank();
    }

    /** Ligne comptée : un résultat de validation (unités), ou les comptages d'un lot d'un inventaire repris (boîtes et unités). */
    private record Line(UUID productId, UUID batchId, int boxes, int units, LocalDate expiry) {
    }

    // ------------------------------------------------------------ validation

    /**
     * Appelé par la clôture, dans sa transaction, une fois les résultats enregistrés : note les chiffres de l'ancien
     * logiciel (s'ils sont demandés pour cet inventaire) puis fige les chiffres du rapport.
     */
    void snapshot(InventoryCampaign c, LegacyFigures legacy) {
        if (legacy != null && !legacy.isEmpty() && legacyAsked(c)) {
            c.setLegacyFigures(legacy.toMap());
        }
        c.setReport(compute(c, true));
    }

    @Transactional(readOnly = true)
    public Base base(UUID id) {
        InventoryCampaign c = load(id);
        InventoryCampaign prev = global(c) ? previousGlobal(c) : null;
        return new Base(global(c), prev == null ? null : summary(prev), global(c) && !imported(c) && prev == null, c.getLegacyFigures(),
                c.getStatus() == InventoryCampaign.Status.CLOSED);
    }

    /** Chiffres de l'ancien logiciel, notés (ou corrigés) après coup : seulement s'il n'y a pas d'inventaire global avant. */
    @Transactional
    public Base saveLegacy(UUID id, LegacyFigures f) {
        InventoryCampaign c = load(id);
        if (c.getStatus() == InventoryCampaign.Status.CANCELLED) {
            throw new ApiException(ErrorCode.CONFLICT, "Inventaire annulé");
        }
        if (!legacyAsked(c)) {
            throw new ApiException(ErrorCode.CONFLICT, imported(c)
                    ? "Inventaire repris de l'ancien logiciel : pas de comparaison avec ses chiffres"
                    : global(c)
                    ? "Un inventaire global a déjà été validé avant celui-ci : le rapport se compare à lui"
                    : "Inventaire partiel : pas de comparaison avec l'ancien logiciel");
        }
        Map<String, Object> m = f == null || f.isEmpty() ? null : f.toMap();
        c.setLegacyFigures(m);
        campaigns.save(c);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("cleared", m == null);
        if (m != null) {
            m.forEach((k, v) -> {
                if (!k.startsWith("entered")) {
                    details.put(k, v);
                }
            });
        }
        audit.record("INVENTORY_LEGACY_FIGURES", "Inventory", c.getId(), details);
        return base(id);
    }

    // ------------------------------------------------------------ rapport

    /** Rapport d'un inventaire validé : chiffres, comparaison et chiffres de l'ancien logiciel. */
    @Transactional(readOnly = true)
    public Map<String, Object> report(UUID id) {
        InventoryCampaign c = load(id);
        if (c.getStatus() != InventoryCampaign.Status.CLOSED) {
            throw new ApiException(ErrorCode.CONFLICT, "Le rapport est disponible une fois l'inventaire validé");
        }
        Map<String, Object> fig = c.getReport() != null ? c.getReport() : compute(c, false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("campaign", campaignInfo(c));
        out.put("figures", fig);
        out.put("comparison", comparison(c, fig));
        out.put("legacy", c.getLegacyFigures());
        return out;
    }

    @Transactional(readOnly = true)
    public Pdf pdf(UUID id) {
        Map<String, Object> r = report(id);
        return new Pdf(renderer.render(r), fileName(r));
    }

    /** Envoi du PDF par e-mail (au comptable, par exemple), avec l'en-tête et l'adresse de réponse de la pharmacie. */
    @Transactional
    public DocumentMailService.MailResult email(UUID id, EmailRequest req) {
        Pdf pdf = pdf(id);
        InventoryCampaign c = load(id);
        return mail.sendDocument(new DocumentMailService.DocumentMailRequest(req.to(), pdf.fileName(),
                Base64.getEncoder().encodeToString(pdf.content()), null, req.message(),
                "Rapport d'inventaire " + c.getName(), "Inventory", c.getId().toString()));
    }

    // ------------------------------------------------------------ calcul

    /**
     * Chiffres d'un inventaire validé, lot par lot, sur les quantités comptées : un lot remis à zéro n'y figure pas.
     * Prix public : prix de vente de l'article ; prix de cession : prix d'achat du lot (sinon de l'article).
     * Marge estimée : prix public hors TVA moins prix de cession.
     *
     * @param atClose chiffres figés à la validation (sinon : calcul à la demande, aux prix du jour)
     */
    Map<String, Object> compute(InventoryCampaign c, boolean atClose) {
        ZoneId zone = zone();
        LocalDate ref = (c.getClosedAt() != null ? c.getClosedAt() : Instant.now()).atZone(zone).toLocalDate();
        List<InventoryResult> all = results.findByCampaignId(c.getId());
        List<InventoryCount> entries = counts.findByCampaignId(c.getId());
        // inventaire repris d'un ancien logiciel : calculé sur ses comptages (il n'a pas de résultat de validation)
        boolean fromCounts = all.isEmpty() && imported(c);
        List<Line> list = fromCounts ? countLines(entries) : all.stream().filter(r -> r.getCountedUnits() > 0)
                .map(r -> new Line(r.getProductId(), r.getBatchId(), 0, r.getCountedUnits(), r.getExpiryDate())).toList();
        Map<UUID, Product> prods = products.findAllById(list.stream().map(Line::productId).distinct().toList())
                .stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<UUID, Batch> bats = batches.findAllById(list.stream().map(Line::batchId).filter(Objects::nonNull)
                .distinct().toList()).stream().collect(Collectors.toMap(Batch::getId, Function.identity()));

        Map<String, Acc> buckets = new LinkedHashMap<>();
        for (String[] b : BUCKETS) {
            buckets.put(b[0], new Acc());
        }
        Acc total = new Acc();
        long publicHt = 0;
        long boxes = 0;
        long loose = 0;
        Set<UUID> varieties = new HashSet<>();
        Set<UUID> noCost = new HashSet<>();
        Set<UUID> noSale = new HashSet<>();
        double monthsWeighted = 0;
        long datedCost = 0;
        double datedQty = 0;
        LocalDate next = null;
        List<Map<String, Object>> soon = new ArrayList<>();
        for (Line r : list) {
            Product p = prods.get(r.productId());
            if (p == null) {
                continue;
            }
            int upb = p.effectiveUnitsPerBox();
            int u = r.boxes() * upb + r.units();
            Batch b = r.batchId() == null ? null : bats.get(r.batchId());
            long boxCost = b != null && b.getPurchasePriceBox() > 0 ? b.getPurchasePriceBox() : p.getPurchasePriceBox();
            long cost = Math.round((double) boxCost * u / upb);
            long pub = Math.round((double) p.getSalePriceBox() * u / upb);
            double vat = p.getVatRate() == null ? 0 : p.getVatRate().doubleValue();
            publicHt += vat > 0 ? Math.round(pub / (1 + vat / 100)) : pub;
            double qty = (double) u / upb;
            boxes += u / upb;
            loose += u % upb;
            varieties.add(p.getId());
            if (boxCost <= 0) {
                noCost.add(p.getId());
            }
            if (p.getSalePriceBox() <= 0) {
                noSale.add(p.getId());
            }
            total.add(qty, cost, pub);
            LocalDate exp = r.expiry();
            if (exp == null && fromCounts && b != null) {
                exp = b.getExpiryDate();
            }
            buckets.get(bucket(exp, ref)).add(qty, cost, pub);
            if (exp != null) {
                double months = Math.max(0, ChronoUnit.DAYS.between(ref, exp) / 30.4375);
                monthsWeighted += months * (cost > 0 ? cost : qty);
                datedCost += cost;
                datedQty += qty;
                if (!exp.isBefore(ref) && (next == null || exp.isBefore(next))) {
                    next = exp;
                }
                if (exp.isBefore(ref.plusMonths(6))) {
                    Map<String, Object> s = new LinkedHashMap<>();
                    s.put("name", p.getName());
                    s.put("lot", b == null ? null : b.getLotNumber());
                    s.put("expiry", exp.toString());
                    s.put("quantity", round(qty, 2));
                    s.put("cost", cost);
                    s.put("public", pub);
                    soon.add(s);
                }
            }
        }
        soon.sort(Comparator.comparing((Map<String, Object> s) -> (String) s.get("expiry"))
                .thenComparing(s -> -((Number) s.get("cost")).longValue()));

        Map<String, Object> f = new LinkedHashMap<>();
        f.put("version", VERSION);
        f.put("computedAt", Instant.now().toString());
        f.put("pricesAt", atClose ? "CLOSE" : "NOW");
        f.put("referenceDate", ref.toString());
        f.put("basis", fromCounts ? "COUNTS" : "RESULTS");
        f.put("entries", entries.size());
        Set<String> names = entries.stream().map(InventoryCount::getCountedByName).filter(Objects::nonNull)
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toCollection(TreeSet::new));
        f.put("counters", names.size());
        f.put("counterNames", names.stream().limit(30).toList());
        f.put("varieties", varieties.size());
        f.put("lots", total.lots);
        f.put("quantity", round(total.qty, 2));
        f.put("boxes", boxes);
        f.put("looseUnits", loose);
        f.put("publicValue", total.pub);
        f.put("publicHt", publicHt);
        f.put("costValue", total.cost);
        long margin = publicHt - total.cost;
        f.put("margin", margin);
        f.put("marginRate", publicHt > 0 ? round(100.0 * margin / publicHt, 1) : null);
        f.put("coefficient", total.cost > 0 ? round((double) total.pub / total.cost, 2) : null);
        f.put("missingCost", noCost.size());
        f.put("missingSale", noSale.size());

        Map<String, Object> exp = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String[] b : BUCKETS) {
            Acc a = buckets.get(b[0]);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", b[0]);
            row.put("label", b[1]);
            row.put("lots", a.lots);
            row.put("quantity", round(a.qty, 2));
            row.put("cost", a.cost);
            row.put("public", a.pub);
            row.put("pctValue", total.cost > 0 ? round(100.0 * a.cost / total.cost, 1) : null);
            row.put("pctQty", total.qty > 0 ? round(100.0 * a.qty / total.qty, 1) : null);
            rows.add(row);
        }
        exp.put("buckets", rows);
        Acc expired = buckets.get("EXPIRED");
        Acc within6 = new Acc().plus(expired).plus(buckets.get("M3")).plus(buckets.get("M6"));
        exp.put("expiredLots", expired.lots);
        exp.put("expiredCost", expired.cost);
        exp.put("within6Lots", within6.lots);
        exp.put("within6Cost", within6.cost);
        exp.put("within6Public", within6.pub);
        // part de la valeur (sinon des boîtes) ; rien de compté avec une quantité : pas de part (null, pas 0)
        Double within6Pct = null;
        if (total.cost > 0) {
            within6Pct = round(100.0 * within6.cost / total.cost, 1);
        } else if (total.qty > 0) {
            within6Pct = round(100.0 * within6.qty / total.qty, 1);
        }
        exp.put("within6Pct", within6Pct);
        exp.put("undatedLots", buckets.get("NONE").lots);
        exp.put("nextExpiry", next == null ? null : next.toString());
        double weight = datedCost > 0 ? datedCost : datedQty;
        exp.put("averageMonths", weight > 0 ? round(monthsWeighted / weight, 1) : null);
        exp.put("soonCount", soon.size());
        exp.put("soon", soon.stream().limit(SOON_TOP).toList());
        f.put("expiry", exp);

        Map<String, Object> gaps = new LinkedHashMap<>();
        gaps.put("available", !fromCounts);
        long missing = all.stream().filter(r -> r.getValueDiff() < 0).mapToLong(InventoryResult::getValueDiff).sum();
        long surplus = all.stream().filter(r -> r.getValueDiff() > 0).mapToLong(InventoryResult::getValueDiff).sum();
        gaps.put("lines", all.size());
        gaps.put("linesWithGap", all.stream().filter(r -> r.getDiffUnits() != 0).count());
        gaps.put("missingValue", missing);
        gaps.put("surplusValue", surplus);
        gaps.put("totalValueDiff", missing + surplus);
        f.put("gaps", gaps);

        // inventaire global « de stock » : les articles non comptés gardent leur stock (noté à la validation)
        if (atClose && global(c) && c.getScope() != InventoryCampaign.Scope.FULL) {
            Set<UUID> countedProducts = entries.stream().map(InventoryCount::getProductId).collect(Collectors.toSet());
            List<Batch> rest = batches.findAllWithStock().stream().filter(b -> !countedProducts.contains(b.getProductId())).toList();
            Map<UUID, Product> rp = products.findAllById(rest.stream().map(Batch::getProductId).distinct().toList())
                    .stream().collect(Collectors.toMap(Product::getId, Function.identity()));
            Acc a = new Acc();
            for (Batch b : rest) {
                Product p = rp.get(b.getProductId());
                if (p == null || !p.isTrackStock()) {
                    continue;
                }
                int upb = p.effectiveUnitsPerBox();
                int u = b.totalUnits(upb);
                long boxCost = b.getPurchasePriceBox() > 0 ? b.getPurchasePriceBox() : p.getPurchasePriceBox();
                a.add((double) u / upb, Math.round((double) boxCost * u / upb), Math.round((double) p.getSalePriceBox() * u / upb));
            }
            Map<String, Object> un = new LinkedHashMap<>();
            un.put("products", rest.stream().map(Batch::getProductId).filter(rp::containsKey).distinct().count());
            un.put("lots", a.lots);
            un.put("quantity", round(a.qty, 2));
            un.put("costValue", a.cost);
            un.put("publicValue", a.pub);
            f.put("uncounted", un);
        }
        return f;
    }

    /** Comptages d'un inventaire repris, regroupés par lot : un lot compté à deux endroits forme une seule ligne. */
    private static List<Line> countLines(List<InventoryCount> entries) {
        Map<List<Object>, int[]> sums = new LinkedHashMap<>();
        for (InventoryCount k : entries) {
            int[] sum = sums.computeIfAbsent(Arrays.asList(k.getProductId(), k.getBatchId(), k.getExpiryDate()), x -> new int[2]);
            sum[0] += k.getCountedBoxes();
            sum[1] += k.getCountedUnits();
        }
        List<Line> out = new ArrayList<>();
        sums.forEach((key, sum) -> {
            if (sum[0] > 0 || sum[1] > 0) {
                out.add(new Line((UUID) key.get(0), (UUID) key.get(1), sum[0], sum[1], (LocalDate) key.get(2)));
            }
        });
        return out;
    }

    private static String bucket(LocalDate exp, LocalDate ref) {
        if (exp == null) {
            return "NONE";
        }
        if (exp.isBefore(ref)) {
            return "EXPIRED";
        }
        if (exp.isBefore(ref.plusMonths(3))) {
            return "M3";
        }
        if (exp.isBefore(ref.plusMonths(6))) {
            return "M6";
        }
        if (exp.isBefore(ref.plusMonths(12))) {
            return "M12";
        }
        return exp.isBefore(ref.plusMonths(24)) ? "M24" : "LATER";
    }

    // ------------------------------------------------------------ comparaison

    /**
     * Inventaire global : comparé au dernier inventaire global validé avant lui (variétés, boîtes, prix public, prix de
     * cession, marge) ; sans inventaire global avant lui, aux chiffres de l'ancien logiciel s'ils ont été notés.
     */
    Map<String, Object> comparison(InventoryCampaign c, Map<String, Object> fig) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!global(c)) {
            out.put("source", "PARTIAL");
            return out;
        }
        if (imported(c)) {
            out.put("source", "IMPORTED");
            return out;
        }
        InventoryCampaign prev = previousGlobal(c);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (prev != null) {
            Map<String, Object> pf = prev.getReport() != null ? prev.getReport() : compute(prev, false);
            out.put("source", "INVENTORY");
            out.putAll(summary(prev));
            out.put("pricesAt", pf.get("pricesAt"));
            rows.add(row("varieties", "Variétés de produits", fig.get("varieties"), pf.get("varieties"), false));
            rows.add(row("quantity", "Boîtes comptées", fig.get("quantity"), pf.get("quantity"), false));
            rows.add(row("publicValue", "Prix public total (PPU)", fig.get("publicValue"), pf.get("publicValue"), true));
            rows.add(row("costValue", "Prix de cession total (PCU)", fig.get("costValue"), pf.get("costValue"), true));
            rows.add(row("margin", "Marge estimée", fig.get("margin"), pf.get("margin"), true));
        } else if (c.getLegacyFigures() != null && !c.getLegacyFigures().isEmpty()) {
            Map<String, Object> l = c.getLegacyFigures();
            out.put("source", "LEGACY");
            out.put("name", l.get("software") == null ? "Ancien logiciel" : l.get("software"));
            rows.add(row("varieties", "Variétés de produits", fig.get("varieties"), l.get("varieties"), false));
            rows.add(row("quantity", "Quantité totale du stock", fig.get("quantity"), l.get("quantity"), false));
            rows.add(row("publicValue", "Prix public total (PPU)", fig.get("publicValue"), l.get("publicValue"), true));
            rows.add(row("costValue", "Prix de cession total (PCU)", fig.get("costValue"), l.get("costValue"), true));
            // l'ancien logiciel ne donne que des totaux : marge brute (prix public - cession) des deux côtés
            Object legacyMargin = l.get("publicValue") != null && l.get("costValue") != null
                    ? num(l.get("publicValue")) - num(l.get("costValue")) : null;
            rows.add(row("grossMargin", "Marge brute (PPU - PCU)", num(fig.get("publicValue")) - num(fig.get("costValue")),
                    legacyMargin, true));
        } else {
            out.put("source", "NONE");
        }
        out.put("rows", rows);
        return out;
    }

    private static Map<String, Object> row(String key, String label, Object current, Object previous, boolean money) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("key", key);
        r.put("label", label);
        r.put("money", money);
        r.put("current", current);
        r.put("previous", previous);
        if (current != null && previous != null) {
            double cur = num(current);
            double prev = num(previous);
            r.put("delta", money ? (Object) Math.round(cur - prev) : (Object) round(cur - prev, 2));
            r.put("deltaPct", prev != 0 ? round(100.0 * (cur - prev) / Math.abs(prev), 1) : null);
        } else {
            r.put("delta", null);
            r.put("deltaPct", null);
        }
        return r;
    }

    /** Dernier inventaire global validé avant celui-ci (qui a des comptages ou des chiffres figés). */
    InventoryCampaign previousGlobal(InventoryCampaign c) {
        Instant before = c.getClosedAt() != null ? c.getClosedAt() : Instant.now();
        return campaigns.findByStatusOrderByClosedAtDesc(InventoryCampaign.Status.CLOSED).stream()
                .filter(x -> !x.getId().equals(c.getId()) && x.getClosedAt() != null && x.getClosedAt().isBefore(before) && global(x))
                .filter(x -> x.getReport() != null || results.existsByCampaignIdAndCountedUnitsGreaterThan(x.getId(), 0))
                .findFirst().orElse(null);
    }

    private boolean legacyAsked(InventoryCampaign c) {
        return global(c) && !imported(c) && previousGlobal(c) == null;
    }

    private Map<String, Object> summary(InventoryCampaign c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("name", c.getName());
        m.put("kind", c.getKind());
        m.put("closedAt", c.getClosedAt() == null ? null : c.getClosedAt().toString());
        m.put("closedOn", c.getClosedAt() == null ? null : c.getClosedAt().atZone(zone()).toLocalDate().toString());
        return m;
    }

    private Map<String, Object> campaignInfo(InventoryCampaign c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("number", "INV-" + c.getId().toString().substring(0, 8).toUpperCase());
        m.put("name", c.getName());
        m.put("kind", c.getKind());
        m.put("kindLabel", KIND_LABEL.getOrDefault(c.getKind(), "Inventaire"));
        boolean g = global(c);
        m.put("global", g);
        List<String> zones = c.getZones() == null || c.getZones().isBlank() ? List.of() : List.of(c.getZones().split("\\|"));
        m.put("zones", zones);
        m.put("scopeLabel", "DISPENSATION".equals(c.getKind()) ? "Médicaments délivrés du " + day(c.getPeriodFrom()) + " au " + day(c.getPeriodTo())
                : g ? "Inventaire global (tout le stock)"
                : zones.isEmpty() && !c.isIncludeNoZone() ? "Inventaire partiel"
                : "Inventaire partiel : " + String.join(", ", zones) + (c.isIncludeNoZone() ? (zones.isEmpty() ? "" : ", ") + "articles sans rayon" : ""));
        m.put("startedAt", c.getStartedAt() == null ? null : c.getStartedAt().toString());
        m.put("closedAt", c.getClosedAt() == null ? null : c.getClosedAt().toString());
        m.put("closedBy", c.getClosedBy());
        // reprise validée : comptages ajoutés après la première validation
        m.put("completedAt", c.getCompletedAt() == null ? null : c.getCompletedAt().toString());
        m.put("completedBy", c.getCompletedBy());
        m.put("reopenCount", c.getReopenCount());
        m.put("createdBy", c.getCreatedBy());
        return m;
    }

    @SuppressWarnings("unchecked")
    private static String fileName(Map<String, Object> r) {
        Map<String, Object> c = (Map<String, Object>) r.get("campaign");
        String closed = c.get("closedAt") == null ? "" : "_" + String.valueOf(c.get("closedAt")).substring(0, 10);
        return "Rapport_inventaire_" + c.get("number") + closed + ".pdf";
    }

    private static String day(LocalDate d) {
        return d == null ? "?" : d.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
    }

    private ZoneId zone() {
        return tenants.findById(TenantContext.requireTenantId()).map(t -> ZoneId.of(t.getTimezone())).orElse(ZoneId.of("Africa/Dakar"));
    }

    private InventoryCampaign load(UUID id) {
        return campaigns.findById(id).orElseThrow(() -> ApiException.notFound("Inventaire"));
    }

    static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static double round(double v, int digits) {
        return BigDecimal.valueOf(v).setScale(digits, RoundingMode.HALF_UP).doubleValue();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static void put(Map<String, Object> m, String k, Object v) {
        if (v != null) {
            m.put(k, v);
        }
    }

    /** Lots, boîtes, valeur au prix de cession et au prix public. */
    private static final class Acc {
        int lots;
        double qty;
        long cost;
        long pub;

        void add(double q, long c, long p) {
            lots++;
            qty += q;
            cost += c;
            pub += p;
        }

        Acc plus(Acc o) {
            lots += o.lots;
            qty += o.qty;
            cost += o.cost;
            pub += o.pub;
            return this;
        }
    }
}
