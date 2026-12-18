package com.igspharma.catalog;

import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.common.api.PageResponse;
import com.igspharma.reference.ReferenceCatalogService;
import com.igspharma.reference.domain.ReferenceValue;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Catalogue", description = "Articles (boîte / détail CH), codes-barres, catégories, rayons, préremplissage")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/catalog")
@RequiredArgsConstructor
public class CatalogController {

    private final CatalogService catalog;
    private final PrefillService prefill;
    private final ReferenceCatalogService reference;
    private final ProductMergeService merges;
    private final CatalogCleanupService cleanup;
    private final ProductSupplierCodeService supplierCodes;
    private final ShelfBoardService shelfBoard;

    // -------------------------------------------------------------- articles

    @Operation(summary = "Rechercher des articles (nom, DCI, code interne, code-barres)")
    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/products")
    public PageResponse<CatalogDtos.ProductResponse> search(@RequestParam(required = false) String q,
                                                            @RequestParam(required = false) UUID categoryId,
                                                            @RequestParam(required = false) UUID shelfId,
                                                            @RequestParam(required = false) ProductStatus status,
                                                            @RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "30") int size,
                                                            @Parameter(description = "Filtres sur les champs personnalisés : cf.<code>=valeur")
                                                            @RequestParam Map<String, String> params) {
        Map<String, String> custom = new java.util.LinkedHashMap<>();
        params.forEach((k, v) -> {
            if (k.startsWith("cf.")) {
                custom.put(k.substring(3), v);
            }
        });
        return catalog.search(q, categoryId, shelfId, status, custom, CatalogService.page(page, size)
                .withSort(org.springframework.data.domain.Sort.by("name")));
    }

    @Operation(summary = "Article par code scanné (douchette, caméra, QR)")
    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/products/lookup")
    public CatalogDtos.ProductResponse lookup(@RequestParam String code) {
        return catalog.lookup(code);
    }

    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/products/{id}")
    public CatalogDtos.ProductResponse get(@PathVariable UUID id) {
        return catalog.get(id);
    }

    @Operation(summary = "Créer un article")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public CatalogDtos.ProductResponse create(@Valid @RequestBody CatalogDtos.ProductRequest req) {
        return catalog.create(req);
    }

    @Operation(summary = "Codes article de chaque grossiste (« CIP fournisseur ») : code de la pharmacie et code du référentiel")
    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/supplier-codes")
    public List<ProductSupplierCodeService.SupplierCodeRow> supplierCodes(@RequestParam(required = false) UUID productId,
                                                                         @RequestParam(required = false) UUID globalProductId) {
        return supplierCodes.list(productId, globalProductId);
    }

    @Operation(summary = "Enregistrer les codes grossistes d'un article (code vide : supprimé)")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PutMapping("/products/{id}/supplier-codes")
    public List<ProductSupplierCodeService.SupplierCodeRow> saveSupplierCodes(
            @PathVariable UUID id, @Valid @RequestBody ProductSupplierCodeService.SupplierCodesRequest req) {
        return supplierCodes.save(id, req.codes());
    }

    @Operation(summary = "Produit suivi ou non : le titulaire est prévenu à chaque vente d'un produit suivi")
    @PreAuthorize("hasAnyAuthority('PERM_catalog:write','PERM_stock:adjust')")
    @PutMapping("/products/{id}/watched")
    public CatalogDtos.ProductResponse watched(@PathVariable UUID id, @RequestBody CatalogDtos.WatchedRequest req) {
        return catalog.setWatched(id, req.watched());
    }

    @Operation(summary = "Modifier un article (la modification des prix exige le droit price:write)")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PutMapping("/products/{id}")
    public CatalogDtos.ProductResponse update(@PathVariable UUID id, @Valid @RequestBody CatalogDtos.ProductRequest req) {
        return catalog.update(id, req, CurrentUser.has("price:write"));
    }

    @Operation(summary = "Nouveau prix de vente d'un article (depuis la caisse) : historique des prix et journal d'audit")
    @PreAuthorize("hasAuthority('PERM_price:write')")
    @PutMapping("/products/{id}/price")
    public CatalogDtos.ProductResponse changeSalePrice(@PathVariable UUID id, @Valid @RequestBody CatalogDtos.SalePriceRequest req) {
        return catalog.changeSalePrice(id, req);
    }

    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PutMapping("/products/{id}/status")
    public CatalogDtos.ProductResponse status(@PathVariable UUID id, @Valid @RequestBody CatalogDtos.StatusRequest req) {
        return catalog.setStatus(id, req.status());
    }

    @Operation(summary = "Désactiver les fiches jamais utilisées (sans lot, réception, commande, vente ni comptage)",
            description = "dryRun=true (par défaut) compte seulement. Les fiches désactivées restent consultables.")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/products/deactivate-unused")
    public CatalogCleanupService.CleanupResult deactivateUnused(@RequestParam(defaultValue = "true") boolean dryRun) {
        return cleanup.deactivateUnused(dryRun);
    }

    @Operation(summary = "Fusionner des doublons dans cet article",
            description = "Lots, stock, mouvements, ventes, achats, inventaires et codes-barres des doublons sont "
                    + "rattachés à l'article conservé ; les doublons sont désactivés. Refusé pendant un inventaire.")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/products/{id}/merge")
    public ProductMergeService.MergeResponse merge(@PathVariable UUID id,
                                                   @Valid @RequestBody ProductMergeService.MergeRequest req) {
        return merges.merge(id, req);
    }

    @Operation(summary = "Photo de l'article (PNG, JPEG, WEBP, 4 Mo max)")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping(value = "/products/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CatalogDtos.ProductResponse image(@PathVariable UUID id, @RequestPart("file") MultipartFile file) {
        return catalog.setImage(id, file);
    }

    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/products/{id}/price-history")
    public List<CatalogDtos.PriceHistoryResponse> priceHistory(@PathVariable UUID id) {
        return catalog.priceHistory(id);
    }

    @Operation(summary = "Fiches incomplètes (complétude inférieure au seuil)")
    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/products/incomplete")
    public PageResponse<CatalogDtos.ProductResponse> incomplete(@RequestParam(defaultValue = "80") int threshold,
                                                                @RequestParam(defaultValue = "0") int page,
                                                                @RequestParam(defaultValue = "30") int size) {
        return catalog.incomplete(threshold, CatalogService.page(page, size));
    }

    // --------------------------------------------------------- préremplissage

    @Operation(summary = "Suggestions du catalogue de référence (par code-barres / CIP ou par nom)")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @GetMapping("/prefill/suggestions")
    public List<PrefillService.Suggestion> suggestions(@RequestParam(required = false) String code,
                                                       @RequestParam(required = false) String q) {
        return prefill.suggest(code, q);
    }

    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @GetMapping("/products/{id}/prefill/suggestions")
    public List<PrefillService.Suggestion> productSuggestions(@PathVariable UUID id) {
        return prefill.suggestForProduct(id);
    }

    @Operation(summary = "Préremplir l'article depuis une fiche de référence (champs choisis, sans écraser par défaut)")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/products/{id}/prefill")
    public CatalogDtos.ProductResponse applyPrefill(@PathVariable UUID id, @Valid @RequestBody PrefillService.ApplyRequest req) {
        return prefill.apply(id, req);
    }

    // ---------------------------------------------------- catégories / rayons

    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/categories")
    public List<CatalogDtos.CategoryResponse> categories() {
        return catalog.listCategories();
    }

    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public CatalogDtos.CategoryResponse createCategory(@Valid @RequestBody CatalogDtos.CategoryRequest req) {
        return catalog.saveCategory(null, req);
    }

    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PutMapping("/categories/{id}")
    public CatalogDtos.CategoryResponse updateCategory(@PathVariable UUID id, @Valid @RequestBody CatalogDtos.CategoryRequest req) {
        return catalog.saveCategory(id, req);
    }

    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/shelves")
    public List<CatalogDtos.ShelfResponse> shelves() {
        return catalog.listShelves();
    }

    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/shelves")
    @ResponseStatus(HttpStatus.CREATED)
    public CatalogDtos.ShelfResponse createShelf(@Valid @RequestBody CatalogDtos.ShelfRequest req) {
        return catalog.saveShelf(null, req);
    }

    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PutMapping("/shelves/{id}")
    public CatalogDtos.ShelfResponse updateShelf(@PathVariable UUID id, @Valid @RequestBody CatalogDtos.ShelfRequest req) {
        return catalog.saveShelf(id, req);
    }

    @Operation(summary = "Supprimer un rayon : ses produits repassent sans rayon (désactivé s'il est cité dans un inventaire)")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @org.springframework.web.bind.annotation.DeleteMapping("/shelves/{id}")
    public ShelfBoardService.DeleteResult deleteShelf(@PathVariable UUID id) {
        return shelfBoard.delete(id);
    }

    @Operation(summary = "Classement par rayon : produits actifs, leur rayon, leur catégorie et leur stock")
    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    @GetMapping("/shelves/board")
    public List<ShelfBoardService.BoardProduct> shelfBoard() {
        return shelfBoard.products();
    }

    @Operation(summary = "Ranger des produits dans un rayon (shelfId vide : sans rayon)")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/shelves/assign")
    public ShelfBoardService.AssignResult assignShelf(@Valid @RequestBody ShelfBoardService.AssignRequest req) {
        return shelfBoard.assign(req);
    }

    // --------------------------------------------------- listes de référence

    @Operation(summary = "Listes de référence (FORM, RETAIL_UNIT, ADJUSTMENT_REASON, RUBRIC, TEAM)")
    @GetMapping("/reference-values")
    public List<ReferenceValue> referenceValues(@RequestParam String listType) {
        return reference.values(listType);
    }

    @Operation(summary = "Fournisseurs locaux et liens vers leurs extranets")
    @GetMapping("/suppliers")
    @PreAuthorize("hasAnyAuthority('PERM_catalog:read','PERM_purchase:manage')")
    public List<ReferenceCatalogService.SupplierResponse> suppliers() {
        return reference.suppliers();
    }
}
