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
import java.util.HashMap;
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
                                   boolean includeNoZone, LocalDate periodFrom, LocalDate periodTo, LocalDate defaultExpiry,
                                   Instant reopenedAt, String reopenedBy, int reopenCount, Instant completedAt, String completedBy,
                                   boolean imported) {
        /** Reprise d'un inventaire validé en cours : seuls les comptages faits depuis la reprise seront appliqués. */
        public boolean resuming() {
            return status == InventoryCampaign.Status.IN_PROGRESS && reopenedAt != null;
        }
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
     * Options de clôture. {@code otherLotsToZero} : sans effet depuis la règle « article compté = quantité comptée »
     * (gardé pour les anciens écrans). {@code confirmDuplicates} : les comptages en double restants sont réels (deux
     * emplacements) ; sans lui, la clôture est refusée tant qu'il en reste. {@code legacy} : chiffres de l'ancien
     * logiciel, notés pour le rapport d'un inventaire global sans inventaire global avant lui (démarrage).
     */
    public record CloseRequest(Boolean otherLotsToZero, Boolean confirmDuplicates, @Valid InventoryReportService.LegacyFigures legacy) {
        public CloseRequest(Boolean otherLotsToZero) {
            this(otherLotsToZero, null, null);
        }

        public CloseRequest(Boolean otherLotsToZero, Boolean confirmDuplicates) {
            this(otherLotsToZero, confirmDuplicates, null);
        }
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
    private final InventoryReportService reports;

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
        if (resuming(c)) {
            return cancelResume(c);
        }
        c.setStatus(InventoryCampaign.Status.CANCELLED);
        campaigns.save(c);
        disconnectCounters(c.getId());
        audit.record("INVENTORY_CANCELLED", "Inventory", c.getId(), Map.of());
        return toResponse(c);
    }

    // ------------------------------------------------------------ reprise d'un inventaire validé

    static boolean resuming(InventoryCampaign c) {
        return c.getStatus() == InventoryCampaign.Status.IN_PROGRESS && c.getReopenedAt() != null;
    }

    /** Comptage déjà validé (fait avant la reprise en cours) : il ne se modifie plus. */
    static boolean validatedCount(InventoryCampaign c, Instant countedAt) {
        return c.getReopenedAt() != null && countedAt != null && !countedAt.isAfter(c.getReopenedAt());
    }

    /**
     * Reprise d'un inventaire validé, pour y ajouter des comptages (articles créés après la validation, produits
     * inconnus devenus des fiches, boîtes oubliées) : il repasse en comptage. Les comptages déjà validés ne se
     * modifient plus ; la validation de la reprise n'applique que les nouveaux (voir {@link #closeResume}).
     */
    @Transactional
    public CampaignResponse reopen(UUID id) {
        InventoryCampaign c = load(id);
        if (c.getStatus() != InventoryCampaign.Status.CLOSED) {
            throw new ApiException(ErrorCode.INVENTORY_STATE, "Seul un inventaire validé peut être repris");
        }
        if (InventoryReportService.imported(c)) {
            throw new ApiException(ErrorCode.INVENTORY_STATE, "Inventaire repris de l'ancien logiciel : faites un nouvel inventaire dans IGS");
        }
        c.setStatus(InventoryCampaign.Status.IN_PROGRESS);
        c.setReopenedAt(Instant.now());
        c.setReopenedBy(TenantContext.actorName());
        c.setReopenCount(c.getReopenCount() + 1);
        campaigns.save(c);
        audit.record("INVENTORY_REOPENED", "Inventory", c.getId(), Map.of("reopenCount", c.getReopenCount()));
        return toResponse(c);
    }

    /**
     * Reprise annulée : ses comptages (jamais appliqués) sont retirés, les produits inconnus associés pendant la reprise
     * redeviennent à traiter (les fiches créées restent au catalogue) ; l'inventaire redevient validé, stock inchangé.
     */
    private CampaignResponse cancelResume(InventoryCampaign c) {
        Instant since = c.getReopenedAt();
        List<InventoryCount> fresh = counts.findByCampaignId(c.getId()).stream().filter(k -> !validatedCount(c, k.getCountedAt())).toList();
        counts.deleteAll(fresh);
        int unknowns = jdbc.update("""
                update inventory_unknowns set status = 'PENDING', product_id = null, resolved_by = null, resolved_at = null
                where campaign_id = ? and status = 'LINKED' and resolved_at > ?
                """, c.getId(), java.sql.Timestamp.from(since));
        c.setStatus(InventoryCampaign.Status.CLOSED);
        campaigns.save(c);
        disconnectCounters(c.getId());
        audit.record("INVENTORY_REOPEN_CANCELLED", "Inventory", c.getId(), Map.of("countsRemoved", fresh.size(), "unknownsReset", unknowns));
        return toResponse(c);
    }

    /**
     * Validation d'une reprise : seuls les comptages faits depuis la reprise touchent au stock, article par article ;
     * les articles non comptés pendant la reprise ne changent pas (aucune remise à zéro, même en inventaire de démarrage).
     * <ul>
     *   <li>Article compté pour la première fois : il prend la quantité comptée, comme à une validation ordinaire
     *       ({@link #place}).</li>
     *   <li>Article déjà compté et validé : les boîtes de la reprise s'ajoutent à son stock du moment (les ventes et
     *       réceptions faites depuis la validation sont gardées), voir {@link #placeExtra}.</li>
     * </ul>
     * Les résultats de l'inventaire cumulent les changements de stock ; le rapport est recalculé. closedAt garde la
     * première validation, completedAt note celle de la reprise.
     */
    private ResultsResponse closeResume(InventoryCampaign c, CloseRequest req, int confirmedDuplicates) {
        List<InventoryCount> all = counts.findByCampaignId(c.getId());
        Set<UUID> validatedProducts = all.stream().filter(k -> validatedCount(c, k.getCountedAt()))
                .map(InventoryCount::getProductId).collect(Collectors.toSet());
        Map<UUID, List<InventoryCount>> fresh = all.stream().filter(k -> !validatedCount(c, k.getCountedAt()))
                .collect(Collectors.groupingBy(InventoryCount::getProductId));
        Map<UUID, Product> prods = products.findAllById(fresh.keySet()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        String ref = c.getId().toString();
        int[] stats = {0, 0, 0, 0};
        int added = 0;
        int first = 0;
        for (Map.Entry<UUID, List<InventoryCount>> e : fresh.entrySet()) {
            Product p = prods.get(e.getKey());
            if (p == null) {
                continue;
            }
            int upb = p.effectiveUnitsPerBox();
            List<Batch> lots = new ArrayList<>(batches.lockByProductFefo(p.getId()));
            Map<UUID, Integer> before = new HashMap<>();
            lots.forEach(b -> before.put(b.getId(), b.totalUnits(upb)));
            if (validatedProducts.contains(p.getId())) {
                added++;
                Map<UUID, Integer> extra = placeExtra(p, lots, e.getValue(), stats);
                for (Batch b : lots) {
                    int plus = extra.getOrDefault(b.getId(), 0);
                    if (plus > 0) {
                        int exp = before.getOrDefault(b.getId(), 0);
                        setBatchUnits(p, b, exp + plus, ref);
                        mergeResult(c, p, b, exp, exp + plus);
                    }
                }
            } else {
                first++;
                Map<UUID, Integer> counted = place(p, lots, e.getValue(), stats);
                for (Batch b : lots) {
                    int exp = before.getOrDefault(b.getId(), 0);
                    int now = Math.max(0, counted.getOrDefault(b.getId(), 0));
                    if (exp != now) {
                        setBatchUnits(p, b, now, ref);
                    }
                    if (!counted.containsKey(b.getId()) && exp != 0) {
                        stats[3]++;
                    }
                    if (exp != 0 || counted.containsKey(b.getId())) {
                        mergeResult(c, p, b, exp, now);
                    }
                }
            }
        }
        c.setStatus(InventoryCampaign.Status.CLOSED);
        c.setCompletedAt(Instant.now());
        c.setCompletedBy(TenantContext.actorName());
        reports.snapshot(c, req == null ? null : req.legacy());
        campaigns.save(c);
        disconnectCounters(c.getId());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reopenCount", c.getReopenCount());
        details.put("counts", fresh.values().stream().mapToInt(List::size).sum());
        details.put("productsFirstCounted", first);
        details.put("productsAdded", added);
        details.put("lotsDated", stats[0]);
        details.put("datesMerged", stats[1]);
        details.put("lotsCreated", stats[2]);
        details.put("uncountedLotsZeroed", stats[3]);
        details.put("duplicatesConfirmed", confirmedDuplicates);
        audit.record("INVENTORY_COMPLETED", "Inventory", c.getId(), details);
        return results(c.getId());
    }

    /**
     * Boîtes comptées pendant la reprise d'un article déjà validé, à ajouter lot par lot : le lot compté ; sinon le lot
     * de la date lue ; sinon (autre date) le lot de la date la plus proche, qui garde la date la plus proche ; sans date,
     * le lot de la péremption la plus lointaine ; l'article n'a aucun lot : un lot est créé. Un lot sans date prend la
     * date lue. Le lot « à régulariser » ne reçoit jamais de boîtes.
     *
     * @return unités à ajouter par lot
     */
    private Map<UUID, Integer> placeExtra(Product p, List<Batch> lots, List<InventoryCount> pc, int[] stats) {
        int upb = p.effectiveUnitsPerBox();
        Map<UUID, Integer> extra = new LinkedHashMap<>();
        List<Batch> regular = new ArrayList<>(lots.stream().filter(b -> !b.isDeficit()).toList());
        for (InventoryCount ic : pc) {
            int u = ic.getCountedBoxes() * upb + ic.getCountedUnits();
            if (u <= 0) {
                continue;
            }
            LocalDate d = ic.getExpiryDate();
            Batch t = ic.getBatchId() == null ? null
                    : regular.stream().filter(b -> b.getId().equals(ic.getBatchId())).findFirst().orElse(null);
            if (t == null && d != null) {
                t = regular.stream().filter(b -> d.equals(b.getExpiryDate())).findFirst().orElse(null);
            }
            if (t == null && d != null && regular.stream().anyMatch(b -> b.getExpiryDate() != null)) {
                t = regular.stream().filter(b -> b.getExpiryDate() != null)
                        .min(Comparator.comparing((Batch b) -> Math.abs(java.time.temporal.ChronoUnit.DAYS.between(d, b.getExpiryDate()))))
                        .orElseThrow();
            }
            if (t == null && !regular.isEmpty()) {
                t = regular.stream().max(Comparator.comparing(Batch::getExpiryDate, Comparator.nullsFirst(Comparator.<LocalDate>naturalOrder())))
                        .orElseThrow();
            }
            if (t == null) {
                t = newLot(p, null, d);
                regular.add(t);
                lots.add(t);
                stats[2]++;
            } else if (d != null && t.getExpiryDate() == null) {
                t.setExpiryDate(d);
                batches.save(t);
                stats[0]++;
            } else if (d != null && !d.equals(t.getExpiryDate())) {
                merge(t, d, stats);
            }
            if (!t.getId().equals(ic.getBatchId())) {
                ic.setBatchId(t.getId());
                counts.save(ic);
            }
            extra.merge(t.getId(), u, Integer::sum);
        }
        return extra;
    }

    /**
     * Résultat d'un lot touché par une reprise : ajouté s'il n'existe pas ; sinon il cumule le changement de stock
     * (compté et écart augmentent d'autant, le stock attendu reste celui d'avant la première validation).
     */
    private void mergeResult(InventoryCampaign c, Product p, Batch b, int before, int now) {
        InventoryResult r = results.findFirstByCampaignIdAndBatchId(c.getId(), b.getId()).orElse(null);
        if (r == null) {
            saveResult(c, p, b, before, now);
            return;
        }
        int change = now - before;
        r.setCountedUnits(r.getCountedUnits() + change);
        r.setDiffUnits(r.getCountedUnits() - r.getExpectedUnits());
        r.setValueDiff((long) r.getDiffUnits() * r.getUnitCost());
        r.setExpiryDate(b.getExpiryDate());
        results.save(r);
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
     * Clôture : chaque article compté prend exactement la quantité comptée, comme si on le remettait à zéro avant
     * d'ajouter les comptages. Écarts par lot figés dans les résultats.
     * <ul>
     *   <li>Tous les lots d'un article compté (y compris le lot « à régulariser » d'un stock négatif) repartent de
     *       zéro ; les boîtes comptées sont rangées sur les lots existants, jamais sur un nouveau lot tant que
     *       l'article en a un (voir {@link #place}).</li>
     *   <li>Péremption lue sur les boîtes : lot de cette date, sinon lot sans date (qui la prend), sinon le lot de
     *       la date la plus proche, qui garde la date la plus proche (prudence FEFO).</li>
     *   <li>Périmètre FULL : un article en stock non compté passe à zéro ; périmètre partiel : les articles non
     *       comptés ne changent pas.</li>
     *   <li>Garde-fou : la clôture est refusée tant que des comptages en double ({@link #duplicates}) ne sont ni
     *       retirés ni confirmés ({@code confirmDuplicates}).</li>
     *   <li>Les téléphones compteurs sont déconnectés.</li>
     * </ul>
     */
    @Transactional
    public ResultsResponse close(UUID id) {
        return close(id, new CloseRequest(null, false));
    }

    @Transactional
    public ResultsResponse close(UUID id, CloseRequest req) {
        InventoryCampaign c = load(id);
        if (c.getStatus() != InventoryCampaign.Status.IN_PROGRESS) {
            throw new ApiException(ErrorCode.INVENTORY_NOT_OPEN);
        }
        boolean confirmed = req != null && Boolean.TRUE.equals(req.confirmDuplicates());
        List<DuplicateGroup> dups = duplicates(id);
        if (!dups.isEmpty() && !confirmed) {
            long exact = dups.stream().filter(g -> DUP_EXACT.equals(g.kind())).count();
            throw new ApiException(ErrorCode.INVENTORY_DUPLICATES, dups.size() + " article(s) compté(s) plusieurs fois"
                    + (exact > 0 ? " (dont " + exact + " avec la même quantité)" : "")
                    + " : retirez les saisies en double ou confirmez-les avant la validation",
                    com.igspharma.common.api.GlobalExceptionHandler.details("groups", dups.size(), "exact", exact));
        }
        if (resuming(c)) {
            return closeResume(c, req, dups.size());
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
        // lots datés ou redatés, dates regroupées sur un lot existant, lots créés, lots non comptés remis à zéro
        int[] stats = {0, 0, 0, 0};
        for (UUID productId : productIds) {
            Product p = prods.get(productId);
            if (p == null) {
                continue;
            }
            int upb = p.effectiveUnitsPerBox();
            List<Batch> lots = new ArrayList<>(batches.lockByProductFefo(productId));
            Map<UUID, Integer> before = new HashMap<>();
            lots.forEach(b -> before.put(b.getId(), b.totalUnits(upb)));
            List<InventoryCount> pc = byProduct.getOrDefault(productId, List.of());
            // quantité comptée par lot ; les lots absents de la carte repartent à zéro
            Map<UUID, Integer> counted = place(p, lots, pc, stats);
            for (Batch b : lots) {
                int exp = before.getOrDefault(b.getId(), 0);
                int now = Math.max(0, counted.getOrDefault(b.getId(), 0));
                if (exp != now) {
                    setBatchUnits(p, b, now, ref);
                }
                if (!counted.containsKey(b.getId()) && exp != 0) {
                    stats[3]++;
                }
                if (exp != 0 || counted.containsKey(b.getId())) {
                    saveResult(c, p, b, exp, now);
                }
            }
        }
        c.setStatus(InventoryCampaign.Status.CLOSED);
        c.setClosedAt(Instant.now());
        c.setClosedBy(TenantContext.actorName());
        // rapport d'inventaire : chiffres figés aux prix de la validation (et chiffres de l'ancien logiciel)
        reports.snapshot(c, req == null ? null : req.legacy());
        campaigns.save(c);
        disconnectCounters(c.getId());
        ResultsResponse res = results(id);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("lines", res.lines());
        details.put("linesWithGap", res.linesWithGap());
        details.put("totalValueDiff", res.totalValueDiff());
        details.put("lotsDated", stats[0]);
        details.put("datesMerged", stats[1]);
        details.put("lotsCreated", stats[2]);
        details.put("uncountedLotsZeroed", stats[3]);
        details.put("duplicatesConfirmed", dups.size());
        audit.record("INVENTORY_CLOSED", "Inventory", c.getId(), details);
        return res;
    }

    /**
     * Range les comptages d'un article sur ses lots existants (aucun lot créé, sauf pour un article qui n'en a pas).
     * <ol>
     *   <li>Comptage sur un lot : quand aucun comptage du lot ne confirme sa date (lot sans date, ou date corrigée),
     *       le lot prend la date la plus comptée ; les boîtes d'une autre date vont sur le lot de cette date, sinon
     *       sur un lot sans date encore libre (qui la prend), sinon restent sur le lot compté.</li>
     *   <li>Comptage sans lot avec une date : lot de cette date, sinon lot sans date libre, sinon le lot de la date
     *       la plus proche.</li>
     *   <li>Comptage sans lot ni date : les lots restants gardent leur stock dans la limite du comptage, en
     *       commençant par la péremption la plus lointaine ; le surplus va sur le lot le plus lointain.</li>
     * </ol>
     * Un lot qui reçoit des boîtes d'une date plus proche que la sienne prend cette date (on ne vend jamais un
     * périmé en le croyant plus loin). Le lot « à régulariser » ne reçoit jamais de boîtes : il repart de zéro.
     *
     * @param lots  lots verrouillés de l'article (un lot créé y est ajouté)
     * @param stats [0] lots datés, [1] dates regroupées, [2] lots créés
     * @return unités comptées par lot
     */
    private Map<UUID, Integer> place(Product p, List<Batch> lots, List<InventoryCount> pc, int[] stats) {
        int upb = p.effectiveUnitsPerBox();
        Map<UUID, Integer> counted = new LinkedHashMap<>();
        if (pc.isEmpty()) {
            return counted;
        }
        List<Batch> regular = new ArrayList<>(lots.stream().filter(b -> !b.isDeficit()).toList());
        Map<UUID, Batch> byId = regular.stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Function<InventoryCount, Integer> units = ic -> ic.getCountedBoxes() * upb + ic.getCountedUnits();
        // 1. comptages sur un lot
        Map<Batch, List<InventoryCount>> onLot = new LinkedHashMap<>();
        List<InventoryCount> free = new ArrayList<>();
        for (InventoryCount ic : pc) {
            Batch b = ic.getBatchId() == null ? null : byId.get(ic.getBatchId());
            if (b == null) {
                free.add(ic);
            } else {
                onLot.computeIfAbsent(b, k -> new ArrayList<>()).add(ic);
            }
        }
        for (Map.Entry<Batch, List<InventoryCount>> e : onLot.entrySet()) {
            Batch b = e.getKey();
            List<InventoryCount> ics = e.getValue();
            boolean dateConfirmed = b.getExpiryDate() != null && ics.stream()
                    .anyMatch(ic -> ic.getExpiryDate() == null || ic.getExpiryDate().equals(b.getExpiryDate()));
            if (!dateConfirmed && ics.stream().anyMatch(ic -> ic.getExpiryDate() != null && units.apply(ic) > 0)) {
                // date la plus comptée (à égalité : la plus proche)
                Map<LocalDate, Integer> perDate = new TreeMap<>();
                ics.stream().filter(ic -> ic.getExpiryDate() != null && units.apply(ic) > 0).forEach(ic -> perDate.merge(ic.getExpiryDate(), units.apply(ic), Integer::sum));
                LocalDate main = null;
                int best = Integer.MIN_VALUE;
                for (Map.Entry<LocalDate, Integer> u : perDate.entrySet()) {
                    if (u.getValue() > best) {
                        best = u.getValue();
                        main = u.getKey();
                    }
                }
                b.setExpiryDate(main);
                batches.save(b);
                stats[0]++;
            }
            counted.putIfAbsent(b.getId(), 0);
            for (InventoryCount ic : ics) {
                Batch t = b;
                if (ic.getExpiryDate() != null && !ic.getExpiryDate().equals(b.getExpiryDate()) && units.apply(ic) > 0) {
                    t = regular.stream().filter(x -> ic.getExpiryDate().equals(x.getExpiryDate()))
                            .min(Comparator.comparing((Batch x) -> !Objects.equals(x.getLotNumber(), b.getLotNumber()))).orElse(null);
                    if (t == null) {
                        t = regular.stream().filter(x -> x.getExpiryDate() == null && !counted.containsKey(x.getId())).findFirst().orElse(null);
                        if (t != null) {
                            t.setExpiryDate(ic.getExpiryDate());
                            batches.save(t);
                            stats[0]++;
                        }
                    }
                    if (t == null) {
                        t = b;
                        merge(t, ic.getExpiryDate(), stats);
                    }
                }
                if (t != b) {
                    ic.setBatchId(t.getId());
                    counts.save(ic);
                }
                counted.merge(t.getId(), units.apply(ic), Integer::sum);
            }
        }
        // 2. comptages sans lot, datés
        Map<LocalDate, Integer> dated = new TreeMap<>();
        int undated = 0;
        for (InventoryCount ic : free) {
            if (ic.getExpiryDate() != null) {
                dated.merge(ic.getExpiryDate(), units.apply(ic), Integer::sum);
            } else {
                undated += units.apply(ic);
            }
        }
        for (Map.Entry<LocalDate, Integer> e : dated.entrySet()) {
            if (e.getValue() == 0) {
                continue; // « vérifié, absent » : ne date ni ne crée aucun lot
            }
            LocalDate d = e.getKey();
            Batch t = regular.stream().filter(x -> d.equals(x.getExpiryDate())).findFirst()
                    .or(() -> regular.stream().filter(x -> x.getExpiryDate() == null && !counted.containsKey(x.getId())).findFirst())
                    .orElse(null);
            if (t != null && t.getExpiryDate() == null) {
                t.setExpiryDate(d);
                batches.save(t);
                stats[0]++;
            }
            if (t == null && !regular.isEmpty()) {
                // aucun lot de cette date : le lot de la date la plus proche (lots sans date en dernier)
                t = regular.stream().min(Comparator.comparing((Batch x) -> x.getExpiryDate() == null ? Long.MAX_VALUE
                        : Math.abs(java.time.temporal.ChronoUnit.DAYS.between(d, x.getExpiryDate())))).orElseThrow();
                merge(t, d, stats);
            }
            if (t == null) {
                t = newLot(p, null, d);
                regular.add(t);
                lots.add(t);
                stats[2]++;
            }
            counted.merge(t.getId(), e.getValue(), Integer::sum);
        }
        // 3. comptages sans lot ni date : les lots restants gardent leur stock dans la limite du comptage
        if (free.stream().anyMatch(ic -> ic.getExpiryDate() == null)) {
            List<Batch> rest = regular.stream().filter(x -> !counted.containsKey(x.getId()) && x.totalUnits(upb) > 0)
                    .sorted(Comparator.comparing(Batch::getExpiryDate, Comparator.nullsFirst(Comparator.<LocalDate>naturalOrder())).reversed())
                    .toList();
            int left = undated;
            for (Batch b : rest) {
                int keep = Math.min(left, b.totalUnits(upb));
                if (keep > 0) {
                    counted.merge(b.getId(), keep, Integer::sum);
                    left -= keep;
                }
            }
            if (left > 0) {
                Batch t = regular.stream()
                        .max(Comparator.comparing(Batch::getExpiryDate, Comparator.nullsFirst(Comparator.<LocalDate>naturalOrder())))
                        .orElse(null);
                if (t == null) {
                    t = newLot(p, null, null);
                    regular.add(t);
                    lots.add(t);
                    stats[2]++;
                }
                counted.merge(t.getId(), left, Integer::sum);
            }
        }
        return counted;
    }

    /** Boîtes d'une autre date regroupées sur un lot existant : il garde la date la plus proche. */
    private void merge(Batch t, LocalDate d, int[] stats) {
        stats[1]++;
        if (t.getExpiryDate() == null || d.isBefore(t.getExpiryDate())) {
            t.setExpiryDate(d);
            batches.save(t);
        }
    }

    /** Lot créé à la validation, seulement pour un article qui n'a encore aucun lot. */
    private Batch newLot(Product p, String lotNumber, LocalDate expiry) {
        Batch n = new Batch();
        n.setProductId(p.getId());
        n.setLotNumber(lotNumber == null || lotNumber.isBlank() ? "INV-" + LocalDate.now() : lotNumber);
        n.setExpiryDate(expiry);
        n.setPurchasePriceBox(p.getPurchasePriceBox());
        return batches.save(n);
    }

    // ------------------------------------------------------------ garde-fous : comptages en double

    /** Même lot, même date, même quantité saisis plusieurs fois (souvent le même compteur reconnecté). */
    public static final String DUP_EXACT = "EXACT";
    /** Même compteur, même lot, même date, même rayon, quantités différentes : un recomptage saisi en plus ? */
    public static final String DUP_SAME_PLACE = "SAME_PLACE";

    public record DuplicateCount(UUID id, int boxes, int units, String countedBy, Instant countedAt, String shelf) {
    }

    /**
     * @param kind {@link #DUP_EXACT} ou {@link #DUP_SAME_PLACE}
     * @param counts du plus ancien au plus récent
     */
    public record DuplicateGroup(String kind, UUID productId, String productName, UUID batchId, String lotNumber,
                                 LocalDate expiryDate, List<DuplicateCount> counts) {
    }

    /** Nom du compteur sans « (téléphone) » ni différence de casse ou d'espaces. */
    static String counterKey(String name) {
        return name == null ? "" : name.replaceAll("\\s*\\([^)]*\\)\\s*$", "").trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }

    /** Comptages suspects d'un inventaire en cours ou clôturé : à retirer ou confirmer avant la validation. */
    @Transactional(readOnly = true)
    public List<DuplicateGroup> duplicates(UUID id) {
        InventoryCampaign campaign = load(id);
        record Row(UUID id, UUID productId, String productName, UUID batchId, String lotNumber, LocalDate expiry, int boxes,
                   int units, String by, Instant at, UUID shelfId, String shelf) {
        }
        List<Row> rows = jdbc.query("""
                select k.id, k.product_id, p.name, k.batch_id, b.lot_number, coalesce(k.expiry_date, b.expiry_date) as expiry,
                       k.counted_boxes, k.counted_units, k.counted_by_name, k.counted_at, k.shelf_id, sh.name as shelf
                from inventory_counts k join products p on p.id = k.product_id
                left join batches b on b.id = k.batch_id left join shelves sh on sh.id = k.shelf_id
                where k.campaign_id = ? and k.product_id in (select product_id from inventory_counts where campaign_id = ?
                                                              group by product_id having count(*) > 1)
                order by p.name, k.counted_at
                """, (rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class), rs.getString("name"),
                rs.getObject("batch_id", UUID.class), rs.getString("lot_number"),
                rs.getDate("expiry") == null ? null : rs.getDate("expiry").toLocalDate(), rs.getInt("counted_boxes"),
                rs.getInt("counted_units"), rs.getString("counted_by_name"), rs.getTimestamp("counted_at").toInstant(),
                rs.getObject("shelf_id", UUID.class), rs.getString("shelf")), id, id);
        List<DuplicateGroup> out = new ArrayList<>();
        Set<UUID> inExact = new HashSet<>();
        Function<Row, DuplicateCount> dc = r -> new DuplicateCount(r.id(), r.boxes(), r.units(), r.by(), r.at(), r.shelf());
        // même article, même lot, même date, même quantité
        Map<List<Object>, List<Row>> exact = rows.stream().collect(Collectors.groupingBy(
                r -> java.util.Arrays.asList(r.productId(), r.batchId(), r.expiry(), r.boxes(), r.units()), LinkedHashMap::new, Collectors.toList()));
        exact.values().stream().filter(g -> g.size() > 1).forEach(g -> {
            Row f = g.getFirst();
            g.forEach(r -> inExact.add(r.id()));
            out.add(new DuplicateGroup(DUP_EXACT, f.productId(), f.productName(), f.batchId(), f.lotNumber(), f.expiry(),
                    g.stream().map(dc).toList()));
        });
        // même compteur, même lot, même date, même rayon, quantités différentes
        Map<List<Object>, List<Row>> place = rows.stream().collect(Collectors.groupingBy(
                r -> java.util.Arrays.asList(r.productId(), r.batchId(), r.expiry(), counterKey(r.by()), r.shelfId()),
                LinkedHashMap::new, Collectors.toList()));
        place.values().stream().filter(g -> g.size() > 1 && !g.stream().allMatch(r -> inExact.contains(r.id()))).forEach(g -> {
            Row f = g.getFirst();
            out.add(new DuplicateGroup(DUP_SAME_PLACE, f.productId(), f.productName(), f.batchId(), f.lotNumber(), f.expiry(),
                    g.stream().map(dc).toList()));
        });
        out.sort(Comparator.comparing(DuplicateGroup::productName, String.CASE_INSENSITIVE_ORDER));
        // reprise : les doublons déjà confirmés à la validation ne reviennent pas, seuls comptent ceux de la reprise.
        // Ajouter des boîtes à un comptage validé (même compteur, même rayon, autre quantité) est l'usage normal de la
        // reprise : seule une même quantité recomptée reste signalée, ou deux saisies de la reprise au même endroit.
        if (resuming(campaign)) {
            out.removeIf(g -> {
                long fresh = g.counts().stream().filter(x -> !validatedCount(campaign, x.countedAt())).count();
                return fresh == 0 || (DUP_SAME_PLACE.equals(g.kind()) && g.counts().stream()
                        .filter(x -> !inExact.contains(x.id()) && !validatedCount(campaign, x.countedAt())).count() < 2);
            });
        }
        return out;
    }

    static final String VALIDATED_COUNT = "Comptage déjà validé : il ne se modifie plus. Pendant la reprise, comptez seulement les boîtes en plus.";

    /** Retire une saisie (doublon) d'un inventaire en cours ; tracé dans le journal. */
    @Transactional
    public void removeCount(UUID id, UUID countId) {
        InventoryCampaign c = load(id);
        if (c.getStatus() != InventoryCampaign.Status.IN_PROGRESS) {
            throw new ApiException(ErrorCode.INVENTORY_NOT_OPEN);
        }
        InventoryCount ic = counts.findById(countId).filter(x -> x.getCampaignId().equals(id))
                .orElseThrow(() -> ApiException.notFound("Comptage"));
        if (validatedCount(c, ic.getCountedAt())) {
            throw new ApiException(ErrorCode.INVENTORY_STATE, VALIDATED_COUNT);
        }
        counts.delete(ic);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("count", countId.toString());
        details.put("product", ic.getProductId().toString());
        details.put("boxes", ic.getCountedBoxes());
        details.put("units", ic.getCountedUnits());
        details.put("countedBy", ic.getCountedByName() == null ? "" : ic.getCountedByName());
        details.put("countedAt", ic.getCountedAt().toString());
        audit.record("INVENTORY_COUNT_REMOVED", "Inventory", id, details);
    }

    /** Comptages déjà reçus pour un article (alerte « déjà compté » avant d'en saisir un autre). */
    @Transactional(readOnly = true)
    public List<CountLine> countsOfProduct(UUID id, UUID productId) {
        load(id);
        String name = products.findById(productId).map(Product::getName).orElse(null);
        return counts.findByCampaignId(id).stream().filter(ic -> ic.getProductId().equals(productId))
                .sorted(Comparator.comparing(InventoryCount::getCountedAt))
                .map(ic -> new CountLine(ic.getId(), ic.getProductId(), name, ic.getBatchId(), ic.getShelfId(), ic.getCountedBoxes(),
                        ic.getCountedUnits(), ic.getCountedByName(), ic.getCountedAt(), ic.getExpiryDate()))
                .toList();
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
                c.isIncludeNoZone(), c.getPeriodFrom(), c.getPeriodTo(), c.getDefaultExpiry(), c.getReopenedAt(),
                c.getReopenedBy(), c.getReopenCount(), c.getCompletedAt(), c.getCompletedBy(), InventoryReportService.imported(c));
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
