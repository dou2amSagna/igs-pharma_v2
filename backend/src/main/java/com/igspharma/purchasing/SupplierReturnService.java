package com.igspharma.purchasing;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.purchasing.PurchasingDtos.ReturnCandidate;
import com.igspharma.purchasing.PurchasingDtos.ReturnLineRequest;
import com.igspharma.purchasing.PurchasingDtos.ReturnRequest;
import com.igspharma.purchasing.PurchasingDtos.ReturnResponse;
import com.igspharma.purchasing.domain.PurchasingEnums.ReturnStatus;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierRepository;
import com.igspharma.purchasing.domain.SupplierReturn;
import com.igspharma.purchasing.domain.SupplierReturnLine;
import com.igspharma.purchasing.domain.SupplierReturnLineRepository;
import com.igspharma.purchasing.domain.SupplierReturnRepository;
import com.igspharma.reference.domain.ReferenceValueRepository;
import com.igspharma.stock.StockService;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Retours fournisseurs (périmés, casse, erreur de livraison, rappel de lot) : brouillon, expédition (sortie
 * du stock du lot concerné), puis avoir du fournisseur (référence et montant crédité).
 */
@Service
@RequiredArgsConstructor
public class SupplierReturnService {

    private final SupplierReturnRepository returns;
    private final SupplierReturnLineRepository returnLines;
    private final SupplierRepository suppliers;
    private final BatchRepository batches;
    private final ProductRepository products;
    private final ReferenceValueRepository referenceValues;
    private final SupplierService supplierService;
    private final StockService stock;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    /** Lots périmés ou à péremption proche encore en stock (candidats au retour). */
    @Transactional(readOnly = true)
    public List<ReturnCandidate> candidates(int withinDays) {
        LocalDate limit = LocalDate.now().plusDays(withinDays);
        Map<UUID, Product> prods = products.findAll().stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        return batches.findAllWithStock().stream()
                .filter(b -> b.getExpiryDate() != null && !b.getExpiryDate().isAfter(limit))
                .sorted(Comparator.comparing(Batch::getExpiryDate))
                .map(b -> {
                    Product p = prods.get(b.getProductId());
                    return new ReturnCandidate(b.getId(), b.getProductId(), p == null ? "" : p.getName(), b.getLotNumber(),
                            b.getExpiryDate(), b.getSealedBoxes(), b.getLooseUnits(), b.getSupplierName(),
                            b.getPurchasePriceBox());
                }).toList();
    }

    @Transactional
    public ReturnResponse create(ReturnRequest req) {
        Supplier s = supplierService.load(req.supplierId());
        if (!referenceValues.existsByListTypeAndCode("SUPPLIER_RETURN_REASON", req.reason())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif de retour inconnu : " + req.reason());
        }
        SupplierReturn r = new SupplierReturn();
        r.setNumber(numbers.next(DocumentNumberService.DocType.RF));
        r.setSupplierId(s.getId());
        r.setDeliveryId(req.deliveryId());
        r.setReason(req.reason());
        r.setNotes(req.notes());
        returns.save(r);
        long total = 0;
        for (ReturnLineRequest lr : req.lines()) {
            if (lr.boxes() == 0 && lr.units() == 0) {
                continue;
            }
            Batch b = batches.findById(lr.batchId()).orElseThrow(() -> ApiException.notFound("Lot"));
            Product p = products.findById(b.getProductId()).orElseThrow();
            if (lr.boxes() > b.getSealedBoxes() || lr.units() > b.getLooseUnits()) {
                throw new ApiException(ErrorCode.STOCK_INSUFFICIENT, "Quantité supérieure au stock du lot "
                        + b.getLotNumber() + " (" + p.getName() + ")");
            }
            SupplierReturnLine l = new SupplierReturnLine();
            l.setId(UUID.randomUUID());
            l.setReturnId(r.getId());
            l.setProductId(p.getId());
            l.setBatchId(b.getId());
            l.setLabel(p.getName());
            l.setLotNumber(b.getLotNumber());
            l.setExpiryDate(b.getExpiryDate());
            l.setBoxes(lr.boxes());
            l.setUnits(lr.units());
            l.setUnitCost(b.getPurchasePriceBox());
            l.setAmount(lr.boxes() * b.getPurchasePriceBox()
                    + Math.round((double) lr.units() * b.getPurchasePriceBox() / p.effectiveUnitsPerBox()));
            returnLines.save(l);
            total += l.getAmount();
        }
        if (total == 0 && returnLines.findByReturnId(r.getId()).isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune quantité à retourner");
        }
        r.setTotal(total);
        returns.save(r);
        audit.record("SUPPLIER_RETURN_CREATED", "SupplierReturn", r.getId(), Map.of("number", r.getNumber(),
                "supplier", s.getName(), "total", total, "reason", r.getReason()));
        return get(r.getId());
    }

    /** Expédition : les quantités sortent du stock, lot par lot. */
    @Transactional
    public ReturnResponse ship(UUID id) {
        SupplierReturn r = load(id);
        requireStatus(r, ReturnStatus.DRAFT);
        for (SupplierReturnLine l : returnLines.findByReturnId(id)) {
            Product p = products.findById(l.getProductId()).orElseThrow();
            stock.removeFromBatch(p, l.getBatchId(), l.getBoxes(), l.getUnits(), MovementType.SUPPLIER_RETURN, r.getReason(),
                    "Retour " + r.getNumber(), "SUPPLIER_RETURN", r.getNumber());
        }
        r.setStatus(ReturnStatus.SHIPPED);
        r.setShippedAt(Instant.now());
        returns.save(r);
        audit.record("SUPPLIER_RETURN_SHIPPED", "SupplierReturn", r.getId(), Map.of("number", r.getNumber(),
                "total", r.getTotal()));
        return get(id);
    }

    /** Avoir reçu du fournisseur (référence de l'avoir et montant effectivement crédité). */
    @Transactional
    public ReturnResponse credit(UUID id, PurchasingDtos.CreditRequest req) {
        SupplierReturn r = load(id);
        requireStatus(r, ReturnStatus.SHIPPED);
        r.setStatus(ReturnStatus.CREDITED);
        r.setCreditReference(req.creditReference());
        r.setCreditedAmount(req.amount());
        r.setCreditedAt(Instant.now());
        returns.save(r);
        audit.record("SUPPLIER_RETURN_CREDITED", "SupplierReturn", r.getId(), Map.of("number", r.getNumber(),
                "credited", req.amount(), "expected", r.getTotal(), "reference", req.creditReference()));
        return get(id);
    }

    @Transactional
    public ReturnResponse cancel(UUID id) {
        SupplierReturn r = load(id);
        requireStatus(r, ReturnStatus.DRAFT);
        r.setStatus(ReturnStatus.CANCELLED);
        returns.save(r);
        audit.record("SUPPLIER_RETURN_CANCELLED", "SupplierReturn", r.getId(), Map.of("number", r.getNumber()));
        return get(id);
    }

    @Transactional(readOnly = true)
    public ReturnResponse get(UUID id) {
        SupplierReturn r = load(id);
        return toResponse(r, suppliers.findById(r.getSupplierId()).map(Supplier::getName).orElse(""),
                returnLines.findByReturnId(id));
    }

    @Transactional(readOnly = true)
    public PageResponse<ReturnResponse> list(Pageable pageable) {
        Map<UUID, String> names = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        return PageResponse.of(returns.findAllByOrderByCreatedAtDesc(pageable),
                r -> toResponse(r, names.get(r.getSupplierId()), List.of()));
    }

    private static void requireStatus(SupplierReturn r, ReturnStatus status) {
        if (r.getStatus() != status) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "Retour " + r.getNumber() + " : statut " + r.getStatus());
        }
    }

    private SupplierReturn load(UUID id) {
        return returns.findById(id).orElseThrow(() -> ApiException.notFound("Retour fournisseur"));
    }

    private static ReturnResponse toResponse(SupplierReturn r, String supplierName, List<SupplierReturnLine> ls) {
        return new ReturnResponse(r.getId(), r.getNumber(), r.getSupplierId(), supplierName, r.getDeliveryId(), r.getStatus(),
                r.getReason(), r.getTotal(), r.getShippedAt(), r.getCreditReference(), r.getCreditedAmount(),
                r.getCreditedAt(), r.getNotes(), r.getCreatedAt(), r.getCreatedBy(),
                ls.stream().map(l -> new PurchasingDtos.ReturnLineResponse(l.getId(), l.getProductId(), l.getBatchId(),
                        l.getLabel(), l.getLotNumber(), l.getExpiryDate(), l.getBoxes(), l.getUnits(), l.getUnitCost(),
                        l.getAmount())).toList());
    }
}
