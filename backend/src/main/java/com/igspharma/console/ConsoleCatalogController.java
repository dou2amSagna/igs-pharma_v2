package com.igspharma.console;

import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.importexport.ImportJob;
import com.igspharma.importexport.ImportService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.reference.CatalogClassifyService;
import com.igspharma.reference.CatalogLoadService;
import com.igspharma.reference.ReferenceCatalogService;
import com.igspharma.reference.domain.GlobalCategory;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.ReferenceValue;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import java.util.UUID;

@Tag(name = "Console - Référentiel", description = "Catalogue de référence (codes-barres, CIP), catégories, fournisseurs, "
        + "listes, propositions des pharmacies, chargement initial et imports d'une pharmacie")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1")
@RequiredArgsConstructor
public class ConsoleCatalogController {

    private final ReferenceCatalogService reference;
    private final CatalogLoadService loader;
    private final CatalogClassifyService classifier;
    private final ImportService imports;
    private final TenantAdminService tenants;
    private final com.igspharma.reference.SupplierCodeSyncService supplierCodes;

    // ----------------------------------------------------- catalogue de référence

    @GetMapping("/reference/products")
    public PageResponse<ReferenceCatalogService.GlobalProductResponse> products(
            @RequestParam(required = false) String q, @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) GlobalProduct.Status status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "30") int size) {
        return reference.search(q, categoryId, status, PageRequest.of(page, Math.min(size, 200), Sort.by("designation")));
    }

    @GetMapping("/reference/products/{id}")
    public ReferenceCatalogService.GlobalProductResponse product(@PathVariable UUID id) {
        return reference.get(id);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/reference/products")
    @ResponseStatus(HttpStatus.CREATED)
    public ReferenceCatalogService.GlobalProductResponse createProduct(
            @Valid @RequestBody ReferenceCatalogService.GlobalProductRequest req) {
        return reference.save(null, req);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/reference/products/{id}")
    public ReferenceCatalogService.GlobalProductResponse updateProduct(
            @PathVariable UUID id, @Valid @RequestBody ReferenceCatalogService.GlobalProductRequest req) {
        return reference.save(id, req);
    }

    @Operation(summary = "Importer le catalogue de référence (CSV / Excel) ; dryRun=true par défaut")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping(value = "/reference/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ImportService.JobResponse importReference(@RequestPart("file") MultipartFile file,
                                                     @RequestParam(defaultValue = "true") boolean dryRun) {
        return imports.start(ImportJob.Type.GLOBAL_PRODUCTS, file, dryRun);
    }

    @GetMapping("/reference/imports/{jobId}")
    public ImportService.JobResponse referenceImport(@PathVariable UUID jobId) {
        return TenantContext.asPlatform(() -> imports.get(jobId));
    }

    // -------------------------------------------------- catégories / fournisseurs

    @GetMapping("/reference/categories")
    public List<GlobalCategory> categories() {
        return reference.categories();
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/reference/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public GlobalCategory createCategory(@Valid @RequestBody ReferenceCatalogService.CategoryRequest req) {
        return reference.saveCategory(null, req);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/reference/categories/{id}")
    public GlobalCategory updateCategory(@PathVariable UUID id, @Valid @RequestBody ReferenceCatalogService.CategoryRequest req) {
        return reference.saveCategory(id, req);
    }

    @GetMapping("/reference/suppliers")
    public List<ReferenceCatalogService.SupplierResponse> suppliers() {
        return reference.suppliers();
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/reference/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    public ReferenceCatalogService.SupplierResponse createSupplier(@Valid @RequestBody ReferenceCatalogService.SupplierRequest req) {
        return reference.saveSupplier(null, req);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/reference/suppliers/{id}")
    public ReferenceCatalogService.SupplierResponse updateSupplier(@PathVariable UUID id,
                                                                   @Valid @RequestBody ReferenceCatalogService.SupplierRequest req) {
        return reference.saveSupplier(id, req);
    }

    @Operation(summary = "Codes article des grossistes (« CIP fournisseur ») connus du référentiel, par grossiste")
    @GetMapping("/reference/supplier-codes")
    public List<com.igspharma.reference.SupplierCodeSyncService.SupplierStat> supplierCodeStats() {
        return TenantContext.asPlatform(supplierCodes::stats);
    }

    @Operation(summary = "Synchroniser les codes fournisseurs : récolte des codes appris par les pharmacies et pré-remplissage "
            + "de toutes les pharmacies (un code déjà saisi n'est jamais remplacé)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/reference/supplier-codes/sync")
    public com.igspharma.reference.SupplierCodeSyncService.SyncResult syncSupplierCodes(
            @RequestParam(defaultValue = "true") boolean harvest, @RequestParam(defaultValue = "true") boolean prefill) {
        return TenantContext.asPlatform(() -> supplierCodes.sync(harvest, prefill));
    }

    @Operation(summary = "Listes de référence (formes, unités de détail, motifs, rubriques, équipes…)")
    @GetMapping("/reference/values")
    public List<ReferenceValue> values(@RequestParam(required = false) String listType) {
        return reference.values(listType);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/reference/values")
    @ResponseStatus(HttpStatus.CREATED)
    public ReferenceValue createValue(@Valid @RequestBody ReferenceCatalogService.ReferenceValueRequest req) {
        return reference.saveValue(null, req);
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping("/reference/values/{id}")
    public ReferenceValue updateValue(@PathVariable UUID id, @Valid @RequestBody ReferenceCatalogService.ReferenceValueRequest req) {
        return reference.saveValue(id, req);
    }

    // ---------------------------------------------------------- propositions

    @Operation(summary = "Articles proposés par les pharmacies (absents du référentiel)")
    @GetMapping("/reference/contributions")
    public PageResponse<ReferenceCatalogService.ContributionResponse> contributions(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "30") int size) {
        return TenantContext.asPlatform(() -> reference.pendingContributions(PageRequest.of(page, Math.min(size, 100))));
    }

    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/reference/contributions/{id}/review")
    public ReferenceCatalogService.ContributionResponse review(@PathVariable UUID id,
                                                               @Valid @RequestBody ReferenceCatalogService.ReviewRequest req) {
        return TenantContext.asPlatform(() -> reference.review(id, req));
    }

    // ------------------------------------------- chargement initial d'une pharmacie

    @Operation(summary = "Charger les catégories et le catalogue de référence dans une pharmacie")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/tenants/{tenantId}/catalog/load")
    public CatalogLoadService.LoadResult load(@PathVariable UUID tenantId, @RequestBody CatalogLoadService.LoadRequest req) {
        Tenant t = tenants.load(tenantId);
        return TenantContext.asTenant(t.getId(), t.getCode(), () -> loader.load(req));
    }

    @Operation(summary = "Classer le catalogue d'une pharmacie selon le référentiel (catégories R1 à R22, rubrique, famille, rayons)",
            description = "Pour une pharmacie reprise d'un autre logiciel. Par défaut, contrôle à blanc : rien n'est enregistré, le "
                    + "rapport donne pour chaque article le rayon proposé et la façon dont il a été trouvé (fiche liée, code, nom "
                    + "identique ou approché, forme lue dans le nom…). apply=true enregistre. Seuls les champs vides sont remplis : "
                    + "le classement déjà saisi, le stock, les prix et les ventes ne changent pas. shelves=true crée aussi les "
                    + "rayons R1 à R22 et y range les articles qui n'ont pas de rayon.")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/tenants/{tenantId}/catalog/classify")
    public CatalogClassifyService.Report classify(@PathVariable UUID tenantId,
                                                  @RequestParam(defaultValue = "false") boolean apply,
                                                  @RequestParam(defaultValue = "false") boolean shelves) {
        Tenant t = tenants.load(tenantId);
        return TenantContext.asTenant(t.getId(), t.getCode(),
                () -> classifier.classify(new CatalogClassifyService.Options(apply, shelves)));
    }

    @Operation(summary = "Importer pour une pharmacie : catalogue (PRODUCTS), inventaire (OPENING_STOCK), CATEGORIES")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping(value = "/tenants/{tenantId}/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ImportService.JobResponse importForTenant(@PathVariable UUID tenantId, @RequestParam ImportJob.Type type,
                                                     @RequestPart("file") MultipartFile file,
                                                     @RequestParam(defaultValue = "true") boolean dryRun) {
        if (type == ImportJob.Type.GLOBAL_PRODUCTS) {
            throw new com.igspharma.common.api.ApiException(com.igspharma.common.api.ErrorCode.VALIDATION_FAILED,
                    "Utiliser /reference/imports pour le référentiel global");
        }
        Tenant t = tenants.load(tenantId);
        return TenantContext.asTenant(t.getId(), t.getCode(), () -> imports.start(type, file, dryRun));
    }

    @GetMapping("/tenants/{tenantId}/imports/{jobId}")
    public ImportService.JobResponse tenantImport(@PathVariable UUID tenantId, @PathVariable UUID jobId) {
        Tenant t = tenants.load(tenantId);
        return TenantContext.asTenant(t.getId(), t.getCode(), () -> imports.get(jobId));
    }
}
