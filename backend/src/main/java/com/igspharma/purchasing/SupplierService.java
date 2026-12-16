package com.igspharma.purchasing;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.purchasing.PurchasingDtos.ProfileResponse;
import com.igspharma.purchasing.PurchasingDtos.SupplierRequest;
import com.igspharma.purchasing.PurchasingDtos.SupplierResponse;
import com.igspharma.purchasing.domain.DeliveryLineRepository;
import com.igspharma.purchasing.domain.ExchangeConfig;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierExchangeProfile;
import com.igspharma.purchasing.domain.SupplierExchangeProfileRepository;
import com.igspharma.purchasing.domain.SupplierRepository;
import com.igspharma.reference.domain.GlobalSupplier;
import com.igspharma.reference.domain.GlobalSupplierRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Fournisseurs de la pharmacie et profils d'échange (format des BC et des BL), versionnés dans la console :
 * un fournisseur qui change de format reçoit une nouvelle version, sans modification du code.
 */
@Service
@RequiredArgsConstructor
public class SupplierService {

    private final SupplierRepository suppliers;
    private final GlobalSupplierRepository globalSuppliers;
    private final SupplierExchangeProfileRepository profiles;
    private final DeliveryLineRepository deliveryLines;
    private final AuditService audit;

    // ------------------------------------------------------------ pharmacie

    @Transactional(readOnly = true)
    public List<SupplierResponse> list() {
        return suppliers.findAllByOrderByName().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public SupplierResponse get(UUID id) {
        return toResponse(load(id));
    }

    @Transactional
    public SupplierResponse save(UUID id, SupplierRequest req) {
        Supplier s = id == null ? new Supplier() : load(id);
        suppliers.findByCodeIgnoreCase(req.code().trim()).filter(o -> !o.getId().equals(s.getId())).ifPresent(o -> {
            throw new ApiException(ErrorCode.CONFLICT, "Code fournisseur déjà utilisé");
        });
        GlobalSupplier ref = req.globalSupplierId() == null ? null : globalSuppliers.findById(req.globalSupplierId())
                .orElseThrow(() -> ApiException.notFound("Fournisseur du référentiel"));
        s.setCode(req.code().trim().toUpperCase());
        s.setName(req.name().trim());
        s.setGlobalSupplierId(req.globalSupplierId());
        s.setCustomerAccount(req.customerAccount());
        // grossiste du référentiel sans lien saisi : son extranet est repris
        s.setExtranetUrl(req.extranetUrl() != null && !req.extranetUrl().isBlank() ? req.extranetUrl().trim()
                : ref != null ? ref.getExtranetUrl() : null);
        if (req.orderFormat() != null) {
            s.setOrderFormat(req.orderFormat());
        }
        s.setPhone(req.phone());
        s.setEmail(req.email());
        s.setAddress(req.address());
        if (req.leadTimeDays() != null) {
            s.setLeadTimeDays(req.leadTimeDays());
        }
        if (req.paymentTermsDays() != null) {
            s.setPaymentTermsDays(req.paymentTermsDays());
        }
        if (req.minOrderAmount() != null) {
            s.setMinOrderAmount(req.minOrderAmount());
        }
        if (req.active() != null) {
            s.setActive(req.active());
        }
        s.setNotes(req.notes());
        suppliers.save(s);
        audit.record(id == null ? "SUPPLIER_CREATED" : "SUPPLIER_UPDATED", "Supplier", s.getId(),
                Map.of("code", s.getCode(), "name", s.getName()));
        return toResponse(s);
    }

    /** Ajoute à la pharmacie les fournisseurs actifs du référentiel qu'elle n'a pas encore (création, mise à niveau). */
    @Transactional
    public int ensureFromReference() {
        int added = 0;
        for (GlobalSupplier g : globalSuppliers.findAll()) {
            if (!g.isActive() || suppliers.existsByGlobalSupplierId(g.getId())
                    || suppliers.findByCodeIgnoreCase(g.getCode()).isPresent()) {
                continue;
            }
            Supplier s = new Supplier();
            s.setGlobalSupplierId(g.getId());
            s.setCode(g.getCode());
            s.setName(g.getName());
            s.setExtranetUrl(g.getExtranetUrl());
            s.setPhone(g.getPhone());
            s.setEmail(g.getEmail());
            suppliers.save(s);
            added++;
        }
        return added;
    }

    /** Comparaison des prix d'achat d'un article chez les différents fournisseurs (à partir des BL validés). */
    @Transactional(readOnly = true)
    public List<PurchasingDtos.SupplierPrice> prices(UUID productId) {
        Map<UUID, Supplier> byId = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Function.identity()));
        return deliveryLines.pricesByProduct(productId).stream().map(r -> {
            UUID sid = (UUID) r[0];
            return new PurchasingDtos.SupplierPrice(sid, Optional.ofNullable(byId.get(sid)).map(Supplier::getName).orElse(""),
                    ((Number) r[1]).longValue(), ((Number) r[2]).longValue(), ((Date) r[3]).toLocalDate(),
                    ((Number) r[4]).longValue());
        }).sorted(Comparator.comparingLong(PurchasingDtos.SupplierPrice::minPrice)).toList();
    }

    public Supplier load(UUID id) {
        return suppliers.findById(id).orElseThrow(() -> ApiException.notFound("Fournisseur"));
    }

    /** Profil d'échange actif du fournisseur (via le référentiel). */
    public Optional<SupplierExchangeProfile> activeProfile(Supplier s) {
        return s.getGlobalSupplierId() == null ? Optional.empty()
                : profiles.findFirstBySupplierIdAndActiveTrueOrderByVersionDesc(s.getGlobalSupplierId());
    }

    /** Dernière version active du profil de chaque fournisseur du référentiel (reconnaissance d'un BL déposé). */
    public List<SupplierExchangeProfile> activeProfiles() {
        Map<UUID, SupplierExchangeProfile> latest = new java.util.LinkedHashMap<>();
        profiles.findAll().stream().filter(SupplierExchangeProfile::isActive)
                .forEach(p -> latest.merge(p.getSupplierId(), p, (a, b) -> a.getVersion() >= b.getVersion() ? a : b));
        return List.copyOf(latest.values());
    }

    /** Nom d'un fournisseur du référentiel. */
    public String globalSupplierName(UUID globalSupplierId) {
        return globalSuppliers.findById(globalSupplierId).map(GlobalSupplier::getName).orElse("");
    }

    public SupplierExchangeProfile requireProfile(Supplier s) {
        return activeProfile(s).orElseThrow(() -> new ApiException(ErrorCode.EXCHANGE_PROFILE_MISSING,
                "Aucun profil d'échange actif pour " + s.getName()));
    }

    SupplierResponse toResponse(Supplier s) {
        return new SupplierResponse(s.getId(), s.getCode(), s.getName(), s.getGlobalSupplierId(), s.getCustomerAccount(),
                s.getExtranetUrl(), s.getPhone(), s.getEmail(), s.getAddress(), s.getLeadTimeDays(),
                s.getPaymentTermsDays(), s.getMinOrderAmount(), s.isActive(), s.getNotes(),
                activeProfile(s).map(SupplierExchangeProfile::getVersion).orElse(null), s.getOrderFormat());
    }

    // -------------------------------------------------------------- console

    @Transactional(readOnly = true)
    public List<ProfileResponse> profiles(UUID globalSupplierId) {
        return profiles.findBySupplierIdOrderByVersionDesc(globalSupplierId).stream().map(SupplierService::toProfile).toList();
    }

    /** Publie une nouvelle version du format d'un fournisseur ; les versions précédentes restent consultables. */
    @Transactional
    public ProfileResponse publishProfile(UUID globalSupplierId, ExchangeConfig config, String notes) {
        globalSuppliers.findById(globalSupplierId).orElseThrow(() -> ApiException.notFound("Fournisseur du référentiel"));
        ExchangeFormats.validate(config);
        int version = profiles.findBySupplierIdOrderByVersionDesc(globalSupplierId).stream()
                .mapToInt(SupplierExchangeProfile::getVersion).max().orElse(0) + 1;
        SupplierExchangeProfile p = new SupplierExchangeProfile();
        p.setSupplierId(globalSupplierId);
        p.setVersion(version);
        p.setConfig(config);
        p.setNotes(notes);
        p.setPublishedBy(TenantContext.actorName());
        profiles.save(p);
        audit.record(null, "EXCHANGE_PROFILE_PUBLISHED", "GlobalSupplier", globalSupplierId, Map.of("version", version));
        return toProfile(p);
    }

    @Transactional
    public ProfileResponse setProfileActive(UUID profileId, boolean active) {
        SupplierExchangeProfile p = profiles.findById(profileId).orElseThrow(() -> ApiException.notFound("Profil d'échange"));
        p.setActive(active);
        profiles.save(p);
        audit.record(null, active ? "EXCHANGE_PROFILE_ACTIVATED" : "EXCHANGE_PROFILE_DEACTIVATED", "GlobalSupplier",
                p.getSupplierId(), Map.of("version", p.getVersion()));
        return toProfile(p);
    }

    static ProfileResponse toProfile(SupplierExchangeProfile p) {
        return new ProfileResponse(p.getId(), p.getSupplierId(), p.getVersion(), p.isActive(), p.getConfig(), p.getNotes(),
                p.getPublishedAt(), p.getPublishedBy());
    }
}
