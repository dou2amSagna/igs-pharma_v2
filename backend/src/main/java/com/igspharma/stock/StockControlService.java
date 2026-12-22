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
 * chaque différence avec le stock du logiciel devient un écart que le titulaire régularise (ajustement de stock tracé)
 * ou garde (recomptage ultérieur, erreur de comptage). Le titulaire est prévenu des écarts (application + WhatsApp).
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

    /** Produit vendu pendant une caisse (suivi de stock) : à recompter. */
    public record SoldProduct(UUID productId, String productName, String rack, long sold) {
    }

    /**
     * @param reserveQty boîtes en réserve aujourd'hui (non recomptées quand le contrôle porte sur le rayon)
     * @param stockQty   stock total du logiciel à cet instant (rayon + réserve), conservé si l'écart est gardé
     * @param stockAfter stock total si l'écart est régularisé ({@code null} pour un écart déjà traité)
     */
    public record LineResponse(UUID id, UUID productId, String productName, BigDecimal systemQty, BigDecimal countedQty,
                               BigDecimal diff, long gapValue, String resolution, String resolutionNote,
                               String resolvedBy, Instant resolvedAt, Integer reserveQty, BigDecimal stockQty,
                               BigDecimal stockAfter) {
    }

    public record ControlResponse(UUID id, String number, Scope scope, String status, String userName, Instant createdAt,
                                  int linesCount, int gapsCount, int openGaps, long gapValue, List<LineResponse> lines,
                                  UUID referenceSessionId, String referenceSession) {
    }

    public record ResolveRequest(@NotNull @Pattern(regexp = "ADJUST|KEEP") String action, UUID batchId,
                                 @Size(max = 40) String reason, @Size(max = 300) String note) {
    }

    /** Écart à régulariser, pour la liste « Écarts de stock (caisse) ». */
    public record GapRow(UUID lineId, UUID controlId, String number, Instant createdAt, String userName, Scope scope,
                         UUID productId, String productName, BigDecimal systemQty, BigDecimal countedQty, BigDecimal diff,
                         long gapValue, String resolution, String resolutionNote, String resolvedBy, Instant resolvedAt,
                         String referenceSession) {
    }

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
        jdbc.update("""
                insert into stock_controls (id, tenant_id, number, scope, status, session_id, user_id, user_name,
                                            reference_session_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tenant, number, scope.name(), c.status(), req.sessionId(), TenantContext.actorId(), TenantContext.actorName(),
                req.referenceSessionId());
        persist(id, number, scope, req.referenceSessionId(), c, TenantContext.actorName());
        return get(id);
    }

    /**
     * Validation d'un contrôle fait à plusieurs ({@link StockControlLiveService}) : mêmes lignes (stock du logiciel à cet
     * instant), même alerte au titulaire que pour un contrôle fait seul.
     */
    @Transactional
    public ControlResponse closeOpen(UUID id, Map<UUID, BigDecimal> counted, String counters) {
        Map<String, Object> h = jdbc.queryForMap("select number, scope, reference_session_id from stock_controls where id = ? and status = 'OPEN' for update", id);
        Scope scope = Scope.valueOf((String) h.get("scope"));
        String number = (String) h.get("number");
        UUID ref = (UUID) h.get("reference_session_id");
        Computed c = compute(id, TenantContext.requireTenantId(), scope, counted);
        jdbc.update("update stock_controls set status = ?, closed_at = now(), closed_by = ?, qr_token_hash = null where id = ?",
                c.status(), TenantContext.actorName(), id);
        persist(id, number, scope, ref, c, counters);
        return get(id);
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

    private void persist(UUID id, String number, Scope scope, UUID referenceSessionId, Computed c, String counters) {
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
        audit.record("STOCK_CONTROL", "StockControl", id, details);
        int gaps = c.gaps();
        if (gaps > 0) {
            String who = counters == null || counters.isBlank() ? "La caisse" : counters;
            String ref = referenceSessionId == null ? null : sessionLabel(referenceSessionId);
            String detail = (ref == null ? "" : "Après la " + ref + " · ") + String.join(" ; ", c.gapText());
            ownerAlerts.alert("STOCK_CONTROL_GAP", "Écart de stock " + number + " (" + gaps + " article" + (gaps > 1 ? "s" : "") + ")",
                    who + " · " + detail, "/stock?tab=ecarts",
                    "📦 " + ownerAlerts.pharmacyName() + "\nContrôle de stock " + number + " par " + who + " : " + gaps
                            + " écart" + (gaps > 1 ? "s" : "") + " (" + (scope == Scope.SHELF ? "rayon" : "stock total") + ")"
                            + (ref == null ? "" : ", produits vendus pendant la " + ref) + "\n"
                            + c.gapText().stream().limit(8).collect(Collectors.joining("\n"))
                            + (c.gapText().size() > 8 ? "\n… et " + (c.gapText().size() - 8) + " autre(s)" : "")
                            + "\nValeur au prix d'achat : " + OwnerAlertService.money(c.gapValue()),
                    null, "StockControl", id.toString());
        }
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
                       coalesce(sum(l.gap_value), 0) as gap_value
                from stock_controls c left join stock_control_lines l on l.control_id = c.id
                left join cash_sessions s on s.id = c.reference_session_id
                """ + where + " group by c.id, s.id order by c.created_at desc limit 500",
                (rs, i) -> new ControlResponse(rs.getObject("id", UUID.class), rs.getString("number"),
                        Scope.valueOf(rs.getString("scope")), rs.getString("status"), rs.getString("user_name"),
                        rs.getTimestamp("created_at").toInstant(), rs.getInt("lines_count"), rs.getInt("gaps"),
                        rs.getInt("open_gaps"), rs.getLong("gap_value"), List.of(), rs.getObject("reference_session_id", UUID.class),
                        rs.getString("ref_number") == null ? null : label(rs.getString("ref_number"), rs.getString("ref_team"),
                                rs.getString("ref_cashier"), rs.getTimestamp("ref_closed"))), args.toArray());
        if (!withLines) {
            return out;
        }
        List<ControlResponse> full = new ArrayList<>();
        for (ControlResponse c : out) {
            List<LineResponse> lines = jdbc.query("""
                    select id, product_id, product_name, system_qty, counted_qty, diff, gap_value, resolution, resolution_note,
                           resolved_by, resolved_at
                    from stock_control_lines where control_id = ? order by abs(diff) desc, product_name
                    """, (rs, i) -> new LineResponse(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                    rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getLong(7), rs.getString(8),
                    rs.getString(9), rs.getString(10), rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant(),
                    null, null, null), c.id());
            lines = withStock(lines);
            full.add(new ControlResponse(c.id(), c.number(), c.scope(), c.status(), c.userName(), c.createdAt(),
                    c.linesCount(), c.gapsCount(), c.openGaps(), c.gapValue(), lines, c.referenceSessionId(), c.referenceSession()));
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
                    l.resolution(), l.resolutionNote(), l.resolvedBy(), l.resolvedAt(), r.reserve(), r.total(),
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
                       s.closed_at as ref_closed
                from stock_control_lines l join stock_controls c on c.id = l.control_id
                left join cash_sessions s on s.id = c.reference_session_id
                """ + w + " order by c.created_at desc, l.product_name limit 1000",
                (rs, i) -> new GapRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getString(5), Scope.valueOf(rs.getString(6)),
                        rs.getObject(7, UUID.class), rs.getString(8), rs.getBigDecimal(9), rs.getBigDecimal(10),
                        rs.getBigDecimal(11), rs.getLong(12), rs.getString(13), rs.getString(14), rs.getString(15),
                        rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant(),
                        rs.getString(17) == null ? null : label(rs.getString(17), rs.getString(18), rs.getString(19), rs.getTimestamp(20))),
                args.toArray());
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
                       (select count(distinct sl.product_id)
                        from sales v join sale_lines sl on sl.sale_id = v.id join products p on p.id = sl.product_id
                        where v.session_id = s.id and v.status = 'COMPLETED' and v.kind = 'SALE' and p.track_stock
                          and p.status <> 'MERGED' and sl.quantity > sl.returned_qty) as products
                from cash_sessions s
                where s.status = 'OPEN' or s.id in (select x.id from cash_sessions x where x.status <> 'OPEN'
                                                    order by x.closed_at desc nulls last limit 6)
                order by (s.status = 'OPEN') desc, s.closed_at desc nulls last, s.opened_at desc
                limit 12
                """, (rs, i) -> new SessionRef(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getTimestamp(6).toInstant(), rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant(),
                rs.getInt(8), label(rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(7))));
    }

    /** Produits suivis vendus pendant une caisse (ventes encaissées, hors VISA et retours), par rayon puis nom. */
    @Transactional(readOnly = true)
    public List<SoldProduct> soldProducts(UUID sessionId) {
        if (jdbc.queryForObject("select count(*) from cash_sessions where id = ?", Integer.class, sessionId) == 0) {
            throw ApiException.notFound("Caisse");
        }
        return jdbc.query("""
                select p.id, p.name, sh.name as rack, sum(sl.quantity - sl.returned_qty) as sold
                from sales v join sale_lines sl on sl.sale_id = v.id join products p on p.id = sl.product_id
                left join shelves sh on sh.id = p.shelf_id
                where v.session_id = ? and v.status = 'COMPLETED' and v.kind = 'SALE' and p.track_stock
                  and p.status <> 'MERGED' and sl.quantity > sl.returned_qty
                group by p.id, p.name, sh.name
                order by sh.name nulls last, p.name
                limit 300
                """, (rs, i) -> new SoldProduct(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4)),
                sessionId);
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
                       coalesce(c.closed_at, c.created_at) as counted_at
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
                // la correction d'un autre contrôle passée entre-temps est retirée, sinon l'écart compterait double
                int corrected = correctedSince(productId, (Timestamp) l.get("counted_at"), upb);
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
        m.put("openGaps", jdbc.queryForObject("select count(*) from stock_control_lines where diff <> 0 and resolution is null", Long.class));
        m.put("openGapValue", jdbc.queryForObject(
                "select coalesce(sum(gap_value), 0) from stock_control_lines where diff <> 0 and resolution is null", Long.class));
        return m;
    }
}
