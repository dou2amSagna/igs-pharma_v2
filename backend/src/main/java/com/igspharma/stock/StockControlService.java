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

    public record ControlRequest(Scope scope, UUID sessionId,
                                 @NotNull @Size(min = 1, max = 300) List<@Valid CountLine> lines) {
    }

    public record LineResponse(UUID id, UUID productId, String productName, BigDecimal systemQty, BigDecimal countedQty,
                               BigDecimal diff, long gapValue, String resolution, String resolutionNote,
                               String resolvedBy, Instant resolvedAt) {
    }

    public record ControlResponse(UUID id, String number, Scope scope, String status, String userName, Instant createdAt,
                                  int linesCount, int gapsCount, int openGaps, long gapValue, List<LineResponse> lines) {
    }

    public record ResolveRequest(@NotNull @Pattern(regexp = "ADJUST|KEEP") String action, UUID batchId,
                                 @Size(max = 40) String reason, @Size(max = 300) String note) {
    }

    /** Écart à régulariser, pour la liste « Écarts de stock (caisse) ». */
    public record GapRow(UUID lineId, UUID controlId, String number, Instant createdAt, String userName, Scope scope,
                         UUID productId, String productName, BigDecimal systemQty, BigDecimal countedQty, BigDecimal diff,
                         long gapValue, String resolution, String resolutionNote, String resolvedBy, Instant resolvedAt) {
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
        Scope scope = req.scope() == null ? Scope.SHELF : req.scope();
        Map<UUID, BigDecimal> counted = new LinkedHashMap<>();
        for (CountLine l : req.lines()) {
            counted.put(l.productId(), l.counted().setScale(2, RoundingMode.HALF_UP));
        }
        Map<UUID, ShelfReserveService.Row> rows = shelfReserve.rowsFor(counted.keySet());
        UUID tenant = TenantContext.requireTenantId();
        UUID id = UUID.randomUUID();
        String number = numbers.next(DocumentNumberService.DocType.CTL);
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
        String status = gaps == 0 ? "OK" : "GAP";
        jdbc.update("""
                insert into stock_controls (id, tenant_id, number, scope, status, session_id, user_id, user_name)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tenant, number, scope.name(), status, req.sessionId(), TenantContext.actorId(), TenantContext.actorName());
        jdbc.batchUpdate("""
                insert into stock_control_lines (id, tenant_id, control_id, product_id, product_name, system_qty, counted_qty,
                                                 diff, gap_value)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, lines);
        audit.record("STOCK_CONTROL", "StockControl", id, Map.of("number", number, "lines", lines.size(), "gaps", gaps,
                "gapValue", gapValue));
        if (gaps > 0) {
            String who = TenantContext.actorName() == null ? "La caisse" : TenantContext.actorName();
            String detail = String.join(" ; ", gapText);
            ownerAlerts.alert("STOCK_CONTROL_GAP", "Écart de stock " + number + " (" + gaps + " article" + (gaps > 1 ? "s" : "") + ")",
                    who + " · " + detail, "/stock?tab=ecarts",
                    "📦 " + ownerAlerts.pharmacyName() + "\nContrôle de stock " + number + " par " + who + " : " + gaps
                            + " écart" + (gaps > 1 ? "s" : "") + " (" + (scope == Scope.SHELF ? "rayon" : "stock total") + ")\n"
                            + gapText.stream().limit(8).collect(Collectors.joining("\n"))
                            + (gapText.size() > 8 ? "\n… et " + (gapText.size() - 8) + " autre(s)" : "")
                            + "\nValeur au prix d'achat : " + OwnerAlertService.money(gapValue),
                    null, "StockControl", id.toString());
        }
        return get(id);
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
                select c.id, c.number, c.scope, c.status, c.user_name, c.created_at,
                       count(l.id) as lines_count,
                       count(l.id) filter (where l.diff <> 0) as gaps,
                       count(l.id) filter (where l.diff <> 0 and l.resolution is null) as open_gaps,
                       coalesce(sum(l.gap_value), 0) as gap_value
                from stock_controls c left join stock_control_lines l on l.control_id = c.id
                """ + where + " group by c.id order by c.created_at desc limit 500",
                (rs, i) -> new ControlResponse(rs.getObject("id", UUID.class), rs.getString("number"),
                        Scope.valueOf(rs.getString("scope")), rs.getString("status"), rs.getString("user_name"),
                        rs.getTimestamp("created_at").toInstant(), rs.getInt("lines_count"), rs.getInt("gaps"),
                        rs.getInt("open_gaps"), rs.getLong("gap_value"), List.of()), args.toArray());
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
                    rs.getString(9), rs.getString(10), rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant()), c.id());
            full.add(new ControlResponse(c.id(), c.number(), c.scope(), c.status(), c.userName(), c.createdAt(),
                    c.linesCount(), c.gapsCount(), c.openGaps(), c.gapValue(), lines));
        }
        return full;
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
                       l.resolved_at
                from stock_control_lines l join stock_controls c on c.id = l.control_id
                """ + w + " order by c.created_at desc, l.product_name limit 1000",
                (rs, i) -> new GapRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getString(5), Scope.valueOf(rs.getString(6)),
                        rs.getObject(7, UUID.class), rs.getString(8), rs.getBigDecimal(9), rs.getBigDecimal(10),
                        rs.getBigDecimal(11), rs.getLong(12), rs.getString(13), rs.getString(14), rs.getString(15),
                        rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant()), args.toArray());
    }

    /**
     * Régularise un écart : ADJUST applique la différence au stock (sortie FEFO si manquant, entrée sur un lot si
     * surplus), KEEP le garde sans toucher au stock (recomptage prévu, erreur de comptage).
     */
    @Transactional
    public ControlResponse resolve(UUID lineId, ResolveRequest req) {
        List<Map<String, Object>> found = jdbc.queryForList("""
                select l.id, l.control_id, l.product_id, l.product_name, l.diff, l.resolution, c.number
                from stock_control_lines l join stock_controls c on c.id = l.control_id where l.id = ? for update of l
                """, lineId);
        if (found.isEmpty()) {
            throw ApiException.notFound("Écart de stock");
        }
        Map<String, Object> l = found.get(0);
        if (l.get("resolution") != null) {
            throw new ApiException(ErrorCode.CONFLICT, "Écart déjà traité");
        }
        BigDecimal diff = (BigDecimal) l.get("diff");
        UUID controlId = (UUID) l.get("control_id");
        UUID productId = (UUID) l.get("product_id");
        String number = (String) l.get("number");
        String resolution = "KEPT";
        if ("ADJUST".equals(req.action()) && diff.signum() != 0) {
            Map<String, Object> p = jdbc.queryForMap("select units_per_box, retail_enabled from products where id = ?", productId);
            int upb = Math.max(1, ((Number) p.get("units_per_box")).intValue());
            boolean retail = Boolean.TRUE.equals(p.get("retail_enabled"));
            BigDecimal abs = diff.abs();
            int boxes = abs.setScale(0, RoundingMode.DOWN).intValue();
            int units = retail ? abs.subtract(BigDecimal.valueOf(boxes)).multiply(BigDecimal.valueOf(upb))
                    .setScale(0, RoundingMode.HALF_UP).intValue() : 0;
            if (!retail && abs.compareTo(BigDecimal.valueOf(boxes)) != 0) {
                boxes = abs.setScale(0, RoundingMode.HALF_UP).intValue();
            }
            if (boxes == 0 && units == 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Écart inférieur à une unité : gardez-le");
            }
            int sign = diff.signum();
            String reason = req.reason() != null && !req.reason().isBlank() ? req.reason().trim()
                    : sign > 0 ? "FOUND" : "CORRECTION";
            UUID batchId = req.batchId();
            if (sign > 0 && batchId == null) {
                List<UUID> ids = jdbc.queryForList("""
                        select id from batches where product_id = ? and not blocked
                        order by (expiry_date is null or expiry_date >= current_date) desc, expiry_date desc nulls last,
                                 received_at desc limit 1
                        """, UUID.class, productId);
                if (ids.isEmpty()) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED,
                            "Aucun lot pour ranger le surplus : faites une entrée de stock depuis la fiche de l'article");
                }
                batchId = ids.get(0);
            }
            stock.adjust(new StockDtos.AdjustmentRequest(productId, sign > 0 ? batchId : null, sign * boxes, sign * units,
                    reason, "Contrôle de stock " + number + (req.note() == null || req.note().isBlank() ? "" : " · " + req.note().trim())));
            resolution = "ADJUSTED";
        }
        jdbc.update("""
                update stock_control_lines set resolution = ?, resolution_note = ?, resolved_by = ?, resolved_at = now()
                where id = ?
                """, resolution, req.note() == null ? null : req.note().trim(), TenantContext.actorName(), lineId);
        Integer open = jdbc.queryForObject("select count(*) from stock_control_lines where control_id = ? and diff <> 0 and resolution is null",
                Integer.class, controlId);
        if (open != null && open == 0) {
            jdbc.update("update stock_controls set status = 'DONE' where id = ? and status = 'GAP'", controlId);
        }
        audit.record("STOCK_CONTROL_RESOLVED", "StockControl", controlId, Map.of("line", lineId.toString(),
                "product", String.valueOf(l.get("product_name")), "diff", diff.toPlainString(), "resolution", resolution));
        return get(controlId);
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
