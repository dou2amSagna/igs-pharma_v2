package com.igspharma.purchasing;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.purchasing.PurchasingDtos.ExportCheck;
import com.igspharma.purchasing.PurchasingDtos.OrderLineRequest;
import com.igspharma.purchasing.PurchasingDtos.OrderLineResponse;
import com.igspharma.purchasing.PurchasingDtos.OrderRequest;
import com.igspharma.purchasing.PurchasingDtos.OrderResponse;
import com.igspharma.purchasing.PurchasingDtos.Suggestion;
import com.igspharma.purchasing.domain.DeliveryLineRepository;
import com.igspharma.purchasing.domain.ExchangeConfig;
import com.igspharma.purchasing.domain.PurchaseOrder;
import com.igspharma.purchasing.domain.PurchaseOrderLine;
import com.igspharma.purchasing.domain.PurchaseOrderLineRepository;
import com.igspharma.purchasing.domain.PurchaseOrderRepository;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderOrigin;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderStatus;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierExchangeProfile;
import com.igspharma.purchasing.domain.SupplierRepository;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Commandes fournisseurs : proposition automatique (seuils, ventes récentes, stock, quantités déjà en
 * commande), BC par fournisseur avec montants HT / TVA / TTC, export CSV au format de l'extranet du
 * fournisseur (profil d'échange versionné) et BC PDF.
 */
@Service
@RequiredArgsConstructor
public class PurchaseOrderService {

    public record ExportFile(byte[] content, String filename, String contentType) {
    }

    private final PurchaseOrderRepository orders;
    private final PurchaseOrderLineRepository lines;
    private final SupplierRepository suppliers;
    private final ProductRepository products;
    private final BatchRepository batches;
    private final DeliveryLineRepository deliveryLines;
    private final SupplierService supplierService;
    private final ProductCodeResolver codes;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final com.igspharma.stock.ProductAlertService productAlerts;

    // ============================================================ suggestions

    /**
     * Articles à commander : stock disponible (hors périmés et hors quantités déjà en commande) sous le seuil
     * minimum, ou insuffisant pour couvrir {@code coverDays} jours de ventes au rythme des {@code historyDays}
     * derniers jours. Quantité proposée : max(seuil maximum, besoin de couverture) - stock.
     */
    @Transactional(readOnly = true)
    public List<Suggestion> suggestions(int coverDays, int historyDays, UUID supplierId) {
        LocalDate today = LocalDate.now();
        List<Product> active = products.findByStatus(ProductStatus.ACTIVE).stream().filter(Product::isTrackStock).toList();
        Map<UUID, List<Batch>> byProduct = batches.findByProductIdIn(active.stream().map(Product::getId).toList()).stream()
                .collect(Collectors.groupingBy(Batch::getProductId));
        Map<UUID, BigDecimal> sold = soldBoxes(historyDays);
        Map<UUID, Integer> pending = pendingQuantities();
        Map<UUID, Object[]> last = new HashMap<>();
        for (Object[] r : deliveryLines.lastSupplierByProduct()) {
            last.put((UUID) r[0], r);
        }
        Map<UUID, String> supplierNames = suppliers.findAll().stream()
                .collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        List<Suggestion> out = new ArrayList<>();
        for (Product p : active) {
            BigDecimal daily = sold.getOrDefault(p.getId(), BigDecimal.ZERO)
                    .divide(BigDecimal.valueOf(historyDays), 3, RoundingMode.HALF_UP);
            if (p.getReorderMin() <= 0 && daily.signum() == 0) {
                continue;
            }
            int units = 0;
            int boxes = 0;
            for (Batch b : byProduct.getOrDefault(p.getId(), List.of())) {
                if (!b.isExpired(today)) {
                    boxes += b.getSealedBoxes();
                    units += b.getLooseUnits();
                }
            }
            int stock = boxes + units / p.effectiveUnitsPerBox() + pending.getOrDefault(p.getId(), 0);
            int need = daily.multiply(BigDecimal.valueOf(coverDays)).setScale(0, RoundingMode.CEILING).intValue();
            if (stock > p.getReorderMin() && stock >= need) {
                continue;
            }
            int target = Math.max(Math.max(p.getReorderMax(), need), p.getReorderMin() + 1);
            int qty = target - stock;
            if (qty <= 0) {
                continue;
            }
            Object[] l = last.get(p.getId());
            UUID lastSupplier = l == null ? null : (UUID) l[1];
            if (supplierId != null && lastSupplier != null && !supplierId.equals(lastSupplier)) {
                continue;
            }
            long price = l != null ? ((Number) l[2]).longValue() : p.getPurchasePriceBox();
            out.add(new Suggestion(p.getId(), p.getName(), stock, p.getReorderMin(), p.getReorderMax(), daily, qty, price,
                    price * qty, lastSupplier, lastSupplier == null ? null : supplierNames.get(lastSupplier)));
        }
        out.sort(Comparator.comparing(Suggestion::productName));
        return out;
    }

    /** Ventes en boîtes (le détail est converti en fractions de boîte) sur la période. */
    private Map<UUID, BigDecimal> soldBoxes(int days) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        jdbc.query("""
                select l.product_id,
                       sum(case when l.mode = 'UNIT' then (l.quantity - l.returned_qty)::numeric / greatest(p.units_per_box, 1)
                                else (l.quantity - l.returned_qty) end)
                from sale_lines l
                         join sales s on s.id = l.sale_id
                         join products p on p.id = l.product_id
                where s.status = 'COMPLETED' and s.kind = 'SALE' and s.completed_at >= ?
                group by l.product_id
                """, rs -> {
            out.put(rs.getObject(1, UUID.class), rs.getBigDecimal(2));
        }, java.sql.Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS)));
        return out;
    }

    /** Quantités commandées non encore reçues (BC en préparation, envoyés ou partiellement livrés). */
    private Map<UUID, Integer> pendingQuantities() {
        Map<UUID, Integer> out = new HashMap<>();
        jdbc.query("""
                select l.product_id, sum(greatest(l.quantity - l.received_qty, 0))
                from purchase_order_lines l join purchase_orders o on o.id = l.order_id
                where o.status in ('DRAFT', 'SENT', 'PARTIAL')
                group by l.product_id
                """, rs -> {
            out.put(rs.getObject(1, UUID.class), rs.getInt(2));
        });
        return out;
    }

    /** Crée un BC brouillon à partir des suggestions (toutes, ou les articles choisis). */
    @Transactional
    public OrderResponse fromSuggestions(PurchasingDtos.FromSuggestionsRequest req) {
        Supplier s = supplierService.load(req.supplierId());
        List<Suggestion> list = suggestions(req.coverDays() == null ? 15 : req.coverDays(),
                req.historyDays() == null ? 30 : req.historyDays(),
                Boolean.TRUE.equals(req.onlyLastSupplier()) ? s.getId() : null);
        Set<UUID> wanted = req.productIds() == null ? null : new HashSet<>(req.productIds());
        List<Suggestion> chosen = list.stream().filter(x -> wanted == null || wanted.contains(x.productId())).toList();
        if (chosen.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucun article à commander");
        }
        PurchaseOrder o = newOrder(s, OrderOrigin.SUGGESTION, null, "Proposition automatique");
        Map<UUID, Product> prods = productsById(chosen.stream().map(Suggestion::productId).toList());
        int no = 1;
        for (Suggestion x : chosen) {
            PurchaseOrderLine l = line(o, no++, prods.get(x.productId()), x.suggestedBoxes(), x.unitPrice());
            l.setSuggestedQty(x.suggestedBoxes());
            lines.save(l);
        }
        recompute(o);
        audit.record("PURCHASE_ORDER_SUGGESTED", "PurchaseOrder", o.getId(), Map.of("number", o.getNumber(),
                "supplier", s.getName(), "lines", chosen.size()));
        return get(o.getId());
    }

    // =============================================================== BC

    @Transactional
    public OrderResponse create(OrderRequest req) {
        Supplier s = supplierService.load(req.supplierId());
        PurchaseOrder o = newOrder(s, OrderOrigin.MANUAL, req.expectedAt(), req.notes());
        replaceLines(o, req.lines());
        audit.record("PURCHASE_ORDER_CREATED", "PurchaseOrder", o.getId(), Map.of("number", o.getNumber(),
                "supplier", s.getName(), "total", o.getTotalTtc()));
        return get(o.getId());
    }

    /**
     * Commande de fin de caisse : BC brouillon qui réassortit les produits vendus pendant une caisse (à vérifier puis
     * envoyer depuis Approvisionnement).
     */
    @Transactional
    public OrderResponse createForSession(UUID supplierId, UUID sessionId, String notes, List<OrderLineRequest> reqs) {
        Supplier s = supplierService.load(supplierId);
        PurchaseOrder o = newOrder(s, OrderOrigin.SESSION, null, notes);
        o.setSourceSessionId(sessionId);
        replaceLines(o, reqs);
        audit.record("PURCHASE_ORDER_CREATED", "PurchaseOrder", o.getId(), Map.of("number", o.getNumber(),
                "supplier", s.getName(), "total", o.getTotalTtc(), "session", sessionId.toString()));
        return get(o.getId());
    }

    @Transactional
    public OrderResponse update(UUID id, OrderRequest req) {
        PurchaseOrder o = load(id);
        requireStatus(o, OrderStatus.DRAFT);
        if (!o.getSupplierId().equals(req.supplierId())) {
            o.setSupplierId(supplierService.load(req.supplierId()).getId());
        }
        o.setExpectedAt(req.expectedAt());
        o.setNotes(req.notes());
        replaceLines(o, req.lines());
        return get(o.getId());
    }

    @Transactional
    public OrderResponse send(UUID id) {
        PurchaseOrder o = load(id);
        requireStatus(o, OrderStatus.DRAFT);
        markSent(o, supplierService.activeProfile(supplierService.load(o.getSupplierId()))
                .map(SupplierExchangeProfile::getVersion).orElse(null));
        return get(id);
    }

    @Transactional
    public OrderResponse cancel(UUID id) {
        PurchaseOrder o = load(id);
        if (o.getStatus() != OrderStatus.DRAFT && o.getStatus() != OrderStatus.SENT) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "Commande déjà réceptionnée (totalement ou en partie)");
        }
        o.setStatus(OrderStatus.CANCELLED);
        orders.save(o);
        audit.record("PURCHASE_ORDER_CANCELLED", "PurchaseOrder", o.getId(), Map.of("number", o.getNumber()));
        return get(id);
    }

    @Transactional(readOnly = true)
    public OrderResponse get(UUID id) {
        PurchaseOrder o = load(id);
        Supplier s = supplierService.load(o.getSupplierId());
        List<PurchaseOrderLine> ls = lines.findByOrderIdOrderByLineNo(id);
        Map<UUID, String> supplierCodes = supplierCodes(s, ls);
        return toResponse(o, s, ls, supplierCodes);
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderResponse> search(OrderStatus status, UUID supplierId, Pageable pageable) {
        Map<UUID, Supplier> sup = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Function.identity()));
        return PageResponse.of(orders.search(status, supplierId, pageable),
                o -> toResponse(o, sup.get(o.getSupplierId()), List.of(), Map.of()));
    }

    // ============================================================ export

    @Transactional(readOnly = true)
    public ExportCheck exportCheck(UUID id) {
        PurchaseOrder o = load(id);
        Supplier s = supplierService.load(o.getSupplierId());
        SupplierExchangeProfile profile = supplierService.requireProfile(s);
        List<PurchaseOrderLine> ls = lines.findByOrderIdOrderByLineNo(id);
        Map<UUID, String> mapped = supplierCodes(s, ls);
        List<OrderLineResponse> unmapped = ls.stream().filter(l -> !mapped.containsKey(l.getProductId()))
                .map(l -> lineResponse(l, null)).toList();
        return new ExportCheck(ls.size(), ls.size() - unmapped.size(), profile.getConfig().order().codeType(),
                profile.getVersion(), unmapped);
    }

    /**
     * Fichier CSV à déposer sur l'extranet du fournisseur. Refusé si des articles n'ont pas de code, sauf
     * {@code allowPartial} (ces lignes sont alors exclues). Un BC en préparation passe à « envoyé ».
     */
    @Transactional
    public ExportFile exportCsv(UUID id, boolean allowPartial) {
        PurchaseOrder o = load(id);
        if (o.getStatus() == OrderStatus.CANCELLED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "Commande annulée");
        }
        Supplier s = supplierService.load(o.getSupplierId());
        SupplierExchangeProfile profile = supplierService.requireProfile(s);
        ExchangeConfig.OrderFormat format = profile.getConfig().order();
        if (format == null) {
            throw new ApiException(ErrorCode.EXCHANGE_PROFILE_MISSING, "Le profil de " + s.getName()
                    + " ne décrit pas le format des commandes");
        }
        List<PurchaseOrderLine> ls = lines.findByOrderIdOrderByLineNo(id);
        Map<UUID, String> mapped = supplierCodes(s, ls);
        List<String> missing = ls.stream().filter(l -> !mapped.containsKey(l.getProductId())).map(PurchaseOrderLine::getLabel).toList();
        if (!missing.isEmpty() && !allowPartial) {
            throw new ApiException(ErrorCode.UNMAPPED_CODES, missing.size() + " article(s) sans code "
                    + ExchangeFormats.orderCodeTypes(format).stream().map(Enum::name).collect(Collectors.joining(" / "))
                    + " pour " + s.getName(), GlobalExceptionHandler.details("articles", missing));
        }
        List<ExchangeFormats.OrderRow> rows = ls.stream().filter(l -> mapped.containsKey(l.getProductId()))
                .map(l -> new ExchangeFormats.OrderRow(mapped.get(l.getProductId()), l.getLabel(), l.getQuantity(),
                        l.getUnitPrice())).toList();
        byte[] csv = ExchangeFormats.orderCsv(format, rows, s.getCustomerAccount(), o.getNumber(), LocalDate.now());
        if (o.getStatus() == OrderStatus.DRAFT) {
            markSent(o, profile.getVersion());
        }
        audit.record("PURCHASE_ORDER_EXPORTED", "PurchaseOrder", o.getId(), Map.of("number", o.getNumber(),
                "profileVersion", profile.getVersion(), "lines", rows.size(), "excluded", missing.size()));
        return new ExportFile(csv, o.getNumber() + "-" + s.getCode() + ".csv",
                "text/csv;charset=" + ExchangeFormats.charset(format.encoding()).name());
    }

    // ======================================================== utilitaires

    private PurchaseOrder newOrder(Supplier s, OrderOrigin origin, LocalDate expectedAt, String notes) {
        if (!s.isActive()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Fournisseur inactif");
        }
        PurchaseOrder o = new PurchaseOrder();
        o.setNumber(numbers.next(DocumentNumberService.DocType.BC));
        o.setSupplierId(s.getId());
        o.setOrigin(origin);
        o.setExpectedAt(expectedAt != null ? expectedAt : LocalDate.now().plusDays(s.getLeadTimeDays()));
        o.setNotes(notes);
        return orders.save(o);
    }

    private void replaceLines(PurchaseOrder o, List<OrderLineRequest> reqs) {
        Set<UUID> seen = new HashSet<>();
        for (OrderLineRequest r : reqs) {
            if (!seen.add(r.productId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Article présent deux fois dans la commande");
            }
        }
        lines.deleteByOrderId(o.getId());
        lines.flush();
        Map<UUID, Product> prods = productsById(reqs.stream().map(OrderLineRequest::productId).toList());
        int no = 1;
        for (OrderLineRequest r : reqs) {
            Product p = Optional.ofNullable(prods.get(r.productId())).orElseThrow(() -> ApiException.notFound("Article"));
            lines.save(line(o, no++, p, r.quantity(), r.unitPrice() != null ? r.unitPrice() : p.getPurchasePriceBox()));
        }
        recompute(o);
    }

    private PurchaseOrderLine line(PurchaseOrder o, int no, Product p, int qty, long price) {
        PurchaseOrderLine l = new PurchaseOrderLine();
        l.setId(UUID.randomUUID());
        l.setOrderId(o.getId());
        l.setLineNo(no);
        l.setProductId(p.getId());
        l.setLabel(p.getName());
        l.setQuantity(qty);
        l.setUnitPrice(price);
        l.setVatRate(p.getVatRate() == null ? BigDecimal.ZERO : p.getVatRate());
        l.setLineTotal(price * qty);
        return l;
    }

    void recompute(PurchaseOrder o) {
        List<PurchaseOrderLine> ls = lines.findByOrderIdOrderByLineNo(o.getId());
        long ht = 0;
        long vat = 0;
        for (PurchaseOrderLine l : ls) {
            ht += l.getLineTotal();
            vat += vat(l.getLineTotal(), l.getVatRate());
        }
        o.setTotalHt(ht);
        o.setTotalVat(vat);
        o.setTotalTtc(ht + vat);
        orders.save(o);
    }

    static long vat(long amount, BigDecimal rate) {
        return rate == null ? 0 : BigDecimal.valueOf(amount).multiply(rate).divide(BigDecimal.valueOf(100), 0,
                RoundingMode.HALF_UP).longValue();
    }

    private void markSent(PurchaseOrder o, Integer profileVersion) {
        o.setStatus(OrderStatus.SENT);
        o.setSentAt(Instant.now());
        o.setSentBy(TenantContext.actorName());
        o.setProfileVersion(profileVersion);
        orders.save(o);
        audit.record("PURCHASE_ORDER_SENT", "PurchaseOrder", o.getId(), Map.of("number", o.getNumber()));
        // produits dormants commandés : signalés « à retourner » (titulaire et équipe prévenus)
        Map<UUID, Integer> qty = new java.util.LinkedHashMap<>();
        for (PurchaseOrderLine l : lines.findByOrderIdOrderByLineNo(o.getId())) {
            if (l.getProductId() != null) {
                qty.merge(l.getProductId(), l.getQuantity(), Integer::sum);
            }
        }
        productAlerts.onOrderSent(o.getId(), o.getNumber(), suppliers.findById(o.getSupplierId()).map(Supplier::getName).orElse(null), qty);
    }

    private Map<UUID, String> supplierCodes(Supplier s, List<PurchaseOrderLine> ls) {
        Optional<SupplierExchangeProfile> profile = supplierService.activeProfile(s);
        if (profile.isEmpty() || profile.get().getConfig().order() == null || ls.isEmpty()) {
            return Map.of();
        }
        // type de code de l'extranet, puis ceux de repli (code fournisseur absent : CIP, puis EAN…)
        Map<UUID, Product> byId = productsById(ls.stream().map(PurchaseOrderLine::getProductId).toList());
        Map<UUID, String> out = new HashMap<>();
        for (CodeType type : ExchangeFormats.orderCodeTypes(profile.get().getConfig().order())) {
            List<Product> todo = byId.values().stream().filter(p -> !out.containsKey(p.getId())).toList();
            if (todo.isEmpty()) {
                break;
            }
            codes.codesFor(todo, type, s.getId(), s.getGlobalSupplierId()).forEach(out::putIfAbsent);
        }
        return out;
    }

    private Map<UUID, Product> productsById(Collection<UUID> ids) {
        return products.findAllById(ids).stream().collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    private static void requireStatus(PurchaseOrder o, OrderStatus status) {
        if (o.getStatus() != status) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "Commande " + o.getNumber() + " : statut " + o.getStatus());
        }
    }

    public PurchaseOrder load(UUID id) {
        return orders.findById(id).orElseThrow(() -> ApiException.notFound("Commande"));
    }

    static OrderLineResponse lineResponse(PurchaseOrderLine l, String supplierCode) {
        return new OrderLineResponse(l.getId(), l.getLineNo(), l.getProductId(), l.getLabel(), l.getQuantity(),
                l.getUnitPrice(), l.getVatRate(), l.getLineTotal(), l.getReceivedQty(), l.getSuggestedQty(), supplierCode);
    }

    private static OrderResponse toResponse(PurchaseOrder o, Supplier s, List<PurchaseOrderLine> ls, Map<UUID, String> codes) {
        return new OrderResponse(o.getId(), o.getNumber(), o.getSupplierId(), s == null ? null : s.getName(),
                s == null ? null : s.getExtranetUrl(), o.getStatus(), o.getOrigin(), o.getExpectedAt(), o.getTotalHt(),
                o.getTotalVat(), o.getTotalTtc(), o.getNotes(), o.getSentAt(), o.getSentBy(), o.getProfileVersion(),
                o.getCreatedAt(), o.getCreatedBy(),
                ls.stream().map(l -> lineResponse(l, codes.get(l.getProductId()))).toList());
    }
}
