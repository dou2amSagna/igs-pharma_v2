package com.igspharma.inventory;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.persistence.IdempotencyLocks;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.inventory.domain.InventoryCampaignRepository;
import com.igspharma.inventory.domain.InventoryCount;
import com.igspharma.inventory.domain.InventoryCountRepository;
import com.igspharma.inventory.domain.InventoryResult;
import com.igspharma.inventory.domain.InventoryResultRepository;
import com.igspharma.stock.StockService;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Inventaires : planification, comptages simultanés (événements additifs, idempotents), clôture
 * avec calcul des écarts par lot, ajustements automatiques et résultats valorisés.
 */
@Service
@RequiredArgsConstructor
public class InventoryService {

    /**
     * @param kind STOCK (défaut), DISPENSATION (médicaments délivrés entre periodFrom et periodTo) ou OPENING
     * @param zones rayons du périmètre (vide : tous)
     * @param defaultExpiry péremption proposée aux compteurs quand le lot n'a pas de date (défaut : dans 24 mois)
     */
    public record CampaignRequest(@NotBlank @Size(max = 150) String name, @NotNull InventoryCampaign.Location location,
                                  InventoryCampaign.Scope scope, LocalDate plannedFor, @Size(max = 1000) String notes,
                                  @Size(max = 20) String kind, @Size(max = 300) List<@Size(max = 120) String> zones,
                                  Boolean includeNoZone, LocalDate periodFrom, LocalDate periodTo, LocalDate defaultExpiry) {
        public CampaignRequest(String name, InventoryCampaign.Location location, InventoryCampaign.Scope scope,
                               LocalDate plannedFor, String notes) {
            this(name, location, scope, plannedFor, notes, null, null, null, null, null, null);
        }
    }

    public record CampaignResponse(UUID id, String name, InventoryCampaign.Location location,
                                   InventoryCampaign.Scope scope, InventoryCampaign.Status status, LocalDate plannedFor,
                                   Instant startedAt, Instant closedAt, String closedBy, String notes, long countLines,
                                   Instant createdAt, String createdBy, String kind, List<String> zones,
                                   boolean includeNoZone, LocalDate periodFrom, LocalDate periodTo, LocalDate defaultExpiry) {
    }

    public record DefaultExpiryRequest(@NotNull LocalDate defaultExpiry) {
    }

    @Schema(description = "Comptage : boîtes + unités au détail. clientUuid rend l'envoi idempotent (mobile / hors ligne). "
            + "expiryDate : péremption lue sur les boîtes (facultative), appliquée au lot à la validation.")
    public record CountRequest(@NotNull UUID clientUuid, @NotNull UUID productId, UUID batchId, UUID shelfId,
                               int boxes, int units, UUID deviceId, LocalDate expiryDate) {
        public CountRequest(UUID clientUuid, UUID productId, UUID batchId, UUID shelfId, int boxes, int units, UUID deviceId) {
            this(clientUuid, productId, batchId, shelfId, boxes, units, deviceId, null);
        }
    }

    public record CountsRequest(@NotEmpty List<@Valid CountRequest> counts) {
    }

    public record CountsResponse(int accepted, int duplicates) {
    }

    public record CountLine(UUID id, UUID productId, String productName, UUID batchId, UUID shelfId, int boxes,
                            int units, String countedBy, Instant countedAt, LocalDate expiryDate) {
    }

    /** Péremption proposée par défaut : fin du mois, dans 24 mois. */
    static LocalDate defaultExpiry() {
        return java.time.YearMonth.now(java.time.ZoneId.of("Africa/Dakar")).plusMonths(24).atEndOfMonth();
    }

    /** Péremption saisie : année plausible (une faute de frappe comme 0227 ou 20277 est refusée). */
    static LocalDate checkExpiry(LocalDate d) {
        if (d != null && (d.getYear() < 2000 || d.getYear() > 2099)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Date de péremption invalide : " + d);
        }
        return d;
    }

    public record ResultLine(UUID productId, String productName, UUID batchId, String lotNumber, LocalDate expiryDate,
                             int expectedUnits, int countedUnits, int diffUnits, long unitCost, long valueDiff) {
    }

    public record ResultsResponse(CampaignResponse campaign, int lines, int linesWithGap, long totalValueDiff,
                                  long missingValue, long surplusValue, List<ResultLine> results) {
    }

    /**
     * Options de clôture. {@code otherLotsToZero} : un article compté sur une partie de ses lots est compté en entier,
     * ses lots non comptés passent à zéro (périmètre partiel ; le périmètre FULL le fait déjà pour tous les articles).
     */
    public record CloseRequest(Boolean otherLotsToZero) {
    }

    private final InventoryCampaignRepository campaigns;
    private final InventoryCountRepository counts;
    private final InventoryResultRepository results;
    private final ProductRepository products;
    private final BatchRepository batches;
    private final StockService stock;
    private final AuditService audit;
    private final IdempotencyLocks idempotency;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public PageResponse<CampaignResponse> list(Pageable pageable) {
        return PageResponse.of(campaigns.findAllByOrderByCreatedAtDesc(pageable), this::toResponse);
    }

    @Transactional(readOnly = true)
    public CampaignResponse get(UUID id) {
        return toResponse(load(id));
    }

    @Transactional
    public CampaignResponse create(CampaignRequest req) {
        InventoryCampaign c = new InventoryCampaign();
        c.setName(req.name().trim());
        c.setLocation(req.location());
        c.setScope(req.scope() == null ? InventoryCampaign.Scope.PARTIAL : req.scope());
        c.setPlannedFor(req.plannedFor());
        c.setNotes(req.notes());
        String kind = req.kind() == null || req.kind().isBlank() ? "STOCK" : req.kind().trim().toUpperCase(java.util.Locale.ROOT);
        if (!Set.of("STOCK", "DISPENSATION", "OPENING").contains(kind)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type d'inventaire inconnu : " + req.kind());
        }
        c.setKind(kind);
        List<String> zs = req.zones() == null ? List.of() : req.zones().stream().filter(java.util.Objects::nonNull)
                .map(String::trim).filter(z -> !z.isEmpty() && !z.contains("|")).distinct().toList();
        c.setZones(zs.isEmpty() ? null : String.join("|", zs));
        c.setIncludeNoZone(Boolean.TRUE.equals(req.includeNoZone()));
        if ("DISPENSATION".equals(kind)) {
            LocalDate from = req.periodFrom() == null ? LocalDate.now() : req.periodFrom();
            LocalDate to = req.periodTo() == null ? from : req.periodTo();
            if (to.isBefore(from)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "La période se termine avant de commencer");
            }
            c.setPeriodFrom(from);
            c.setPeriodTo(to);
        }
        c.setDefaultExpiry(req.defaultExpiry() == null ? defaultExpiry() : checkExpiry(req.defaultExpiry()));
        campaigns.save(c);
        audit.record("INVENTORY_PLANNED", "Inventory", c.getId(), Map.of("name", c.getName(),
                "location", c.getLocation().name(), "scope", c.getScope().name()));
        return toResponse(c);
    }

    @Transactional
    public CampaignResponse start(UUID id) {
        InventoryCampaign c = load(id);
        if (c.getStatus() != InventoryCampaign.Status.PLANNED) {
            throw new ApiException(ErrorCode.INVENTORY_STATE);
        }
        c.setStatus(InventoryCampaign.Status.IN_PROGRESS);
        c.setStartedAt(Instant.now());
        campaigns.save(c);
        audit.record("INVENTORY_STARTED", "Inventory", c.getId(), Map.of());
        return toResponse(c);
    }

    @Transactional
    public CampaignResponse cancel(UUID id) {
        InventoryCampaign c = load(id);
        if (c.getStatus() == InventoryCampaign.Status.CLOSED) {
            throw new ApiException(ErrorCode.INVENTORY_STATE, "Inventaire déjà clôturé");
        }
        c.setStatus(InventoryCampaign.Status.CANCELLED);
        campaigns.save(c);
        disconnectCounters(c.getId());
        audit.record("INVENTORY_CANCELLED", "Inventory", c.getId(), Map.of());
        return toResponse(c);
    }

    /** Péremption proposée aux compteurs (lots sans date connue) : modifiable tant que l'inventaire n'est pas fermé. */
    @Transactional
    public CampaignResponse setDefaultExpiry(UUID id, LocalDate date) {
        InventoryCampaign c = load(id);
        if (c.getStatus() == InventoryCampaign.Status.CLOSED || c.getStatus() == InventoryCampaign.Status.CANCELLED) {
            throw new ApiException(ErrorCode.INVENTORY_STATE, "Inventaire déjà fermé");
        }
        c.setDefaultExpiry(checkExpiry(date));
        campaigns.save(c);
        audit.record("INVENTORY_DEFAULT_EXPIRY", "Inventory", c.getId(), Map.of("defaultExpiry", date.toString()));
        return toResponse(c);
    }

    /** Inventaire validé ou annulé : QR code désactivé et tous les téléphones (et postes) compteurs déconnectés. */
    private void disconnectCounters(UUID campaignId) {
        jdbc.update("update inventory_phone_sessions set active = false where campaign_id = ? and active", campaignId);
        jdbc.update("update inventory_counters set disconnected = true where campaign_id = ? and not disconnected", campaignId);
    }

    /** Envoi de comptages (un ou plusieurs appareils en parallèle). Les doublons sont ignorés. */
    @Transactional
    public CountsResponse addCounts(UUID id, List<CountRequest> lines) {
        InventoryCampaign c = load(id);
        if (c.getStatus() != InventoryCampaign.Status.IN_PROGRESS) {
            throw new ApiException(ErrorCode.INVENTORY_NOT_OPEN);
        }
        int accepted = 0;
        int duplicates = 0;
        Set<UUID> known = new HashSet<>();
        idempotency.lockAll("inventory-count", lines.stream().map(CountRequest::clientUuid).toList());
        for (CountRequest r : lines) {
            if (!known.add(r.clientUuid()) || counts.findByClientUuid(r.clientUuid()).isPresent()) {
                duplicates++;
                continue;
            }
            Product p = products.findById(r.productId()).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
            if (r.batchId() != null) {
                Batch b = batches.findById(r.batchId()).orElseThrow(() -> ApiException.notFound("Lot"));
                if (!b.getProductId().equals(p.getId())) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le lot n'appartient pas à l'article");
                }
            }
            if (r.units() != 0 && !p.isRetailEnabled()) {
                throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED, "Comptage au détail impossible pour « " + p.getName() + " »");
            }
            InventoryCount ic = new InventoryCount();
            ic.setId(UUID.randomUUID());
            ic.setCampaignId(c.getId());
            ic.setProductId(p.getId());
            ic.setBatchId(r.batchId());
            ic.setShelfId(r.shelfId());
            ic.setCountedBoxes(r.boxes());
            ic.setCountedUnits(r.units());
            ic.setClientUuid(r.clientUuid());
            ic.setDeviceId(r.deviceId());
            ic.setExpiryDate(checkExpiry(r.expiryDate()));
            ic.setCountedBy(TenantContext.actorId());
            ic.setCountedByName(TenantContext.actorName());
            counts.save(ic);
            accepted++;
        }
        return new CountsResponse(accepted, duplicates);
    }

    @Transactional(readOnly = true)
    public PageResponse<CountLine> listCounts(UUID id, Pageable pageable) {
        load(id);
        var page = counts.findByCampaignIdOrderByCountedAtDesc(id, pageable);
        Map<UUID, String> names = products.findAllById(page.getContent().stream().map(InventoryCount::getProductId)
                .distinct().toList()).stream().collect(Collectors.toMap(Product::getId, Product::getName));
        return PageResponse.of(page, ic -> new CountLine(ic.getId(), ic.getProductId(), names.get(ic.getProductId()),
                ic.getBatchId(), ic.getShelfId(), ic.getCountedBoxes(), ic.getCountedUnits(), ic.getCountedByName(),
                ic.getCountedAt(), ic.getExpiryDate()));
    }

    /**
     * Clôture : calcule les écarts (attendu / compté) par lot, ajuste le stock, fige les résultats.
     * <ul>
     *   <li>Comptage sur un lot précis : le lot prend la quantité comptée.</li>
     *   <li>Comptage sans lot : l'écart se répartit sur les lots non comptés (manquant retiré selon FEFO,
     *       surplus ajouté au lot le plus récent).</li>
     *   <li>Périmètre FULL : un article en stock non compté est considéré à zéro.</li>
     *   <li>Péremption lue sur les boîtes : voir {@link #placeByExpiry} (comptage sur un lot) ; sans lot, les boîtes
     *       datées vont sur le lot non compté de leur date (ou un lot sans date, qui la prend, ou un lot créé).</li>
     *   <li>Périmètre partiel avec {@code otherLotsToZero} : un article compté sur une partie de ses lots est compté en
     *       entier ; ses lots non comptés (et un stock négatif) passent à zéro, comme avec un comptage sans lot à 0.
     *       Sans l'option, ces lots gardent leur stock (comptage lot par lot).</li>
     *   <li>Les téléphones compteurs sont déconnectés.</li>
     * </ul>
     */
    @Transactional
    public ResultsResponse close(UUID id) {
        return close(id, false);
    }

    @Transactional
    public ResultsResponse close(UUID id, boolean otherLotsToZero) {
        InventoryCampaign c = load(id);
        if (c.getStatus() != InventoryCampaign.Status.IN_PROGRESS) {
            throw new ApiException(ErrorCode.INVENTORY_NOT_OPEN);
        }
        List<InventoryCount> all = counts.findByCampaignId(id);
        Map<UUID, List<InventoryCount>> byProduct = all.stream().collect(Collectors.groupingBy(InventoryCount::getProductId));
        Set<UUID> productIds = new HashSet<>(byProduct.keySet());
        if (c.getScope() == InventoryCampaign.Scope.FULL) {
            batches.findAllWithStock().forEach(b -> productIds.add(b.getProductId()));
            // stock négatif (ventes au-delà du stock) : le comptage le remet à zéro
            batches.findWithShortfall().forEach(b -> productIds.add(b.getProductId()));
        }
        Map<UUID, Product> prods = products.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        String ref = c.getId().toString();
        int[] dated = {0};
        // articles comptés sur une partie de leurs lots, et lots non comptés mis à zéro (option otherLotsToZero)
        int[] whole = {0, 0};
        for (UUID productId : productIds) {
            Product p = prods.get(productId);
            if (p == null) {
                continue;
            }
            int upb = p.effectiveUnitsPerBox();
            List<Batch> lots = batches.lockByProductFefo(productId);
            // lot « à régulariser » (ventes au-delà du stock) : jamais compté seul, pris avec les comptages sans lot
            Batch deficit = lots.stream().filter(Batch::isDeficit).findFirst().orElse(null);
            List<Batch> locked = new ArrayList<>(lots.stream().filter(b -> !b.isDeficit()).toList());
            List<InventoryCount> pc = byProduct.getOrDefault(productId, List.of());
            // 0. Péremption lue sur les boîtes (comptages sur un lot) : lot daté, ou boîtes rangées sur le lot de leur date
            Set<UUID> left = placeByExpiry(p, locked, deficit, pc, dated);
            // 1. Comptages par lot (un lot dont des boîtes sont parties vers un autre lot reste compté, à zéro au besoin)
            Map<UUID, Integer> countedByBatch = new LinkedHashMap<>();
            left.forEach(b -> countedByBatch.put(b, 0));
            int unbatched = 0;
            Map<LocalDate, Integer> unbatchedByExpiry = new TreeMap<>();
            for (InventoryCount ic : pc) {
                int u = ic.getCountedBoxes() * upb + ic.getCountedUnits();
                if (onLot(ic, deficit)) {
                    countedByBatch.merge(ic.getBatchId(), u, Integer::sum);
                } else {
                    unbatched += u;
                    if (ic.getExpiryDate() != null) {
                        unbatchedByExpiry.merge(ic.getExpiryDate(), u, Integer::sum);
                    }
                }
            }
            for (Map.Entry<UUID, Integer> e : countedByBatch.entrySet()) {
                Batch b = locked.stream().filter(x -> x.getId().equals(e.getKey())).findFirst().orElse(null);
                if (b == null) {
                    continue;
                }
                int expected = b.totalUnits(upb);
                int counted = Math.max(0, e.getValue());
                setBatchUnits(p, b, counted, ref);
                saveResult(c, p, b, expected, counted);
            }
            // 2. Comptages sans lot : comparaison avec les lots non comptés
            List<Batch> uncounted = locked.stream().filter(b -> !countedByBatch.containsKey(b.getId())).toList();
            boolean hasUnbatchedCounts = pc.stream().anyMatch(ic -> ic.getBatchId() == null
                    || (deficit != null && ic.getBatchId().equals(deficit.getId())));
            // article compté sur un lot seulement : sur demande, ses autres lots sont comptés à zéro (comptage sans lot à 0)
            boolean wholeProduct = otherLotsToZero && !pc.isEmpty() && !hasUnbatchedCounts
                    && c.getScope() != InventoryCampaign.Scope.FULL;
            if (wholeProduct) {
                long others = uncounted.stream().filter(b -> b.totalUnits(upb) != 0).count()
                        + (deficit != null && deficit.totalUnits(upb) != 0 ? 1 : 0);
                if (others > 0) {
                    whole[0]++;
                    whole[1] += (int) others;
                }
            }
            if (hasUnbatchedCounts || c.getScope() == InventoryCampaign.Scope.FULL || wholeProduct) {
                int inLots = uncounted.stream().mapToInt(b -> b.totalUnits(upb)).sum();
                int shortfall = deficit == null ? 0 : -deficit.totalUnits(upb);
                int expected = inLots - shortfall;
                int counted = Math.max(0, unbatched);
                if (shortfall != 0) {
                    setBatchUnits(p, deficit, 0, ref);
                }
                // boîtes datées : chaque date sur le lot non compté de cette date, sinon sur un lot sans date (qui la
                // prend), sinon sur un lot créé ; le reste (sans date) se compare aux autres lots comme avant
                List<Batch> rest = new ArrayList<>(uncounted);
                int undated = counted;
                for (Map.Entry<LocalDate, Integer> e : unbatchedByExpiry.entrySet()) {
                    int u = Math.max(0, Math.min(e.getValue(), undated));
                    Batch t = rest.stream().filter(b -> e.getKey().equals(b.getExpiryDate())).findFirst()
                            .or(() -> rest.stream().filter(b -> b.getExpiryDate() == null).findFirst()).orElse(null);
                    if (t == null) {
                        t = newLot(p, null, null, e.getKey());
                    } else {
                        rest.remove(t);
                        if (t.getExpiryDate() == null) {
                            t.setExpiryDate(e.getKey());
                            batches.save(t);
                            dated[0]++;
                        }
                    }
                    setBatchUnits(p, t, u, ref);
                    undated -= u;
                }
                int diff = undated - rest.stream().mapToInt(b -> b.totalUnits(upb)).sum();
                if (diff < 0) {
                    removeUnits(p, rest, -diff, ref);
                } else if (diff > 0) {
                    addUnits(p, rest, diff, ref);
                }
                if (expected != 0 || counted != 0) {
                    saveResult(c, p, null, expected, counted);
                }
            }
        }
        c.setStatus(InventoryCampaign.Status.CLOSED);
        c.setClosedAt(Instant.now());
        c.setClosedBy(TenantContext.actorName());
        campaigns.save(c);
        disconnectCounters(c.getId());
        ResultsResponse res = results(id);
        audit.record("INVENTORY_CLOSED", "Inventory", c.getId(), Map.of("lines", res.lines(),
                "linesWithGap", res.linesWithGap(), "totalValueDiff", res.totalValueDiff(), "lotsDated", dated[0],
                "otherLotsToZero", otherLotsToZero, "productsCountedWhole", whole[0], "otherLotsZeroed", whole[1]));
        return res;
    }

    /** Comptage fait sur un lot précis (hors lot « à régulariser », compté avec les comptages sans lot). */
    private static boolean onLot(InventoryCount ic, Batch deficit) {
        return ic.getBatchId() != null && (deficit == null || !ic.getBatchId().equals(deficit.getId()));
    }

    /**
     * Péremption lue sur les boîtes, pour les comptages faits sur un lot. Quand aucun comptage du lot ne confirme sa
     * date (lot sans date, ou date corrigée par le compteur), le lot prend la date la plus comptée. Les boîtes d'une
     * autre date passent sur le lot de l'article qui a cette date (créé au besoin : même n° de lot, même prix d'achat).
     *
     * @param locked lots de l'article (les lots créés y sont ajoutés)
     * @param dated  compteur des lots datés ou redatés
     * @return lots dont des boîtes sont parties vers un autre lot (ils restent comptés)
     */
    private Set<UUID> placeByExpiry(Product p, List<Batch> locked, Batch deficit, List<InventoryCount> pc, int[] dated) {
        int upb = p.effectiveUnitsPerBox();
        Set<UUID> left = new HashSet<>();
        Map<UUID, List<InventoryCount>> byBatch = pc.stream().filter(ic -> ic.getExpiryDate() != null && onLot(ic, deficit))
                .collect(Collectors.groupingBy(InventoryCount::getBatchId, LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<UUID, List<InventoryCount>> e : byBatch.entrySet()) {
            Batch b = locked.stream().filter(x -> x.getId().equals(e.getKey())).findFirst().orElse(null);
            if (b == null) {
                continue;
            }
            boolean confirmed = b.getExpiryDate() != null && pc.stream().anyMatch(ic -> e.getKey().equals(ic.getBatchId())
                    && (ic.getExpiryDate() == null || ic.getExpiryDate().equals(b.getExpiryDate())));
            if (!confirmed) {
                // date la plus comptée (à égalité : la plus proche)
                Map<LocalDate, Integer> units = new TreeMap<>();
                e.getValue().forEach(ic -> units.merge(ic.getExpiryDate(), ic.getCountedBoxes() * upb + ic.getCountedUnits(), Integer::sum));
                LocalDate main = null;
                int best = Integer.MIN_VALUE;
                for (Map.Entry<LocalDate, Integer> u : units.entrySet()) {
                    if (u.getValue() > best) {
                        best = u.getValue();
                        main = u.getKey();
                    }
                }
                b.setExpiryDate(main);
                batches.save(b);
                dated[0]++;
            }
            for (InventoryCount ic : e.getValue()) {
                if (ic.getExpiryDate().equals(b.getExpiryDate())) {
                    continue;
                }
                Batch t = locked.stream().filter(x -> x != b && ic.getExpiryDate().equals(x.getExpiryDate()))
                        .min(Comparator.comparing((Batch x) -> !Objects.equals(x.getLotNumber(), b.getLotNumber()))).orElse(null);
                if (t == null) {
                    t = newLot(p, b, b.getLotNumber(), ic.getExpiryDate());
                    locked.add(t);
                }
                ic.setBatchId(t.getId());
                counts.save(ic);
                left.add(b.getId());
            }
        }
        return left;
    }

    /** Lot créé à la validation pour des boîtes d'une date absente du stock (prix d'achat du lot d'origine). */
    private Batch newLot(Product p, Batch from, String lotNumber, LocalDate expiry) {
        Batch n = new Batch();
        n.setProductId(p.getId());
        n.setLotNumber(lotNumber == null || lotNumber.isBlank() ? "INV-" + LocalDate.now() : lotNumber);
        n.setExpiryDate(expiry);
        n.setPurchasePriceBox(from != null && from.getPurchasePriceBox() > 0 ? from.getPurchasePriceBox() : p.getPurchasePriceBox());
        n.setSupplierName(from == null ? null : from.getSupplierName());
        return batches.save(n);
    }

    @Transactional(readOnly = true)
    public ResultsResponse results(UUID id) {
        InventoryCampaign c = load(id);
        List<InventoryResult> list = results.findByCampaignId(id);
        Map<UUID, Product> prods = products.findAllById(list.stream().map(InventoryResult::getProductId).distinct().toList())
                .stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<UUID, Batch> bats = batches.findAllById(list.stream().map(InventoryResult::getBatchId)
                .filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        List<ResultLine> lines = list.stream().map(r -> new ResultLine(r.getProductId(),
                        prods.containsKey(r.getProductId()) ? prods.get(r.getProductId()).getName() : null, r.getBatchId(),
                        r.getBatchId() != null && bats.containsKey(r.getBatchId()) ? bats.get(r.getBatchId()).getLotNumber() : null,
                        r.getExpiryDate(), r.getExpectedUnits(), r.getCountedUnits(), r.getDiffUnits(), r.getUnitCost(),
                        r.getValueDiff()))
                .sorted(Comparator.comparing(ResultLine::productName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();
        long missing = list.stream().filter(r -> r.getValueDiff() < 0).mapToLong(InventoryResult::getValueDiff).sum();
        long surplus = list.stream().filter(r -> r.getValueDiff() > 0).mapToLong(InventoryResult::getValueDiff).sum();
        return new ResultsResponse(toResponse(c), lines.size(), (int) list.stream().filter(r -> r.getDiffUnits() != 0).count(),
                missing + surplus, missing, surplus, lines);
    }

    // ------------------------------------------------------------ utilitaires

    private void setBatchUnits(Product p, Batch b, int countedUnits, String ref) {
        int upb = p.effectiveUnitsPerBox();
        int oldBoxes = b.getSealedBoxes();
        int oldLoose = b.getLooseUnits();
        int newBoxes;
        int newLoose;
        if (upb <= 1) {
            newBoxes = countedUnits;
            newLoose = 0;
        } else {
            // Boîtes complètes en boîtes scellées, reste en unités au détail
            newBoxes = countedUnits / upb;
            newLoose = countedUnits % upb;
        }
        if (newBoxes != oldBoxes || newLoose != oldLoose) {
            b.setSealedBoxes(newBoxes);
            b.setLooseUnits(newLoose);
            batches.save(b);
            stock.record(p.getId(), b.getId(), MovementType.INVENTORY, newBoxes - oldBoxes, newLoose - oldLoose,
                    "INVENTORY", null, "INVENTORY", ref);
        }
    }

    private void removeUnits(Product p, List<Batch> candidates, int units, String ref) {
        int upb = p.effectiveUnitsPerBox();
        int remaining = units;
        List<Batch> ordered = new ArrayList<>(candidates);
        ordered.sort(Comparator.comparing(Batch::getExpiryDate, Comparator.nullsLast(Comparator.naturalOrder())));
        for (Batch b : ordered) {
            if (remaining == 0) {
                break;
            }
            int available = b.totalUnits(upb);
            int take = Math.min(available, remaining);
            if (take > 0) {
                setBatchUnits(p, b, available - take, ref);
                remaining -= take;
            }
        }
    }

    private void addUnits(Product p, List<Batch> candidates, int units, String ref) {
        Batch target = candidates.stream()
                .max(Comparator.comparing(Batch::getExpiryDate, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElseGet(() -> {
                    Batch n = new Batch();
                    n.setProductId(p.getId());
                    n.setLotNumber("INV-" + LocalDate.now());
                    n.setPurchasePriceBox(p.getPurchasePriceBox());
                    return batches.save(n);
                });
        setBatchUnits(p, target, target.totalUnits(p.effectiveUnitsPerBox()) + units, ref);
    }

    private void saveResult(InventoryCampaign c, Product p, Batch b, int expected, int counted) {
        int upb = p.effectiveUnitsPerBox();
        long boxCost = b != null && b.getPurchasePriceBox() > 0 ? b.getPurchasePriceBox() : p.getPurchasePriceBox();
        long unitCost = Math.round((double) boxCost / upb);
        InventoryResult r = new InventoryResult();
        r.setId(UUID.randomUUID());
        r.setCampaignId(c.getId());
        r.setProductId(p.getId());
        r.setBatchId(b == null ? null : b.getId());
        r.setExpectedUnits(expected);
        r.setCountedUnits(counted);
        r.setDiffUnits(counted - expected);
        r.setUnitCost(unitCost);
        r.setValueDiff((long) (counted - expected) * unitCost);
        r.setExpiryDate(b == null ? null : b.getExpiryDate());
        results.save(r);
    }

    private InventoryCampaign load(UUID id) {
        return campaigns.findById(id).orElseThrow(() -> ApiException.notFound("Inventaire"));
    }

    private CampaignResponse toResponse(InventoryCampaign c) {
        return new CampaignResponse(c.getId(), c.getName(), c.getLocation(), c.getScope(), c.getStatus(),
                c.getPlannedFor(), c.getStartedAt(), c.getClosedAt(), c.getClosedBy(), c.getNotes(),
                counts.countByCampaignId(c.getId()), c.getCreatedAt(), c.getCreatedBy(), c.getKind(), zonesOf(c),
                c.isIncludeNoZone(), c.getPeriodFrom(), c.getPeriodTo(), c.getDefaultExpiry());
    }

    static List<String> zonesOf(InventoryCampaign c) {
        return c.getZones() == null || c.getZones().isBlank() ? List.of()
                : java.util.Arrays.stream(c.getZones().split("\\|")).filter(z -> !z.isBlank()).toList();
    }

    /**
     * Articles du périmètre de l'inventaire : null quand il n'y a pas de restriction (tous les articles suivis en
     * stock). Rayons choisis : articles rangés sur ces rayons (et ceux sans rayon si demandé) ; inventaire de
     * dispensation : articles délivrés sur la période (ventes terminées).
     */
    @Transactional(readOnly = true)
    public Set<UUID> scopeProductIds(UUID id) {
        InventoryCampaign c = load(id);
        Set<UUID> out = null;
        List<String> zs = zonesOf(c);
        if (!zs.isEmpty() || c.isIncludeNoZone()) {
            out = new HashSet<>(jdbc.queryForList("""
                    select p.id from products p left join shelves sh on sh.id = p.shelf_id
                    where (sh.name = any(?::text[]) or (? and p.shelf_id is null))
                    """, UUID.class, toPgArray(zs), c.isIncludeNoZone()));
        }
        if ("DISPENSATION".equals(c.getKind()) && c.getPeriodFrom() != null) {
            LocalDate to = c.getPeriodTo() == null ? c.getPeriodFrom() : c.getPeriodTo();
            Set<UUID> sold = new HashSet<>(jdbc.queryForList("""
                    select distinct l.product_id from sale_lines l join sales s on s.id = l.sale_id
                    where s.status = 'COMPLETED' and l.product_id is not null
                      and s.completed_at >= ?::date and s.completed_at < (?::date + 1)
                    """, UUID.class, c.getPeriodFrom().toString(), to.toString()));
            if (out == null) {
                out = sold;
            } else {
                out.retainAll(sold);
            }
        }
        return out;
    }

    private static String toPgArray(List<String> values) {
        return values.stream().map(v -> "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
                .collect(Collectors.joining(",", "{", "}"));
    }
}
