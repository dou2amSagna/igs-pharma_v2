package com.igspharma.stock;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Audit d'un produit entre deux dates : quantité initiale, entrées, sorties, annulations (remises en stock après une
 * annulation ou un avoir), quantité finale, et chaque mouvement avec le solde qui en résulte.
 * <p>
 * Les quantités sont comptées dans l'unité de vente la plus fine : l'unité de détail (comprimé, plaquette…) pour un
 * article vendu au détail, la boîte sinon. La quantité finale part du stock actuel (somme des lots) et retranche les
 * mouvements postérieurs à la période ; la quantité initiale retranche ensuite ceux de la période. Le déconditionnement
 * et la régularisation d'une vente au-delà du stock ne changent pas le total : ils sont comptés à part (« internes »).
 */
@Service
@RequiredArgsConstructor
public class ProductAuditService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final int MAX_LINES = 2000;
    private static final Set<String> INTERNAL = Set.of("DECONDITION", "REGULARIZATION");

    public record Line(long id, Instant at, String type, String lotNumber, long qty, long balance, String reason,
                       String comment, String reference, String userName) {
    }

    public record Report(UUID productId, String productName, String unit, int unitsPerBox, boolean retail,
                         LocalDate from, LocalDate to, long initial, long entries, long exits, long cancellations,
                         long internal, long last, Map<String, long[]> byType, List<Line> lines, boolean truncated) {
    }

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public Report audit(UUID productId, LocalDate from, LocalDate to) {
        LocalDate end = to == null ? LocalDate.now(DAKAR) : to;
        LocalDate start = from == null ? end.minusDays(89) : from;
        if (start.isAfter(end)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de début est après la date de fin");
        }
        // RLS : un article d'une autre pharmacie est introuvable
        List<Map<String, Object>> p = jdbc.queryForList("""
                select name, units_per_box, retail_enabled, retail_unit_label from products where id = ?""", productId);
        if (p.isEmpty()) {
            throw ApiException.notFound("Article");
        }
        String name = (String) p.get(0).get("name");
        int upb = Math.max(1, ((Number) p.get(0).get("units_per_box")).intValue());
        boolean retail = Boolean.TRUE.equals(p.get(0).get("retail_enabled")) && upb > 1;
        String label = (String) p.get(0).get("retail_unit_label");
        String unit = retail ? (label == null || label.isBlank() ? "unité" : label) : "boîte";
        // quantité d'un mouvement dans l'unité affichée
        String qty = retail ? "(m.boxes_delta * " + upb + " + m.units_delta)" : "m.boxes_delta";

        Timestamp tFrom = Timestamp.from(start.atStartOfDay(DAKAR).toInstant());
        Timestamp tTo = Timestamp.from(end.plusDays(1).atStartOfDay(DAKAR).toInstant());

        Map<String, Object> now = jdbc.queryForMap("""
                select coalesce(sum(sealed_boxes), 0) as boxes, coalesce(sum(loose_units), 0) as units
                from batches where product_id = ?""", productId);
        long current = retail ? ((Number) now.get("boxes")).longValue() * upb + ((Number) now.get("units")).longValue()
                : ((Number) now.get("boxes")).longValue();
        Long after = jdbc.queryForObject("select coalesce(sum(" + qty + "), 0) from stock_movements m where m.product_id = ? and m.created_at >= ?",
                Long.class, productId, tTo);
        long last = current - (after == null ? 0 : after);

        Map<String, long[]> byType = new LinkedHashMap<>();
        long[] tot = new long[4]; // entrées, sorties, annulations, internes
        jdbc.query("select m.movement_type, " + qty + " as q from stock_movements m where m.product_id = ? and m.created_at >= ? and m.created_at < ?",
                rs -> {
                    String type = rs.getString(1);
                    long q = rs.getLong(2);
                    long[] t = byType.computeIfAbsent(type, k -> new long[2]);
                    if (q >= 0) {
                        t[0] += q;
                    } else {
                        t[1] -= q;
                    }
                    if (INTERNAL.contains(type)) {
                        tot[3] += q;
                    } else if ("RETURN".equals(type) && q > 0) {
                        tot[2] += q;
                    } else if (q > 0) {
                        tot[0] += q;
                    } else {
                        tot[1] -= q;
                    }
                }, productId, tFrom, tTo);
        long initial = last - tot[0] + tot[1] - tot[2] - tot[3];

        List<Line> lines = new ArrayList<>();
        long[] balance = {initial};
        jdbc.query("""
                select m.id, m.created_at, m.movement_type, b.lot_number, %s as q, m.reason, m.comment, m.reference_type,
                       m.reference_id, m.user_name
                from stock_movements m left join batches b on b.id = m.batch_id
                where m.product_id = ? and m.created_at >= ? and m.created_at < ?
                order by m.created_at, m.id limit %d""".formatted(qty, MAX_LINES + 1), rs -> {
            if (lines.size() >= MAX_LINES) {
                return;
            }
            long q = rs.getLong("q");
            balance[0] += q;
            String ref = rs.getString("reference_id");
            String refType = rs.getString("reference_type");
            lines.add(new Line(rs.getLong("id"), rs.getTimestamp("created_at").toInstant(), rs.getString("movement_type"),
                    rs.getString("lot_number"), q, balance[0], rs.getString("reason"), rs.getString("comment"),
                    ref == null ? refType : (refType == null ? ref : refType + " " + ref), rs.getString("user_name")));
        }, productId, tFrom, tTo);
        Long count = jdbc.queryForObject("select count(*) from stock_movements m where m.product_id = ? and m.created_at >= ? and m.created_at < ?",
                Long.class, productId, tFrom, tTo);
        return new Report(productId, name, unit, upb, retail, start, end, initial, tot[0], tot[1], tot[2], tot[3], last,
                byType, lines, count != null && count > MAX_LINES);
    }
}
