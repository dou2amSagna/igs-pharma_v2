package com.igspharma.stock;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.reference.domain.ReferenceValueRepository;
import com.igspharma.stock.StockDtos.BatchResponse;
import com.igspharma.stock.StockDtos.ExpiryAlert;
import com.igspharma.stock.StockDtos.MovementResponse;
import com.igspharma.stock.StockDtos.ProductStock;
import com.igspharma.stock.StockDtos.ReorderSuggestion;
import com.igspharma.stock.StockDtos.StockLevel;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import com.igspharma.stock.domain.FefoAllocator;
import com.igspharma.stock.domain.StockMovement;
import com.igspharma.stock.domain.StockMovementRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Stock par lot : entrées, ajustements avec motif, déconditionnement (boîte → détail CH),
 * historique des mouvements, alertes (périmés, péremption proche, à commander).
 */
@Service
@RequiredArgsConstructor
public class StockService {

    private final BatchRepository batches;
    private final StockMovementRepository movements;
    private final ProductRepository products;
    private final CatalogService catalog;
    private final ReferenceValueRepository referenceValues;
    private final AuditService audit;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final ShelfReserveService shelfReserve;

    // ---------------------------------------------------------------- lecture

    @Transactional(readOnly = true)
    public ProductStock productStock(UUID productId) {
        Product p = catalog.load(productId);
        List<Batch> list = batches.findByProductFefo(productId);
        var summary = CatalogService.summarize(p, list);
        LocalDate today = LocalDate.now();
        return new ProductStock(p.getId(), p.getName(), p.isRetailEnabled(), p.getUnitsPerBox(), p.getRetailUnitLabel(),
                summary.boxes(), summary.units(), summary.totalUnits(), summary.valueAtCost(), p.getReorderMin(),
                p.getReorderMax(), list.stream().filter(b -> !b.isEmpty()).map(b -> toBatch(b, p, today)).toList());
    }

    @Transactional(readOnly = true)
    public PageResponse<StockLevel> levels(String q, boolean belowMinOnly, Pageable pageable) {
        Page<Product> page = products.search(q == null || q.isBlank() ? null : q.trim(), null, null,
                ProductStatus.ACTIVE, null, null, pageable);
        Map<UUID, List<Batch>> by = batches.findByProductIdIn(page.getContent().stream().map(Product::getId).toList())
                .stream().collect(Collectors.groupingBy(Batch::getProductId));
        List<StockLevel> levels = page.getContent().stream().map(p -> {
            List<Batch> list = by.getOrDefault(p.getId(), List.of());
            var s = CatalogService.summarize(p, list);
            LocalDate next = list.stream().filter(b -> !b.isEmpty() && b.getExpiryDate() != null)
                    .map(Batch::getExpiryDate).min(Comparator.naturalOrder()).orElse(null);
            return new StockLevel(p.getId(), p.getName(), p.getDci(), s.boxes(), s.units(), s.totalUnits(),
                    s.valueAtCost(), p.getReorderMin(), p.getReorderMax(), s.boxes() <= p.getReorderMin() && p.getReorderMin() > 0,
                    next);
        }).filter(l -> !belowMinOnly || l.belowMin()).toList();
        return new PageResponse<>(levels, page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    @Transactional(readOnly = true)
    public PageResponse<MovementResponse> movements(UUID productId, MovementType type, Instant from, Instant to,
                                                    Pageable pageable) {
        Page<StockMovement> page = movements.search(productId, type, from, to, pageable);
        Map<UUID, Product> prods = products.findAllById(page.getContent().stream().map(StockMovement::getProductId)
                .distinct().toList()).stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<UUID, Batch> bats = batches.findAllById(page.getContent().stream().map(StockMovement::getBatchId)
                .filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        return PageResponse.of(page, m -> new MovementResponse(m.getId(), m.getProductId(),
                prods.containsKey(m.getProductId()) ? prods.get(m.getProductId()).getName() : null, m.getBatchId(),
                m.getBatchId() != null && bats.containsKey(m.getBatchId()) ? bats.get(m.getBatchId()).getLotNumber() : null,
                m.getMovementType(), m.getBoxesDelta(), m.getUnitsDelta(), m.getReason(), m.getComment(),
                m.getReferenceType(), m.getReferenceId(), m.getUserName(), m.getCreatedAt()));
    }

    // -------------------------------------------------------------- écritures

    /** Entrée d'un lot : fusion avec un lot identique (même numéro et même date) s'il existe. */
    @Transactional
    public ProductStock receive(StockDtos.ReceiptRequest req) {
        Product p = catalog.load(req.productId());
        if (req.boxes() == 0 && req.units() == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Quantité nulle");
        }
        if (req.units() > 0 && !p.isRetailEnabled()) {
            throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED);
        }
        MovementType type = req.type() == null ? MovementType.RECEIPT : req.type();
        if (type != MovementType.RECEIPT && type != MovementType.OPENING) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type d'entrée invalide");
        }
        Batch b = receiveInternal(p, req.lotNumber(), req.expiryDate(), req.boxes(), req.units(),
                req.purchasePriceBox(), req.supplierName(), type, req.comment(), "MANUAL", req.referenceId());
        audit.record("STOCK_" + type.name(), "Product", p.getId(), Map.of("batch", String.valueOf(b.getLotNumber()),
                "boxes", req.boxes(), "units", req.units()));
        return productStock(p.getId());
    }

    /** Entrée d'un lot sans audit unitaire (utilisée aussi par les imports et la réception des BL). */
    public Batch receiveInternal(Product p, String lotNumber, java.time.LocalDate expiryDate, int boxes, int units,
                                 Long purchasePriceBox, String supplierName, MovementType type, String comment,
                                 String refType, String refId) {
        List<Batch> locked = batches.lockByProductFefo(p.getId());
        Batch b = locked.stream()
                .filter(x -> !x.isDeficit() && Objects.equals(x.getLotNumber(), blank(lotNumber))
                        && Objects.equals(x.getExpiryDate(), expiryDate))
                .findFirst().orElseGet(() -> {
                    Batch n = new Batch();
                    n.setProductId(p.getId());
                    n.setLotNumber(blank(lotNumber));
                    n.setExpiryDate(expiryDate);
                    return n;
                });
        b.setSealedBoxes(b.getSealedBoxes() + boxes);
        b.setLooseUnits(b.getLooseUnits() + units);
        normalizeLoose(b, p);
        if (purchasePriceBox != null) {
            b.setPurchasePriceBox(purchasePriceBox);
        } else if (b.getPurchasePriceBox() == 0) {
            b.setPurchasePriceBox(p.getPurchasePriceBox());
        }
        if (supplierName != null) {
            b.setSupplierName(supplierName);
        }
        batches.save(b);
        record(p.getId(), b.getId(), type, boxes, units, null, comment, refType, refId);
        settleShortfall(p, b, locked, refType, refId);
        return b;
    }

    /**
     * Ventes faites au-delà du stock (lot « à régulariser ») soldées par un lot qui vient d'entrer : la quantité passe
     * du lot reçu au lot à régulariser (le total de l'article ne change pas, le stock négatif disparaît).
     */
    private void settleShortfall(Product p, Batch from, List<Batch> locked, String refType, String refId) {
        if (from.isDeficit() || from.isBlocked()) {
            return;
        }
        Batch d = locked.stream().filter(Batch::hasShortfall).findFirst().orElse(null);
        if (d == null) {
            return;
        }
        int upb = p.effectiveUnitsPerBox();
        int boxes = Math.max(0, Math.min(-d.getSealedBoxes(), from.getSealedBoxes()));
        int opened = 0;
        int units = 0;
        if (d.getLooseUnits() < 0 && p.isRetailEnabled() && upb > 1) {
            int need = -d.getLooseUnits();
            int fromLoose = Math.min(need, from.getLooseUnits());
            int rest = need - fromLoose;
            opened = Math.min(from.getSealedBoxes() - boxes, (rest + upb - 1) / upb);
            units = fromLoose + Math.min(rest, opened * upb);
        }
        if (boxes == 0 && units == 0) {
            return;
        }
        from.setSealedBoxes(from.getSealedBoxes() - boxes - opened);
        from.setLooseUnits(from.getLooseUnits() + opened * upb - units);
        d.setSealedBoxes(d.getSealedBoxes() + boxes);
        d.setLooseUnits(d.getLooseUnits() + units);
        batches.save(from);
        batches.save(d);
        String comment = "Vente au-delà du stock régularisée";
        if (opened > 0) {
            record(p.getId(), from.getId(), MovementType.DECONDITION, -opened, opened * upb, null,
                    "Déconditionnement automatique", refType, refId);
        }
        record(p.getId(), from.getId(), MovementType.REGULARIZATION, -boxes, -units, null, comment, refType, refId);
        record(p.getId(), d.getId(), MovementType.REGULARIZATION, boxes, units, null, comment, refType, refId);
    }

    /** Lot « à régulariser » de l'article (créé à la première vente au-delà du stock). */
    private Batch deficitBatch(Product p, List<Batch> locked) {
        return locked.stream().filter(Batch::isDeficit).findFirst()
                .or(() -> batches.findByProductFefo(p.getId()).stream().filter(Batch::isDeficit).findFirst())
                .orElseGet(() -> {
            Batch n = new Batch();
            n.setProductId(p.getId());
            n.setDeficit(true);
            n.setPurchasePriceBox(p.getPurchasePriceBox());
            return batches.save(n);
        });
    }

    @Transactional
    public ProductStock adjust(StockDtos.AdjustmentRequest req) {
        Product p = catalog.load(req.productId());
        if (!referenceValues.existsByListTypeAndCode("ADJUSTMENT_REASON", req.reason())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif d'ajustement inconnu : " + req.reason());
        }
        if (req.boxesDelta() == 0 && req.unitsDelta() == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ajustement nul");
        }
        if (req.unitsDelta() != 0 && !p.isRetailEnabled()) {
            throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED);
        }
        List<Batch> locked = batches.lockByProductFefo(p.getId());
        if (req.batchId() != null) {
            Batch b = locked.stream().filter(x -> x.getId().equals(req.batchId())).findFirst()
                    .orElseThrow(() -> ApiException.notFound("Lot"));
            applyDelta(p, b, req.boxesDelta(), req.unitsDelta());
            record(p.getId(), b.getId(), MovementType.ADJUSTMENT, req.boxesDelta(), req.unitsDelta(), req.reason(),
                    req.comment(), null, null);
            if (req.boxesDelta() > 0 || req.unitsDelta() > 0) {
                settleShortfall(p, b, locked, null, null);
            }
        } else {
            if (req.boxesDelta() > 0 || req.unitsDelta() > 0) {
                // sans lot : seule la remise à niveau d'un stock négatif (vente au-delà du stock) est permise
                Batch d = locked.stream().filter(Batch::hasShortfall).findFirst().orElse(null);
                if (d == null || req.boxesDelta() < 0 || req.unitsDelta() < 0 || req.boxesDelta() > -d.getSealedBoxes()
                        || req.unitsDelta() > -d.getLooseUnits()) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Une entrée positive doit préciser le lot");
                }
                applyDelta(p, d, req.boxesDelta(), req.unitsDelta());
                record(p.getId(), d.getId(), MovementType.ADJUSTMENT, req.boxesDelta(), req.unitsDelta(), req.reason(),
                        req.comment(), null, null);
                audit.record("STOCK_ADJUSTED", "Product", p.getId(), Map.of("boxesDelta", req.boxesDelta(),
                        "unitsDelta", req.unitsDelta(), "reason", req.reason()));
                return productStock(p.getId());
            }
            removeFefo(p, locked, -req.boxesDelta(), -req.unitsDelta(), MovementType.ADJUSTMENT, req.reason(),
                    req.comment(), null, null, LocalDate.MIN);
        }
        audit.record("STOCK_ADJUSTED", "Product", p.getId(), Map.of("boxesDelta", req.boxesDelta(),
                "unitsDelta", req.unitsDelta(), "reason", req.reason()));
        return productStock(p.getId());
    }

    /**
     * Met le stock total de l'article à {@code targetUnits} (unités au détail ; boîtes sans vente au détail), sans
     * garde-fou : régularisation d'un écart compté. Une entrée solde d'abord le stock négatif (lot « à régulariser »)
     * puis va sur le lot le plus récent non bloqué (créé s'il n'y en a aucun) ; une sortie prend les unités en vrac puis
     * les boîtes, du lot le plus proche de la péremption au plus lointain, lots bloqués en dernier. Rend l'écart appliqué.
     *
     * @param target stock voulu selon le stock actuel (lu sous verrou), ramené à zéro s'il est négatif
     */
    @Transactional
    public int setTotalUnits(UUID productId, java.util.function.IntUnaryOperator target, String reason, String comment,
                             String refType, String refId) {
        return setTotalUnits(catalog.load(productId), target, reason, comment, refType, refId);
    }

    public int setTotalUnits(Product p, java.util.function.IntUnaryOperator target, String reason, String comment,
                             String refType, String refId) {
        int upb = p.effectiveUnitsPerBox();
        List<Batch> locked = batches.lockByProductFefo(p.getId());
        int current = locked.stream().mapToInt(b -> b.getSealedBoxes() * upb + b.getLooseUnits()).sum();
        int targetUnits = Math.max(0, target.applyAsInt(current));
        int delta = targetUnits - current;
        if (delta > 0) {
            int rest = delta;
            for (Batch d : locked) {
                int neg = -(d.getSealedBoxes() * upb + d.getLooseUnits());
                if (!d.isDeficit() || neg <= 0 || rest == 0) {
                    continue;
                }
                int left = neg - Math.min(rest, neg);
                rest -= neg - left;
                setLot(p, d, -(left / upb), -(left % upb), MovementType.ADJUSTMENT, reason, comment, refType, refId);
            }
            if (rest > 0) {
                LocalDate today = LocalDate.now();
                Batch b = locked.stream().filter(x -> !x.isDeficit() && !x.isBlocked())
                        .max(Comparator.comparing((Batch x) -> x.getExpiryDate() == null || !x.getExpiryDate().isBefore(today))
                                .thenComparing(Batch::getExpiryDate, Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(Batch::getReceivedAt))
                        .orElseGet(() -> {
                            Batch n = new Batch();
                            n.setProductId(p.getId());
                            n.setPurchasePriceBox(p.getPurchasePriceBox());
                            return n;
                        });
                setLot(p, b, b.getSealedBoxes() + rest / upb, b.getLooseUnits() + rest % upb, MovementType.ADJUSTMENT,
                        reason, comment, refType, refId);
            }
        } else if (delta < 0) {
            int need = -delta;
            List<Batch> order = locked.stream().filter(x -> !x.isDeficit())
                    .sorted(Comparator.comparing(Batch::isBlocked)).toList(); // tri stable : FEFO gardé
            for (Batch b : order) {
                int inLot = b.getSealedBoxes() * upb + b.getLooseUnits();
                if (need == 0 || inLot <= 0) {
                    continue;
                }
                int take = Math.min(need, inLot);
                need -= take;
                int fromLoose = Math.min(take, Math.max(0, b.getLooseUnits()));
                int rest = take - fromLoose;
                int boxesOut = rest / upb;
                int partial = rest % upb;
                if (partial > 0) {
                    // boîte ouverte pour sortir le reste au détail
                    b.setSealedBoxes(b.getSealedBoxes() - 1);
                    b.setLooseUnits(b.getLooseUnits() + upb);
                    record(p.getId(), b.getId(), MovementType.DECONDITION, -1, upb, null, "Déconditionnement automatique",
                            refType, refId);
                }
                setLot(p, b, b.getSealedBoxes() - boxesOut, b.getLooseUnits() - fromLoose - partial, MovementType.ADJUSTMENT,
                        reason, comment, refType, refId);
            }
        }
        if (delta != 0) {
            audit.record("STOCK_ADJUSTED", "Product", p.getId(), Map.of("unitsDelta", delta, "targetUnits", targetUnits,
                    "reason", reason == null ? "" : reason));
        }
        return delta;
    }

    /** Nouvelles quantités d'un lot, mouvement tracé pour la différence. */
    private void setLot(Product p, Batch b, int sealed, int loose, MovementType type, String reason, String comment,
                        String refType, String refId) {
        int db = sealed - b.getSealedBoxes();
        int du = loose - b.getLooseUnits();
        b.setSealedBoxes(sealed);
        b.setLooseUnits(loose);
        batches.save(b);
        if (db != 0 || du != 0) {
            record(p.getId(), b.getId(), type, db, du, reason, comment, refType, refId);
        }
    }

    @Transactional
    public ProductStock decondition(StockDtos.DeconditionRequest req) {
        Batch b = batches.findById(req.batchId()).orElseThrow(() -> ApiException.notFound("Lot"));
        Product p = catalog.load(b.getProductId());
        List<Batch> lots = batches.lockByProductFefo(p.getId());
        if (!p.isRetailEnabled()) {
            throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED);
        }
        if (b.isDeficit()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Lot à régulariser : aucune boîte à ouvrir");
        }
        if (b.getSealedBoxes() < req.boxes()) {
            throw new ApiException(ErrorCode.STOCK_INSUFFICIENT, "Pas assez de boîtes scellées dans ce lot");
        }
        // on finit la boîte entamée avant d'en ouvrir une autre : ouvrir quand même demande une confirmation
        int opened = lots.stream().filter(x -> !x.isDeficit()).mapToInt(x -> Math.max(0, x.getLooseUnits())).sum();
        if (opened > 0 && !Boolean.TRUE.equals(req.force())) {
            throw new ApiException(ErrorCode.OPENED_BOX_PENDING, "Une boîte entamée n'est pas finie (il reste " + opened + " "
                    + unitLabel(p, opened) + ") : finissez-la avant d'en ouvrir une autre",
                    com.igspharma.common.api.GlobalExceptionHandler.details("openedUnits", opened, "boxes", req.boxes()));
        }
        int units = req.boxes() * p.getUnitsPerBox();
        b.setSealedBoxes(b.getSealedBoxes() - req.boxes());
        b.setLooseUnits(b.getLooseUnits() + units);
        batches.save(b);
        record(p.getId(), b.getId(), MovementType.DECONDITION, -req.boxes(), units, null, null, null, null);
        audit.record("STOCK_DECONDITIONED", "Product", p.getId(), Map.of("batch", b.getId().toString(),
                "boxes", req.boxes(), "units", units, "alreadyOpenedUnits", opened));
        return productStock(p.getId());
    }

    /** « plaquette(s) », « unité(s) »... pour les messages. */
    private static String unitLabel(Product p, int n) {
        String l = p.getRetailUnitLabel() == null || p.getRetailUnitLabel().isBlank() ? "unité" : p.getRetailUnitLabel().trim();
        return n > 1 && !l.matches(".*[sxz]$") ? l + "s" : l;
    }

    /**
     * Sortie FEFO (boîtes puis unités) sur des lots déjà verrouillés. Utilisé par les ajustements,
     * l'inventaire et, plus tard, la caisse.
     *
     * @param today lots expirés avant cette date ignorés ({@link LocalDate#MIN} pour tout inclure)
     */
    public List<Taken> removeFefo(Product p, List<Batch> locked, int boxes, int units, MovementType type, String reason,
                                  String comment, String refType, String refId, LocalDate today) {
        return removeFefo(p, locked, boxes, units, type, reason, comment, refType, refId, today, false);
    }

    /**
     * @param allowNegative vente au-delà du stock acceptée (« Vendre quand même ») : ce qui manque est porté par le lot
     *                      « à régulariser » de l'article (stock négatif), soldé par la prochaine entrée
     */
    public List<Taken> removeFefo(Product p, List<Batch> locked, int boxes, int units, MovementType type, String reason,
                                  String comment, String refType, String refId, LocalDate today, boolean allowNegative) {
        List<Taken> taken = new ArrayList<>();
        if (boxes > 0) {
            taken.addAll(removeMode(p, locked, SaleMode.BOX, boxes, type, reason, comment, refType, refId, today, allowNegative));
        }
        if (units > 0) {
            taken.addAll(removeMode(p, locked, SaleMode.UNIT, units, type, reason, comment, refType, refId, today, allowNegative));
        }
        return taken;
    }

    /**
     * Prélèvement effectif sur un lot (pour la traçabilité des ventes et les retours).
     *
     * @param outOfStock quantité prise au-delà du stock (lot « à régulariser »)
     */
    public record Taken(UUID batchId, String lotNumber, LocalDate expiryDate, int boxes, int units, int boxesOpened,
                        long boxCost, boolean outOfStock) {
    }

    /**
     * Remise en stock (annulation, retour client) sur le lot d'origine s'il existe encore, sinon sur un
     * nouveau lot portant le même numéro et la même date. Une quantité vendue au-delà du stock revient d'abord sur ce
     * qui reste à régulariser ; le surplus (déjà régularisé par une entrée) va sur le dernier lot reçu.
     */
    public Batch restore(Product p, UUID batchId, String lotNumber, LocalDate expiryDate, int boxes, int units,
                         MovementType type, String reason, String refType, String refId) {
        Batch b = batchId == null ? null : batches.findById(batchId).orElse(null);
        if (b != null && b.isDeficit()) {
            int u = p.isRetailEnabled() ? units : 0;
            int bx = Math.max(0, Math.min(boxes, -b.getSealedBoxes()));
            int ux = Math.max(0, Math.min(u, -b.getLooseUnits()));
            if (bx > 0 || ux > 0) {
                b.setSealedBoxes(b.getSealedBoxes() + bx);
                b.setLooseUnits(b.getLooseUnits() + ux);
                batches.save(b);
                record(p.getId(), b.getId(), type, bx, ux, reason, null, refType, refId);
            }
            boxes -= bx;
            units = u - ux;
            if (boxes == 0 && units == 0) {
                return b;
            }
            b = batches.lockByProductFefo(p.getId()).stream().filter(x -> !x.isDeficit() && !x.isBlocked())
                    .max(Comparator.comparing(Batch::getReceivedAt)).orElse(null);
            lotNumber = null;
            expiryDate = null;
        }
        if (b == null) {
            b = new Batch();
            b.setProductId(p.getId());
            b.setLotNumber(lotNumber);
            b.setExpiryDate(expiryDate);
            b.setPurchasePriceBox(p.getPurchasePriceBox());
        }
        b.setSealedBoxes(b.getSealedBoxes() + boxes);
        b.setLooseUnits(b.getLooseUnits() + (p.isRetailEnabled() ? units : 0));
        batches.save(b);
        record(p.getId(), b.getId(), type, boxes, p.isRetailEnabled() ? units : 0, reason, null, refType, refId);
        return b;
    }

    private List<Taken> removeMode(Product p, List<Batch> locked, SaleMode mode, int qty, MovementType type,
                                   String reason, String comment, String refType, String refId, LocalDate today,
                                   boolean allowNegative) {
        // un lot bloqué (rappel, défaut) n'est jamais vendu ; il sort par retour fournisseur ou destruction
        List<FefoAllocator.BatchState> states = locked.stream()
                .filter(b -> !b.isDeficit())
                .filter(b -> type != MovementType.SALE || !b.isBlocked())
                .map(b -> new FefoAllocator.BatchState(b.getId(), b.getExpiryDate(), b.getSealedBoxes(), b.getLooseUnits()))
                .toList();
        Map<UUID, Batch> byId = locked.stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        List<Taken> taken = new ArrayList<>();
        FefoAllocator.Result r = allowNegative
                ? FefoAllocator.allocateAvailable(states, mode, qty, p.effectiveUnitsPerBox(), today)
                : new FefoAllocator.Result(FefoAllocator.allocate(states, mode, qty, p.effectiveUnitsPerBox(), today), 0);
        for (FefoAllocator.Allocation a : r.allocations()) {
            Batch b = byId.get(a.batchId());
            long boxCost = b.getPurchasePriceBox() > 0 ? b.getPurchasePriceBox() : p.getPurchasePriceBox();
            taken.add(new Taken(b.getId(), b.getLotNumber(), b.getExpiryDate(), a.boxesTaken(), a.unitsTaken(),
                    a.boxesOpened(), boxCost, false));
            if (mode == SaleMode.BOX) {
                b.setSealedBoxes(b.getSealedBoxes() - a.boxesTaken());
                record(p.getId(), b.getId(), type, -a.boxesTaken(), 0, reason, comment, refType, refId);
            } else {
                if (a.boxesOpened() > 0) {
                    b.setSealedBoxes(b.getSealedBoxes() - a.boxesOpened());
                    b.setLooseUnits(b.getLooseUnits() + a.boxesOpened() * p.getUnitsPerBox());
                    record(p.getId(), b.getId(), MovementType.DECONDITION, -a.boxesOpened(),
                            a.boxesOpened() * p.getUnitsPerBox(), null, "Déconditionnement automatique", refType, refId);
                }
                b.setLooseUnits(b.getLooseUnits() - a.unitsTaken());
                record(p.getId(), b.getId(), type, 0, -a.unitsTaken(), reason, comment, refType, refId);
            }
            batches.save(b);
        }
        if (r.missing() > 0) {
            // vente au-delà du stock : le manque passe en stock négatif, régularisé à la prochaine entrée
            Batch d = deficitBatch(p, locked);
            int missing = r.missing();
            boolean box = mode == SaleMode.BOX;
            d.setSealedBoxes(d.getSealedBoxes() - (box ? missing : 0));
            d.setLooseUnits(d.getLooseUnits() - (box ? 0 : missing));
            batches.save(d);
            record(p.getId(), d.getId(), type, box ? -missing : 0, box ? 0 : -missing, reason,
                    comment != null ? comment : "Vendu au-delà du stock (à régulariser)", refType, refId);
            taken.add(new Taken(d.getId(), null, null, box ? missing : 0, box ? 0 : missing, 0,
                    p.getPurchasePriceBox(), true));
        }
        return taken;
    }

    /** Sortie d'un lot précis (retour fournisseur, destruction) ; le lot doit être verrouillé par l'appelant. */
    public Batch removeFromBatch(Product p, UUID batchId, int boxes, int units, MovementType type, String reason,
                                 String comment, String refType, String refId) {
        Batch b = batches.lockByProductFefo(p.getId()).stream().filter(x -> x.getId().equals(batchId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Lot"));
        if (b.isDeficit()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Lot « à régulariser » (vente au-delà du stock) : aucune sortie possible");
        }
        applyDelta(p, b, -boxes, -units);
        record(p.getId(), b.getId(), type, -boxes, -units, reason, comment, refType, refId);
        return b;
    }

    private void applyDelta(Product p, Batch b, int boxesDelta, int unitsDelta) {
        int boxes = b.getSealedBoxes() + boxesDelta;
        int units = b.getLooseUnits() + unitsDelta;
        if (b.isDeficit() && (boxes > 0 || units > 0 || boxesDelta < 0 || unitsDelta < 0)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le lot « à régulariser » (vente au-delà du stock) ne peut "
                    + "que revenir à zéro : pour une sortie, choisissez un lot en stock");
        }
        if (!b.isDeficit() && (boxes < 0 || units < 0)) {
            throw new ApiException(ErrorCode.STOCK_INSUFFICIENT, "Quantité insuffisante dans ce lot");
        }
        b.setSealedBoxes(boxes);
        b.setLooseUnits(units);
        normalizeLoose(b, p);
        batches.save(b);
    }

    /** Les unités en vrac formant des boîtes complètes restent des unités (boîtes ouvertes). */
    private static void normalizeLoose(Batch b, Product p) {
        if (!p.isRetailEnabled()) {
            b.setLooseUnits(0);
        }
    }

    public StockMovement record(UUID productId, UUID batchId, MovementType type, int boxesDelta, int unitsDelta,
                                String reason, String comment, String refType, String refId) {
        StockMovement m = new StockMovement();
        m.setProductId(productId);
        m.setBatchId(batchId);
        m.setMovementType(type);
        m.setBoxesDelta(boxesDelta);
        m.setUnitsDelta(unitsDelta);
        m.setReason(reason);
        m.setComment(comment);
        m.setReferenceType(refType);
        m.setReferenceId(refId);
        m.setUserId(TenantContext.actorId());
        m.setUserName(TenantContext.actorName());
        StockMovement saved = movements.save(m);
        // une sortie peut prendre des boîtes rangées en réserve : la réserve est recalée en fin de transaction
        if (boxesDelta < 0 || unitsDelta < 0) {
            shelfReserve.clampAfterExitLater(productId);
        }
        return saved;
    }

    // ---------------------------------------------------------------- alertes

    @Transactional(readOnly = true)
    public List<ExpiryAlert> expired() {
        return alerts(batches.findExpiredWithStock(LocalDate.now()));
    }

    @Transactional(readOnly = true)
    public List<ExpiryAlert> expiring(int days) {
        LocalDate today = LocalDate.now();
        return alerts(batches.findExpiringWithStock(today, today.plusDays(days)));
    }

    /** Articles à risque : péremption proche, triés par valeur à risque décroissante. */
    @Transactional(readOnly = true)
    public List<ExpiryAlert> atRisk(int days) {
        List<ExpiryAlert> list = new ArrayList<>(expiring(days));
        list.sort(Comparator.comparingLong(ExpiryAlert::valueAtCost).reversed());
        return list;
    }

    @Transactional(readOnly = true)
    public List<ExpiryAlert> withoutExpiry() {
        return alerts(batches.findWithoutExpiry());
    }

    /** Articles à commander : stock ≤ minimum ; quantité suggérée = maximum - stock. */
    @Transactional(readOnly = true)
    public List<ReorderSuggestion> toOrder() {
        List<Product> active = products.findByStatus(ProductStatus.ACTIVE).stream()
                .filter(p -> p.isTrackStock() && p.getReorderMin() > 0).toList();
        Map<UUID, List<Batch>> by = batches.findByProductIdIn(active.stream().map(Product::getId).toList()).stream()
                .collect(Collectors.groupingBy(Batch::getProductId));
        LocalDate today = LocalDate.now();
        List<ReorderSuggestion> out = new ArrayList<>();
        for (Product p : active) {
            int boxes = by.getOrDefault(p.getId(), List.of()).stream().filter(b -> !b.isExpired(today))
                    .mapToInt(Batch::getSealedBoxes).sum();
            if (boxes <= p.getReorderMin()) {
                int suggested = Math.max(p.getReorderMax() - boxes, p.getReorderMin() - boxes + 1);
                out.add(new ReorderSuggestion(p.getId(), p.getName(), p.getDci(), boxes, p.getReorderMin(),
                        p.getReorderMax(), suggested, suggested * p.getPurchasePriceBox()));
            }
        }
        out.sort(Comparator.comparing(ReorderSuggestion::productName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private List<ExpiryAlert> alerts(List<Batch> list) {
        Map<UUID, Product> prods = products.findAllById(list.stream().map(Batch::getProductId).distinct().toList())
                .stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        LocalDate today = LocalDate.now();
        return list.stream().filter(b -> prods.containsKey(b.getProductId())).map(b -> {
            Product p = prods.get(b.getProductId());
            long boxCost = b.getPurchasePriceBox() > 0 ? b.getPurchasePriceBox() : p.getPurchasePriceBox();
            long value = b.getSealedBoxes() * boxCost + Math.round((double) b.getLooseUnits() * boxCost / p.effectiveUnitsPerBox());
            long days = b.getExpiryDate() == null ? Long.MAX_VALUE : ChronoUnit.DAYS.between(today, b.getExpiryDate());
            return new ExpiryAlert(p.getId(), p.getName(), b.getId(), b.getLotNumber(), b.getExpiryDate(),
                    days == Long.MAX_VALUE ? -1 : days, b.getSealedBoxes(), b.getLooseUnits(), value);
        }).toList();
    }

    private static BatchResponse toBatch(Batch b, Product p, LocalDate today) {
        Long days = b.getExpiryDate() == null ? null : ChronoUnit.DAYS.between(today, b.getExpiryDate());
        return new BatchResponse(b.getId(), b.getLotNumber(), b.getExpiryDate(), b.getSealedBoxes(), b.getLooseUnits(),
                b.totalUnits(p.effectiveUnitsPerBox()), b.getPurchasePriceBox(), b.getSupplierName(), b.getReceivedAt(),
                b.isExpired(today), days, b.isBlocked(), b.getBlockedReason(), b.getBlockedAt(), b.getBlockedBy(),
                b.isDeficit());
    }

    // ------------------------------------------------------------------ lots bloqués et traçabilité

    /**
     * Bloque ou débloque un lot (rappel de lot, suspicion de défaut, contrôle qualité). Un lot bloqué
     * reste en stock mais n'est jamais pris par une vente : il sort par un retour fournisseur ou une
     * destruction.
     */
    @Transactional
    public BatchResponse block(UUID batchId, StockDtos.BlockRequest req) {
        Batch b = batches.findById(batchId).orElseThrow(() -> ApiException.notFound("Lot"));
        Product p = catalog.load(b.getProductId());
        if (req.blocked() && blank(req.reason()) == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif du blocage obligatoire");
        }
        if (b.isBlocked() != req.blocked()) {
            b.setBlocked(req.blocked());
            b.setBlockedReason(req.blocked() ? req.reason().trim() : null);
            b.setBlockedAt(req.blocked() ? java.time.Instant.now() : null);
            b.setBlockedBy(req.blocked() ? TenantContext.actorName() : null);
            batches.save(b);
            audit.record(req.blocked() ? "BATCH_BLOCKED" : "BATCH_UNBLOCKED", "Batch", b.getId(),
                    Map.of("product", p.getName(), "lot", b.getLotNumber() == null ? "" : b.getLotNumber(),
                            "reason", req.reason() == null ? "" : req.reason()));
        }
        return toBatch(b, p, LocalDate.now());
    }

    /**
     * Corrige la date de péremption d'un lot (date mal saisie au BL, lue sur les boîtes au rayon) : les quantités ne
     * bougent pas ; l'ancienne date est gardée dans le journal d'audit. Le prochain lot vendu (FEFO) suit la nouvelle date.
     */
    @Transactional
    public BatchResponse changeExpiry(UUID batchId, StockDtos.ExpiryRequest req) {
        Batch b = batches.findById(batchId).orElseThrow(() -> ApiException.notFound("Lot"));
        Product p = catalog.load(b.getProductId());
        if (b.isDeficit()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Stock à régulariser : il n'a pas de date de péremption");
        }
        LocalDate d = req.expiryDate();
        if (d.getYear() < 2000 || d.getYear() > 2100) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Date de péremption invalide : " + d);
        }
        LocalDate before = b.getExpiryDate();
        String lot = req.lotNumber() == null ? b.getLotNumber() : blank(req.lotNumber());
        if (!d.equals(before) || !Objects.equals(lot, b.getLotNumber())) {
            String lotBefore = b.getLotNumber();
            b.setExpiryDate(d);
            b.setLotNumber(lot);
            batches.save(b);
            Map<String, Object> details = new java.util.LinkedHashMap<>();
            details.put("product", p.getName());
            details.put("lot", lot == null ? "" : lot);
            details.put("before", before == null ? "" : before.toString());
            details.put("after", d.toString());
            if (!Objects.equals(lot, lotBefore)) {
                details.put("lotBefore", lotBefore == null ? "" : lotBefore);
            }
            if (blank(req.reason()) != null) {
                details.put("reason", req.reason().trim());
            }
            audit.record("BATCH_EXPIRY_CHANGED", "Batch", b.getId(), details);
        }
        return toBatch(b, p, LocalDate.now());
    }

    /** Ventes qui ont pris des boîtes ou des unités de ce lot (traçabilité inverse pour un rappel). */
    @Transactional(readOnly = true)
    public StockDtos.LotTrace lotSales(UUID batchId) {
        Batch b = batches.findById(batchId).orElseThrow(() -> ApiException.notFound("Lot"));
        Product p = catalog.load(b.getProductId());
        List<StockDtos.LotSale> list = jdbc.query("""
                select s.id, s.number, coalesce(s.completed_at, s.created_at) as d, s.customer_name, s.customer_phone,
                       s.cashier_name, s.status,
                       sum(coalesce((a ->> 'boxes')::int, 0)) as boxes, sum(coalesce((a ->> 'units')::int, 0)) as units
                from sale_lines l join sales s on s.id = l.sale_id
                     cross join lateral jsonb_array_elements(coalesce(l.allocations, '[]'::jsonb)) a
                where l.product_id = ? and a ->> 'batchId' = ?
                group by s.id, s.number, d, s.customer_name, s.customer_phone, s.cashier_name, s.status
                order by d desc
                """, (rs, i) -> new StockDtos.LotSale(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getTimestamp(3).toInstant(), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(8),
                rs.getInt(9), rs.getString(7)), p.getId(), b.getId().toString());
        int boxes = list.stream().filter(s -> "COMPLETED".equals(s.status())).mapToInt(StockDtos.LotSale::boxes).sum();
        int units = list.stream().filter(s -> "COMPLETED".equals(s.status())).mapToInt(StockDtos.LotSale::units).sum();
        return new StockDtos.LotTrace(toBatch(b, p, LocalDate.now()), p.getName(), boxes, units, list);
    }

    // ------------------------------------------------------------------ achat supprimé, ventes au-delà du stock

    /**
     * Sort du stock les boîtes entrées par un achat supprimé : d'abord sur le lot de l'achat, puis sur les autres lots
     * vendables (FEFO) ; si l'article a déjà été vendu, le reste passe en stock négatif (lot « à régulariser »).
     * Mouvement de réception négatif (annulation de l'entrée).
     *
     * @return boîtes passées en stock négatif
     */
    public int withdrawReceipt(Product p, UUID batchId, int boxes, String comment, String refType, String refId) {
        List<Batch> locked = batches.lockByProductFefo(p.getId());
        int remaining = boxes;
        Batch own = batchId == null ? null : locked.stream()
                .filter(b -> b.getId().equals(batchId) && !b.isDeficit()).findFirst().orElse(null);
        if (own != null && own.getSealedBoxes() > 0) {
            int take = Math.min(remaining, own.getSealedBoxes());
            own.setSealedBoxes(own.getSealedBoxes() - take);
            batches.save(own);
            record(p.getId(), own.getId(), MovementType.RECEIPT, -take, 0, null, comment, refType, refId);
            remaining -= take;
        }
        if (remaining > 0) {
            List<FefoAllocator.BatchState> states = locked.stream()
                    .filter(b -> !b.isDeficit() && !b.isBlocked() && b != own)
                    .map(b -> new FefoAllocator.BatchState(b.getId(), b.getExpiryDate(), b.getSealedBoxes(), b.getLooseUnits()))
                    .toList();
            Map<UUID, Batch> byId = locked.stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
            FefoAllocator.Result r = FefoAllocator.allocateAvailable(states, SaleMode.BOX, remaining, p.effectiveUnitsPerBox(),
                    LocalDate.now());
            for (FefoAllocator.Allocation a : r.allocations()) {
                Batch b = byId.get(a.batchId());
                b.setSealedBoxes(b.getSealedBoxes() - a.boxesTaken());
                batches.save(b);
                record(p.getId(), b.getId(), MovementType.RECEIPT, -a.boxesTaken(), 0, null, comment, refType, refId);
            }
            remaining = r.missing();
        }
        if (remaining > 0) {
            Batch d = deficitBatch(p, locked);
            d.setSealedBoxes(d.getSealedBoxes() - remaining);
            batches.save(d);
            record(p.getId(), d.getId(), MovementType.RECEIPT, -remaining, 0, null, comment, refType, refId);
        }
        return remaining;
    }

    /**
     * Lot ou péremption corrigés sur une ligne de BL enregistrée : les boîtes de la ligne encore présentes dans son lot
     * passent dans le lot corrigé (créé ou complété). Les boîtes déjà vendues restent tracées sur l'ancien lot.
     *
     * @return lot corrigé (null si plus aucune boîte de la ligne n'était en stock) ; {@code moved[0]} : boîtes déplacées
     */
    public Batch moveReceipt(Product p, UUID batchId, int boxes, String lotNumber, LocalDate expiryDate, long costBox,
                             String supplierName, String comment, String refType, String refId, int[] moved) {
        List<Batch> locked = batches.lockByProductFefo(p.getId());
        Batch own = batchId == null ? null : locked.stream()
                .filter(b -> b.getId().equals(batchId) && !b.isDeficit()).findFirst().orElse(null);
        int take = own == null ? 0 : Math.max(0, Math.min(boxes, own.getSealedBoxes()));
        if (moved != null && moved.length > 0) {
            moved[0] = take;
        }
        if (take == 0) {
            return null;
        }
        own.setSealedBoxes(own.getSealedBoxes() - take);
        batches.save(own);
        record(p.getId(), own.getId(), MovementType.RECEIPT, -take, 0, null, comment, refType, refId);
        return receiveInternal(p, lotNumber, expiryDate, take, 0, costBox, supplierName, MovementType.RECEIPT, comment,
                refType, refId);
    }

    /** Coût d'achat d'une boîte d'un lot (prix cession corrigé sur le BL). */
    public void setBatchCost(UUID batchId, long costBox) {
        if (batchId == null) {
            return;
        }
        batches.findById(batchId).filter(b -> !b.isDeficit()).ifPresent(b -> {
            b.setPurchasePriceBox(costBox);
            batches.save(b);
        });
    }

    /**
     * Ventes faites au-delà du stock (« Vendre quand même » à la caisse) sur la période, avec le stock actuel de
     * l'article et ce qui reste à régulariser (0 quand la livraison a été saisie).
     */
    @Transactional(readOnly = true)
    public List<StockDtos.OutOfStockSale> outOfStockSales(int days) {
        record Row(UUID saleId, String number, Instant at, UUID productId, int boxes, int units, String cashier) {
        }
        List<Row> rows = jdbc.query("""
                select s.id, s.number, coalesce(s.completed_at, s.created_at) as d, l.product_id,
                       sum(coalesce((a ->> 'boxes')::int, 0)), sum(coalesce((a ->> 'units')::int, 0)), s.cashier_name
                from sale_lines l join sales s on s.id = l.sale_id
                     cross join lateral jsonb_array_elements(coalesce(l.allocations, '[]'::jsonb)) a
                where s.status = 'COMPLETED' and coalesce((a ->> 'outOfStock')::boolean, false)
                  and coalesce(s.completed_at, s.created_at) >= ?
                group by s.id, s.number, d, l.product_id, s.cashier_name
                order by d desc
                limit 1000
                """, (rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(),
                rs.getObject(4, UUID.class), rs.getInt(5), rs.getInt(6), rs.getString(7)),
                java.sql.Timestamp.from(Instant.now().minus(Math.max(1, days), ChronoUnit.DAYS)));
        List<UUID> ids = rows.stream().map(Row::productId).distinct().toList();
        Map<UUID, Product> prods = products.findAllById(ids).stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<UUID, List<Batch>> by = ids.isEmpty() ? Map.of() : batches.findByProductIdIn(ids).stream()
                .collect(Collectors.groupingBy(Batch::getProductId));
        return rows.stream().filter(r -> prods.containsKey(r.productId())).map(r -> {
            Product p = prods.get(r.productId());
            List<Batch> list = by.getOrDefault(p.getId(), List.of());
            var s = CatalogService.summarize(p, list);
            Batch d = list.stream().filter(Batch::isDeficit).findFirst().orElse(null);
            return new StockDtos.OutOfStockSale(r.saleId(), r.number(), r.at(), p.getId(), p.getName(), r.boxes(), r.units(),
                    r.cashier(), s.boxes(), s.units(), d == null ? 0 : -d.getSealedBoxes(), d == null ? 0 : -d.getLooseUnits());
        }).toList();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
