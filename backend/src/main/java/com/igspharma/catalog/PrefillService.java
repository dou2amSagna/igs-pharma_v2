package com.igspharma.catalog;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcode;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductCode;
import com.igspharma.reference.domain.GlobalProductRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Préremplissage d'une fiche article à partir du catalogue de référence : correspondance par
 * code-barres / CIP (exacte), sinon par désignation / DCI (similarité trigramme PostgreSQL).
 * Une valeur déjà saisie n'est jamais écrasée sans demande explicite.
 */
@Service
@RequiredArgsConstructor
public class PrefillService {

    public static final List<String> FIELDS = List.of("name", "dci", "dosage", "form", "packaging", "laboratory",
            "drugSchedule", "rubric", "rxRequired", "socialList", "unitsPerBox", "retailUnitLabel", "salePriceBox",
            "retailPrice", "barcodes");

    public record Suggestion(UUID globalProductId, double score, String matchedBy, String designation,
                             Map<String, Object> fields) {
    }

    @Schema(description = "Champs à reprendre de la fiche de référence (tous les champs vides si absent)")
    public record ApplyRequest(@NotNull UUID globalProductId, List<String> fields, boolean overwrite) {
    }

    private final GlobalProductRepository globalProducts;
    private final ProductRepository products;
    private final ProductBarcodeRepository barcodes;
    private final CatalogService catalog;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<Suggestion> suggest(String code, String text) {
        List<Suggestion> result = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        if (code != null && !code.isBlank()) {
            for (GlobalProduct g : globalProducts.findByCode(code.trim())) {
                if (seen.add(g.getId())) {
                    result.add(new Suggestion(g.getId(), 1.0, "CODE", g.getDesignation(), fields(g)));
                }
            }
        }
        if (text != null && text.trim().length() >= 3) {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    select id, greatest(similarity(designation, ?), similarity(coalesce(dci, ''), ?)) as score
                    from global_products
                    where status = 'ACTIVE' and (designation % ? or coalesce(dci, '') % ? or designation ilike ?)
                    order by score desc limit 5
                    """, text, text, text, text, "%" + text + "%");
            for (Map<String, Object> row : rows) {
                UUID id = (UUID) row.get("id");
                if (seen.add(id)) {
                    GlobalProduct g = globalProducts.findById(id).orElseThrow();
                    double score = ((Number) row.get("score")).doubleValue();
                    result.add(new Suggestion(id, Math.round(score * 100) / 100.0, "NAME", g.getDesignation(), fields(g)));
                }
            }
        }
        return result;
    }

    /** Suggestions pour un article existant (à partir de ses codes puis de son nom). */
    @Transactional(readOnly = true)
    public List<Suggestion> suggestForProduct(UUID productId) {
        Product p = catalog.load(productId);
        List<Suggestion> out = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        for (ProductBarcode b : barcodes.findByProductId(productId)) {
            for (Suggestion s : suggest(b.getCode(), null)) {
                if (seen.add(s.globalProductId())) {
                    out.add(s);
                }
            }
        }
        for (Suggestion s : suggest(null, p.getName())) {
            if (seen.add(s.globalProductId())) {
                out.add(s);
            }
        }
        return out;
    }

    /** Applique la fiche de référence à l'article et l'y lie. */
    @Transactional
    public CatalogDtos.ProductResponse apply(UUID productId, ApplyRequest req) {
        Product p = catalog.load(productId);
        GlobalProduct g = globalProducts.findById(req.globalProductId())
                .orElseThrow(() -> ApiException.notFound("Fiche de référence"));
        products.findByGlobalProductId(g.getId()).filter(o -> !o.getId().equals(p.getId())).ifPresent(o -> {
            throw new ApiException(ErrorCode.CONFLICT, "Fiche de référence déjà liée à « " + o.getName() + " »");
        });
        List<String> selected = req.fields() == null || req.fields().isEmpty() ? FIELDS : req.fields();
        boolean ow = req.overwrite();
        List<String> applied = new ArrayList<>();
        for (String f : selected) {
            boolean done = switch (f) {
                case "name" -> set(ow, p.getName(), g.getDesignation(), p::setName);
                case "dci" -> set(ow, p.getDci(), g.getDci(), p::setDci);
                case "dosage" -> set(ow, p.getDosage(), g.getDosage(), p::setDosage);
                case "form" -> set(ow, p.getForm(), g.getForm(), p::setForm);
                case "packaging" -> set(ow, p.getPackaging(), g.getPackaging(), p::setPackaging);
                case "laboratory" -> set(ow, p.getLaboratory(), g.getLaboratory(), p::setLaboratory);
                case "rubric" -> set(ow, p.getRubric(), g.getRubric(), p::setRubric);
                case "retailUnitLabel" -> set(ow, p.getRetailUnitLabel(), g.getRetailUnitLabel(), p::setRetailUnitLabel);
                case "drugSchedule" -> {
                    if (ow || p.getDrugSchedule() == DrugSchedule.NONE) {
                        p.setDrugSchedule(g.getDrugSchedule());
                        yield true;
                    }
                    yield false;
                }
                case "rxRequired" -> {
                    if (ow || !p.isRxRequired()) {
                        p.setRxRequired(g.isRxRequired());
                        yield true;
                    }
                    yield false;
                }
                case "socialList" -> {
                    if (ow || !p.isSocialList()) {
                        p.setSocialList(g.isSocialList());
                        yield true;
                    }
                    yield false;
                }
                case "unitsPerBox" -> {
                    if ((ow || p.getUnitsPerBox() <= 1) && g.getUnitsPerBox() > 1) {
                        p.setUnitsPerBox(g.getUnitsPerBox());
                        yield true;
                    }
                    yield false;
                }
                case "salePriceBox" -> {
                    if ((ow || p.getSalePriceBox() == 0) && g.getPublicPriceBox() != null) {
                        p.setSalePriceBox(g.getPublicPriceBox());
                        yield true;
                    }
                    yield false;
                }
                case "retailPrice" -> {
                    if ((ow || p.getRetailPrice() == null) && g.getPublicPriceRetail() != null) {
                        p.setRetailPrice(g.getPublicPriceRetail());
                        p.setRetailEnabled(p.getUnitsPerBox() > 1);
                        yield true;
                    }
                    yield false;
                }
                case "barcodes" -> {
                    boolean any = false;
                    for (GlobalProductCode c : g.getCodes()) {
                        if (c.getCodeType() == com.igspharma.catalog.domain.CatalogEnums.CodeType.SUPPLIER) {
                            continue;
                        }
                        if (barcodes.findByCode(c.getCode()).isEmpty()) {
                            catalog.addBarcode(p, c.getCodeType(), c.getCode());
                            any = true;
                        }
                    }
                    yield any;
                }
                default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Champ inconnu : " + f);
            };
            if (done) {
                applied.add(f);
            }
        }
        if (g.isVatApplicable() && (ow || p.getVatRate().signum() == 0)) {
            p.setVatRate(new BigDecimal("18"));
        }
        p.setGlobalProductId(g.getId());
        products.save(p);
        catalog.updateCompleteness(p);
        audit.record("PRODUCT_PREFILLED", "Product", p.getId(), Map.of("globalProductId", g.getId().toString(),
                "fields", applied, "overwrite", ow));
        return catalog.get(p.getId());
    }

    private static boolean set(boolean overwrite, String current, String value,
                               java.util.function.Consumer<String> setter) {
        if (value == null || value.isBlank()) {
            return false;
        }
        if (overwrite || current == null || current.isBlank()) {
            setter.accept(value);
            return true;
        }
        return false;
    }

    static Map<String, Object> fields(GlobalProduct g) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", g.getDesignation());
        m.put("dci", g.getDci());
        m.put("dosage", g.getDosage());
        m.put("form", g.getForm());
        m.put("packaging", g.getPackaging());
        m.put("laboratory", g.getLaboratory());
        m.put("drugSchedule", g.getDrugSchedule().name());
        m.put("rubric", g.getRubric());
        m.put("rxRequired", g.isRxRequired());
        m.put("socialList", g.isSocialList());
        m.put("unitsPerBox", g.getUnitsPerBox());
        m.put("retailUnitLabel", g.getRetailUnitLabel());
        m.put("salePriceBox", g.getPublicPriceBox());
        m.put("retailPrice", g.getPublicPriceRetail());
        m.put("barcodes", g.getCodes().stream().map(c -> Map.of("codeType", c.getCodeType().name(), "code", c.getCode()))
                .toList());
        m.values().removeIf(java.util.Objects::isNull);
        return m;
    }
}
