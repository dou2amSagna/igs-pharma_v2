package com.igspharma.reference;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.Category;
import com.igspharma.catalog.domain.CategoryRepository;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcode;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.Completeness;
import com.igspharma.reference.domain.GlobalCategory;
import com.igspharma.reference.domain.GlobalCategoryRepository;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductCode;
import com.igspharma.reference.domain.GlobalProductRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chargement initial d'une pharmacie depuis le référentiel : catégories puis catalogue (tout,
 * ou certaines catégories). Les articles déjà liés à une fiche de référence sont ignorés.
 * À exécuter dans le contexte RLS de la pharmacie cible.
 */
@Service
@RequiredArgsConstructor
public class CatalogLoadService {

    @Schema(description = "Chargement du catalogue de référence dans une pharmacie")
    public record LoadRequest(@Schema(description = "Catégories globales à charger ; toutes si vide") List<UUID> categoryIds,
                              @Schema(description = "Coefficient prix d'achat = prix public / coefficient (défaut 1.4)")
                              BigDecimal purchaseCoefficient) {
    }

    public record LoadResult(int categoriesCreated, int productsCreated, int productsSkipped, int barcodesCreated) {
    }

    private final GlobalCategoryRepository globalCategories;
    private final GlobalProductRepository globalProducts;
    private final CategoryRepository categories;
    private final ProductRepository products;
    private final ProductBarcodeRepository barcodes;
    private final CatalogService catalog;
    private final AuditService audit;

    @Transactional
    public LoadResult load(LoadRequest req) {
        BigDecimal coef = req.purchaseCoefficient() == null || req.purchaseCoefficient().signum() <= 0
                ? new BigDecimal("1.4") : req.purchaseCoefficient();
        int catCreated = 0;
        Map<UUID, UUID> categoryMap = new HashMap<>();
        Map<UUID, String> categoryCodes = new HashMap<>();
        for (GlobalCategory gc : globalCategories.findByActiveTrueOrderBySortOrder()) {
            if (req.categoryIds() != null && !req.categoryIds().isEmpty() && !req.categoryIds().contains(gc.getId())) {
                continue;
            }
            Category c = categories.findByGlobalCategoryId(gc.getId())
                    .or(() -> categories.findByNameIgnoreCase(gc.getName()))
                    .orElse(null);
            if (c == null) {
                c = new Category();
                c.setName(gc.getName());
                c.setIcon(gc.getIcon());
                c.setSortOrder(gc.getSortOrder());
                c.setGlobalCategoryId(gc.getId());
                categories.save(c);
                catCreated++;
            }
            categoryMap.put(gc.getId(), c.getId());
            categoryCodes.put(gc.getId(), gc.getCode());
        }
        java.util.Set<UUID> alreadyLoaded = new java.util.HashSet<>(products.findLinkedGlobalProductIds());
        List<GlobalProduct> source = req.categoryIds() == null || req.categoryIds().isEmpty()
                ? globalProducts.findByStatus(GlobalProduct.Status.ACTIVE)
                : globalProducts.findByCategoryIdIn(req.categoryIds()).stream()
                .filter(g -> g.getStatus() == GlobalProduct.Status.ACTIVE).toList();
        int created = 0;
        int skipped = 0;
        int codes = 0;
        for (GlobalProduct g : source) {
            if (alreadyLoaded.contains(g.getId())) {
                skipped++;
                continue;
            }
            Product p = new Product();
            p.setGlobalProductId(g.getId());
            p.setName(g.getDesignation());
            p.setDci(g.getDci());
            p.setDosage(g.getDosage());
            p.setForm(g.getForm());
            p.setPackaging(g.getPackaging());
            p.setLaboratory(g.getLaboratory());
            p.setCategoryId(g.getCategoryId() == null ? null : categoryMap.get(g.getCategoryId()));
            p.setDrugSchedule(g.getDrugSchedule());
            // Rubrique = code du rayon de base (R1…), à défaut celui de la catégorie
            p.setRubric(g.getRubric() != null ? g.getRubric()
                    : g.getCategoryId() == null ? null : categoryCodes.get(g.getCategoryId()));
            p.setSocialList(g.isSocialList());
            p.setRxRequired(g.isRxRequired());
            p.setVatRate(g.isVatApplicable() ? new BigDecimal("18") : BigDecimal.ZERO);
            long publicPrice = g.getPublicPriceBox() == null ? 0 : g.getPublicPriceBox();
            p.setSalePriceBox(publicPrice);
            // Prix d'achat : prix de cession du référentiel s'il est cohérent, sinon prix public / coefficient
            Long refPurchase = g.getPurchasePriceBox();
            p.setPurchasePriceBox(refPurchase != null && refPurchase > 0 && refPurchase <= publicPrice ? refPurchase
                    : new BigDecimal(publicPrice).divide(coef, 0, java.math.RoundingMode.HALF_UP).longValue());
            p.setUnitsPerBox(Math.max(1, g.getUnitsPerBox()));
            p.setRetailUnitLabel(g.getRetailUnitLabel());
            if (g.getPublicPriceRetail() != null && g.getUnitsPerBox() > 1) {
                p.setRetailEnabled(true);
                p.setRetailPrice(g.getPublicPriceRetail());
            }
            products.save(p);
            boolean hasBarcode = false;
            for (GlobalProductCode gc : g.getCodes()) {
                if (gc.getCodeType() == CodeType.SUPPLIER || barcodes.existsByCode(gc.getCode())) {
                    continue;
                }
                ProductBarcode b = new ProductBarcode();
                b.setProductId(p.getId());
                b.setCodeType(gc.getCodeType());
                b.setCode(gc.getCode());
                barcodes.save(b);
                hasBarcode = true;
                codes++;
            }
            // Calcul direct (sans requête) : le chargement porte sur plusieurs milliers d'articles
            p.setCompleteness((short) Completeness.of(p, hasBarcode).score());
            created++;
        }
        LoadResult result = new LoadResult(catCreated, created, skipped, codes);
        audit.record("CATALOG_LOADED", "Tenant", null, Map.of("categories", catCreated, "products", created,
                "skipped", skipped));
        return result;
    }
}
