package com.igspharma.purchasing;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.media.MediaService;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.purchasing.PurchasingDtos.DeliveryLineRequest;
import com.igspharma.purchasing.PurchasingDtos.DeliveryLineResponse;
import com.igspharma.purchasing.PurchasingDtos.DeliveryRequest;
import com.igspharma.purchasing.PurchasingDtos.DeliveryResponse;
import com.igspharma.purchasing.domain.Delivery;
import com.igspharma.purchasing.domain.DeliveryLine;
import com.igspharma.purchasing.domain.DeliveryLineRepository;
import com.igspharma.purchasing.domain.DeliveryRepository;
import com.igspharma.purchasing.domain.ExchangeConfig;
import com.igspharma.purchasing.domain.PurchaseOrder;
import com.igspharma.purchasing.domain.PurchaseOrderLine;
import com.igspharma.purchasing.domain.PurchaseOrderLineRepository;
import com.igspharma.purchasing.domain.PurchaseOrderRepository;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliverySource;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus;
import com.igspharma.purchasing.domain.PurchasingEnums.MatchMethod;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderStatus;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierExchangeProfile;
import com.igspharma.purchasing.domain.SupplierRepository;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductCode;
import com.igspharma.reference.domain.GlobalProductCodeRepository;
import com.igspharma.stock.StockService;
import com.igspharma.stock.domain.Batch;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Bons de livraison : saisie manuelle ou import du fichier du fournisseur (CSV / Excel / PDF texte) selon
 * son profil d'échange, rapprochement avec la commande et le catalogue, écran de contrôle (quantités,
 * lots, péremptions), puis validation : entrée en stock par lot, prix d'achat, détail CH, suivi du BC.
 */
@Service
@RequiredArgsConstructor
public class DeliveryService {

    /** Péremption jugée courte à la réception (alerte). */
    static final int SHORT_EXPIRY_MONTHS = 6;

    private final DeliveryRepository deliveries;
    private final DeliveryLineRepository lines;
    private final PurchaseOrderRepository orders;
    private final PurchaseOrderLineRepository orderLines;
    private final SupplierRepository suppliers;
    private final ProductRepository products;
    private final GlobalProductCodeRepository globalCodes;
    private final SupplierService supplierService;
    private final ProductCodeResolver resolver;
    private final CatalogService catalog;
    private final StockService stock;
    private final com.igspharma.stock.ShelfReserveService shelfReserve;
    private final MediaService media;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final com.igspharma.notification.OwnerAlertService ownerAlerts;
    private final com.igspharma.catalog.ProductSupplierCodeService supplierCodes;
    private final com.igspharma.stock.domain.BatchRepository batches;
    private final com.igspharma.stock.ProductAlertService productAlerts;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    // ============================================================ création

    /** BL saisi ; sans lignes et avec une commande, il est prérempli avec les quantités restant à recevoir. */
    @Transactional
    public DeliveryResponse create(DeliveryRequest req) {
        Supplier s = supplierService.load(req.supplierId());
        PurchaseOrder order = req.orderId() == null ? null : orderFor(req.orderId(), s);
        Delivery d = header(s, order, req.supplierReference(), req.deliveredOn(), DeliverySource.MANUAL, null);
        d.setNotes(req.notes());
        deliveries.save(d);
        int no = 1;
        if (req.lines() != null && !req.lines().isEmpty()) {
            for (DeliveryLineRequest r : req.lines()) {
                DeliveryLine l = newLine(d, no++);
                apply(l, r, s);
                lines.save(l);
            }
        } else if (order != null) {
            for (PurchaseOrderLine ol : orderLines.findByOrderIdOrderByLineNo(order.getId())) {
                int remaining = ol.getQuantity() - ol.getReceivedQty();
                if (remaining <= 0) {
                    continue;
                }
                DeliveryLine l = newLine(d, no++);
                l.setProductId(ol.getProductId());
                l.setRawLabel(ol.getLabel());
                l.setMatchMethod(MatchMethod.MANUAL);
                l.setQuantity(remaining);
                l.setUnitPrice(ol.getUnitPrice());
                l.setVatRate(ol.getVatRate());
                lines.save(l);
            }
        }
        linkOrder(d, order);
        recompute(d);
        audit.record("DELIVERY_CREATED", "Delivery", d.getId(), Map.of("number", d.getNumber(), "supplier", s.getName()));
        return get(d.getId());
    }

    /** Import du BL du fournisseur (CSV, Excel ou PDF texte) : lecture selon le profil, rapprochement, brouillon. */
    @Transactional
    public DeliveryResponse importFile(UUID supplierId, UUID orderId, MultipartFile file) {
        Supplier s = supplierService.load(supplierId);
        SupplierExchangeProfile profile = supplierService.requireProfile(s);
        PurchaseOrder order = orderId == null ? null : orderFor(orderId, s);
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(ErrorCode.BAD_FILE);
        }
        String name = file.getOriginalFilename() == null ? "bl" : file.getOriginalFilename().toLowerCase();
        if ("application/pdf".equals(file.getContentType()) && !name.endsWith(".pdf")) {
            name = name + ".pdf";
        }
        ExchangeFormats.Source src = new ExchangeFormats.Source(content, name);
        boolean pdf = src.pdf();
        ExchangeConfig config = profile.getConfig();
        if (config.deliveryFormats().stream().noneMatch(f -> pdf ? f.pdf() : !f.pdf())) {
            throw new ApiException(ErrorCode.EXCHANGE_PROFILE_MISSING, "Le profil de " + s.getName() + " ne lit pas les BL "
                    + (pdf ? "PDF" : "CSV"));
        }
        // formats du profil essayés dans l'ordre : BL, facture, BL valorisé… reconnus par leur signature
        ExchangeFormats.ParsedDelivery parsed = ExchangeFormats.read(config, src).orElseThrow(() ->
                new ApiException(ErrorCode.FILE_UNREADABLE, "Le fichier ne correspond à aucun format connu de "
                        + s.getName() + " : " + config.deliveryFormats().stream().map(ExchangeConfig.DeliveryFormat::name)
                        .toList()));
        // quantité négative : ligne d'avoir (retour accepté par le grossiste), pas une entrée en stock
        List<ExchangeFormats.ParsedLine> received = parsed.lines().stream().filter(p -> p.quantity() >= 0).toList();
        if (received.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Document d'avoir (quantités négatives) : il se saisit "
                    + "en retour fournisseur, pas en réception");
        }
        Delivery d = header(s, order, parsed.reference(), parsed.date() == null ? LocalDate.now() : parsed.date(),
                pdf ? DeliverySource.PDF : DeliverySource.CSV, profile.getVersion());
        deliveries.save(d);
        d.setSourceMediaId(media.store(file, "DELIVERY", d.getId().toString(), false).id());
        int no = 1;
        for (ExchangeFormats.ParsedLine p : received) {
            DeliveryLine l = newLine(d, no++);
            l.setRawCode(p.code());
            l.setRawLabel(p.label());
            l.setQuantity(Math.max(0, p.quantity()));
            l.setFreeQuantity(Math.max(0, p.freeQuantity()));
            l.setLotNumber(p.lot());
            l.setExpiryDate(p.expiry());
            resolver.matchAny(p.codes(), p.label(), s.getId(), s.getGlobalSupplierId()).ifPresent(m -> {
                l.setProductId(m.product().getId());
                l.setMatchMethod(m.method());
            });
            Product product = l.getProductId() == null ? null : products.findById(l.getProductId()).orElse(null);
            l.setUnitPrice(p.unitPrice() != null ? p.unitPrice() : product != null ? product.getPurchasePriceBox() : 0);
            l.setVatRate(p.vatRate() != null ? p.vatRate() : product != null && product.getVatRate() != null
                    ? product.getVatRate() : BigDecimal.ZERO);
            lines.save(l);
        }
        linkOrder(d, order);
        recompute(d);
        audit.record("DELIVERY_IMPORTED", "Delivery", d.getId(), Map.of("number", d.getNumber(), "supplier", s.getName(),
                "format", parsed.format() == null ? (pdf ? "PDF" : "CSV") : parsed.format(), "lines", received.size(),
                "profileVersion", profile.getVersion()));
        return get(d.getId());
    }

    static String pdfText(byte[] content) {
        return ExchangeFormats.pdfText(content);
    }

    // ======================================================== écran de contrôle

    @Transactional
    public DeliveryResponse addLine(UUID deliveryId, DeliveryLineRequest req) {
        Delivery d = draft(deliveryId);
        int no = lines.findByDeliveryIdOrderByLineNo(deliveryId).stream().mapToInt(DeliveryLine::getLineNo).max().orElse(0) + 1;
        DeliveryLine l = newLine(d, no);
        apply(l, req, supplierService.load(d.getSupplierId()));
        lines.save(l);
        linkOrder(d, d.getOrderId() == null ? null : orders.findById(d.getOrderId()).orElse(null));
        recompute(d);
        return get(deliveryId);
    }

    /** Correction d'une ligne : article, quantités reçues, lot, péremption, prix, destination au détail, ligne ignorée. */
    @Transactional
    public DeliveryResponse updateLine(UUID deliveryId, UUID lineId, DeliveryLineRequest req) {
        Delivery d = draft(deliveryId);
        DeliveryLine l = lines.findById(lineId).filter(x -> x.getDeliveryId().equals(deliveryId))
                .orElseThrow(() -> ApiException.notFound("Ligne de BL"));
        apply(l, req, supplierService.load(d.getSupplierId()));
        lines.save(l);
        linkOrder(d, d.getOrderId() == null ? null : orders.findById(d.getOrderId()).orElse(null));
        recompute(d);
        return get(deliveryId);
    }

    @Transactional
    public DeliveryResponse deleteLine(UUID deliveryId, UUID lineId) {
        Delivery d = draft(deliveryId);
        DeliveryLine l = lines.findById(lineId).filter(x -> x.getDeliveryId().equals(deliveryId))
                .orElseThrow(() -> ApiException.notFound("Ligne de BL"));
        lines.delete(l);
        lines.flush();
        recompute(d);
        return get(deliveryId);
    }

    /** Crée l'article manquant à partir du référentiel (code de la ligne) ou, à défaut, de la ligne elle-même. */
    @Transactional
    public DeliveryResponse createProduct(UUID deliveryId, UUID lineId) {
        draft(deliveryId);
        DeliveryLine l = lines.findById(lineId).filter(x -> x.getDeliveryId().equals(deliveryId))
                .orElseThrow(() -> ApiException.notFound("Ligne de BL"));
        if (l.getProductId() != null) {
            throw new ApiException(ErrorCode.CONFLICT, "La ligne est déjà rattachée à un article");
        }
        GlobalProduct g = l.getRawCode() == null ? null : globalCodes.findByCode(l.getRawCode().trim()).stream()
                .map(GlobalProductCode::getGlobalProduct).findFirst().orElse(null);
        String name = g != null ? g.getDesignation() : l.getRawLabel();
        if (name == null || name.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Désignation inconnue : créer l'article depuis le catalogue");
        }
        long salePrice = g != null && g.getPublicPriceBox() != null ? g.getPublicPriceBox() : l.getUnitPrice();
        List<CatalogDtos.BarcodeDto> codes = new ArrayList<>();
        if (l.getRawCode() != null && l.getRawCode().matches("\\d{6,14}")) {
            codes.add(new CatalogDtos.BarcodeDto(l.getRawCode().length() >= 12 ? CodeType.EAN : CodeType.CIP, l.getRawCode()));
        }
        CatalogDtos.ProductResponse created = catalog.create(new CatalogDtos.ProductRequest(name.trim(), null,
                g == null ? null : g.getDci(), g == null ? null : g.getDosage(), g == null ? null : g.getForm(),
                g == null ? null : g.getPackaging(), g == null ? null : g.getLaboratory(), null, null,
                g == null ? null : g.getDrugSchedule(), g == null ? null : g.getRubric(), g != null && g.isSocialList(),
                g != null && g.isRxRequired(), l.getVatRate(), l.getUnitPrice(), salePrice, false,
                g == null ? 1 : g.getUnitsPerBox(), g == null ? null : g.getRetailUnitLabel(), null, null, null, true,
                null, codes, g == null ? null : g.getId()));
        l.setProductId(created.id());
        l.setMatchMethod(MatchMethod.CREATED);
        lines.save(l);
        audit.record("DELIVERY_PRODUCT_CREATED", "Product", created.id(), Map.of("delivery", deliveryId.toString(),
                "name", created.name(), "fromReference", g != null));
        return get(deliveryId);
    }

    // ============================================================ validation

    @Transactional
    public DeliveryResponse validate(UUID id, PurchasingDtos.ValidateRequest req) {
        Delivery d = draft(id);
        Supplier s = supplierService.load(d.getSupplierId());
        List<DeliveryLine> all = lines.findByDeliveryIdOrderByLineNo(id).stream()
                .filter(l -> !l.isIgnored() && l.getQuantity() + l.getFreeQuantity() > 0).toList();
        if (all.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune ligne à réceptionner");
        }
        List<String> unmatched = all.stream().filter(l -> l.getProductId() == null).map(DeliveryService::labelOf).toList();
        if (!unmatched.isEmpty()) {
            throw new ApiException(ErrorCode.DELIVERY_UNMATCHED, unmatched.size() + " ligne(s) sans article",
                    GlobalExceptionHandler.details("lines", unmatched));
        }
        // lignes facturées mais non livrées : comptées dans la facture, hors stock (avoir à réclamer au fournisseur)
        List<DeliveryLine> ls = all.stream().filter(l -> !l.isNotDelivered()).toList();
        LocalDate today = LocalDate.now();
        Map<UUID, Product> prods = productsById(ls.stream().map(DeliveryLine::getProductId).collect(Collectors.toSet()));
        boolean allowMissing = req != null && Boolean.TRUE.equals(req.allowMissingExpiry());
        boolean defer = req != null && Boolean.TRUE.equals(req.deferIncomplete());
        List<DeliveryLine> toReceive = ls;
        List<DeliveryLine> pending = List.of();
        if (defer) {
            // lignes sans péremption valide : BL enregistré, mais ces lignes restent hors stock jusqu'à leur complétion
            pending = ls.stream().filter(l -> incomplete(l, prods, today)).toList();
            toReceive = ls.stream().filter(l -> !incomplete(l, prods, today)).toList();
        } else {
            List<String> noExpiry = ls.stream().filter(l -> l.getExpiryDate() == null && prods.get(l.getProductId()).isTrackStock())
                    .map(DeliveryService::labelOf).toList();
            if (!noExpiry.isEmpty() && !allowMissing) {
                throw new ApiException(ErrorCode.EXPIRY_REQUIRED, noExpiry.size() + " ligne(s) sans date de péremption : "
                        + String.join(", ", noExpiry), GlobalExceptionHandler.details("lines", noExpiry));
            }
            List<String> expired = ls.stream().filter(l -> l.getExpiryDate() != null && l.getExpiryDate().isBefore(today))
                    .map(DeliveryService::labelOf).toList();
            if (!expired.isEmpty()) {
                throw new ApiException(ErrorCode.BATCH_EXPIRED, "Produits déjà périmés à la réception : "
                        + String.join(", ", expired), GlobalExceptionHandler.details("lines", expired));
            }
        }
        // produits dormants avant l'entrée en stock : signalés « à retourner » une fois le BL validé
        Set<UUID> wasDormant = productAlerts.dormantAmong(toReceive.stream().map(DeliveryLine::getProductId).toList());
        List<Map<String, Object>> priceChanges = new ArrayList<>();
        for (DeliveryLine l : toReceive) {
            receive(d, s, l, prods.get(l.getProductId()), priceChanges);
        }
        String storeMode = req == null ? null : req.storeMode();
        if (storeMode != null && !"shelf".equals(storeMode)) {
            // rangement des boîtes reçues en réserve (tout, ou ce qui dépasse le besoin du rayon)
            Map<UUID, Integer> received = new java.util.LinkedHashMap<>();
            for (DeliveryLine l : toReceive) {
                if (prods.get(l.getProductId()).isTrackStock()) {
                    received.merge(l.getProductId(), l.getQuantity() + l.getFreeQuantity(), Integer::sum);
                }
            }
            received.forEach((pid, boxes) -> shelfReserve.storeReceipt(pid, boxes, storeMode, "BL " + d.getNumber()));
        }
        for (DeliveryLine l : pending) {
            l.setAwaitingCompletion(true);
            lines.save(l);
        }
        learnSupplierCodes(s, ls);
        updateOrder(d, toReceive);
        recompute(d);
        d.setStatus(DeliveryStatus.VALIDATED);
        d.setValidatedAt(Instant.now());
        d.setValidatedBy(TenantContext.actorName());
        deliveries.save(d);
        audit.record("DELIVERY_VALIDATED", "Delivery", d.getId(), Map.of("number", d.getNumber(), "supplier", s.getName(),
                "lines", toReceive.size(), "pendingLines", pending.size(), "notDelivered", all.size() - ls.size(),
                "totalTtc", d.getTotalTtc(), "priceChanges", priceChanges));
        // à retourner : péremption trop proche, produit dormant reçu (titulaire et équipe prévenus, pastille sur le produit)
        productAlerts.onDeliveryValidated(d.getId(), d.getNumber(), s.getName(), toReceive.stream()
                .filter(l -> prods.get(l.getProductId()).isTrackStock())
                .map(l -> new com.igspharma.stock.ProductAlertService.ReceivedLine(l.getProductId(), l.getLotNumber(),
                        l.getExpiryDate(), l.getQuantity() + l.getFreeQuantity()))
                .toList(), wasDormant);
        return get(id);
    }

    /**
     * Code article du fournisseur lu sur le BL validé (article confirmé par la pharmacie) : retenu pour reconnaître
     * l'article par son code aux prochains BL de ce fournisseur. Seulement si l'article n'a pas encore de code chez ce
     * fournisseur, si le code n'est donné à aucun article chez lui et si ce n'est pas un code-barres déjà connu.
     */
    private void learnSupplierCodes(Supplier s, List<DeliveryLine> ls) {
        Map<UUID, String> known = supplierCodes.codesFor(ls.stream().map(DeliveryLine::getProductId).distinct().toList(), s.getId());
        for (DeliveryLine l : ls) {
            String code = l.getRawCode() == null ? "" : l.getRawCode().replaceAll("\\s+", "");
            if (code.isEmpty() || code.length() > 60 || known.containsKey(l.getProductId())
                    || supplierCodes.productFor(s.getId(), code).isPresent() || products.findByBarcode(code).isPresent()) {
                continue;
            }
            supplierCodes.save(l.getProductId(), List.of(new com.igspharma.catalog.ProductSupplierCodeService.SupplierCodeInput(s.getId(), code)));
            known.put(l.getProductId(), code);
        }
    }

    private static boolean incomplete(DeliveryLine l, Map<UUID, Product> prods, LocalDate today) {
        return expiryProblem(l, prods.get(l.getProductId()), today) != null;
    }

    /** Problème de péremption qui empêche l'entrée en stock (null si la ligne est complète). */
    private static String expiryProblem(DeliveryLine l, Product p, LocalDate today) {
        if (l.getExpiryDate() == null) {
            return p != null && p.isTrackStock() ? "date de péremption manquante" : null;
        }
        return l.getExpiryDate().isBefore(today) ? "date de péremption déjà passée (" + l.getExpiryDate() + ")" : null;
    }

    /** Droit « Modifier les prix » de l'utilisateur ; traitement interne sans utilisateur (reprise, démo) : autorisé. */
    private static boolean mayChangeSalePrice() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken)) {
            return TenantContext.get().actorType() == TenantContext.ActorType.SYSTEM;
        }
        return auth.getAuthorities().stream().anyMatch(a -> "PERM_price:write".equals(a.getAuthority()));
    }

    /** Entrée en stock d'une ligne : détail CH, prix d'achat de l'article, lot. */
    private void receive(Delivery d, Supplier s, DeliveryLine l, Product p, List<Map<String, Object>> priceChanges) {
        boolean productChanged = false;
        boolean retailJustEnabled = false;
        if (l.isForRetail() && !p.isRetailEnabled()) {
            if (l.getUnitsPerBox() != null) {
                p.setUnitsPerBox(l.getUnitsPerBox());
            }
            if (l.getRetailUnitLabel() != null) {
                p.setRetailUnitLabel(l.getRetailUnitLabel());
            }
            if (p.getUnitsPerBox() <= 1) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Vente au détail impossible pour " + p.getName()
                        + " : nombre d'unités par boîte non renseigné");
            }
            p.setRetailEnabled(true);
            retailJustEnabled = true;
            productChanged = true;
        } else if (l.isForRetail() && l.getRetailPrice() != null && l.getRetailPrice() > 0
                && !l.getRetailPrice().equals(p.getRetailPrice())) {
            // déjà vendu au détail : seul le prix du détail change, avec le droit « Modifier les prix »
            boolean allowed = mayChangeSalePrice();
            priceChanges.add(Map.of("product", p.getName(), "field", allowed ? "retailPrice" : "retailPriceRefused",
                    "before", p.getRetailPrice() == null ? 0 : p.getRetailPrice(), "after", l.getRetailPrice()));
            if (allowed) {
                p.setRetailPrice(l.getRetailPrice());
                productChanged = true;
            }
        }
        if (l.getUnitPrice() > 0 && l.getUnitPrice() != p.getPurchasePriceBox()) {
            priceChanges.add(Map.of("product", p.getName(), "before", p.getPurchasePriceBox(), "after", l.getUnitPrice()));
            p.setPurchasePriceBox(l.getUnitPrice());
            productChanged = true;
        }
        // prix public saisi sur la ligne : nouveau prix de vente de la fiche (droit « Modifier les prix », comme à la caisse)
        if (l.getSalePrice() != null && l.getSalePrice() > 0 && l.getSalePrice() != p.getSalePriceBox()) {
            boolean allowed = mayChangeSalePrice();
            priceChanges.add(Map.of("product", p.getName(), "field", allowed ? "salePrice" : "salePriceRefused",
                    "before", p.getSalePriceBox(), "after", l.getSalePrice()));
            if (allowed) {
                p.setSalePriceBox(l.getSalePrice());
                productChanged = true;
            }
        }
        if (retailJustEnabled) {
            // après le prix public de la ligne : le prix de détail proposé en découle
            p.setRetailPrice(l.getRetailPrice() != null && l.getRetailPrice() > 0 ? l.getRetailPrice() : suggestedRetail(p));
        }
        if (productChanged) {
            products.save(p);
            catalog.recordPrice(p);
        }
        int boxes = l.getQuantity() + l.getFreeQuantity();
        // Les unités gratuites diminuent le coût réel de chaque boîte du lot
        long cost = boxes == 0 ? l.getUnitPrice() : Math.round((double) l.getUnitPrice() * l.getQuantity() / boxes);
        Batch b = stock.receiveInternal(p, l.getLotNumber(), l.getExpiryDate(), boxes, 0, cost, s.getName(),
                MovementType.RECEIPT, "BL " + d.getNumber() + (d.getSupplierReference() == null ? ""
                        : " (" + d.getSupplierReference() + ")"), "DELIVERY", d.getNumber());
        l.setBatchId(b.getId());
        l.setAwaitingCompletion(false);
        lines.save(l);
    }

    /**
     * Complète les lignes en attente d'un BL enregistré (lot, péremption) : chaque ligne complétée entre en stock.
     * Une péremption absente ou déjà passée est refusée, en nommant la ligne.
     */
    @Transactional
    public DeliveryResponse complete(UUID id, PurchasingDtos.CompleteRequest req) {
        Delivery d = load(id);
        if (d.getStatus() != DeliveryStatus.VALIDATED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "BL " + d.getNumber() + " non enregistré (statut " + d.getStatus() + ")");
        }
        Supplier s = supplierService.load(d.getSupplierId());
        Map<UUID, DeliveryLine> byId = lines.findByDeliveryIdOrderByLineNo(id).stream()
                .collect(Collectors.toMap(DeliveryLine::getId, Function.identity()));
        LocalDate today = LocalDate.now();
        List<DeliveryLine> done = new ArrayList<>();
        List<Map<String, Object>> priceChanges = new ArrayList<>();
        for (PurchasingDtos.CompleteLineRequest r : req.lines()) {
            DeliveryLine l = byId.get(r.lineId());
            if (l == null) {
                throw ApiException.notFound("Ligne de BL");
            }
            if (!l.isAwaitingCompletion()) {
                throw new ApiException(ErrorCode.PURCHASE_STATE, labelOf(l) + " : déjà entrée en stock");
            }
            if (r.lotNumber() != null) {
                l.setLotNumber(r.lotNumber().isBlank() ? null : r.lotNumber().trim());
            }
            l.setExpiryDate(r.expiryDate());
            if (r.salePrice() != null) {
                l.setSalePrice(r.salePrice() <= 0 ? null : r.salePrice());
            }
            if (r.forRetail() != null) {
                l.setForRetail(r.forRetail());
                l.setRetailPrice(r.retailPrice());
                l.setUnitsPerBox(r.unitsPerBox());
                l.setRetailUnitLabel(unitLabel(r.retailUnitLabel()));
            }
            Product p = products.findById(l.getProductId()).orElseThrow(() -> ApiException.notFound("Article"));
            String problem = expiryProblem(l, p, today);
            if (problem != null) {
                throw new ApiException(l.getExpiryDate() == null ? ErrorCode.EXPIRY_REQUIRED : ErrorCode.BATCH_EXPIRED,
                        labelOf(l) + " : " + problem);
            }
            receive(d, s, l, p, priceChanges);
            done.add(l);
        }
        updateOrder(d, done);
        audit.record("DELIVERY_LINES_COMPLETED", "Delivery", d.getId(), Map.of("number", d.getNumber(),
                "lines", done.size(), "priceChanges", priceChanges));
        return get(id);
    }

    /** Référence du fournisseur (n° de BL / facture) et notes d'un BL déjà enregistré. */
    @Transactional
    public DeliveryResponse updateHeader(UUID id, String reference, String notes) {
        Delivery d = load(id);
        if (d.getStatus() == DeliveryStatus.CANCELLED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "BL " + d.getNumber() + " annulé");
        }
        String ref = reference == null || reference.isBlank() ? null : reference.trim();
        if (ref != null && !ref.equalsIgnoreCase(d.getSupplierReference())) {
            Supplier s = supplierService.load(d.getSupplierId());
            releaseReference(s, ref, d.getId());
        }
        String before = d.getSupplierReference();
        d.setSupplierReference(ref);
        d.setNotes(notes);
        deliveries.save(d);
        audit.record("DELIVERY_UPDATED", "Delivery", d.getId(), Map.of("number", d.getNumber(),
                "referenceBefore", before == null ? "" : before, "reference", ref == null ? "" : ref));
        return get(id);
    }

    private void updateOrder(Delivery d, List<DeliveryLine> ls) {
        if (d.getOrderId() == null) {
            return;
        }
        PurchaseOrder o = orders.findById(d.getOrderId()).orElseThrow();
        Map<UUID, PurchaseOrderLine> byId = orderLines.findByOrderIdOrderByLineNo(o.getId()).stream()
                .collect(Collectors.toMap(PurchaseOrderLine::getId, Function.identity()));
        for (DeliveryLine l : ls) {
            PurchaseOrderLine ol = l.getOrderLineId() == null ? null : byId.get(l.getOrderLineId());
            if (ol != null) {
                ol.setReceivedQty(ol.getReceivedQty() + l.getQuantity());
                orderLines.save(ol);
            }
        }
        boolean complete = byId.values().stream().allMatch(ol -> ol.getReceivedQty() >= ol.getQuantity());
        o.setStatus(complete ? OrderStatus.RECEIVED : OrderStatus.PARTIAL);
        orders.save(o);
    }

    /** Lignes d'un achat avec le stock actuel de chaque article et le stock après suppression de l'achat. */
    @Transactional(readOnly = true)
    public List<PurchasingDtos.DeletionLine> deletionLines(UUID id) {
        List<DeliveryLine> ls = lines.findByDeliveryIdOrderByLineNo(id).stream()
                .filter(l -> !l.isIgnored() && l.getProductId() != null && l.getQuantity() + l.getFreeQuantity() > 0).toList();
        Map<UUID, Product> prods = productsById(ls.stream().map(DeliveryLine::getProductId).collect(Collectors.toSet()));
        Map<UUID, Integer> withdrawn = new HashMap<>();
        List<PurchasingDtos.DeletionLine> out = new ArrayList<>();
        for (DeliveryLine l : ls) {
            Product p = prods.get(l.getProductId());
            var st = stock.productStock(p.getId());
            int boxes = l.getQuantity() + l.getFreeQuantity();
            boolean inStock = l.getBatchId() != null && !l.isAwaitingCompletion();
            // plusieurs lignes du même article : le stock « après » cumule leurs sorties
            int before = withdrawn.getOrDefault(p.getId(), 0);
            int after = before + (inStock ? boxes : 0);
            withdrawn.put(p.getId(), after);
            out.add(new PurchasingDtos.DeletionLine(p.getId(), p.getName(), l.getLotNumber(), l.getExpiryDate(), boxes, inStock,
                    st.boxes(), st.units(), st.boxes() - after));
        }
        return out;
    }

    /**
     * Supprime un achat enregistré (BL saisi deux fois, erreur de saisie) : les boîtes entrées sortent du stock (le reste
     * en stock négatif si l'article a déjà été vendu), la commande rattachée retrouve ses quantités à recevoir, et le BL
     * passe à l'état annulé avec l'auteur et le motif (il disparaît de la liste des achats).
     *
     * @return sorties de stock, pour le journal d'audit
     */
    @Transactional
    public List<Map<String, Object>> deleteRecorded(UUID id, String reason) {
        Delivery d = load(id);
        if (d.getStatus() == DeliveryStatus.CANCELLED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "Achat " + d.getNumber() + " déjà supprimé");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        if (d.getStatus() == DeliveryStatus.VALIDATED) {
            String comment = "Achat " + d.getNumber() + (d.getSupplierReference() == null ? "" : " (" + d.getSupplierReference() + ")")
                    + " supprimé : " + reason;
            List<DeliveryLine> received = lines.findByDeliveryIdOrderByLineNo(id).stream()
                    .filter(l -> l.getBatchId() != null && !l.isAwaitingCompletion() && !l.isIgnored()).toList();
            for (DeliveryLine l : received) {
                Product p = products.findById(l.getProductId()).orElseThrow(() -> ApiException.notFound("Article"));
                int boxes = l.getQuantity() + l.getFreeQuantity();
                int negative = stock.withdrawReceipt(p, l.getBatchId(), boxes,
                        comment.length() > 500 ? comment.substring(0, 500) : comment, "DELIVERY_DELETED", d.getNumber());
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("product", p.getName());
                m.put("lot", l.getLotNumber() == null ? "" : l.getLotNumber());
                m.put("boxes", boxes);
                m.put("negativeBoxes", negative);
                out.add(m);
            }
            rollbackOrder(d, received);
        }
        d.setStatus(DeliveryStatus.CANCELLED);
        d.setDeletedAt(Instant.now());
        d.setDeletedBy(TenantContext.actorName());
        d.setDeleteReason(reason.length() > 300 ? reason.substring(0, 300) : reason);
        deliveries.save(d);
        return out;
    }

    /** Commande rattachée : les quantités reçues par l'achat supprimé redeviennent à recevoir. */
    private void rollbackOrder(Delivery d, List<DeliveryLine> received) {
        if (d.getOrderId() == null) {
            return;
        }
        PurchaseOrder o = orders.findById(d.getOrderId()).orElse(null);
        if (o == null || o.getStatus() == OrderStatus.CANCELLED) {
            return;
        }
        Map<UUID, PurchaseOrderLine> byId = orderLines.findByOrderIdOrderByLineNo(o.getId()).stream()
                .collect(Collectors.toMap(PurchaseOrderLine::getId, Function.identity()));
        for (DeliveryLine l : received) {
            PurchaseOrderLine ol = l.getOrderLineId() == null ? null : byId.get(l.getOrderLineId());
            if (ol != null) {
                ol.setReceivedQty(Math.max(0, ol.getReceivedQty() - l.getQuantity()));
                orderLines.save(ol);
            }
        }
        boolean nothing = byId.values().stream().allMatch(ol -> ol.getReceivedQty() == 0);
        boolean complete = byId.values().stream().allMatch(ol -> ol.getReceivedQty() >= ol.getQuantity());
        o.setStatus(complete ? OrderStatus.RECEIVED : nothing ? OrderStatus.SENT : OrderStatus.PARTIAL);
        orders.save(o);
    }

    /**
     * Corrige une ligne d'un BL enregistré : article (les boîtes passent de l'ancien article au bon), quantités facturée
     * et gratuites (le stock suit la différence), code fournisseur (mémorisé pour les prochains BL), prix cession et TVA
     * (totaux du BL, coût du lot, facture non réglée), prix public (fiche article, droit « Modifier les prix »), lot et
     * péremption (les boîtes encore en stock passent dans le lot corrigé). Une ligne en attente de complétion entre en
     * stock dès que sa péremption devient valide. Tracé dans le journal ; le titulaire est prévenu.
     */
    @Transactional
    public DeliveryResponse correctLine(UUID deliveryId, UUID lineId, PurchasingDtos.CorrectLineRequest req) {
        Delivery d = load(deliveryId);
        if (d.getStatus() != DeliveryStatus.VALIDATED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "Seul un BL enregistré se corrige ici (un brouillon se modifie directement)");
        }
        DeliveryLine l = lines.findById(lineId).filter(x -> x.getDeliveryId().equals(deliveryId))
                .orElseThrow(() -> ApiException.notFound("Ligne"));
        Supplier s = supplierService.load(d.getSupplierId());
        int oldQty = l.getQuantity();
        int oldFree = l.getFreeQuantity();
        UUID oldProduct = l.getProductId();
        String oldCode = l.getRawCode();
        long oldPrice = l.getUnitPrice();
        BigDecimal oldVat = l.getVatRate() == null ? BigDecimal.ZERO : l.getVatRate();
        Long oldSale = l.getSalePrice();
        String oldLot = l.getLotNumber();
        LocalDate oldExp = l.getExpiryDate();
        int newQty = req.quantity() == null ? oldQty : req.quantity();
        int newFree = req.freeQuantity() == null ? oldFree : req.freeQuantity();
        UUID newProduct = req.productId() == null ? oldProduct : req.productId();
        String newCode = req.code() == null ? oldCode : (req.code().isBlank() ? null : req.code().trim());
        long newPrice = req.unitPrice() == null ? oldPrice : req.unitPrice();
        BigDecimal newVat = req.vatRate() == null ? oldVat : req.vatRate();
        Long newSale = req.salePrice() == null ? oldSale : (req.salePrice() <= 0 ? null : req.salePrice());
        String newLot = req.lotNumber() == null ? oldLot : (req.lotNumber().isBlank() ? null : req.lotNumber().trim());
        LocalDate newExp = req.expiryDate() == null ? oldExp : req.expiryDate();
        boolean productChanged = !Objects.equals(newProduct, oldProduct);
        boolean qtyChanged = newQty != oldQty || newFree != oldFree;
        boolean codeChanged = !Objects.equals(newCode, oldCode);
        boolean priceChanged = newPrice != oldPrice;
        boolean vatChanged = newVat.compareTo(oldVat) != 0;
        boolean saleChanged = !Objects.equals(newSale, oldSale);
        boolean lotChanged = !Objects.equals(newLot, oldLot) || !Objects.equals(newExp, oldExp);
        boolean labelChanged = req.label() != null && !req.label().isBlank() && !req.label().equals(l.getRawLabel());
        if (!productChanged && !qtyChanged && !codeChanged && !priceChanged && !vatChanged && !saleChanged && !lotChanged && !labelChanged) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune modification");
        }
        if (newProduct == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez l'article de la ligne");
        }
        if (saleChanged && newSale != null && !mayChangeSalePrice()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Changer le prix public demande le droit « Modifier les prix »");
        }
        Product pOld = oldProduct == null ? null : products.findById(oldProduct).orElse(null);
        Product pNew = products.findById(newProduct).orElseThrow(() -> ApiException.notFound("Article"));
        LocalDate today = LocalDate.now();
        boolean inStock = l.getBatchId() != null && !l.isAwaitingCompletion() && !l.isIgnored() && !l.isNotDelivered();
        if (inStock && lotChanged && pNew.isTrackStock()) {
            if (newExp == null) {
                throw new ApiException(ErrorCode.EXPIRY_REQUIRED, labelOf(l) + " : date de péremption obligatoire");
            }
            if (newExp.isBefore(today) && !newExp.equals(oldExp)) {
                throw new ApiException(ErrorCode.BATCH_EXPIRED, labelOf(l) + " : date de péremption déjà passée (" + newExp + ")");
            }
        }
        String ref = d.getNumber();
        String comment = "Correction du BL " + d.getNumber() + " : " + req.reason().trim();
        if (comment.length() > 500) {
            comment = comment.substring(0, 500);
        }
        int oldBoxes = oldQty + oldFree;
        int newBoxes = newQty + newFree;
        long cost = newBoxes == 0 ? newPrice : Math.round((double) newPrice * newQty / newBoxes);
        int[] moved = {0};
        if (inStock) {
            if (productChanged) {
                // mauvais article : les boîtes sortent de l'ancien et entrent sur le bon (lot et péremption de la ligne)
                if (pOld != null && oldBoxes > 0) {
                    stock.withdrawReceipt(pOld, l.getBatchId(), oldBoxes, comment, "DELIVERY_CORRECTED", ref);
                }
                l.setBatchId(null);
                if (newBoxes > 0) {
                    Batch b = stock.receiveInternal(pNew, newLot, newExp, newBoxes, 0, cost, s.getName(),
                            MovementType.RECEIPT, comment, "DELIVERY_CORRECTED", ref);
                    l.setBatchId(b.getId());
                }
            } else {
                if (lotChanged) {
                    // lot / péremption : les boîtes de la ligne encore en stock passent dans le lot corrigé
                    Batch b = stock.moveReceipt(pNew, l.getBatchId(), Math.min(oldBoxes, newBoxes), newLot, newExp, cost,
                            s.getName(), comment, "DELIVERY_CORRECTED", ref, moved);
                    if (b != null) {
                        l.setBatchId(b.getId());
                    }
                }
                if (newBoxes != oldBoxes) {
                    int delta = newBoxes - oldBoxes;
                    if (delta < 0) {
                        stock.withdrawReceipt(pNew, l.getBatchId(), -delta, comment, "DELIVERY_CORRECTED", ref);
                    } else {
                        Batch b = stock.receiveInternal(pNew, newLot, newExp, delta, 0, cost, s.getName(),
                                MovementType.RECEIPT, comment, "DELIVERY_CORRECTED", ref);
                        l.setBatchId(b.getId());
                    }
                }
                if (priceChanged || qtyChanged) {
                    stock.setBatchCost(l.getBatchId(), cost);
                }
            }
            // commande rattachée : la quantité reçue suit la correction
            if (l.getOrderLineId() != null && newQty != oldQty) {
                orderLines.findById(l.getOrderLineId()).ifPresent(ol -> {
                    ol.setReceivedQty(Math.max(0, ol.getReceivedQty() + newQty - oldQty));
                    orderLines.save(ol);
                });
            }
        }
        l.setQuantity(newQty);
        l.setFreeQuantity(newFree);
        l.setProductId(newProduct);
        if (productChanged) {
            l.setMatchMethod(MatchMethod.MANUAL);
        }
        l.setRawCode(newCode);
        if (labelChanged) {
            l.setRawLabel(req.label().trim());
        }
        l.setUnitPrice(newPrice);
        l.setVatRate(newVat);
        l.setSalePrice(newSale);
        l.setLotNumber(newLot);
        l.setExpiryDate(newExp);
        lines.save(l);
        // prix cession : la fiche suit quand son prix d'achat venait de cette ligne ; prix public : fiche mise à jour
        boolean productSaved = false;
        if (priceChanged && newPrice > 0 && (productChanged || pNew.getPurchasePriceBox() == oldPrice)) {
            pNew.setPurchasePriceBox(newPrice);
            productSaved = true;
        }
        if (saleChanged && newSale != null && newSale != pNew.getSalePriceBox()) {
            pNew.setSalePriceBox(newSale);
            productSaved = true;
        }
        if (productSaved) {
            products.save(pNew);
            catalog.recordPrice(pNew);
        }
        // ligne en attente : elle entre en stock dès que sa péremption est valide
        boolean entered = false;
        if (l.isAwaitingCompletion() && !l.isIgnored() && !l.isNotDelivered() && newBoxes > 0 && expiryProblem(l, pNew, today) == null) {
            receive(d, s, l, pNew, new ArrayList<>());
            updateOrder(d, List.of(l));
            entered = true;
        }
        // code du fournisseur corrigé : retenu pour reconnaître l'article aux prochains BL
        if (newCode != null && codeChanged) {
            try {
                supplierCodes.save(newProduct, List.of(new com.igspharma.catalog.ProductSupplierCodeService.SupplierCodeInput(s.getId(), newCode)));
            } catch (ApiException e) {
                // code déjà attribué à un autre article : la ligne est corrigée, le code n'est pas mémorisé
            }
        }
        long htBefore = d.getTotalHt();
        long vatBefore = d.getTotalVat();
        recompute(d);
        boolean totalsChanged = d.getTotalHt() != htBefore || d.getTotalVat() != vatBefore;
        List<String> changes = new ArrayList<>();
        if (productChanged) {
            changes.add("article : " + (pOld == null ? "-" : pOld.getName()) + " → " + pNew.getName());
        }
        if (qtyChanged) {
            changes.add("quantité : " + oldQty + (oldFree > 0 ? "+" + oldFree : "") + " → " + newQty + (newFree > 0 ? "+" + newFree : ""));
        }
        if (codeChanged) {
            changes.add("code : " + (oldCode == null ? "-" : oldCode) + " → " + (newCode == null ? "-" : newCode));
        }
        if (priceChanged) {
            changes.add("prix cession : " + oldPrice + " → " + newPrice);
        }
        if (vatChanged) {
            changes.add("TVA : " + oldVat.stripTrailingZeros().toPlainString() + " % → " + newVat.stripTrailingZeros().toPlainString() + " %");
        }
        if (saleChanged) {
            changes.add("prix public : " + (oldSale == null ? "-" : oldSale) + " → " + (newSale == null ? "-" : newSale));
        }
        if (!Objects.equals(newLot, oldLot)) {
            changes.add("lot : " + (oldLot == null ? "-" : oldLot) + " → " + (newLot == null ? "-" : newLot));
        }
        if (!Objects.equals(newExp, oldExp)) {
            changes.add("péremption : " + (oldExp == null ? "-" : oldExp) + " → " + (newExp == null ? "-" : newExp));
        }
        if (labelChanged && changes.isEmpty()) {
            changes.add("désignation corrigée");
        }
        if (entered) {
            changes.add("ligne entrée en stock");
        }
        String what = String.join(" ; ", changes);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("number", d.getNumber());
        details.put("supplier", s.getName());
        details.put("line", l.getLineNo());
        details.put("changes", what);
        details.put("reason", req.reason().trim());
        details.put("stockMoved", inStock || entered);
        if (lotChanged && inStock) {
            details.put("boxesMovedToNewLot", moved[0]);
        }
        if (totalsChanged) {
            details.put("totalTtc", d.getTotalTtc());
        }
        audit.record("DELIVERY_LINE_CORRECTED", "Delivery", d.getId(), details);
        String by = TenantContext.actorName();
        ownerAlerts.alert("DELIVERY_CORRECTED", "BL corrigé · " + d.getNumber() + (d.getSupplierReference() == null ? "" : " (" + d.getSupplierReference() + ")"),
                by + " · " + pNew.getName() + " · " + what + " · motif : " + req.reason().trim(), "/purchasing?tab=purchases",
                "📦 " + ownerAlerts.pharmacyName() + "\nBL " + d.getNumber() + " (" + s.getName() + ") corrigé par " + by
                        + "\n" + pNew.getName() + " : " + what + "\nMotif : " + req.reason().trim(),
                TenantContext.actorId(), "Delivery", d.getId().toString());
        return get(deliveryId);
    }

    /**
     * Ajoute à un BL enregistré les produits oubliés à la saisie (ou que la lecture du fichier n'a pas remontés). Chaque
     * ligne suit la règle de l'enregistrement : péremption valide = entrée en stock (lot, prix d'achat, prix public,
     * détail CH, code du fournisseur retenu) ; sans péremption valide = en attente de complétion, hors stock ; non livrée =
     * comptée dans la facture, hors stock. La commande rattachée suit, les totaux sont recalculés ; tracé dans le journal,
     * le titulaire est prévenu (même alerte qu'une correction).
     */
    @Transactional
    public DeliveryResponse addRecordedLines(UUID deliveryId, PurchasingDtos.AddLinesRequest req) {
        Delivery d = load(deliveryId);
        if (d.getStatus() != DeliveryStatus.VALIDATED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, d.getStatus() == DeliveryStatus.DRAFT
                    ? "BL " + d.getNumber() + " pas encore enregistré : ajoutez la ligne à sa saisie"
                    : "Achat " + d.getNumber() + " dans la corbeille : restaurez-le avant de le compléter");
        }
        Supplier s = supplierService.load(d.getSupplierId());
        String why = req.reason() == null || req.reason().isBlank() ? "Produit oublié à la saisie du BL" : req.reason().trim();
        int no = lines.findByDeliveryIdOrderByLineNo(deliveryId).stream().mapToInt(DeliveryLine::getLineNo).max().orElse(0);
        PurchaseOrder order = d.getOrderId() == null ? null : orders.findById(d.getOrderId())
                .filter(o -> o.getStatus() != OrderStatus.CANCELLED).orElse(null);
        Map<UUID, PurchaseOrderLine> ordered = order == null ? Map.of() : orderLines.findByOrderIdOrderByLineNo(order.getId())
                .stream().collect(Collectors.toMap(PurchaseOrderLine::getProductId, Function.identity(), (a, b) -> a));
        List<DeliveryLine> added = new ArrayList<>();
        for (DeliveryLineRequest r : req.lines()) {
            if (r.productId() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez l'article de chaque ligne ajoutée (ou créez sa fiche)"
                        + (r.rawLabel() == null ? "" : " : " + r.rawLabel()));
            }
            DeliveryLine l = newLine(d, ++no);
            apply(l, r, s);
            if (l.getQuantity() + l.getFreeQuantity() <= 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, labelOf(l) + " : quantité à renseigner");
            }
            l.setIgnored(false);
            PurchaseOrderLine ol = ordered.get(l.getProductId());
            if (ol != null) {
                l.setOrderLineId(ol.getId());
                l.setOrderedQty(Math.max(0, ol.getQuantity() - ol.getReceivedQty()));
            }
            if (l.getRawLabel() == null) {
                l.setRawLabel(products.findById(l.getProductId()).map(Product::getName).orElse(null));
            }
            lines.save(l);
            added.add(l);
        }
        LocalDate today = LocalDate.now();
        Map<UUID, Product> prods = productsById(added.stream().map(DeliveryLine::getProductId).collect(Collectors.toSet()));
        List<DeliveryLine> delivered = added.stream().filter(l -> !l.isNotDelivered()).toList();
        List<DeliveryLine> toReceive = delivered.stream().filter(l -> !incomplete(l, prods, today)).toList();
        List<DeliveryLine> pending = delivered.stream().filter(l -> incomplete(l, prods, today)).toList();
        Set<UUID> wasDormant = productAlerts.dormantAmong(toReceive.stream().map(DeliveryLine::getProductId).toList());
        List<Map<String, Object>> priceChanges = new ArrayList<>();
        for (DeliveryLine l : toReceive) {
            receive(d, s, l, prods.get(l.getProductId()), priceChanges);
        }
        if (req.storeMode() != null && !"shelf".equals(req.storeMode())) {
            Map<UUID, Integer> received = new LinkedHashMap<>();
            for (DeliveryLine l : toReceive) {
                if (prods.get(l.getProductId()).isTrackStock()) {
                    received.merge(l.getProductId(), l.getQuantity() + l.getFreeQuantity(), Integer::sum);
                }
            }
            received.forEach((pid, boxes) -> shelfReserve.storeReceipt(pid, boxes, req.storeMode(), "BL " + d.getNumber()));
        }
        for (DeliveryLine l : pending) {
            l.setAwaitingCompletion(true);
            lines.save(l);
        }
        learnSupplierCodes(s, delivered);
        if (order != null) {
            updateOrder(d, toReceive);
        }
        long ttcBefore = d.getTotalTtc();
        recompute(d);
        String what = added.stream().map(l -> prods.get(l.getProductId()).getName() + " ×" + l.getQuantity()
                        + (l.getFreeQuantity() > 0 ? "+" + l.getFreeQuantity() + " UG" : "")
                        + (l.isNotDelivered() ? " (non livré)" : pending.contains(l) ? " (en attente de péremption)" : ""))
                .collect(Collectors.joining(", "));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("number", d.getNumber());
        details.put("supplier", s.getName());
        details.put("added", what);
        details.put("lines", added.size());
        details.put("inStock", toReceive.size());
        details.put("pendingLines", pending.size());
        details.put("notDelivered", added.size() - delivered.size());
        details.put("reason", why);
        details.put("totalTtcBefore", ttcBefore);
        details.put("totalTtc", d.getTotalTtc());
        details.put("priceChanges", priceChanges);
        audit.record("DELIVERY_LINES_ADDED", "Delivery", d.getId(), details);
        productAlerts.onDeliveryValidated(d.getId(), d.getNumber(), s.getName(), toReceive.stream()
                .filter(l -> prods.get(l.getProductId()).isTrackStock())
                .map(l -> new com.igspharma.stock.ProductAlertService.ReceivedLine(l.getProductId(), l.getLotNumber(),
                        l.getExpiryDate(), l.getQuantity() + l.getFreeQuantity()))
                .toList(), wasDormant);
        String by = TenantContext.actorName();
        ownerAlerts.alert("DELIVERY_CORRECTED", "BL complété · " + d.getNumber() + (d.getSupplierReference() == null ? "" : " (" + d.getSupplierReference() + ")"),
                by + " · ajouté : " + what + " · total " + ttcBefore + " → " + d.getTotalTtc() + " F · motif : " + why,
                "/purchasing?tab=purchases",
                "📦 " + ownerAlerts.pharmacyName() + "\nBL " + d.getNumber() + " (" + s.getName() + ") complété par " + by
                        + "\nAjouté : " + what + "\nTotal : " + ttcBefore + " → " + d.getTotalTtc() + " F\nMotif : " + why,
                TenantContext.actorId(), "Delivery", d.getId().toString());
        return get(deliveryId);
    }

    // ================================================================ corbeille

    /** Achats dans la corbeille : supprimés après enregistrement, ou brouillons annulés (les plus récents d'abord). */
    @Transactional(readOnly = true)
    public List<PurchasingDtos.TrashedDelivery> trash() {
        Map<UUID, String> names = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        return deliveries.findByStatus(DeliveryStatus.CANCELLED).stream()
                .sorted(java.util.Comparator.comparing(Delivery::getDeletedAt, java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder()))
                        .thenComparing(Delivery::getDeliveredOn, java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .limit(300)
                .map(d -> new PurchasingDtos.TrashedDelivery(d.getId(), d.getNumber(), d.getSupplierId(), names.get(d.getSupplierId()),
                        d.getSupplierReference(), d.getDeliveredOn(), d.getTotalTtc(),
                        (int) lines.findByDeliveryIdOrderByLineNo(d.getId()).stream().filter(x -> !x.isIgnored()).count(),
                        d.getValidatedAt() != null, d.getDeletedAt(), d.getDeletedBy(), d.getDeleteReason(), d.getValidatedBy()))
                .toList();
    }

    /**
     * Restaure un achat de la corbeille. Achat enregistré : les boîtes de ses lignes reçues rentrent en stock (même lot,
     * même péremption ; une vente au-delà du stock faite entre-temps est régularisée) et la commande rattachée retrouve
     * ses quantités reçues. Brouillon annulé : il redevient brouillon. Refusé si son n° de BL a été repris entre-temps.
     *
     * @return entrées de stock, pour le journal d'audit
     */
    @Transactional
    public List<Map<String, Object>> restoreRecorded(UUID id) {
        Delivery d = load(id);
        if (d.getStatus() != DeliveryStatus.CANCELLED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "L'achat " + d.getNumber() + " n'est pas dans la corbeille");
        }
        Supplier s = supplierService.load(d.getSupplierId());
        if (d.getSupplierReference() != null) {
            for (Delivery other : deliveries.findBySupplierIdAndSupplierReferenceIgnoreCaseAndStatusNot(s.getId(),
                    d.getSupplierReference(), DeliveryStatus.CANCELLED)) {
                if (!other.getId().equals(d.getId())) {
                    throw new ApiException(ErrorCode.DELIVERY_DUPLICATE, "Le n° " + d.getSupplierReference() + " de " + s.getName()
                            + " a été repris par l'achat " + other.getNumber() + " du " + other.getDeliveredOn()
                            + " : restauration impossible (supprimez ou renumérotez d'abord cet achat)");
                }
            }
        }
        List<Map<String, Object>> back = new ArrayList<>();
        boolean recorded = d.getValidatedAt() != null;
        if (recorded) {
            String comment = "Achat " + d.getNumber() + (d.getSupplierReference() == null ? "" : " (" + d.getSupplierReference() + ")")
                    + " restauré depuis la corbeille";
            List<DeliveryLine> received = lines.findByDeliveryIdOrderByLineNo(id).stream()
                    .filter(l -> l.getBatchId() != null && !l.isAwaitingCompletion() && !l.isIgnored() && !l.isNotDelivered()
                            && l.getProductId() != null).toList();
            for (DeliveryLine l : received) {
                Product p = products.findById(l.getProductId()).orElseThrow(() -> ApiException.notFound("Article"));
                int boxes = l.getQuantity() + l.getFreeQuantity();
                if (boxes <= 0) {
                    continue;
                }
                long cost = Math.round((double) l.getUnitPrice() * l.getQuantity() / boxes);
                Batch b = stock.receiveInternal(p, l.getLotNumber(), l.getExpiryDate(), boxes, 0, cost, s.getName(),
                        MovementType.RECEIPT, comment, "DELIVERY_RESTORED", d.getNumber());
                l.setBatchId(b.getId());
                lines.save(l);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("product", p.getName());
                m.put("lot", l.getLotNumber() == null ? "" : l.getLotNumber());
                m.put("boxes", boxes);
                back.add(m);
            }
            if (d.getOrderId() != null && orders.findById(d.getOrderId()).map(o -> o.getStatus() != OrderStatus.CANCELLED).orElse(false)) {
                updateOrder(d, received);
            }
            d.setStatus(DeliveryStatus.VALIDATED);
        } else {
            d.setStatus(DeliveryStatus.DRAFT);
        }
        d.setDeletedAt(null);
        d.setDeletedBy(null);
        d.setDeleteReason(null);
        deliveries.save(d);
        return back;
    }

    @Transactional
    public DeliveryResponse cancel(UUID id) {
        Delivery d = draft(id);
        d.setStatus(DeliveryStatus.CANCELLED);
        d.setDeletedAt(Instant.now());
        d.setDeletedBy(TenantContext.actorName());
        d.setDeleteReason("Brouillon annulé");
        deliveries.save(d);
        audit.record("DELIVERY_CANCELLED", "Delivery", d.getId(), Map.of("number", d.getNumber()));
        return get(id);
    }

    // ================================================================ lecture

    /**
     * Préremplissage d'une ligne de BL saisi à la main : prix cession et prix public de la fiche, TVA, dernière
     * péremption connue (dernier lot reçu, sinon dernier BL), dernier lot et code article chez le fournisseur.
     */
    @Transactional(readOnly = true)
    public PurchasingDtos.LastEntry lastEntry(UUID productId, UUID supplierId) {
        Product p = products.findById(productId).orElseThrow(() -> ApiException.notFound("Article"));
        Object[] last = lines.lastLine(productId).stream().findFirst().orElse(null);
        Batch batch = batches.findByProductIdIn(List.of(productId)).stream()
                .filter(b -> b.getExpiryDate() != null && b.getReceivedAt() != null)
                .max(java.util.Comparator.comparing(Batch::getReceivedAt)).orElse(null);
        LocalDate lineExpiry = last == null || last[2] == null ? null : ((java.sql.Date) last[2]).toLocalDate();
        LocalDate expiry = batch != null ? batch.getExpiryDate() : lineExpiry;
        String lot = batch != null && batch.getLotNumber() != null ? batch.getLotNumber() : last == null ? null : (String) last[1];
        String code = supplierId == null ? null : supplierCodes.codesFor(List.of(productId), supplierId).get(productId);
        return new PurchasingDtos.LastEntry(p.getId(), p.getPurchasePriceBox(), p.getSalePriceBox(),
                p.getVatRate() == null ? BigDecimal.ZERO : p.getVatRate(), expiry, lot, code,
                last == null ? null : ((Number) last[0]).longValue(),
                last == null || last[3] == null ? null : ((java.sql.Date) last[3]).toLocalDate(),
                p.isRetailEnabled(), p.getUnitsPerBox(), p.getRetailUnitLabel(), p.getRetailPrice());
    }

    private static String unitLabel(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    /**
     * Dernière péremption enregistrée de plusieurs articles (même règle que {@link #lastEntry} : dernier lot reçu daté,
     * sinon dernière ligne de BL datée), pour proposer la date au chargement d'un BL ou à la réception d'une commande.
     */
    @Transactional(readOnly = true)
    public List<PurchasingDtos.LastExpiry> lastExpiries(List<UUID> productIds) {
        List<UUID> ids = productIds == null ? List.of() : productIds.stream().filter(Objects::nonNull).distinct().limit(1000).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        List<Object> args = new ArrayList<>(ids);
        args.addAll(ids);
        return jdbc.query("""
                select coalesce(b.product_id, l.product_id), coalesce(b.expiry_date, l.expiry_date),
                       case when b.product_id is not null then b.lot_number else l.lot_number end
                from (select distinct on (product_id) product_id, expiry_date, lot_number from batches
                      where product_id in (%1$s) and expiry_date is not null and not deficit
                      order by product_id, received_at desc) b
                full join (select distinct on (dl.product_id) dl.product_id, dl.expiry_date, dl.lot_number
                           from delivery_lines dl join deliveries d on d.id = dl.delivery_id
                           where dl.product_id in (%1$s) and dl.expiry_date is not null and d.deleted_at is null
                           order by dl.product_id, d.created_at desc, dl.line_no desc) l on l.product_id = b.product_id
                """.formatted(in), (rs, i) -> new PurchasingDtos.LastExpiry(rs.getObject(1, UUID.class),
                rs.getDate(2).toLocalDate(), rs.getString(3)), args.toArray());
    }

    @Transactional(readOnly = true)
    public DeliveryResponse get(UUID id) {
        Delivery d = load(id);
        Supplier s = supplierService.load(d.getSupplierId());
        List<DeliveryLine> ls = lines.findByDeliveryIdOrderByLineNo(id);
        Map<UUID, Product> prods = productsById(ls.stream().map(DeliveryLine::getProductId).filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        PurchaseOrder order = d.getOrderId() == null ? null : orders.findById(d.getOrderId()).orElse(null);
        List<PurchasingDtos.OrderLineResponse> notDelivered = List.of();
        if (order != null && d.getStatus() == DeliveryStatus.DRAFT) {
            Set<UUID> delivered = ls.stream().map(DeliveryLine::getProductId).filter(Objects::nonNull).collect(Collectors.toSet());
            notDelivered = orderLines.findByOrderIdOrderByLineNo(order.getId()).stream()
                    .filter(ol -> !delivered.contains(ol.getProductId()) && ol.getReceivedQty() < ol.getQuantity())
                    .map(ol -> PurchaseOrderService.lineResponse(ol, null)).toList();
        }
        List<DeliveryLineResponse> lineResponses = ls.stream().map(l -> lineResponse(l, prods.get(l.getProductId()))).toList();
        int unmatched = (int) ls.stream().filter(l -> !l.isIgnored() && l.getProductId() == null).count();
        int pending = (int) ls.stream().filter(DeliveryLine::isAwaitingCompletion).count();
        return new DeliveryResponse(d.getId(), d.getNumber(), s.getId(), s.getName(), d.getOrderId(),
                order == null ? null : order.getNumber(), d.getSupplierReference(), d.getDeliveredOn(), d.getStatus(),
                d.getSource(), d.getSourceMediaId(), d.getProfileVersion(), d.getTotalHt(), d.getTotalVat(), d.getTotalTtc(),
                d.getValidatedAt(), d.getValidatedBy(), d.getNotes(), unmatched, pending, lineResponses, notDelivered);
    }

    @Transactional(readOnly = true)
    public PageResponse<DeliveryResponse> search(DeliveryStatus status, UUID supplierId, LocalDate from, LocalDate to,
                                                 Pageable pageable) {
        Map<UUID, String> names = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        org.springframework.data.domain.Page<Delivery> page = deliveries.search(status, supplierId, from, to, pageable);
        Map<UUID, Integer> pending = new java.util.HashMap<>();
        List<UUID> ids = page.getContent().stream().map(Delivery::getId).toList();
        if (!ids.isEmpty()) {
            lines.countAwaiting(ids).forEach(r -> pending.put((UUID) r[0], ((Number) r[1]).intValue()));
        }
        return PageResponse.of(page, d -> new DeliveryResponse(
                d.getId(), d.getNumber(), d.getSupplierId(), names.get(d.getSupplierId()), d.getOrderId(), null,
                d.getSupplierReference(), d.getDeliveredOn(), d.getStatus(), d.getSource(), d.getSourceMediaId(),
                d.getProfileVersion(), d.getTotalHt(), d.getTotalVat(), d.getTotalTtc(), d.getValidatedAt(),
                d.getValidatedBy(), d.getNotes(), 0, pending.getOrDefault(d.getId(), 0), List.of(), List.of()));
    }

    // ============================================================ utilitaires

    private Delivery header(Supplier s, PurchaseOrder order, String reference, LocalDate deliveredOn,
                            DeliverySource source, Integer profileVersion) {
        String ref = reference == null || reference.isBlank() ? null : reference.trim();
        if (ref != null) {
            releaseReference(s, ref, null);
        }
        Delivery d = new Delivery();
        d.setNumber(numbers.next(DocumentNumberService.DocType.BL));
        d.setSupplierId(s.getId());
        d.setOrderId(order == null ? null : order.getId());
        d.setSupplierReference(ref);
        d.setDeliveredOn(deliveredOn == null ? LocalDate.now() : deliveredOn);
        d.setSource(source);
        d.setProfileVersion(profileVersion);
        return d;
    }

    /**
     * Vérifie qu'une référence du fournisseur est libre. Un brouillon saisi à la main resté d'une saisie interrompue
     * (validation refusée, rien en stock) ne doit pas bloquer la nouvelle saisie : il est annulé. Un BL enregistré,
     * ou un BL importé en attente de contrôle, la bloque.
     */
    private void releaseReference(Supplier s, String ref, UUID except) {
        for (Delivery other : deliveries.findBySupplierIdAndSupplierReferenceIgnoreCaseAndStatusNot(s.getId(), ref,
                DeliveryStatus.CANCELLED)) {
            if (other.getId().equals(except)) {
                continue;
            }
            if (other.getStatus() == DeliveryStatus.DRAFT && other.getSource() == DeliverySource.MANUAL) {
                other.setStatus(DeliveryStatus.CANCELLED);
                other.setDeletedAt(Instant.now());
                other.setDeletedBy(TenantContext.actorName());
                other.setDeleteReason("Brouillon remplacé par une nouvelle saisie de la référence " + ref);
                deliveries.saveAndFlush(other);
                audit.record("DELIVERY_CANCELLED", "Delivery", other.getId(), Map.of("number", other.getNumber(),
                        "reason", "Brouillon remplacé par une nouvelle saisie de la référence " + ref));
                continue;
            }
            throw new ApiException(ErrorCode.DELIVERY_DUPLICATE, "Le n° " + ref + " de " + s.getName()
                    + " est déjà utilisé par l'achat " + other.getNumber() + " du " + other.getDeliveredOn()
                    + " : vérifiez le numéro, ou modifiez cet achat");
        }
    }

    private PurchaseOrder orderFor(UUID orderId, Supplier s) {
        PurchaseOrder o = orders.findById(orderId).orElseThrow(() -> ApiException.notFound("Commande"));
        if (!o.getSupplierId().equals(s.getId())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La commande " + o.getNumber() + " est adressée à un autre fournisseur");
        }
        if (o.getStatus() == OrderStatus.CANCELLED || o.getStatus() == OrderStatus.RECEIVED) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "Commande " + o.getNumber() + " : statut " + o.getStatus());
        }
        return o;
    }

    private static DeliveryLine newLine(Delivery d, int no) {
        DeliveryLine l = new DeliveryLine();
        l.setId(UUID.randomUUID());
        l.setDeliveryId(d.getId());
        l.setLineNo(no);
        return l;
    }

    private void apply(DeliveryLine l, DeliveryLineRequest r, Supplier s) {
        if (r.productId() != null) {
            if (!r.productId().equals(l.getProductId())) {
                products.findById(r.productId()).orElseThrow(() -> ApiException.notFound("Article"));
                l.setProductId(r.productId());
                l.setMatchMethod(MatchMethod.MANUAL);
            }
        } else if (l.getProductId() == null && (r.rawCode() != null || r.rawLabel() != null)) {
            resolver.match(r.rawCode(), r.rawLabel(), s.getId(), s.getGlobalSupplierId()).ifPresent(m -> {
                l.setProductId(m.product().getId());
                l.setMatchMethod(m.method());
            });
        }
        if (r.rawCode() != null) {
            l.setRawCode(r.rawCode());
        }
        if (r.rawLabel() != null) {
            l.setRawLabel(r.rawLabel());
        }
        l.setQuantity(r.quantity());
        l.setFreeQuantity(r.freeQuantity() == null ? 0 : r.freeQuantity());
        l.setLotNumber(r.lotNumber());
        l.setExpiryDate(r.expiryDate());
        Product p = l.getProductId() == null ? null : products.findById(l.getProductId()).orElse(null);
        l.setUnitPrice(r.unitPrice() != null ? r.unitPrice() : p != null ? p.getPurchasePriceBox() : 0);
        l.setVatRate(r.vatRate() != null ? r.vatRate() : p != null && p.getVatRate() != null ? p.getVatRate() : BigDecimal.ZERO);
        l.setForRetail(Boolean.TRUE.equals(r.forRetail()));
        l.setRetailPrice(r.retailPrice());
        l.setUnitsPerBox(r.unitsPerBox());
        l.setRetailUnitLabel(unitLabel(r.retailUnitLabel()));
        l.setSalePrice(r.salePrice() == null || r.salePrice() <= 0 ? null : r.salePrice());
        l.setNotDelivered(Boolean.TRUE.equals(r.notDelivered()));
        l.setIgnored(Boolean.TRUE.equals(r.ignored()));
    }

    /** Rattache les lignes du BL aux lignes de la commande (même article). */
    private void linkOrder(Delivery d, PurchaseOrder order) {
        if (order == null) {
            return;
        }
        Map<UUID, PurchaseOrderLine> byProduct = orderLines.findByOrderIdOrderByLineNo(order.getId()).stream()
                .collect(Collectors.toMap(PurchaseOrderLine::getProductId, Function.identity()));
        for (DeliveryLine l : lines.findByDeliveryIdOrderByLineNo(d.getId())) {
            PurchaseOrderLine ol = l.getProductId() == null ? null : byProduct.get(l.getProductId());
            l.setOrderLineId(ol == null ? null : ol.getId());
            l.setOrderedQty(ol == null ? null : ol.getQuantity() - ol.getReceivedQty());
            lines.save(l);
        }
    }

    private void recompute(Delivery d) {
        long ht = 0;
        long vat = 0;
        for (DeliveryLine l : lines.findByDeliveryIdOrderByLineNo(d.getId())) {
            if (l.isIgnored()) {
                continue;
            }
            long amount = l.getUnitPrice() * l.getQuantity();
            ht += amount;
            vat += PurchaseOrderService.vat(amount, l.getVatRate());
        }
        d.setTotalHt(ht);
        d.setTotalVat(vat);
        d.setTotalTtc(ht + vat);
        deliveries.save(d);
    }

    private DeliveryLineResponse lineResponse(DeliveryLine l, Product p) {
        List<String> warnings = new ArrayList<>();
        LocalDate today = LocalDate.now();
        if (l.isIgnored()) {
            warnings.add("Ligne ignorée");
        } else if (l.isNotDelivered()) {
            warnings.add("Non livrée : hors stock, avoir à réclamer au fournisseur");
        } else {
            if (l.isAwaitingCompletion()) {
                warnings.add("En attente de complétion : hors stock tant que la péremption n'est pas renseignée");
            }
            if (p == null) {
                warnings.add("Article non reconnu : le choisir ou le créer");
            } else if (l.getMatchMethod() == MatchMethod.LABEL) {
                warnings.add("Article proposé d'après la désignation : à vérifier");
            }
            if (l.getExpiryDate() == null) {
                warnings.add("Date de péremption manquante");
            } else if (l.getExpiryDate().isBefore(today)) {
                warnings.add("Produit périmé");
            } else if (l.getExpiryDate().isBefore(today.plusMonths(SHORT_EXPIRY_MONTHS))) {
                warnings.add("Péremption courte (moins de " + SHORT_EXPIRY_MONTHS + " mois)");
            }
            if (l.getOrderedQty() != null && l.getQuantity() != l.getOrderedQty()) {
                warnings.add("Quantité différente de la commande (" + l.getOrderedQty() + ")");
            }
            if (p != null && l.getUnitPrice() != p.getPurchasePriceBox() && l.getBatchId() == null) {
                warnings.add("Prix d'achat modifié (" + p.getPurchasePriceBox() + " → " + l.getUnitPrice() + ")");
            }
        }
        return new DeliveryLineResponse(l.getId(), l.getLineNo(), l.getProductId(), p == null ? null : p.getName(),
                l.getRawCode(), l.getRawLabel(), l.getMatchMethod(), l.getQuantity(), l.getFreeQuantity(),
                l.getLotNumber(), l.getExpiryDate(), l.getUnitPrice(), l.getVatRate(), l.getOrderedQty(), l.isForRetail(),
                l.getRetailPrice(), p == null ? null : suggestedRetail(p), p == null ? null : p.getPurchasePriceBox(),
                p != null && l.getUnitPrice() != p.getPurchasePriceBox(), l.isIgnored(), l.getBatchId(),
                l.isAwaitingCompletion(), warnings, l.getSalePrice(), l.isNotDelivered(), l.getUnitsPerBox(), l.getRetailUnitLabel());
    }

    /** Prix du détail proposé : prix de la boîte divisé par le nombre d'unités, arrondi aux 5 F supérieurs. */
    static Long suggestedRetail(Product p) {
        if (p.getUnitsPerBox() <= 1) {
            return null;
        }
        long perUnit = (p.getSalePriceBox() + p.getUnitsPerBox() - 1) / p.getUnitsPerBox();
        return ((perUnit + 4) / 5) * 5;
    }

    private static String labelOf(DeliveryLine l) {
        return "Ligne " + l.getLineNo() + " : " + (l.getRawLabel() != null ? l.getRawLabel() : l.getRawCode());
    }

    private Map<UUID, Product> productsById(Collection<UUID> ids) {
        Map<UUID, Product> out = new HashMap<>();
        if (!ids.isEmpty()) {
            products.findAllById(ids).forEach(p -> out.put(p.getId(), p));
        }
        return out;
    }

    private Delivery draft(UUID id) {
        Delivery d = load(id);
        if (d.getStatus() != DeliveryStatus.DRAFT) {
            throw new ApiException(ErrorCode.PURCHASE_STATE, "BL " + d.getNumber() + " déjà " +
                    (d.getStatus() == DeliveryStatus.VALIDATED ? "validé" : "annulé"));
        }
        return d;
    }

    public Delivery load(UUID id) {
        return deliveries.findById(id).orElseThrow(() -> ApiException.notFound("BL"));
    }
}
