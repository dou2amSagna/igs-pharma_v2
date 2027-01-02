package com.igspharma.stock;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.pos.DocumentNumberService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Contrôle de stock à la caisse (« Contrôle stock ») : le caissier recompte quelques articles au rayon (ou au total) ;
 * le contrôle ne modifie jamais le stock. Chaque différence avec le stock du logiciel devient un écart :
 * <ul>
 *     <li>tant que la caisse du contrôle est ouverte, la caisse vérifie ses écarts, corrige ses ventes mal saisies puis
 *     revérifie ({@link #recheck}) : un écart qui disparaît est classé « corrigé à la caisse » ;</li>
 *     <li>à la fermeture de la caisse ({@link #confirmForSession}), les écarts restants passent au titulaire (application
 *     + WhatsApp), qui les régularise (ajustement de stock tracé) ou les garde dans Gestion des stocks › Écarts de stock ;</li>
 *     <li>contrôle fait sans caisse ouverte : écarts transmis tout de suite.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class StockControlService {

    public enum Scope { SHELF, ALL }

    public record CountLine(@NotNull UUID productId, @NotNull @DecimalMin("0") BigDecimal counted) {
    }

    /**
     * @param sessionId          caisse ouverte au moment du comptage (aucune avant l'ouverture)
     * @param referenceSessionId caisse dont on recompte les produits vendus (en cours ou dernière fermée), facultatif
     */
    public record ControlRequest(Scope scope, UUID sessionId,
                                 @NotNull @Size(min = 1, max = 300) List<@Valid CountLine> lines, UUID referenceSessionId) {
        public ControlRequest(Scope scope, UUID sessionId, List<CountLine> lines) {
            this(scope, sessionId, lines, null);
        }
    }

    /** Caisse proposée pour un contrôle après vente : ouverte, ou fermée récemment ; produits suivis vendus. */
    public record SessionRef(UUID id, String number, String team, String cashierName, String status, Instant openedAt,
                             Instant closedAt, int products, String label) {
    }

    /**
     * Produit vendu ou reçu (BL validé) pendant une caisse (suivi de stock) : à recompter.
     *
     * @param sold     quantité vendue (retours déduits)
     * @param received boîtes entrées par les BL validés pendant la caisse (gratuites comprises)
     */
    public record SoldProduct(UUID productId, String productName, String rack, long sold, long received) {
    }

    /**
     * @param firstCountedQty premier comptage quand la caisse a revérifié l'écart (sinon null)
     * @param reserveQty      boîtes en réserve aujourd'hui (non recomptées quand le contrôle porte sur le rayon)
     * @param stockQty        stock total du logiciel à cet instant (rayon + réserve), conservé si l'écart est gardé
     * @param stockAfter      stock total si l'écart est régularisé ({@code null} pour un écart déjà traité)
     */
    public record LineResponse(UUID id, UUID productId, String productName, BigDecimal systemQty, BigDecimal countedQty,
                               BigDecimal diff, long gapValue, String resolution, String resolutionNote,
                               String resolvedBy, Instant resolvedAt, BigDecimal firstCountedQty, Integer reserveQty,
                               BigDecimal stockQty, BigDecimal stockAfter) {
    }

    /**
     * @param confirmed     écarts transmis au titulaire (sinon : en vérification à la caisse jusqu'à sa fermeture)
     * @param reviewSession caisse ouverte dont la fermeture transmettra les écarts restants
     */
    public record ControlResponse(UUID id, String number, Scope scope, String status, String userName, Instant createdAt,
                                  int linesCount, int gapsCount, int openGaps, long gapValue, List<LineResponse> lines,
                                  UUID referenceSessionId, String referenceSession, boolean confirmed,
                                  String reviewSession) {
    }

    /**
     * Revérification des écarts après correction des ventes : produits recomptés maintenant (facultatif). Un écart non
     * recompté reprend son comptage, ajusté des ventes et entrées faites depuis.
     */
    public record RecheckRequest(@Size(max = 300) List<@Valid CountLine> lines) {
    }

    /** Vente d'un produit en écart, pendant la caisse du contrôle (à vérifier, à corriger si elle est mal saisie). */
    /** Vente d'un produit en écart ; {@code mine} : vente faite par l'utilisateur ou dans la caisse qu'il a ouverte (il la corrige tant qu'elle est ouverte). */
    public record GapSale(UUID saleId, String number, Instant at, String cashierName, String sessionNumber,
                          String sessionStatus, UUID productId, String mode, int quantity, int returnedQty, boolean mine) {
    }

    public record ResolveRequest(@NotNull @Pattern(regexp = "ADJUST|KEEP") String action, UUID batchId,
                                 @Size(max = 40) String reason, @Size(max = 300) String note) {
    }

    /**
     * Écart à régulariser, pour la liste « Écarts de stock (caisse) ».
     *
     * @param pending       en vérification à la caisse (caisse encore ouverte) : pas encore à régulariser
     * @param reviewSession caisse ouverte qui vérifie l'écart
     */
    public record GapRow(UUID lineId, UUID controlId, String number, Instant createdAt, String userName, Scope scope,
                         UUID productId, String productName, BigDecimal systemQty, BigDecimal countedQty, BigDecimal diff,
                         long gapValue, String resolution, String resolutionNote, String resolvedBy, Instant resolvedAt,
                         String referenceSession, boolean pending, String reviewSession) {
    }

    /** Écart encore vérifié par la caisse : contrôle non transmis et caisse de vérification encore ouverte. */
    private static final String PENDING_SQL = "(c.confirmed_at is null and exists (select 1 from cash_sessions rv "
            + "where rv.id = c.review_session_id and rv.status = 'OPEN'))";

    private final JdbcTemplate jdbc;
    private final ShelfReserveService shelfReserve;
    private final StockService stock;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final OwnerAlertService ownerAlerts;

    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    @Transactional
    public ControlResponse create(ControlRequest req) {
        Scope scope = req.scope() == null ? Scope.ALL : req.scope();
        Map<UUID, BigDecimal> counted = new LinkedHashMap<>();
        for (CountLine l : req.lines()) {
            counted.put(l.productId(), l.counted().setScale(2, RoundingMode.HALF_UP));
        }
        UUID tenant = TenantContext.requireTenantId();
        if (req.referenceSessionId() != null && jdbc.queryForObject("select count(*) from cash_sessions where id = ?",
                Integer.class, req.referenceSessionId()) == 0) {
            throw ApiException.notFound("Caisse");
        }
        UUID id = UUID.randomUUID();
        String number = numbers.next(DocumentNumberService.DocType.CTL);
        Computed c = compute(id, tenant, scope, counted);
        // écarts vérifiés par la caisse ouverte (la sienne, sinon celle dont on recompte les ventes) jusqu'à sa fermeture
        UUID review = c.gaps() == 0 ? null : reviewSession(req.sessionId(), req.referenceSessionId());
        jdbc.update("""
                insert into stock_controls (id, tenant_id, number, scope, status, session_id, user_id, user_name,
                                            reference_session_id, review_session_id, confirmed_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tenant, number, scope.name(), c.status(), req.sessionId(), TenantContext.actorId(), TenantContext.actorName(),
                req.referenceSessionId(), review, review == null ? Timestamp.from(Instant.now()) : null);
        persist(id, number, scope, req.referenceSessionId(), c, TenantContext.actorName(), review == null);
        return get(id);
    }

    /**
     * Validation d'un contrôle fait à plusieurs ({@link StockControlLiveService}) : mêmes lignes (stock du logiciel à cet
     * instant), même vérification par la caisse puis même alerte au titulaire que pour un contrôle fait seul.
     */
    @Transactional
    public ControlResponse closeOpen(UUID id, Map<UUID, BigDecimal> counted, String counters) {
        Map<String, Object> h = jdbc.queryForMap("select number, scope, session_id, reference_session_id from stock_controls where id = ? and status = 'OPEN' for update", id);
        Scope scope = Scope.valueOf((String) h.get("scope"));
        String number = (String) h.get("number");
        UUID ref = (UUID) h.get("reference_session_id");
        Computed c = compute(id, TenantContext.requireTenantId(), scope, counted);
        UUID review = c.gaps() == 0 ? null : reviewSession((UUID) h.get("session_id"), ref);
        jdbc.update("""
                update stock_controls set status = ?, closed_at = now(), closed_by = ?, qr_token_hash = null,
                       review_session_id = ?, confirmed_at = ? where id = ?
                """, c.status(), TenantContext.actorName(), review, review == null ? Timestamp.from(Instant.now()) : null, id);
        persist(id, number, scope, ref, c, counters, review == null);
        return get(id);
    }

    /** Première caisse encore ouverte parmi celle du contrôle et celle dont on recompte les ventes (ou aucune). */
    private UUID reviewSession(UUID sessionId, UUID referenceSessionId) {
        for (UUID s : new UUID[]{sessionId, referenceSessionId}) {
            if (s != null && Boolean.TRUE.equals(jdbc.queryForObject(
                    "select exists (select 1 from cash_sessions where id = ? and status = 'OPEN')", Boolean.class, s))) {
                return s;
            }
        }
        return null;
    }

    private record Computed(List<Object[]> lines, int gaps, long gapValue, List<String> gapText) {
        String status() {
            return gaps == 0 ? "OK" : "GAP";
        }
    }

    /** Écart de chaque produit compté avec le stock du logiciel (au rayon ou au total) à cet instant. */
    private Computed compute(UUID id, UUID tenant, Scope scope, Map<UUID, BigDecimal> counted) {
        Map<UUID, ShelfReserveService.Row> rows = shelfReserve.rowsFor(counted.keySet());
        List<Object[]> lines = new ArrayList<>();
        int gaps = 0;
        long gapValue = 0;
        List<String> gapText = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> e : counted.entrySet()) {
            ShelfReserveService.Row r = rows.get(e.getKey());
            if (r == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Article introuvable ou sans suivi de stock");
            }
            BigDecimal system = (scope == Scope.SHELF ? r.shelf() : r.total()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal diff = e.getValue().subtract(system);
            if (diff.abs().compareTo(TOLERANCE) < 0) {
                diff = BigDecimal.ZERO.setScale(2);
            }
            long value = diff.multiply(BigDecimal.valueOf(r.purchasePrice())).setScale(0, RoundingMode.HALF_UP).longValue();
            if (diff.signum() != 0) {
                gaps++;
                gapValue += value;
                gapText.add(r.name() + " : compté " + fmt(e.getValue()) + " / logiciel " + fmt(system)
                        + " (" + (diff.signum() > 0 ? "+" : "") + fmt(diff) + ")");
            }
            lines.add(new Object[]{UUID.randomUUID(), tenant, id, r.productId(), r.name(), system, e.getValue(), diff, value});
        }
        return new Computed(lines, gaps, gapValue, gapText);
    }

    /** @param alertNow écarts transmis tout de suite au titulaire (sinon : à la fermeture de la caisse qui les vérifie) */
    private void persist(UUID id, String number, Scope scope, UUID referenceSessionId, Computed c, String counters,
                         boolean alertNow) {
        jdbc.batchUpdate("""
                insert into stock_control_lines (id, tenant_id, control_id, product_id, product_name, system_qty, counted_qty,
                                                 diff, gap_value)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, c.lines());
        Map<String, Object> details = new java.util.LinkedHashMap<>(Map.of("number", number, "lines", c.lines().size(), "gaps", c.gaps(),
                "gapValue", c.gapValue()));
        if (counters != null && !counters.isBlank()) {
            details.put("counters", counters); // contrôle fait à plusieurs : qui a compté
        }
        details.put("sentToOwner", alertNow);
        audit.record("STOCK_CONTROL", "StockControl", id, details);
        if (c.gaps() > 0 && alertNow) {
            alertOwner(id, number, scope, referenceSessionId, c.gapText(), c.gapValue(),
                    counters == null || counters.isBlank() ? "La caisse" : counters, null);
        }
    }

    /** Alerte au titulaire (application + WhatsApp) : écarts à régulariser dans Gestion des stocks › Écarts de stock. */
    private void alertOwner(UUID id, String number, Scope scope, UUID referenceSessionId, List<String> gapText, long gapValue,
                            String who, String closedSession) {
        int gaps = gapText.size();
        String ref = referenceSessionId == null ? null : sessionLabel(referenceSessionId);
        String when = closedSession == null ? "" : "Confirmé à la fermeture de la " + closedSession + " · ";
        String detail = when + (ref == null ? "" : "Après la " + ref + " · ") + String.join(" ; ", gapText);
        ownerAlerts.alert("STOCK_CONTROL_GAP", "Écart de stock " + number + " (" + gaps + " article" + (gaps > 1 ? "s" : "") + ")",
                who + " · " + detail, "/stock?tab=ecarts",
                "📦 " + ownerAlerts.pharmacyName() + "\nContrôle de stock " + number + " par " + who + " : " + gaps
                        + " écart" + (gaps > 1 ? "s" : "") + " (" + (scope == Scope.SHELF ? "rayon" : "stock total") + ")"
                        + (ref == null ? "" : ", produits vendus pendant la " + ref)
                        + (closedSession == null ? "" : ", non corrigé(s) à la fermeture de la " + closedSession) + "\n"
                        + gapText.stream().limit(8).collect(Collectors.joining("\n"))
                        + (gapText.size() > 8 ? "\n… et " + (gapText.size() - 8) + " autre(s)" : "")
                        + "\nValeur au prix d'achat : " + OwnerAlertService.money(gapValue)
                        + "\nÀ régulariser dans Gestion des stocks › Écarts de stock.",
                null, "StockControl", id.toString());
    }

    /**
     * Fermeture d'une caisse : les contrôles qu'elle vérifiait sont transmis au titulaire avec leurs écarts restants
     * (ceux que la caisse n'a pas corrigés). Appelé après l'enregistrement de la clôture et de la fermeture forcée, dans
     * une transaction à part (une erreur ici ne défait pas la fermeture). Reprend aussi les contrôles restés en attente
     * d'une caisse déjà fermée (transmission échouée lors de sa fermeture), chacun avec le nom de sa propre caisse.
     *
     * @return nombre de contrôles transmis avec au moins un écart
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int confirmForSession(UUID sessionId) {
        List<Map<String, Object>> ctls = jdbc.queryForList("""
                select c.id, c.number, c.scope, c.reference_session_id, c.review_session_id,
                       coalesce(c.closed_by, c.user_name) as who
                from stock_controls c
                where c.confirmed_at is null and c.review_session_id is not null
                  and (c.review_session_id = ?
                       or exists (select 1 from cash_sessions rv where rv.id = c.review_session_id and rv.status <> 'OPEN'))
                order by c.created_at
                for update of c
                """, sessionId);
        if (ctls.isEmpty()) {
            return 0;
        }
        int sent = 0;
        for (Map<String, Object> h : ctls) {
            UUID id = (UUID) h.get("id");
            UUID review = (UUID) h.get("review_session_id");
            String closed = sessionLabel(review);
            jdbc.update("update stock_controls set confirmed_at = now() where id = ?", id);
            List<Map<String, Object>> open = jdbc.queryForList("""
                    select product_name, system_qty, counted_qty, diff, gap_value from stock_control_lines
                    where control_id = ? and diff <> 0 and resolution is null order by abs(diff) desc, product_name
                    """, id);
            if (open.isEmpty()) {
                continue;
            }
            List<String> text = open.stream().map(l -> l.get("product_name") + " : compté " + fmt((BigDecimal) l.get("counted_qty"))
                    + " / logiciel " + fmt((BigDecimal) l.get("system_qty")) + " (" + (((BigDecimal) l.get("diff")).signum() > 0 ? "+" : "")
                    + fmt((BigDecimal) l.get("diff")) + ")").toList();
            long value = open.stream().mapToLong(l -> ((Number) l.get("gap_value")).longValue()).sum();
            alertOwner(id, (String) h.get("number"), Scope.valueOf((String) h.get("scope")), (UUID) h.get("reference_session_id"),
                    text, value, h.get("who") == null ? "La caisse" : (String) h.get("who"), closed == null ? "caisse" : closed);
            audit.record("STOCK_CONTROL_CONFIRMED", "StockControl", id, Map.of("number", h.get("number"), "gaps", open.size(),
                    "session", review.toString()));
            sent++;
        }
        return sent;
    }

    /**
     * La caisse revérifie ses écarts après avoir corrigé ses ventes : chaque produit recompté est comparé au stock du
     * logiciel de maintenant. Écart disparu : classé « corrigé à la caisse » (CORRECTED, aucun mouvement de stock) ; sinon
     * la ligne prend le nouveau comptage (le premier est gardé). Les écarts déjà traités par le titulaire ne bougent pas.
     */
    @Transactional
    public ControlResponse recheck(UUID id, RecheckRequest req) {
        List<Map<String, Object>> found = jdbc.queryForList(
                "select c.number, c.scope, c.status, c.confirmed_at is not null as confirmed from stock_controls c where c.id = ? for update", id);
        if (found.isEmpty()) {
            throw ApiException.notFound("Contrôle de stock");
        }
        Map<String, Object> h = found.get(0);
        if ("OPEN".equals(h.get("status")) || "CANCELLED".equals(h.get("status"))) {
            throw new ApiException(ErrorCode.CONFLICT, "Contrôle pas encore validé : rien à revérifier");
        }
        // écarts transmis au titulaire (caisse fermée) : c'est à lui de les traiter
        if (Boolean.TRUE.equals(h.get("confirmed")) && !com.igspharma.security.CurrentUser.has("stock:adjust")) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Écarts déjà transmis au titulaire : il les traite dans Gestion des stocks");
        }
        Scope scope = Scope.valueOf((String) h.get("scope"));
        Map<UUID, BigDecimal> recounted = new LinkedHashMap<>();
        for (CountLine l : req == null || req.lines() == null ? List.<CountLine>of() : req.lines()) {
            recounted.put(l.productId(), l.counted().setScale(2, RoundingMode.HALF_UP));
        }
        // écarts encore ouverts ; comptage de référence et heure de ce comptage (recomptage, sinon validation du contrôle)
        List<Map<String, Object>> gapLines = jdbc.queryForList("""
                select l.id, l.product_id, l.counted_qty, coalesce(l.recounted_at, c.closed_at, c.created_at) as base_at,
                       case when p.retail_enabled and p.units_per_box > 1 then p.units_per_box else 1 end as upb
                from stock_control_lines l join stock_controls c on c.id = l.control_id join products p on p.id = l.product_id
                where l.control_id = ? and l.diff <> 0 and l.resolution is null for update of l
                """, id);
        Map<UUID, ShelfReserveService.Row> rows = shelfReserve.rowsFor(gapLines.stream().map(l -> (UUID) l.get("product_id")).toList());
        int corrected = 0;
        int still = 0;
        for (Map<String, Object> l : gapLines) {
            UUID productId = (UUID) l.get("product_id");
            ShelfReserveService.Row r = rows.get(productId);
            if (r == null) {
                continue;
            }
            UUID lineId = (UUID) l.get("id");
            BigDecimal explicit = recounted.get(productId);
            // sans recomptage : comptage de référence + ventes et entrées faites depuis (les corrections et annulations des
            // ventes d'avant le comptage n'y entrent pas : elles corrigent le logiciel, pas le rayon)
            BigDecimal now = explicit != null ? explicit : ((BigDecimal) l.get("counted_qty")).add(movedSince(productId,
                    (Timestamp) l.get("base_at"), ((Number) l.get("upb")).intValue())).max(BigDecimal.ZERO);
            BigDecimal system = (scope == Scope.SHELF ? r.shelf() : r.total()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal diff = now.subtract(system);
            String how = explicit != null ? "recompté " + fmt(now) : "comptage repris (" + fmt(now) + ")";
            if (diff.abs().compareTo(TOLERANCE) < 0) {
                jdbc.update("""
                        update stock_control_lines set resolution = 'CORRECTED', resolution_note = ?, resolved_by = ?,
                               resolved_at = now() where id = ?
                        """, "Corrigé à la caisse : " + how + ", logiciel " + fmt(system), TenantContext.actorName(), lineId);
                corrected++;
            } else {
                long value = diff.multiply(BigDecimal.valueOf(r.purchasePrice())).setScale(0, RoundingMode.HALF_UP).longValue();
                jdbc.update("""
                        update stock_control_lines set first_counted_qty = coalesce(first_counted_qty, counted_qty),
                               system_qty = ?, counted_qty = ?, diff = ?, gap_value = ?, recounted_at = now() where id = ?
                        """, system, now, diff, value, lineId);
                still++;
            }
        }
        Integer open = jdbc.queryForObject("select count(*) from stock_control_lines where control_id = ? and diff <> 0 and resolution is null",
                Integer.class, id);
        if (open != null && open == 0) {
            jdbc.update("update stock_controls set status = 'DONE' where id = ? and status = 'GAP'", id);
        }
        audit.record("STOCK_CONTROL_RECHECKED", "StockControl", id, Map.of("number", h.get("number"), "corrected", corrected,
                "stillGaps", still));
        return get(id);
    }

    /**
     * Boîtes entrées (+) et sorties (-) du stock d'un produit depuis un instant, hors corrections et annulations de ventes
     * faites avant cet instant (elles remettent le logiciel d'accord avec le rayon, le rayon n'a pas bougé).
     */
    private BigDecimal movedSince(UUID productId, Timestamp since, int upb) {
        Long units = jdbc.queryForObject("""
                select coalesce(sum(m.boxes_delta * ? + m.units_delta), 0) from stock_movements m
                where m.product_id = ? and m.created_at > ?
                  and not (m.reason in ('SALE_CORRECTION', 'VOID') and exists (
                      select 1 from sales v where v.number = split_part(m.reference_id, ' ', 1)
                        and coalesce(v.completed_at, v.created_at) <= ?))
                """, Long.class, upb, productId, since, since);
        return BigDecimal.valueOf(units == null ? 0 : units).divide(BigDecimal.valueOf(Math.max(1, upb)), 2, RoundingMode.HALF_UP);
    }

    /**
     * Ventes des produits en écart pendant la caisse du contrôle (caisse recomptée, caisse du compteur, caisse qui
     * vérifie) ; sans caisse, celles des 12 heures avant le contrôle. Ventes encaissées seulement, la plus récente d'abord.
     */
    @Transactional(readOnly = true)
    public List<GapSale> gapSales(UUID id) {
        List<Map<String, Object>> found = jdbc.queryForList(
                "select session_id, reference_session_id, review_session_id, created_at from stock_controls where id = ?", id);
        if (found.isEmpty()) {
            throw ApiException.notFound("Contrôle de stock");
        }
        Map<String, Object> h = found.get(0);
        List<UUID> products = jdbc.queryForList("select distinct product_id from stock_control_lines where control_id = ? and diff <> 0",
                UUID.class, id);
        if (products.isEmpty()) {
            return List.of();
        }
        UUID me = com.igspharma.security.CurrentUser.id();
        List<UUID> sessions = java.util.stream.Stream.of(h.get("reference_session_id"), h.get("session_id"), h.get("review_session_id"))
                .filter(java.util.Objects::nonNull).map(UUID.class::cast).distinct().toList();
        List<Object> args = new ArrayList<>(products);
        String where;
        if (sessions.isEmpty()) {
            Timestamp at = (Timestamp) h.get("created_at");
            where = "coalesce(v.completed_at, v.created_at) between ? and ?";
            args.add(Timestamp.from(at.toInstant().minus(java.time.Duration.ofHours(12))));
            args.add(at);
        } else {
            where = "v.session_id in (" + String.join(",", java.util.Collections.nCopies(sessions.size(), "?")) + ")";
            args.addAll(sessions);
        }
        return jdbc.query("""
                select v.id, v.number, coalesce(v.completed_at, v.created_at) as at, v.cashier_name, s.number as session_number,
                       s.status as session_status, sl.product_id, sl.mode, sl.quantity, sl.returned_qty, s.cashier_id, v.cashier_id
                from sales v join sale_lines sl on sl.sale_id = v.id left join cash_sessions s on s.id = v.session_id
                where sl.product_id in (%s) and v.status = 'COMPLETED' and v.kind = 'SALE' and %s
                order by at desc limit 500
                """.formatted(String.join(",", java.util.Collections.nCopies(products.size(), "?")), where),
                (rs, i) -> new GapSale(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8), rs.getInt(9), rs.getInt(10),
                        me != null && (me.equals(rs.getObject(11, UUID.class)) || me.equals(rs.getObject(12, UUID.class)))),
                args.toArray());
    }

    private static String fmt(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString().replace('.', ',');
    }

    @Transactional(readOnly = true)
    public ControlResponse get(UUID id) {
        List<ControlResponse> list = query(" where c.id = ?", List.of(id), true);
        if (list.isEmpty()) {
            throw ApiException.notFound("Contrôle de stock");
        }
        return list.get(0);
    }

    /** Contrôles qu'une caisse vérifie encore, avec des écarts non corrigés (rappel à la clôture de la caisse). */
    @Transactional(readOnly = true)
    public List<ControlResponse> reviewedBy(UUID sessionId) {
        return query(" where c.review_session_id = ? and c.confirmed_at is null", List.of(sessionId), true).stream()
                .filter(c -> c.openGaps() > 0).toList();
    }

    @Transactional(readOnly = true)
    public List<ControlResponse> list(LocalDate from, LocalDate to, String status) {
        StringBuilder w = new StringBuilder(" where 1 = 1");
        List<Object> args = new ArrayList<>();
        ZoneId zone = ZoneId.of("Africa/Dakar");
        if (from != null) {
            w.append(" and c.created_at >= ?");
            args.add(Timestamp.from(from.atStartOfDay(zone).toInstant()));
        }
        if (to != null) {
            w.append(" and c.created_at < ?");
            args.add(Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()));
        }
        if (status != null && !status.isBlank()) {
            w.append(" and c.status = ?");
            args.add(status.toUpperCase());
        }
        return query(w.toString(), args, false);
    }

    private List<ControlResponse> query(String where, List<Object> args, boolean withLines) {
        List<ControlResponse> out = jdbc.query("""
                select c.id, c.number, c.scope, c.status, c.user_name, c.created_at, c.reference_session_id,
                       s.number as ref_number, s.team as ref_team, s.cashier_name as ref_cashier, s.closed_at as ref_closed,
                       count(l.id) as lines_count,
                       count(l.id) filter (where l.diff <> 0) as gaps,
                       count(l.id) filter (where l.diff <> 0 and l.resolution is null) as open_gaps,
                       coalesce(sum(l.gap_value) filter (where l.resolution is distinct from 'CORRECTED'), 0) as gap_value,
                       not %s as confirmed,
                       rv.number as rv_number, rv.team as rv_team, rv.cashier_name as rv_cashier, rv.status as rv_status
                from stock_controls c left join stock_control_lines l on l.control_id = c.id
                left join cash_sessions s on s.id = c.reference_session_id
                left join cash_sessions rv on rv.id = c.review_session_id
                """.formatted(PENDING_SQL) + where + " group by c.id, s.id, rv.id order by c.created_at desc limit 500",
                (rs, i) -> {
                    boolean confirmed = rs.getBoolean("confirmed");
                    return new ControlResponse(rs.getObject("id", UUID.class), rs.getString("number"),
                            Scope.valueOf(rs.getString("scope")), rs.getString("status"), rs.getString("user_name"),
                            rs.getTimestamp("created_at").toInstant(), rs.getInt("lines_count"), rs.getInt("gaps"),
                            rs.getInt("open_gaps"), rs.getLong("gap_value"), List.of(), rs.getObject("reference_session_id", UUID.class),
                            rs.getString("ref_number") == null ? null : label(rs.getString("ref_number"), rs.getString("ref_team"),
                                    rs.getString("ref_cashier"), rs.getTimestamp("ref_closed")),
                            confirmed, confirmed || rs.getString("rv_number") == null ? null
                                    : label(rs.getString("rv_number"), rs.getString("rv_team"), rs.getString("rv_cashier"), null));
                }, args.toArray());
        if (!withLines) {
            return out;
        }
        List<ControlResponse> full = new ArrayList<>();
        for (ControlResponse c : out) {
            List<LineResponse> lines = jdbc.query("""
                    select id, product_id, product_name, system_qty, counted_qty, diff, gap_value, resolution, resolution_note,
                           resolved_by, resolved_at, first_counted_qty
                    from stock_control_lines where control_id = ? order by abs(diff) desc, product_name
                    """, (rs, i) -> new LineResponse(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                    rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getLong(7), rs.getString(8),
                    rs.getString(9), rs.getString(10), rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant(),
                    rs.getBigDecimal(12), null, null, null), c.id());
            lines = withStock(lines);
            full.add(new ControlResponse(c.id(), c.number(), c.scope(), c.status(), c.userName(), c.createdAt(),
                    c.linesCount(), c.gapsCount(), c.openGaps(), c.gapValue(), lines, c.referenceSessionId(), c.referenceSession(),
                    c.confirmed(), c.reviewSession()));
        }
        return full;
    }

    /** Stock total actuel et stock obtenu si l'on régularise : ce que montre l'écran « Régulariser / Garder ». */
    private List<LineResponse> withStock(List<LineResponse> lines) {
        Map<UUID, ShelfReserveService.Row> rows = shelfReserve.rowsFor(lines.stream().map(LineResponse::productId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet()));
        return lines.stream().map(l -> {
            ShelfReserveService.Row r = rows.get(l.productId());
            if (r == null) {
                return l;
            }
            boolean open = l.diff().signum() != 0 && l.resolution() == null;
            return new LineResponse(l.id(), l.productId(), l.productName(), l.systemQty(), l.countedQty(), l.diff(), l.gapValue(),
                    l.resolution(), l.resolutionNote(), l.resolvedBy(), l.resolvedAt(), l.firstCountedQty(), r.reserve(), r.total(),
                    open ? r.total().add(l.diff()).max(BigDecimal.ZERO) : null);
        }).toList();
    }

    /** Écarts (ouverts par défaut) : liste à régulariser par le titulaire. */
    @Transactional(readOnly = true)
    public List<GapRow> gaps(boolean openOnly, LocalDate from, LocalDate to) {
        StringBuilder w = new StringBuilder(" where l.diff <> 0");
        List<Object> args = new ArrayList<>();
        ZoneId zone = ZoneId.of("Africa/Dakar");
        if (openOnly) {
            w.append(" and l.resolution is null");
        }
        if (from != null) {
            w.append(" and c.created_at >= ?");
            args.add(Timestamp.from(from.atStartOfDay(zone).toInstant()));
        }
        if (to != null) {
            w.append(" and c.created_at < ?");
            args.add(Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()));
        }
        return jdbc.query("""
                select l.id, c.id as control_id, c.number, c.created_at, c.user_name, c.scope, l.product_id, l.product_name,
                       l.system_qty, l.counted_qty, l.diff, l.gap_value, l.resolution, l.resolution_note, l.resolved_by,
                       l.resolved_at, s.number as ref_number, s.team as ref_team, s.cashier_name as ref_cashier,
                       s.closed_at as ref_closed, %s as pending, rv.number, rv.team, rv.cashier_name
                from stock_control_lines l join stock_controls c on c.id = l.control_id
                left join cash_sessions s on s.id = c.reference_session_id
                left join cash_sessions rv on rv.id = c.review_session_id
                """.formatted(PENDING_SQL) + w + " order by c.created_at desc, l.product_name limit 1000",
                (rs, i) -> {
                    boolean pending = rs.getBoolean(21);
                    return new GapRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                            rs.getTimestamp(4).toInstant(), rs.getString(5), Scope.valueOf(rs.getString(6)),
                            rs.getObject(7, UUID.class), rs.getString(8), rs.getBigDecimal(9), rs.getBigDecimal(10),
                            rs.getBigDecimal(11), rs.getLong(12), rs.getString(13), rs.getString(14), rs.getString(15),
                            rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant(),
                            rs.getString(17) == null ? null : label(rs.getString(17), rs.getString(18), rs.getString(19), rs.getTimestamp(20)),
                            pending, pending && rs.getString(22) != null ? label(rs.getString(22), rs.getString(23), rs.getString(24), null) : null);
                }, args.toArray());
    }

    /**
     * Caisses à proposer pour un contrôle après vente : les caisses ouvertes, puis les dernières fermées (la plus récente
     * d'abord), avec le nombre de produits suivis vendus. Avant d'ouvrir, l'équipe du matin recompte ainsi ce qu'a vendu
     * l'équipe du soir, et inversement.
     */
    @Transactional(readOnly = true)
    public List<SessionRef> recentSessions() {
        return jdbc.query("""
                select s.id, s.number, s.team, s.cashier_name, s.status, s.opened_at, s.closed_at,
                       (select count(distinct x.product_id) from (%s) x join products p on p.id = x.product_id
                        where p.track_stock and p.status <> 'MERGED') as products
                from cash_sessions s
                where s.status = 'OPEN' or s.id in (select x.id from cash_sessions x where x.status <> 'OPEN'
                                                    order by x.closed_at desc nulls last limit 6)
                order by (s.status = 'OPEN') desc, s.closed_at desc nulls last, s.opened_at desc
                limit 12
                """.formatted(sessionProducts("s.id", "s.opened_at", "coalesce(s.closed_at, now())")),
                (rs, i) -> new SessionRef(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getTimestamp(6).toInstant(), rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant(),
                        rs.getInt(8), label(rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(7))));
    }

    /**
     * Produits à recompter après une caisse : vendus (ventes encaissées, hors VISA, retours déduits) et entrés par les BL
     * validés pendant la caisse (lignes entrées en stock : ni ignorées, ni non livrées, ni en attente de complétion).
     * Colonnes : product_id, sold, received.
     *
     * @param session expression SQL de la caisse ; {@code from} / {@code to} : ouverture et fermeture (ou maintenant)
     */
    private static String sessionProducts(String session, String from, String to) {
        return """
                select sl.product_id, (sl.quantity - sl.returned_qty) as sold, 0 as received
                from sales v join sale_lines sl on sl.sale_id = v.id
                where v.session_id = %1$s and v.status = 'COMPLETED' and v.kind = 'SALE' and sl.quantity > sl.returned_qty
                  and sl.product_id is not null
                union all
                select dl.product_id, 0, (dl.quantity + dl.free_quantity)
                from deliveries d join delivery_lines dl on dl.delivery_id = d.id
                where d.status = 'VALIDATED' and d.deleted_at is null and dl.product_id is not null and not dl.ignored
                  and not dl.not_delivered and not dl.awaiting_completion
                  and coalesce(d.validated_at, d.created_at) >= %2$s and coalesce(d.validated_at, d.created_at) <= %3$s
                """.formatted(session, from, to);
    }

    /** Produits suivis vendus ou reçus par BL pendant une caisse, par rayon puis nom. */
    @Transactional(readOnly = true)
    public List<SoldProduct> soldProducts(UUID sessionId) {
        List<Map<String, Object>> s = jdbc.queryForList("select opened_at, closed_at from cash_sessions where id = ?", sessionId);
        if (s.isEmpty()) {
            throw ApiException.notFound("Caisse");
        }
        Timestamp to = s.get(0).get("closed_at") == null ? Timestamp.from(Instant.now().plusSeconds(60)) : (Timestamp) s.get(0).get("closed_at");
        return jdbc.query("""
                select p.id, p.name, sh.name as rack, sum(x.sold) as sold, sum(x.received) as received
                from (%s) x join products p on p.id = x.product_id
                left join shelves sh on sh.id = p.shelf_id
                where p.track_stock and p.status <> 'MERGED'
                group by p.id, p.name, sh.name
                order by sh.name nulls last, p.name
                limit 300
                """.formatted(sessionProducts("?", "?", "?")),
                (rs, i) -> new SoldProduct(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5)),
                sessionId, s.get(0).get("opened_at"), to);
    }

    private String sessionLabel(UUID sessionId) {
        return jdbc.query("select number, team, cashier_name, closed_at from cash_sessions where id = ?",
                rs -> rs.next() ? label(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4)) : null, sessionId);
    }

    /** « caisse CS-… · Soir · Awa Diop · fermée le 15/12 à 22:10 » (ou « · en cours »). */
    public static String label(String number, String team, String cashier, Timestamp closedAt) {
        StringBuilder b = new StringBuilder("caisse ").append(number);
        if (team != null && !team.isBlank()) {
            b.append(" · ").append(switch (team) {
                case "MATIN" -> "Matin";
                case "SOIR" -> "Soir";
                case "GARDE" -> "Garde";
                case "JOURNEE" -> "Journée";
                default -> team.charAt(0) + team.substring(1).toLowerCase(java.util.Locale.FRENCH);
            });
        }
        if (cashier != null && !cashier.isBlank()) {
            b.append(" · ").append(cashier);
        }
        if (closedAt == null) {
            return b.append(" · en cours").toString();
        }
        return b.append(" · fermée le ").append(java.time.format.DateTimeFormatter.ofPattern("dd/MM 'à' HH:mm")
                .withZone(ZoneId.of("Africa/Dakar")).format(closedAt.toInstant())).toString();
    }

    /** Régularise ou garde d'un coup plusieurs écarts (ceux de la liste « À traiter », déjà traités ignorés). */
    public record ResolveManyRequest(@NotNull @Pattern(regexp = "ADJUST|KEEP") String action,
                                     @NotNull @Size(min = 1, max = 2000) List<@NotNull UUID> lineIds,
                                     @Size(max = 300) String note) {
    }

    public record ResolveManyResponse(int adjusted, int kept, int skipped) {
    }

    @Transactional
    public ResolveManyResponse resolveMany(ResolveManyRequest req) {
        int adjusted = 0;
        int kept = 0;
        int skipped = 0;
        for (UUID lineId : new java.util.LinkedHashSet<>(req.lineIds())) {
            String done = resolveLine(lineId, new ResolveRequest(req.action(), null, null, req.note()), true);
            if (done == null) {
                skipped++;
            } else if ("ADJUSTED".equals(done)) {
                adjusted++;
            } else {
                kept++;
            }
        }
        return new ResolveManyResponse(adjusted, kept, skipped);
    }

    /**
     * Régularise un écart : ADJUST met le stock à la quantité comptée (plus les ventes et entrées faites depuis le
     * contrôle), sans garde-fou ; un article recompté depuis garde le résultat du dernier comptage, pour que le même
     * écart ne soit jamais ajouté deux fois ; KEEP le garde sans toucher au stock (erreur de comptage, produit retrouvé...).
     */
    @Transactional
    public ControlResponse resolve(UUID lineId, ResolveRequest req) {
        resolveLine(lineId, req, false);
        UUID controlId = jdbc.queryForObject("select control_id from stock_control_lines where id = ?", UUID.class, lineId);
        return get(controlId);
    }

    /** @return résolution appliquée, ou {@code null} si l'écart était déjà traité (en lot seulement) */
    private String resolveLine(UUID lineId, ResolveRequest req, boolean many) {
        List<Map<String, Object>> found = jdbc.queryForList("""
                select l.id, l.control_id, l.product_id, l.product_name, l.diff, l.resolution, c.number,
                       coalesce(c.closed_at, c.created_at) as counted_at,
                       coalesce(l.recounted_at, c.closed_at, c.created_at) as checked_at
                from stock_control_lines l join stock_controls c on c.id = l.control_id where l.id = ? for update of l
                """, lineId);
        if (found.isEmpty()) {
            throw ApiException.notFound("Écart de stock");
        }
        Map<String, Object> l = found.get(0);
        if (l.get("resolution") != null) {
            if (many) {
                return null;
            }
            throw new ApiException(ErrorCode.CONFLICT, "Écart déjà traité");
        }
        BigDecimal diff = (BigDecimal) l.get("diff");
        UUID controlId = (UUID) l.get("control_id");
        UUID productId = (UUID) l.get("product_id");
        String number = (String) l.get("number");
        // caisse encore ouverte : elle peut corriger une vente mal saisie ; régulariser maintenant compterait l'écart deux fois
        if ("ADJUST".equals(req.action()) && Boolean.TRUE.equals(jdbc.queryForObject(
                "select " + PENDING_SQL + " from stock_controls c where c.id = ?", Boolean.class, controlId))) {
            if (many) {
                return null;
            }
            throw new ApiException(ErrorCode.CONFLICT, "Écart en vérification à la caisse : il se régularise après la fermeture "
                    + "de la caisse (une vente mal saisie peut encore y être corrigée)");
        }
        String resolution = "KEPT";
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if ("ADJUST".equals(req.action())) {
            resolution = "ADJUSTED";
            // recompté depuis (inventaire, autre contrôle, téléphone) : le dernier comptage fait foi, on n'y retouche pas
            String recount = recountedSince(productId, controlId, (Timestamp) l.get("counted_at"));
            if (recount != null) {
                note = recount + (note == null ? "" : " · " + note);
            } else if (diff.signum() != 0) {
                Map<String, Object> p = jdbc.queryForMap("select units_per_box, retail_enabled from products where id = ?", productId);
                int upb = Boolean.TRUE.equals(p.get("retail_enabled")) ? Math.max(1, ((Number) p.get("units_per_box")).intValue()) : 1;
                int diffUnits = diff.multiply(BigDecimal.valueOf(upb)).setScale(0, RoundingMode.HALF_UP).intValue();
                String reason = req.reason() != null && !req.reason().isBlank() ? req.reason().trim()
                        : diff.signum() > 0 ? "FOUND" : "CORRECTION";
                // stock = compté + mouvements faits depuis le contrôle (ventes, entrées), jamais négatif : aucun refus ;
                // la correction d'un autre contrôle passée entre-temps est retirée, sinon l'écart compterait double ;
                // un écart revérifié à la caisse a été recalculé à cet instant (checked_at) : seules les corrections suivantes comptent
                int corrected = correctedSince(productId, (Timestamp) l.get("checked_at"), upb);
                stock.setTotalUnits(productId, current -> current + diffUnits - corrected, reason,
                        "Contrôle de stock " + number + (note == null ? "" : " · " + note), "STOCK_CONTROL", controlId.toString());
            }
        }
        jdbc.update("""
                update stock_control_lines set resolution = ?, resolution_note = ?, resolved_by = ?, resolved_at = now()
                where id = ?
                """, resolution, note, TenantContext.actorName(), lineId);
        Integer open = jdbc.queryForObject("select count(*) from stock_control_lines where control_id = ? and diff <> 0 and resolution is null",
                Integer.class, controlId);
        if (open != null && open == 0) {
            jdbc.update("update stock_controls set status = 'DONE' where id = ? and status = 'GAP'", controlId);
        }
        audit.record("STOCK_CONTROL_RESOLVED", "StockControl", controlId, Map.of("line", lineId.toString(),
                "product", String.valueOf(l.get("product_name")), "diff", diff.toPlainString(), "resolution", resolution));
        return resolution;
    }

    /** Comptage plus récent du même article, qui remplace celui-ci ; {@code null} si celui-ci est le dernier. */
    private String recountedSince(UUID productId, UUID controlId, Timestamp countedAt) {
        java.time.format.DateTimeFormatter day = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")
                .withZone(ZoneId.of("Africa/Dakar"));
        Timestamp inventory = jdbc.queryForObject("""
                select max(c.closed_at) from inventory_results r join inventory_campaigns c on c.id = r.campaign_id
                where r.product_id = ? and c.closed_at > ?
                """, Timestamp.class, productId, countedAt);
        if (inventory != null) {
            return "Recompté à l'inventaire du " + day.format(inventory.toInstant()) + " : stock inchangé";
        }
        // un comptage gardé (« erreur de comptage ») ne remplace pas celui-ci
        List<String> later = jdbc.queryForList("""
                select c.number from stock_control_lines l join stock_controls c on c.id = l.control_id
                where l.product_id = ? and c.id <> ? and coalesce(c.closed_at, c.created_at) > ?
                  and (l.resolution is null or l.resolution <> 'KEPT')
                order by coalesce(c.closed_at, c.created_at) desc limit 1
                """, String.class, productId, controlId, countedAt);
        if (!later.isEmpty()) {
            return "Recompté au contrôle " + later.get(0) + " : stock inchangé";
        }
        Timestamp phone = jdbc.queryForObject("""
                select max(created_at) from stock_movements
                where product_id = ? and reference_type = 'STOCK_ADJUST_PHONE' and created_at > ?
                """, Timestamp.class, productId, countedAt);
        return phone == null ? null : "Stock recompté au téléphone le " + day.format(phone.toInstant()) + " : stock inchangé";
    }

    /** Unités ajoutées ou retirées, depuis ce comptage, par la régularisation d'autres contrôles. */
    private int correctedSince(UUID productId, Timestamp countedAt, int unitsPerBox) {
        Integer n = jdbc.queryForObject("""
                select coalesce(sum(boxes_delta * ? + units_delta), 0) from stock_movements
                where product_id = ? and reference_type = 'STOCK_CONTROL' and created_at > ?
                """, Integer.class, unitsPerBox, productId, countedAt);
        return n == null ? 0 : n;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        String open = " from stock_control_lines l join stock_controls c on c.id = l.control_id where l.diff <> 0 and l.resolution is null and ";
        // écarts transmis au titulaire ; ceux que la caisse vérifie encore (caisse ouverte) sont comptés à part
        m.put("openGaps", jdbc.queryForObject("select count(*)" + open + "not " + PENDING_SQL, Long.class));
        m.put("openGapValue", jdbc.queryForObject("select coalesce(sum(l.gap_value), 0)" + open + "not " + PENDING_SQL, Long.class));
        m.put("pendingGaps", jdbc.queryForObject("select count(*)" + open + PENDING_SQL, Long.class));
        return m;
    }
}
