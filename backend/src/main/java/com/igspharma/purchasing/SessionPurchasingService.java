package com.igspharma.purchasing;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.purchasing.PurchasingDtos.OrderLineRequest;
import com.igspharma.purchasing.PurchasingDtos.OrderResponse;
import com.igspharma.purchasing.domain.DeliveryLineRepository;
import com.igspharma.stock.StockControlService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Fin de caisse côté achats.
 * <ul>
 *   <li><b>Commande de fin de caisse</b> : les produits vendus pendant une caisse sont proposés au réassort, en boîtes
 *       entières (boîtes vendues + boîtes ouvertes pour le détail, moins les retours), par dernier fournisseur. Ce qui
 *       a déjà été commandé pour cette caisse est déduit ; un produit dont le stock (et ce qui est déjà en commande)
 *       atteint son maximum n'est pas proposé. On crée un BC brouillon par fournisseur, à vérifier et envoyer.</li>
 *   <li><b>BL de la caisse</b> : avant de clôturer, l'équipe voit les BC attendus (à réceptionner, BL prérempli), les
 *       brouillons de BL et les BL saisis pendant la caisse.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class SessionPurchasingService {

    /**
     * @param consumedBoxes boîtes sorties pendant la caisse (vendues entières + ouvertes pour le détail − retours)
     * @param soldBoxes     boîtes vendues entières (retours déduits)
     * @param soldUnits     unités vendues au détail (retours déduits)
     * @param orderedForSession déjà commandé pour cette caisse (BC non annulés)
     * @param pendingBoxes  en commande, tous BC confondus (non encore reçu)
     */
    public record RestockRow(UUID productId, String productName, int consumedBoxes, int soldBoxes, int soldUnits,
                             int unitsPerBox, int stockBoxes, int orderedForSession, int pendingBoxes, int reorderMin,
                             int reorderMax, int proposedBoxes, String reason, UUID supplierId, String supplierName,
                             long unitPrice) {
    }

    public record RestockProposal(UUID sessionId, String session, boolean closed, List<RestockRow> rows,
                                  List<SessionOrder> orders, List<SupplierRef> suppliers) {
    }

    /** Fournisseur actif proposé pour la commande (la caisse n'a pas forcément accès à l'écran Fournisseurs). */
    public record SupplierRef(UUID id, String name) {
    }

    public record SessionOrder(UUID id, String number, UUID supplierId, String supplierName, String status, int lines,
                               long totalTtc, Instant createdAt, String createdBy, Instant sentAt) {
    }

    public record RestockLine(@NotNull UUID productId, @Positive int quantity, @Min(0) Long unitPrice) {
    }

    public record RestockOrder(@NotNull UUID supplierId, @NotEmpty @Size(max = 300) List<@Valid RestockLine> lines) {
    }

    public record RestockRequest(@NotEmpty @Size(max = 20) List<@Valid RestockOrder> orders) {
    }

    public record DeliveryRow(UUID id, String number, String supplierName, String reference, long totalTtc, int lines,
                              int awaitingLines, String createdBy, Instant createdAt, String orderNumber) {
    }

    public record AwaitedOrder(UUID id, String number, UUID supplierId, String supplierName, String status, String origin,
                               int lines, int remainingBoxes, long totalTtc, Instant sentAt, LocalDate expectedAt,
                               String session) {
    }

    public record DraftRow(UUID id, String supplierName, String reference, int lines, long totalTtc, String updatedBy,
                           Instant updatedAt) {
    }

    public record SessionDeliveries(UUID sessionId, String session, Instant openedAt, Instant closedAt,
                                    List<DeliveryRow> deliveries, List<AwaitedOrder> awaited, List<DraftRow> drafts,
                                    List<SessionOrder> orders) {
    }

    private final JdbcTemplate jdbc;
    private final DeliveryLineRepository deliveryLines;
    private final PurchaseOrderService orders;

    private record Session(UUID id, String label, Instant openedAt, Instant closedAt) {
    }

    private Session session(UUID sessionId) {
        List<Session> s = jdbc.query("select id, number, team, cashier_name, opened_at, closed_at from cash_sessions where id = ?",
                (rs, i) -> new Session(rs.getObject(1, UUID.class),
                        StockControlService.label(rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(6)),
                        rs.getTimestamp(5).toInstant(), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant()),
                sessionId);
        if (s.isEmpty()) {
            throw ApiException.notFound("Caisse");
        }
        return s.get(0);
    }

    // ============================================================ commande de fin de caisse

    @Transactional(readOnly = true)
    public RestockProposal restock(UUID sessionId) {
        Session s = session(sessionId);
        Map<UUID, Object[]> last = new HashMap<>();
        for (Object[] r : deliveryLines.lastSupplierByProduct()) {
            last.put((UUID) r[0], r);
        }
        Map<UUID, String> supplierNames = new HashMap<>();
        jdbc.query("select id, name from suppliers", rs -> {
            supplierNames.put(rs.getObject(1, UUID.class), rs.getString(2));
        });
        List<RestockRow> rows = jdbc.query("""
                with v as (select x.id, x.number from sales x
                           where x.session_id = ? and x.status = 'COMPLETED' and x.kind = 'SALE'),
                     sold as (select sl.product_id,
                                     sum(case when sl.mode = 'UNIT' then 0 else sl.quantity - sl.returned_qty end) as boxes,
                                     sum(case when sl.mode = 'UNIT' then sl.quantity - sl.returned_qty else 0 end) as units,
                                     sum(case when sl.mode = 'UNIT' then 0 else sl.returned_qty end) as boxes_back
                              from sale_lines sl join v on v.id = sl.sale_id
                              where sl.product_id is not null
                              group by sl.product_id having sum(sl.quantity - sl.returned_qty) > 0),
                     moved as (select m.product_id, -sum(m.boxes_delta) as boxes_out
                               from stock_movements m
                               where m.movement_type = 'SALE' and m.reference_type = 'SALE'
                                 and m.reference_id in (select number from v)
                               group by m.product_id),
                     stock as (select b.product_id, sum(b.sealed_boxes) as boxes from batches b
                               where b.product_id in (select product_id from sold)
                                 and not b.blocked and (b.expiry_date is null or b.expiry_date >= current_date)
                               group by b.product_id),
                     pend as (select l.product_id, sum(greatest(l.quantity - l.received_qty, 0)) as qty,
                                     sum(case when o.source_session_id = ? then l.quantity else 0 end) as mine
                              from purchase_order_lines l join purchase_orders o on o.id = l.order_id
                              where (o.status in ('DRAFT', 'SENT', 'PARTIAL') or (o.source_session_id = ? and o.status <> 'CANCELLED'))
                                and l.product_id in (select product_id from sold)
                              group by l.product_id)
                select p.id, p.name, sold.boxes, sold.units, sold.boxes_back, moved.boxes_out,
                       case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end as upb,
                       coalesce(stock.boxes, 0) as stock, coalesce(pend.qty, 0) as pending, coalesce(pend.mine, 0) as mine,
                       p.reorder_min, p.reorder_max, p.purchase_price_box
                from sold join products p on p.id = sold.product_id
                left join moved on moved.product_id = sold.product_id
                left join stock on stock.product_id = sold.product_id
                left join pend on pend.product_id = sold.product_id
                where p.track_stock and p.status <> 'MERGED'
                order by p.name
                """, (rs, i) -> {
            UUID id = rs.getObject(1, UUID.class);
            int boxes = rs.getInt(3);
            int units = rs.getInt(4);
            int back = rs.getInt(5);
            int upb = rs.getInt(7);
            // boîtes sorties d'après les mouvements de stock (le détail ouvre des boîtes entières) ; sinon d'après les ventes
            Integer moved = rs.getObject(6) == null ? null : rs.getInt(6);
            int consumed = Math.max(0, moved != null ? moved - back : boxes + (units + upb - 1) / upb);
            consumed = Math.max(consumed, boxes);
            int stock = rs.getInt(8);
            int pending = rs.getInt(9);
            int mine = rs.getInt(10);
            int min = rs.getInt(11);
            int max = rs.getInt(12);
            int proposed = Math.max(0, consumed - mine);
            String reason = null;
            if (mine > 0) {
                reason = mine >= consumed ? "Déjà commandé pour cette caisse" : "Déjà commandé en partie pour cette caisse (" + mine + ")";
            }
            if (proposed > 0 && max > 0 && stock + pending + proposed > max) {
                int room = Math.max(0, max - stock - pending);
                if (room < proposed) {
                    proposed = room;
                    reason = room == 0 ? "Stock suffisant (maximum " + max + ", en stock " + stock
                            + (pending > 0 ? ", en commande " + pending : "") + ")"
                            : "Limité au maximum de la fiche (" + max + ")";
                }
            }
            if (proposed > 0 && stock + pending < min && reason == null) {
                reason = "Sous le minimum (" + min + ")";
            }
            Object[] l = last.get(id);
            UUID supplier = l == null ? null : (UUID) l[1];
            long price = l != null && l[2] != null ? ((Number) l[2]).longValue() : rs.getLong(13);
            return new RestockRow(id, rs.getString(2), consumed, boxes, units, upb, stock, mine, pending, min, max, proposed,
                    reason, supplier, supplier == null ? null : supplierNames.get(supplier), price);
        }, sessionId, sessionId, sessionId);
        List<SupplierRef> active = jdbc.query("select id, name from suppliers where active order by name",
                (rs, i) -> new SupplierRef(rs.getObject(1, UUID.class), rs.getString(2)));
        return new RestockProposal(s.id(), s.label(), s.closedAt() != null, rows, sessionOrders(sessionId), active);
    }

    private List<SessionOrder> sessionOrders(UUID sessionId) {
        return jdbc.query("""
                select o.id, o.number, o.supplier_id, s.name, o.status, (select count(*) from purchase_order_lines l where l.order_id = o.id),
                       o.total_ttc, o.created_at, o.created_by, o.sent_at
                from purchase_orders o join suppliers s on s.id = o.supplier_id
                where o.source_session_id = ? order by o.created_at
                """, (rs, i) -> new SessionOrder(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                rs.getString(4), rs.getString(5), rs.getInt(6), rs.getLong(7), rs.getTimestamp(8).toInstant(), rs.getString(9),
                rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant()), sessionId);
    }

    /** Un BC brouillon par fournisseur, rattaché à la caisse ; seuls les produits vendus pendant la caisse sont acceptés. */
    @Transactional
    public List<OrderResponse> createOrders(UUID sessionId, RestockRequest req) {
        Session s = session(sessionId);
        Set<UUID> sold = new HashSet<>(jdbc.queryForList("""
                select distinct sl.product_id from sale_lines sl join sales x on x.id = sl.sale_id
                where x.session_id = ? and x.status = 'COMPLETED' and x.kind = 'SALE' and sl.product_id is not null
                """, UUID.class, sessionId));
        Set<UUID> suppliersSeen = new HashSet<>();
        Set<UUID> productsSeen = new HashSet<>();
        for (RestockOrder o : req.orders()) {
            if (!suppliersSeen.add(o.supplierId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Un seul bon de commande par fournisseur");
            }
            for (RestockLine l : o.lines()) {
                if (!sold.contains(l.productId())) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Produit non vendu pendant cette caisse : ajoutez-le depuis Approvisionnement");
                }
                if (!productsSeen.add(l.productId())) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Produit commandé chez deux fournisseurs : gardez-en un");
                }
            }
        }
        List<OrderResponse> out = new ArrayList<>();
        String notes = "Réassort des ventes de la " + s.label();
        for (RestockOrder o : req.orders()) {
            out.add(orders.createForSession(o.supplierId(), sessionId, notes.length() > 1000 ? notes.substring(0, 1000) : notes,
                    o.lines().stream().map(l -> new OrderLineRequest(l.productId(), l.quantity(), l.unitPrice())).toList()));
        }
        return out;
    }

    // ============================================================ BL de la caisse

    @Transactional(readOnly = true)
    public SessionDeliveries deliveries(UUID sessionId) {
        Session s = session(sessionId);
        Timestamp from = Timestamp.from(s.openedAt());
        Timestamp to = Timestamp.from(s.closedAt() == null ? Instant.now().plusSeconds(60) : s.closedAt());
        List<DeliveryRow> done = jdbc.query("""
                select d.id, d.number, s.name, d.supplier_reference, d.total_ttc,
                       (select count(*) from delivery_lines l where l.delivery_id = d.id and not l.ignored),
                       (select count(*) from delivery_lines l where l.delivery_id = d.id and l.awaiting_completion),
                       coalesce(d.validated_by, d.created_by), coalesce(d.validated_at, d.created_at), o.number
                from deliveries d join suppliers s on s.id = d.supplier_id left join purchase_orders o on o.id = d.order_id
                where d.status = 'VALIDATED' and d.deleted_at is null
                  and coalesce(d.validated_at, d.created_at) >= ? and coalesce(d.validated_at, d.created_at) <= ?
                order by coalesce(d.validated_at, d.created_at)
                """, (rs, i) -> new DeliveryRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getLong(5), rs.getInt(6), rs.getInt(7), rs.getString(8), rs.getTimestamp(9).toInstant(), rs.getString(10)), from, to);
        List<AwaitedOrder> awaited = jdbc.query("""
                select o.id, o.number, o.supplier_id, s.name, o.status, o.origin,
                       (select count(*) from purchase_order_lines l where l.order_id = o.id),
                       (select coalesce(sum(greatest(l.quantity - l.received_qty, 0)), 0) from purchase_order_lines l where l.order_id = o.id),
                       o.total_ttc, o.sent_at, o.expected_at, c.number, c.team, c.cashier_name, c.closed_at
                from purchase_orders o join suppliers s on s.id = o.supplier_id
                left join cash_sessions c on c.id = o.source_session_id
                where o.status in ('SENT', 'PARTIAL')
                order by o.sent_at desc nulls last, o.created_at desc limit 40
                """, (rs, i) -> new AwaitedOrder(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7), rs.getInt(8), rs.getLong(9),
                rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant(),
                rs.getDate(11) == null ? null : rs.getDate(11).toLocalDate(),
                rs.getString(12) == null ? null : StockControlService.label(rs.getString(12), rs.getString(13), rs.getString(14),
                        rs.getTimestamp(15))));
        List<DraftRow> drafts = jdbc.query("""
                select id, supplier_name, reference, lines_count, total_ttc, coalesce(updated_by, created_by), updated_at
                from purchase_drafts order by updated_at desc limit 20
                """, (rs, i) -> new DraftRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getInt(4),
                rs.getLong(5), rs.getString(6), rs.getTimestamp(7).toInstant()));
        return new SessionDeliveries(s.id(), s.label(), s.openedAt(), s.closedAt(), done, awaited, drafts, sessionOrders(sessionId));
    }
}
