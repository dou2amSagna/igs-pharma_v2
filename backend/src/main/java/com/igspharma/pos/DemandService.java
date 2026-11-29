package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.pos.domain.DemandItem;
import com.igspharma.pos.domain.DemandItemRepository;
import com.igspharma.pos.domain.PosEnums.DemandOrigin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Articles demandés mais indisponibles (suivi de la demande non satisfaite, aide à la commande). */
@Service
@RequiredArgsConstructor
public class DemandService {

    public record DemandRequest(UUID productId, @Size(max = 250) String label, @NotNull DemandOrigin origin,
                                @Positive Integer quantity, @Size(max = 40) String customerPhone) {
    }

    public record DemandResponse(UUID id, UUID productId, String label, DemandOrigin origin, int quantity,
                                 String customerPhone, String createdBy, Instant createdAt, Instant fulfilledAt) {
        static DemandResponse of(DemandItem d) {
            return new DemandResponse(d.getId(), d.getProductId(), d.getLabel(), d.getOrigin(), d.getQuantity(),
                    d.getCustomerPhone(), d.getCreatedBy(), d.getCreatedAt(), d.getFulfilledAt());
        }
    }

    private final DemandItemRepository demands;
    private final ProductRepository products;
    private final AuditService audit;

    @Transactional
    public DemandResponse create(DemandRequest req) {
        DemandItem d = new DemandItem();
        d.setId(UUID.randomUUID());
        if (req.productId() != null) {
            d.setProductId(req.productId());
            d.setLabel(products.findById(req.productId()).orElseThrow(() -> ApiException.notFound("Article")).getName());
        } else {
            if (req.label() == null || req.label().isBlank()) {
                throw new ApiException(com.igspharma.common.api.ErrorCode.VALIDATION_FAILED, "Article ou libellé requis");
            }
            d.setLabel(req.label().trim());
        }
        d.setOrigin(req.origin());
        d.setQuantity(req.quantity() == null ? 1 : req.quantity());
        d.setCustomerPhone(req.customerPhone());
        d.setCreatedBy(TenantContext.actorName());
        demands.save(d);
        audit.record("DEMAND_RECORDED", "DemandItem", d.getId(), Map.of("label", d.getLabel(), "origin", d.getOrigin().name()));
        return DemandResponse.of(d);
    }

    @Transactional(readOnly = true)
    public PageResponse<DemandResponse> list(Pageable pageable) {
        return PageResponse.of(demands.findAllByOrderByCreatedAtDesc(pageable), DemandResponse::of);
    }

    @Transactional
    public DemandResponse fulfill(UUID id) {
        DemandItem d = demands.findById(id).orElseThrow(() -> ApiException.notFound("Demande"));
        d.setFulfilledAt(Instant.now());
        demands.save(d);
        return DemandResponse.of(d);
    }
}
