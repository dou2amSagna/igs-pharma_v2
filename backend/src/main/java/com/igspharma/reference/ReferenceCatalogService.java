package com.igspharma.reference;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.reference.domain.CatalogContribution;
import com.igspharma.reference.domain.CatalogContributionRepository;
import com.igspharma.reference.domain.GlobalCategory;
import com.igspharma.reference.domain.GlobalCategoryRepository;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductCode;
import com.igspharma.reference.domain.GlobalProductRepository;
import com.igspharma.reference.domain.GlobalSupplier;
import com.igspharma.reference.domain.GlobalSupplierRepository;
import com.igspharma.reference.domain.ReferenceValue;
import com.igspharma.reference.domain.ReferenceValueRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Référentiel global géré par l'équipe backoffice : catalogue, catégories, fournisseurs, listes. */
@Service
@RequiredArgsConstructor
public class ReferenceCatalogService {

    public record CodeDto(@NotNull CodeType codeType, @NotBlank String code, UUID supplierId) {
    }

    public record GlobalProductRequest(@NotBlank @Size(max = 250) String designation, String dci, String dosage,
                                       String form, String packaging, @Min(1) Integer unitsPerBox,
                                       String retailUnitLabel, String laboratory, DrugSchedule drugSchedule,
                                       String rubric, String therapeuticClass, UUID categoryId,
                                       @Min(0) Long publicPriceBox, @Min(0) Long publicPriceRetail,
                                       Boolean vatApplicable, Boolean socialList, Boolean rxRequired,
                                       GlobalProduct.Status status, List<@Valid CodeDto> codes,
                                       @Min(0) Long purchasePriceBox,
                                       @Size(max = 30) String productFamily) {
    }

    public record GlobalProductResponse(UUID id, String designation, String dci, String dosage, String form,
                                        String packaging, int unitsPerBox, String retailUnitLabel, String laboratory,
                                        DrugSchedule drugSchedule, String rubric, String therapeuticClass,
                                        UUID categoryId, Long publicPriceBox, Long publicPriceRetail,
                                        boolean vatApplicable, boolean socialList, boolean rxRequired,
                                        GlobalProduct.Status status, List<CodeDto> codes, Instant updatedAt,
                                        Long purchasePriceBox, String productFamily) {
        public static GlobalProductResponse of(GlobalProduct g) {
            return new GlobalProductResponse(g.getId(), g.getDesignation(), g.getDci(), g.getDosage(), g.getForm(),
                    g.getPackaging(), g.getUnitsPerBox(), g.getRetailUnitLabel(), g.getLaboratory(), g.getDrugSchedule(),
                    g.getRubric(), g.getTherapeuticClass(), g.getCategoryId(), g.getPublicPriceBox(),
                    g.getPublicPriceRetail(), g.isVatApplicable(), g.isSocialList(), g.isRxRequired(), g.getStatus(),
                    g.getCodes().stream().map(c -> new CodeDto(c.getCodeType(), c.getCode(), c.getSupplierId())).toList(),
                    g.getUpdatedAt(), g.getPurchasePriceBox(), g.getProductFamily());
        }
    }

    public record CategoryRequest(@NotBlank @Size(max = 40) String code, @NotBlank String name, UUID parentId,
                                  String icon, Integer sortOrder, Boolean active) {
    }

    public record SupplierRequest(@NotBlank @Size(max = 30) String code, @NotBlank String name, String extranetUrl,
                                  String phone, String email, Boolean active) {
    }

    public record SupplierResponse(UUID id, String code, String name, String extranetUrl, String phone, String email,
                                   boolean active) {
        public static SupplierResponse of(GlobalSupplier s) {
            return new SupplierResponse(s.getId(), s.getCode(), s.getName(), s.getExtranetUrl(), s.getPhone(),
                    s.getEmail(), s.isActive());
        }
    }

    public record ReferenceValueRequest(@NotBlank String listType, @NotBlank String code, @NotBlank String label,
                                        Integer sortOrder, Boolean active) {
    }

    public record ContributionResponse(UUID id, UUID tenantId, UUID productId, Map<String, Object> payload,
                                       CatalogContribution.Status status, UUID globalProductId, Instant createdAt) {
        static ContributionResponse of(CatalogContribution c) {
            return new ContributionResponse(c.getId(), c.getTenantId(), c.getProductId(), c.getPayload(), c.getStatus(),
                    c.getGlobalProductId(), c.getCreatedAt());
        }
    }

    public record ReviewRequest(@NotNull Boolean approve, @Valid GlobalProductRequest product,
                                @Size(max = 500) String comment) {
    }

    private final GlobalProductRepository products;
    private final GlobalCategoryRepository categories;
    private final GlobalSupplierRepository suppliers;
    private final ReferenceValueRepository values;
    private final CatalogContributionRepository contributions;
    private final AuditService audit;
    private final ProductFamilies families;

    // ----------------------------------------------------------------- produits

    @Transactional(readOnly = true)
    public PageResponse<GlobalProductResponse> search(String q, UUID categoryId, GlobalProduct.Status status,
                                                      Pageable pageable) {
        return PageResponse.of(products.search(q == null || q.isBlank() ? null : q.trim(), categoryId, status, pageable),
                GlobalProductResponse::of);
    }

    @Transactional(readOnly = true)
    public GlobalProductResponse get(UUID id) {
        return GlobalProductResponse.of(load(id));
    }

    @Transactional
    public GlobalProductResponse save(UUID id, GlobalProductRequest req) {
        GlobalProduct g = id == null ? new GlobalProduct() : load(id);
        apply(g, req);
        products.save(g);
        audit.record(null, id == null ? "GLOBAL_PRODUCT_CREATED" : "GLOBAL_PRODUCT_UPDATED", "GlobalProduct", g.getId(),
                Map.of("designation", g.getDesignation()));
        return GlobalProductResponse.of(g);
    }

    /** Même code : type et valeur, et même fournisseur pour un code fournisseur (un CIP peut être commun à deux grossistes). */
    static boolean sameCode(GlobalProductCode c, CodeDto d) {
        return c.getCodeType() == d.codeType() && c.getCode().equals(d.code().trim())
                && (c.getCodeType() != CodeType.SUPPLIER || java.util.Objects.equals(c.getSupplierId(), d.supplierId()));
    }

    public void apply(GlobalProduct g, GlobalProductRequest r) {
        g.setDesignation(r.designation().trim());
        g.setDci(r.dci());
        g.setDosage(r.dosage());
        g.setForm(r.form());
        g.setPackaging(r.packaging());
        g.setUnitsPerBox(r.unitsPerBox() == null ? 1 : r.unitsPerBox());
        g.setRetailUnitLabel(r.retailUnitLabel());
        g.setLaboratory(r.laboratory());
        g.setDrugSchedule(r.drugSchedule() == null ? DrugSchedule.NONE : r.drugSchedule());
        g.setRubric(r.rubric());
        g.setTherapeuticClass(r.therapeuticClass());
        if (r.categoryId() != null && !categories.existsById(r.categoryId())) {
            throw ApiException.notFound("Catégorie");
        }
        g.setCategoryId(r.categoryId());
        g.setPublicPriceBox(r.publicPriceBox());
        g.setPublicPriceRetail(r.publicPriceRetail());
        g.setPurchasePriceBox(r.purchasePriceBox());
        g.setProductFamily(families.normalize(r.productFamily()));
        g.setVatApplicable(Boolean.TRUE.equals(r.vatApplicable()));
        g.setSocialList(Boolean.TRUE.equals(r.socialList()));
        g.setRxRequired(Boolean.TRUE.equals(r.rxRequired()));
        g.setStatus(r.status() == null ? GlobalProduct.Status.ACTIVE : r.status());
        if (r.codes() != null) {
            g.getCodes().removeIf(c -> r.codes().stream().noneMatch(d -> sameCode(c, d)));
            for (CodeDto d : r.codes()) {
                boolean present = g.getCodes().stream().anyMatch(c -> sameCode(c, d));
                if (!present) {
                    products.findByCode(d.code().trim()).stream().filter(o -> !o.getId().equals(g.getId()))
                            .filter(o -> o.getCodes().stream().anyMatch(c -> sameCode(c, d)))
                            .findFirst().ifPresent(o -> {
                                throw new ApiException(ErrorCode.BARCODE_TAKEN,
                                        "Code " + d.code() + " déjà présent sur « " + o.getDesignation() + " »");
                            });
                    g.addCode(GlobalProductCode.of(d.codeType(), d.code(), d.supplierId()));
                }
            }
        }
    }

    public GlobalProduct load(UUID id) {
        return products.findById(id).orElseThrow(() -> ApiException.notFound("Fiche de référence"));
    }

    // --------------------------------------------------------------- catégories

    @Transactional(readOnly = true)
    public List<GlobalCategory> categories() {
        return categories.findAllByOrderBySortOrder();
    }

    @Transactional
    public GlobalCategory saveCategory(UUID id, CategoryRequest req) {
        GlobalCategory c = id == null ? new GlobalCategory()
                : categories.findById(id).orElseThrow(() -> ApiException.notFound("Catégorie"));
        categories.findByCodeIgnoreCase(req.code()).filter(o -> !o.getId().equals(c.getId())).ifPresent(o -> {
            throw new ApiException(ErrorCode.CONFLICT, "Code de catégorie déjà utilisé");
        });
        c.setCode(req.code().trim().toUpperCase());
        c.setName(req.name().trim());
        c.setParentId(req.parentId());
        c.setIcon(req.icon());
        c.setSortOrder(req.sortOrder() == null ? 0 : req.sortOrder());
        c.setActive(req.active() == null || req.active());
        categories.save(c);
        audit.record(null, "GLOBAL_CATEGORY_SAVED", "GlobalCategory", c.getId(), Map.of("code", c.getCode()));
        return c;
    }

    // -------------------------------------------------------------- fournisseurs

    @Transactional(readOnly = true)
    public List<SupplierResponse> suppliers() {
        return suppliers.findAllByOrderByName().stream().map(SupplierResponse::of).toList();
    }

    @Transactional
    public SupplierResponse saveSupplier(UUID id, SupplierRequest req) {
        GlobalSupplier s = id == null ? new GlobalSupplier()
                : suppliers.findById(id).orElseThrow(() -> ApiException.notFound("Fournisseur"));
        suppliers.findByCodeIgnoreCase(req.code()).filter(o -> !o.getId().equals(s.getId())).ifPresent(o -> {
            throw new ApiException(ErrorCode.CONFLICT, "Code fournisseur déjà utilisé");
        });
        s.setCode(req.code().trim().toUpperCase());
        s.setName(req.name().trim());
        s.setExtranetUrl(req.extranetUrl());
        s.setPhone(req.phone());
        s.setEmail(req.email());
        s.setActive(req.active() == null || req.active());
        suppliers.save(s);
        audit.record(null, "GLOBAL_SUPPLIER_SAVED", "GlobalSupplier", s.getId(), Map.of("code", s.getCode()));
        return SupplierResponse.of(s);
    }

    // ------------------------------------------------------------------ listes

    @Transactional(readOnly = true)
    public List<ReferenceValue> values(String listType) {
        return listType == null ? values.findAllByOrderByListTypeAscSortOrderAsc()
                : values.findByListTypeAndActiveTrueOrderBySortOrder(listType);
    }

    @Transactional
    public ReferenceValue saveValue(UUID id, ReferenceValueRequest req) {
        ReferenceValue v = id == null ? new ReferenceValue()
                : values.findById(id).orElseThrow(() -> ApiException.notFound("Valeur"));
        v.setListType(req.listType().trim().toUpperCase());
        v.setCode(req.code().trim().toUpperCase());
        v.setLabel(req.label().trim());
        v.setSortOrder(req.sortOrder() == null ? 0 : req.sortOrder());
        v.setActive(req.active() == null || req.active());
        values.save(v);
        audit.record(null, "REFERENCE_VALUE_SAVED", "ReferenceValue", v.getId(), Map.of("list", v.getListType(),
                "code", v.getCode()));
        return v;
    }

    // ----------------------------------------------------------- contributions

    /**
     * File des propositions des pharmacies. À appeler dans {@link TenantContext#asPlatform}
     * (lecture toutes pharmacies).
     */
    @Transactional(readOnly = true)
    public PageResponse<ContributionResponse> pendingContributions(Pageable pageable) {
        return PageResponse.of(
                contributions.findByStatusOrderByCreatedAtDesc(CatalogContribution.Status.PENDING, pageable),
                ContributionResponse::of);
    }

    /**
     * Validation : crée la fiche de référence si la proposition est approuvée. À appeler dans
     * {@link TenantContext#asPlatform}.
     */
    @Transactional
    public ContributionResponse review(UUID contributionId, ReviewRequest req) {
        CatalogContribution c = contributions.findById(contributionId)
                .orElseThrow(() -> ApiException.notFound("Proposition"));
        if (c.getStatus() != CatalogContribution.Status.PENDING) {
            throw new ApiException(ErrorCode.CONFLICT, "Proposition déjà traitée");
        }
        if (Boolean.TRUE.equals(req.approve())) {
            if (req.product() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Fiche de référence attendue");
            }
            GlobalProduct g = new GlobalProduct();
            apply(g, req.product());
            products.save(g);
            c.setGlobalProductId(g.getId());
            c.setStatus(CatalogContribution.Status.APPROVED);
        } else {
            c.setStatus(CatalogContribution.Status.REJECTED);
        }
        c.setReviewComment(req.comment());
        c.setReviewedBy(TenantContext.actorName());
        c.setReviewedAt(Instant.now());
        contributions.save(c);
        audit.record(c.getTenantId(), "CATALOG_CONTRIBUTION_REVIEWED", "CatalogContribution", c.getId(),
                Map.of("status", c.getStatus().name()));
        return ContributionResponse.of(c);
    }
}
