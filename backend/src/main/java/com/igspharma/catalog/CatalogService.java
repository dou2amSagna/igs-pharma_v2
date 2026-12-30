package com.igspharma.catalog;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogDtos.BarcodeDto;
import com.igspharma.catalog.CatalogDtos.ProductRequest;
import com.igspharma.catalog.CatalogDtos.ProductResponse;
import com.igspharma.catalog.CatalogDtos.StockSummary;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.Location;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.Category;
import com.igspharma.catalog.domain.CategoryRepository;
import com.igspharma.catalog.domain.PriceHistory;
import com.igspharma.catalog.domain.PriceHistoryRepository;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcode;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.catalog.domain.Shelf;
import com.igspharma.catalog.domain.ShelfRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.media.MediaService;
import com.igspharma.reference.domain.CatalogContribution;
import com.igspharma.reference.domain.CatalogContributionRepository;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Catalogue de la pharmacie : catégories, rayons, articles, codes-barres, prix. */
@Service
@RequiredArgsConstructor
public class CatalogService {

    /** Attribut d'un article à la charge du patient même avec un tiers payant (lu par SaleService.payerCovered). */
    public static final String PAYER_EXCLUDED = "payerExcluded";

    private final ProductRepository products;
    private final ProductBarcodeRepository barcodes;
    private final CategoryRepository categories;
    private final ShelfRepository shelves;
    private final PriceHistoryRepository priceHistory;
    private final BatchRepository batches;
    private final CatalogContributionRepository contributions;
    private final MediaService media;
    private final AuditService audit;
    private final com.igspharma.customfield.CustomFieldService customFields;
    private final com.igspharma.reference.ProductFamilies families;
    private final com.igspharma.notification.OwnerAlertService ownerAlerts;

    // -------------------------------------------------------------- catégories

    @Transactional(readOnly = true)
    public List<CatalogDtos.CategoryResponse> listCategories() {
        return categories.findAllByOrderBySortOrderAscNameAsc().stream().map(CatalogDtos.CategoryResponse::of).toList();
    }

    @Transactional
    public CatalogDtos.CategoryResponse saveCategory(UUID id, CatalogDtos.CategoryRequest req) {
        Category c = id == null ? new Category() : categories.findById(id).orElseThrow(() -> ApiException.notFound("Catégorie"));
        categories.findByNameIgnoreCase(req.name().trim()).filter(o -> !o.getId().equals(c.getId())).ifPresent(o -> {
            throw new ApiException(ErrorCode.CONFLICT, "Une catégorie porte déjà ce nom");
        });
        c.setName(req.name().trim());
        c.setParentId(req.parentId());
        c.setIcon(req.icon());
        c.setSortOrder(req.sortOrder() == null ? c.getSortOrder() : req.sortOrder());
        c.setActive(req.active() == null || req.active());
        categories.save(c);
        audit.record(id == null ? "CATEGORY_CREATED" : "CATEGORY_UPDATED", "Category", c.getId(), Map.of("name", c.getName()));
        return CatalogDtos.CategoryResponse.of(c);
    }

    // ------------------------------------------------------------------ rayons

    @Transactional(readOnly = true)
    public List<CatalogDtos.ShelfResponse> listShelves() {
        return shelves.findAllByOrderByCode().stream()
                .sorted(java.util.Comparator.comparing((Shelf x) -> x.getSortOrder() == null ? Integer.MAX_VALUE : x.getSortOrder())
                        .thenComparing(Shelf::getCode))
                .map(CatalogDtos.ShelfResponse::of).toList();
    }

    @Transactional
    public CatalogDtos.ShelfResponse saveShelf(UUID id, CatalogDtos.ShelfRequest req) {
        Shelf s = id == null ? new Shelf() : shelves.findById(id).orElseThrow(() -> ApiException.notFound("Rayon"));
        shelves.findByCodeIgnoreCase(req.code().trim()).filter(o -> !o.getId().equals(s.getId())).ifPresent(o -> {
            throw new ApiException(ErrorCode.CONFLICT, "Un rayon porte déjà ce code");
        });
        s.setCode(req.code().trim().toUpperCase());
        s.setName(req.name().trim());
        if (req.kind() != null) {
            s.setKind(req.kind());
        }
        s.setLocation(req.location() != null ? req.location()
                : "RESERVE".equals(s.getKind()) ? Location.STOREROOM : Location.SALES_FLOOR);
        s.setActive(req.active() == null || req.active());
        if (req.color() != null) {
            s.setColor(req.color().toUpperCase());
        }
        if (req.sortOrder() != null) {
            s.setSortOrder(req.sortOrder());
        }
        shelves.save(s);
        audit.record(id == null ? "SHELF_CREATED" : "SHELF_UPDATED", "Shelf", s.getId(), Map.of("code", s.getCode()));
        return CatalogDtos.ShelfResponse.of(s);
    }

    // ---------------------------------------------------------------- articles

    @Transactional(readOnly = true)
    public PageResponse<ProductResponse> search(String q, UUID categoryId, UUID shelfId, ProductStatus status,
                                                Pageable pageable) {
        return search(q, categoryId, shelfId, status, Map.of(), pageable);
    }

    /** @param customFilters filtres exacts sur les champs personnalisés (code -> valeur) */
    @Transactional(readOnly = true)
    public PageResponse<ProductResponse> search(String q, UUID categoryId, UUID shelfId, ProductStatus status,
                                                Map<String, String> customFilters, Pageable pageable) {
        String query = q == null || q.isBlank() ? null : q.trim();
        Page<Product> page = products.search(query, categoryId, shelfId, status, customFields.filter(customFilters),
                query == null ? null : customFields.searchableKeys(), pageable);
        return PageResponse.of(page.map(toResponses(page.getContent())::get));
    }

    @Transactional(readOnly = true)
    public ProductResponse get(UUID id) {
        return toResponse(load(id));
    }

    /** Recherche par code scanné (code-barres, CIP ou code interne). */
    @Transactional(readOnly = true)
    public ProductResponse lookup(String code) {
        Product p = products.findByBarcode(code.trim())
                .or(() -> products.findByInternalCodeIgnoreCase(code.trim()))
                .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
        return toResponse(p);
    }

    /** Prix de vente de la boîte au-delà duquel un nouveau produit est suivi (titulaire prévenu à chaque vente). */
    public static final long WATCHED_MIN_PRICE = 5000;

    /** Produit suivi ou non (fiche produit, Gestion des stocks › Produits suivis). */
    @Transactional
    public ProductResponse setWatched(UUID id, boolean watched) {
        Product p = load(id);
        if (p.isWatched() != watched) {
            p.setWatched(watched);
            products.save(p);
            audit.record(watched ? "PRODUCT_WATCHED" : "PRODUCT_UNWATCHED", "Product", p.getId(), Map.of("name", p.getName()));
        }
        return toResponse(p);
    }

    @Transactional
    public ProductResponse create(ProductRequest req) {
        Product p = new Product();
        apply(p, req, true);
        requireCustomFields(p);
        p.setWatched(p.getSalePriceBox() > WATCHED_MIN_PRICE);
        products.save(p);
        replaceBarcodes(p, req.barcodes());
        recordPrice(p);
        updateCompleteness(p);
        if (p.getGlobalProductId() == null) {
            proposeContribution(p);
        }
        audit.record("PRODUCT_CREATED", "Product", p.getId(), Map.of("name", p.getName()));
        return toResponse(p);
    }

    /**
     * Nouveau prix de vente depuis la caisse (droit price:write) : prix de la boîte et/ou de l'unité de détail,
     * historique des prix et journal d'audit avec le motif. Les ventes déjà faites ne changent pas. Le(s) titulaire(s)
     * sont prévenus comme pour un prix modifié sur une vente (notification et WhatsApp), sauf s'il l'a fait lui-même.
     */
    @Transactional
    public ProductResponse changeSalePrice(UUID id, CatalogDtos.SalePriceRequest req) {
        Product p = load(id);
        long oldSale = p.getSalePriceBox();
        Long oldRetail = p.getRetailPrice();
        if (req.salePriceBox() == null && req.retailPrice() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le nouveau prix");
        }
        if (req.retailPrice() != null && !p.isRetailEnabled()) {
            throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED, "Vente au détail non activée : " + p.getName());
        }
        if (req.salePriceBox() != null) {
            p.setSalePriceBox(req.salePriceBox());
        }
        if (req.retailPrice() != null) {
            p.setRetailPrice(req.retailPrice());
        }
        if (oldSale == p.getSalePriceBox() && Objects.equals(oldRetail, p.getRetailPrice())) {
            return toResponse(p);
        }
        products.save(p);
        recordPrice(p);
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("name", p.getName());
        details.put("salePriceBox", List.of(oldSale, p.getSalePriceBox()));
        details.put("retailPrice", List.of(String.valueOf(oldRetail), String.valueOf(p.getRetailPrice())));
        details.put("source", "caisse");
        details.put("reason", req.reason() == null ? "" : req.reason().trim());
        audit.record("PRODUCT_PRICE_CHANGED", "Product", p.getId(), details);
        notifyCatalogPrice(p, oldSale, oldRetail, req.reason());
        return toResponse(p);
    }

    private void notifyCatalogPrice(Product p, long oldSale, Long oldRetail, String reason) {
        List<String> changes = new ArrayList<>();
        if (oldSale != p.getSalePriceBox()) {
            changes.add("boîte " + com.igspharma.notification.OwnerAlertService.money(oldSale) + " → "
                    + com.igspharma.notification.OwnerAlertService.money(p.getSalePriceBox()));
        }
        if (!Objects.equals(oldRetail, p.getRetailPrice()) && p.getRetailPrice() != null) {
            changes.add((p.getRetailUnitLabel() == null || p.getRetailUnitLabel().isBlank() ? "unité" : p.getRetailUnitLabel()) + " "
                    + (oldRetail == null ? "-" : com.igspharma.notification.OwnerAlertService.money(oldRetail)) + " → "
                    + com.igspharma.notification.OwnerAlertService.money(p.getRetailPrice()));
        }
        String who = TenantContext.actorName() == null ? "Caisse" : TenantContext.actorName();
        String why = reason == null || reason.isBlank() ? "" : " (" + reason.trim() + ")";
        String detail = p.getName() + " : " + String.join(", ", changes) + why;
        ownerAlerts.alert("PRICE_OVERRIDE", "Prix catalogue modifié en caisse · " + p.getName(), who + " · " + detail, "/audit",
                "✏️ " + ownerAlerts.pharmacyName() + "\nPrix catalogue modifié en caisse par " + who + "\n" + detail,
                TenantContext.actorId(), "Product", p.getId().toString());
    }

    /**
     * @param allowPriceChange false si l'appelant n'a pas le droit {@code price:write} : toute
     *                         modification de prix est alors refusée.
     */
    @Transactional
    public ProductResponse update(UUID id, ProductRequest req, boolean allowPriceChange) {
        Product p = load(id);
        long oldPurchase = p.getPurchasePriceBox();
        long oldSale = p.getSalePriceBox();
        Long oldRetail = p.getRetailPrice();
        apply(p, req, false);
        requireCustomFields(p);
        boolean priceChanged = oldPurchase != p.getPurchasePriceBox() || oldSale != p.getSalePriceBox()
                || !Objects.equals(oldRetail, p.getRetailPrice());
        if (priceChanged && !allowPriceChange) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Modification des prix non autorisée");
        }
        products.save(p);
        if (req.barcodes() != null) {
            replaceBarcodes(p, req.barcodes());
        }
        if (priceChanged) {
            recordPrice(p);
            audit.record("PRODUCT_PRICE_CHANGED", "Product", p.getId(), Map.of(
                    "purchasePriceBox", List.of(oldPurchase, p.getPurchasePriceBox()),
                    "salePriceBox", List.of(oldSale, p.getSalePriceBox()),
                    "retailPrice", List.of(String.valueOf(oldRetail), String.valueOf(p.getRetailPrice()))));
        }
        updateCompleteness(p);
        if (p.isUnitSetupRequired()) {
            // fiche revue et enregistrée : le conditionnement est considéré comme vérifié, l'article redevient vendable
            p.setUnitSetupRequired(false);
            p.setUnitSetupNote(null);
            products.save(p);
            audit.record("PRODUCT_UNIT_SETUP_DONE", "Product", p.getId(), Map.of("name", p.getName(),
                    "unitsPerBox", p.getUnitsPerBox(), "retail", p.isRetailEnabled()));
        }
        audit.record("PRODUCT_UPDATED", "Product", p.getId(), Map.of("name", p.getName()));
        return toResponse(p);
    }

    @Transactional
    public ProductResponse setStatus(UUID id, ProductStatus status) {
        Product p = load(id);
        if (p.getMergedIntoId() != null && status == ProductStatus.ACTIVE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Article fusionné : utiliser l'article conservé");
        }
        p.setStatus(status);
        products.save(p);
        audit.record("PRODUCT_STATUS_CHANGED", "Product", p.getId(), Map.of("status", status.name()));
        return toResponse(p);
    }

    @Transactional
    public ProductResponse setImage(UUID id, MultipartFile file) {
        Product p = load(id);
        p.setImageMediaId(media.storeImage(file, "PRODUCT", id.toString(), false).id());
        updateCompleteness(p);
        products.save(p);
        audit.record("PRODUCT_IMAGE_UPDATED", "Product", p.getId(), Map.of());
        return toResponse(p);
    }

    @Transactional(readOnly = true)
    public PageResponse<ProductResponse> incomplete(int threshold, Pageable pageable) {
        Page<Product> page = products.findByCompletenessLessThanAndStatus((short) threshold, ProductStatus.ACTIVE, pageable);
        return PageResponse.of(page.map(toResponses(page.getContent())::get));
    }

    @Transactional(readOnly = true)
    public List<CatalogDtos.PriceHistoryResponse> priceHistory(UUID productId) {
        load(productId);
        return priceHistory.findByProductIdOrderByChangedAtDesc(productId).stream()
                .map(h -> new CatalogDtos.PriceHistoryResponse(h.getPurchasePriceBox(), h.getSalePriceBox(),
                        h.getRetailPrice(), h.getChangedAt(), h.getChangedBy()))
                .toList();
    }

    // ------------------------------------------------------------ utilitaires

    /** Saisie par l'utilisateur : les champs personnalisés obligatoires doivent être renseignés. */
    private void requireCustomFields(Product p) {
        p.setAttributes(new HashMap<>(customFields.normalize(null, p.getAttributes(), true)));
    }

    public Product load(UUID id) {
        return products.findById(id).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
    }

    public void apply(Product p, ProductRequest r, boolean creation) {
        p.setName(r.name().trim());
        p.setInternalCode(blank(r.internalCode()));
        if (p.getInternalCode() != null) {
            products.findByInternalCodeIgnoreCase(p.getInternalCode()).filter(o -> !o.getId().equals(p.getId()))
                    .ifPresent(o -> {
                        throw new ApiException(ErrorCode.CONFLICT, "Code interne déjà utilisé par « " + o.getName() + " »");
                    });
        }
        p.setDci(blank(r.dci()));
        p.setDosage(blank(r.dosage()));
        p.setForm(blank(r.form()));
        p.setPackaging(blank(r.packaging()));
        p.setLaboratory(blank(r.laboratory()));
        if (r.categoryId() != null && !categories.existsById(r.categoryId())) {
            throw ApiException.notFound("Catégorie");
        }
        p.setCategoryId(r.categoryId());
        if (r.shelfId() != null && !shelves.existsById(r.shelfId())) {
            throw ApiException.notFound("Rayon");
        }
        p.setShelfId(r.shelfId());
        p.setDrugSchedule(r.drugSchedule() == null ? DrugSchedule.NONE : r.drugSchedule());
        p.setRubric(blank(r.rubric()));
        p.setSocialList(Boolean.TRUE.equals(r.socialList()));
        p.setRxRequired(r.rxRequired() != null ? r.rxRequired()
                : p.getDrugSchedule() == DrugSchedule.A || p.getDrugSchedule() == DrugSchedule.B
                || p.getDrugSchedule() == DrugSchedule.C);
        p.setVatRate(r.vatRate() == null ? BigDecimal.ZERO : r.vatRate());
        p.setPurchasePriceBox(r.purchasePriceBox());
        p.setSalePriceBox(r.salePriceBox());
        boolean retail = Boolean.TRUE.equals(r.retailEnabled());
        int upb = r.unitsPerBox() == null ? 1 : r.unitsPerBox();
        if (retail) {
            if (upb < 2) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        "Vente au détail : indiquer le nombre d'unités par boîte (au moins 2)");
            }
            if (r.retailPrice() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Vente au détail : prix de détail (CH) obligatoire");
            }
        }
        if (!creation && p.isRetailEnabled() && p.getUnitsPerBox() != upb && hasLooseUnits(p.getId())) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "Impossible de changer le nombre d'unités par boîte : des unités au détail sont en stock");
        }
        p.setRetailEnabled(retail);
        p.setUnitsPerBox(upb);
        p.setRetailUnitLabel(blank(r.retailUnitLabel()));
        p.setRetailPrice(retail ? r.retailPrice() : null);
        p.setReorderMin(r.reorderMin() == null ? 0 : r.reorderMin());
        p.setReorderMax(r.reorderMax() == null ? Math.max(p.getReorderMin(), 0) : r.reorderMax());
        if (p.getReorderMax() < p.getReorderMin()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Stock maximum inférieur au stock minimum");
        }
        p.setTrackStock(r.trackStock() == null || r.trackStock());
        if (r.productFamily() != null) {
            p.setProductFamily(families.normalize(r.productFamily()));
        }
        if (r.attributes() != null) {
            // « Pris en charge (tiers payant) ? » de la fiche : clé de l'application, hors champs personnalisés.
            // true = article à la charge du patient, false = de nouveau pris en charge, absente = inchangé.
            Map<String, Object> submitted = new HashMap<>(r.attributes());
            Object payerExcluded = submitted.remove(PAYER_EXCLUDED);
            Map<String, Object> attrs = new HashMap<>(customFields.normalize(submitted, p.getAttributes(), false));
            if (Boolean.TRUE.equals(payerExcluded)) {
                attrs.put(PAYER_EXCLUDED, true);
            } else if (Boolean.FALSE.equals(payerExcluded)) {
                attrs.remove(PAYER_EXCLUDED);
            }
            p.setAttributes(attrs);
        }
        if (r.globalProductId() != null) {
            products.findByGlobalProductId(r.globalProductId()).filter(o -> !o.getId().equals(p.getId()))
                    .ifPresent(o -> {
                        throw new ApiException(ErrorCode.CONFLICT, "Fiche de référence déjà liée à « " + o.getName() + " »");
                    });
            p.setGlobalProductId(r.globalProductId());
        }
    }

    public void replaceBarcodes(Product p, List<BarcodeDto> codes) {
        List<ProductBarcode> existing = barcodes.findByProductId(p.getId());
        Set<String> wanted = codes == null ? Set.of()
                : codes.stream().map(c -> c.code().trim()).collect(Collectors.toSet());
        for (ProductBarcode b : existing) {
            if (!wanted.contains(b.getCode())) {
                barcodes.delete(b);
            }
        }
        barcodes.flush();
        Set<String> have = existing.stream().map(ProductBarcode::getCode).collect(Collectors.toSet());
        if (codes != null) {
            for (BarcodeDto dto : codes) {
                String code = dto.code().trim();
                if (have.contains(code)) {
                    continue;
                }
                addBarcode(p, dto.codeType() == null ? CodeType.EAN : dto.codeType(), code);
                have.add(code);
            }
        }
    }

    /** Ajoute un code-barres (refus si déjà attribué à un autre article). */
    public void addBarcode(Product p, CodeType type, String code) {
        barcodes.findByCode(code).ifPresent(other -> {
            if (!other.getProductId().equals(p.getId())) {
                throw new ApiException(ErrorCode.BARCODE_TAKEN, "Code " + code + " déjà attribué à un autre article");
            }
        });
        if (barcodes.existsByCode(code)) {
            return;
        }
        ProductBarcode b = new ProductBarcode();
        b.setProductId(p.getId());
        b.setCodeType(type);
        b.setCode(code);
        barcodes.save(b);
    }

    public void recordPrice(Product p) {
        PriceHistory h = new PriceHistory();
        h.setProductId(p.getId());
        h.setPurchasePriceBox(p.getPurchasePriceBox());
        h.setSalePriceBox(p.getSalePriceBox());
        h.setRetailPrice(p.getRetailPrice());
        h.setChangedBy(TenantContext.actorName());
        priceHistory.save(h);
    }

    public void updateCompleteness(Product p) {
        boolean hasBarcode = !barcodes.findByProductId(p.getId()).isEmpty();
        p.setCompleteness((short) Completeness.of(p, hasBarcode).score());
        products.save(p);
    }

    private void proposeContribution(Product p) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", p.getName());
        payload.put("dci", p.getDci());
        payload.put("dosage", p.getDosage());
        payload.put("form", p.getForm());
        payload.put("packaging", p.getPackaging());
        payload.put("laboratory", p.getLaboratory());
        payload.put("drugSchedule", p.getDrugSchedule().name());
        payload.put("unitsPerBox", p.getUnitsPerBox());
        payload.put("barcodes", barcodes.findByProductId(p.getId()).stream().map(ProductBarcode::getCode).toList());
        payload.values().removeIf(Objects::isNull);
        CatalogContribution c = new CatalogContribution();
        c.setProductId(p.getId());
        c.setPayload(payload);
        contributions.save(c);
    }

    private boolean hasLooseUnits(UUID productId) {
        return batches.findByProductFefo(productId).stream().anyMatch(b -> b.getLooseUnits() > 0);
    }

    private ProductResponse toResponse(Product p) {
        return toResponses(List.of(p)).get(p);
    }

    /** Conversion groupée (évite les requêtes N+1 sur les codes-barres et le stock). */
    /** Réponses complètes (codes-barres, stock, complétude) pour une liste d'articles, dans l'ordre. */
    @Transactional(readOnly = true)
    public List<ProductResponse> responses(List<Product> list) {
        Map<Product, ProductResponse> map = toResponses(list);
        return list.stream().map(map::get).toList();
    }

    private Map<Product, ProductResponse> toResponses(List<Product> list) {
        List<UUID> ids = list.stream().map(Product::getId).toList();
        Map<UUID, List<ProductBarcode>> codesBy = ids.isEmpty() ? Map.of()
                : barcodes.findByProductIdIn(ids).stream().collect(Collectors.groupingBy(ProductBarcode::getProductId));
        Map<UUID, List<Batch>> batchesBy = ids.isEmpty() ? Map.of()
                : batches.findByProductIdIn(ids).stream().collect(Collectors.groupingBy(Batch::getProductId));
        Map<Product, ProductResponse> out = new java.util.IdentityHashMap<>();
        for (Product p : list) {
            List<ProductBarcode> codes = codesBy.getOrDefault(p.getId(), List.of());
            Completeness.Result comp = Completeness.of(p, !codes.isEmpty());
            out.put(p, new ProductResponse(p.getId(), p.getName(), p.getInternalCode(), p.getDci(), p.getDosage(),
                    p.getForm(), p.getPackaging(), p.getLaboratory(), p.getCategoryId(), p.getShelfId(),
                    p.getDrugSchedule(), p.getRubric(), p.isSocialList(), p.isRxRequired(), p.getVatRate(),
                    p.getPurchasePriceBox(), p.getSalePriceBox(), p.isRetailEnabled(), p.getUnitsPerBox(),
                    p.getRetailUnitLabel(), p.getRetailPrice(), p.getReorderMin(), p.getReorderMax(), p.isTrackStock(),
                    p.getStatus(), p.getAttributes(),
                    codes.stream().map(c -> new BarcodeDto(c.getCodeType(), c.getCode())).toList(),
                    p.getGlobalProductId(), comp.score(), comp.missing(), p.getImageMediaId(),
                    summarize(p, batchesBy.getOrDefault(p.getId(), List.of())), p.getUpdatedAt(), p.getMergedIntoId(), p.getProductFamily(),
                    p.isUnitSetupRequired(), p.getUnitSetupNote(), p.isWatched()));
        }
        return out;
    }

    public static StockSummary summarize(Product p, List<Batch> productBatches) {
        int boxes = 0;
        int units = 0;
        int count = 0;
        long value = 0;
        int upb = p.effectiveUnitsPerBox();
        for (Batch b : productBatches) {
            if (b.isEmpty()) {
                continue;
            }
            if (!b.isDeficit()) {
                count++; // le lot « à régulariser » (stock négatif) n'est pas un lot physique
            }
            boxes += b.getSealedBoxes();
            units += b.getLooseUnits();
            long boxCost = b.getPurchasePriceBox() > 0 ? b.getPurchasePriceBox() : p.getPurchasePriceBox();
            value += b.getSealedBoxes() * boxCost + Math.round((double) b.getLooseUnits() * boxCost / upb);
        }
        return new StockSummary(boxes, units, boxes * upb + units, count, value);
    }

    static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Liste triée par nom (utilisée par les exports). */
    @Transactional(readOnly = true)
    public List<Product> allActive() {
        List<Product> all = new ArrayList<>(products.findByStatus(ProductStatus.ACTIVE));
        all.sort(java.util.Comparator.comparing(Product::getName, String.CASE_INSENSITIVE_ORDER));
        return all;
    }

    public static PageRequest page(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 200));
    }
}
