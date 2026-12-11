package com.igspharma.stock;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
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
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Stock rayon et réserve.
 * <p>
 * La réserve compte des boîtes fermées rangées hors du rayon ({@code product_reserves}). Le stock total de l'article
 * reste la somme de ses lots : un transfert ne change que la répartition. Au rayon = stock total - réserve.
 * La réserve ne dépasse jamais les boîtes fermées en stock : après une vente, une sortie ou un déconditionnement qui
 * fait passer le stock sous la réserve enregistrée, elle est ramenée à ce plafond (les boîtes ont été prises en
 * réserve), ce qui évite qu'elle « réapparaisse » à la réception suivante.
 */
@Service
@RequiredArgsConstructor
public class ShelfReserveService {

    public enum Direction { TO_SHELF, TO_RESERVE }

    public record TransferRequest(@NotNull @Min(1) @Max(100_000) Integer boxes, @NotNull Direction direction,
                                  @Size(max = 120) String location, @Size(max = 40) String source,
                                  @Size(max = 300) String comment) {
    }

    public record BulkItem(@NotNull UUID productId, @NotNull @Min(1) @Max(100_000) Integer boxes,
                           @NotNull Direction direction) {
    }

    public record BulkRequest(@NotNull @Size(min = 1, max = 500) List<BulkItem> items, @Size(max = 40) String source) {
    }

    public record SettingsRequest(@Size(max = 120) String location, @Min(0) @Max(100_000) Integer shelfMin,
                                  Boolean clearShelfMin) {
    }

    /** Ligne d'un article suivi : répartition rayon / réserve et réassort conseillé. */
    public record Row(UUID productId, String code, String name, String dci, String category, String shelfName,
                      String location, BigDecimal total, BigDecimal shelf, int reserve, int shelfMin, boolean shelfMinSet,
                      long purchasePrice, long salePrice, boolean toRestock, int suggest) {
    }

    public record TransferResponse(UUID id, UUID productId, String productName, Direction direction, int boxes,
                                   BigDecimal shelfAfter, Integer reserveAfter, String source, String comment,
                                   String userName, Instant createdAt) {
    }

    public record TransferResult(Row row, TransferResponse transfer) {
    }

    public record BulkResult(int done, List<TransferResult> results, List<String> errors) {
    }

    private final JdbcTemplate jdbc;
    private final BatchRepository batches;
    private final EntityManager em;
    private final AuditService audit;

    // ------------------------------------------------------------------ lectures

    private static final String ROWS_SQL = """
            with s as (select b.product_id, sum(b.sealed_boxes) as sealed,
                              coalesce(sum(b.sealed_boxes) filter (where not b.deficit), 0) as sealed_ok,
                              sum(b.loose_units) as loose
                       from batches b group by b.product_id)
            select p.id, p.internal_code, p.name, p.dci, p.dosage, p.units_per_box, p.retail_enabled, p.reorder_min,
                   p.purchase_price_box, p.sale_price_box, c.name as category, sh.name as shelf_name,
                   coalesce(s.sealed, 0) as sealed, coalesce(s.sealed_ok, 0) as sealed_ok, coalesce(s.loose, 0) as loose,
                   coalesce(r.reserve_boxes, 0) as reserve_boxes, r.location, r.shelf_min
            from products p
            left join s on s.product_id = p.id
            left join product_reserves r on r.product_id = p.id
            left join categories c on c.id = p.category_id
            left join shelves sh on sh.id = p.shelf_id
            where p.status = 'ACTIVE' and p.track_stock and p.merged_into_id is null
            """;

    @Transactional(readOnly = true)
    public List<Row> rows(String where, String q, boolean restockOnly) {
        StringBuilder sql = new StringBuilder(ROWS_SQL);
        List<Object> args = new ArrayList<>();
        sql.append(" and (coalesce(s.sealed, 0) <> 0 or coalesce(s.loose, 0) <> 0 or coalesce(r.reserve_boxes, 0) > 0"
                + " or r.location is not null)");
        if (q != null && !q.isBlank()) {
            sql.append(" and (p.name ilike ? or p.dci ilike ? or p.internal_code ilike ? or r.location ilike ? or sh.name ilike ?"
                    + " or exists (select 1 from product_barcodes pb where pb.product_id = p.id and pb.code = ?))");
            String like = "%" + q.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(q.trim());
        }
        sql.append(" order by p.name limit 5000");
        List<Row> out = new ArrayList<>();
        jdbc.query(sql.toString(), rs -> {
            Row r = row(rs);
            if ("shelf".equals(where) && r.shelf().signum() <= 0) {
                return;
            }
            if ("reserve".equals(where) && r.reserve() <= 0) {
                return;
            }
            if (restockOnly && !r.toRestock()) {
                return;
            }
            out.add(r);
        }, args.toArray());
        return out;
    }

    /** Répartition d'articles précis (caisse, fiche) ; un article sans réserve n'a pas de ligne. */
    @Transactional(readOnly = true)
    public Map<UUID, Row> rowsFor(Collection<UUID> productIds) {
        Map<UUID, Row> out = new HashMap<>();
        if (productIds == null || productIds.isEmpty()) {
            return out;
        }
        List<UUID> ids = new ArrayList<>(productIds);
        for (int i = 0; i < ids.size(); i += 500) {
            List<UUID> part = ids.subList(i, Math.min(ids.size(), i + 500));
            String in = String.join(",", java.util.Collections.nCopies(part.size(), "?"));
            jdbc.query(ROWS_SQL + " and p.id in (" + in + ")", rs -> {
                Row r = row(rs);
                out.put(r.productId(), r);
            }, part.toArray());
        }
        return out;
    }

    /** Réserves enregistrées (pour le catalogue de la caisse) : article -> [boîtes, emplacement, minimum rayon]. */
    @Transactional(readOnly = true)
    public Map<UUID, ReserveInfo> reservesFor(Collection<UUID> productIds) {
        Map<UUID, ReserveInfo> out = new HashMap<>();
        if (productIds == null || productIds.isEmpty()) {
            return out;
        }
        List<UUID> ids = new ArrayList<>(productIds);
        for (int i = 0; i < ids.size(); i += 1000) {
            List<UUID> part = ids.subList(i, Math.min(ids.size(), i + 1000));
            String in = String.join(",", java.util.Collections.nCopies(part.size(), "?"));
            jdbc.query("select product_id, reserve_boxes, location, shelf_min from product_reserves where product_id in (" + in + ")",
                    rs -> {
                        out.put(rs.getObject(1, UUID.class), new ReserveInfo(rs.getInt(2), rs.getString(3),
                                (Integer) rs.getObject(4)));
                    }, part.toArray());
        }
        return out;
    }

    public record ReserveInfo(int boxes, String location, Integer shelfMin) {
    }

    private Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        int upb = rs.getBoolean("retail_enabled") ? Math.max(1, rs.getInt("units_per_box")) : 1;
        long sealed = rs.getLong("sealed");
        long sealedOk = rs.getLong("sealed_ok");
        long loose = rs.getLong("loose");
        BigDecimal total = BigDecimal.valueOf(sealed).add(BigDecimal.valueOf(loose).divide(BigDecimal.valueOf(upb), 4, RoundingMode.HALF_UP));
        int reserve = effectiveReserve(rs.getInt("reserve_boxes"), total, sealedOk);
        BigDecimal shelf = total.subtract(BigDecimal.valueOf(reserve)).setScale(2, RoundingMode.HALF_UP);
        Integer shelfMinSet = (Integer) rs.getObject("shelf_min");
        int shelfMin = shelfMinSet != null ? shelfMinSet : Math.max(2, rs.getInt("reorder_min"));
        boolean toRestock = reserve > 0 && shelf.compareTo(BigDecimal.valueOf(shelfMin)) <= 0;
        int suggest = toRestock ? Math.min(reserve, Math.max(1, shelfMin * 2 - shelf.setScale(0, RoundingMode.FLOOR).intValue())) : 0;
        String name = rs.getString("name");
        String dosage = rs.getString("dosage");
        if (dosage != null && !dosage.isBlank() && !name.toLowerCase(Locale.ROOT).contains(dosage.toLowerCase(Locale.ROOT))) {
            name = name + " " + dosage;
        }
        return new Row(rs.getObject("id", UUID.class), rs.getString("internal_code"), name, rs.getString("dci"),
                rs.getString("category"), rs.getString("shelf_name"), rs.getString("location"),
                total.setScale(2, RoundingMode.HALF_UP), shelf, reserve, shelfMin, shelfMinSet != null,
                rs.getLong("purchase_price_box"), rs.getLong("sale_price_box"), toRestock, suggest);
    }

    /** Réserve réelle : jamais plus que les boîtes fermées en stock, ni plus que le stock total. */
    static int effectiveReserve(int stored, BigDecimal total, long sealedOk) {
        long cap = Math.min(sealedOk, total.setScale(0, RoundingMode.FLOOR).longValue());
        return (int) Math.max(0, Math.min(stored, cap));
    }

    @Transactional(readOnly = true)
    public List<TransferResponse> transfers(LocalDate from, LocalDate to, Direction direction, UUID productId, String q) {
        ZoneId zone = ZoneId.systemDefault();
        Instant f = (from == null ? LocalDate.now().minusDays(30) : from).atStartOfDay(zone).toInstant();
        Instant t = (to == null ? LocalDate.now() : to).plusDays(1).atStartOfDay(zone).toInstant();
        StringBuilder sql = new StringBuilder("""
                select id, product_id, product_name, direction, boxes, shelf_after, reserve_after, source, comment,
                       user_name, created_at
                from reserve_transfers where created_at >= ? and created_at < ?
                """);
        List<Object> args = new ArrayList<>(List.of(Timestamp.from(f), Timestamp.from(t)));
        if (direction != null) {
            sql.append(" and direction = ?");
            args.add(direction.name());
        }
        if (productId != null) {
            sql.append(" and product_id = ?");
            args.add(productId);
        }
        if (q != null && !q.isBlank()) {
            sql.append(" and (product_name ilike ? or user_name ilike ? or source ilike ?)");
            String like = "%" + q.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" order by created_at desc limit 3000");
        return jdbc.query(sql.toString(), (rs, i) -> new TransferResponse(rs.getObject(1, UUID.class),
                rs.getObject(2, UUID.class), rs.getString(3), Direction.valueOf(rs.getString(4)), rs.getInt(5),
                rs.getBigDecimal(6), (Integer) rs.getObject(7), rs.getString(8), rs.getString(9), rs.getString(10),
                rs.getTimestamp(11).toInstant()), args.toArray());
    }

    // ------------------------------------------------------------------ écritures

    @Transactional
    public TransferResult transfer(UUID productId, TransferRequest req) {
        TransferResult r = doTransfer(productId, req.boxes(), req.direction(), req.location(),
                req.source() == null || req.source().isBlank() ? "Transfert" : req.source().trim(), req.comment());
        audit.record(req.direction() == Direction.TO_SHELF ? "RESERVE_TO_SHELF" : "SHELF_TO_RESERVE", "Product", productId,
                Map.of("boxes", req.boxes(), "shelfAfter", r.row().shelf(), "reserveAfter", r.row().reserve()));
        return r;
    }

    @Transactional
    public BulkResult bulk(BulkRequest req) {
        List<TransferResult> done = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        String source = req.source() == null || req.source().isBlank() ? "Liste" : req.source().trim();
        for (BulkItem it : req.items()) {
            try {
                done.add(doTransfer(it.productId(), it.boxes(), it.direction(), null, source, null));
            } catch (ApiException e) {
                errors.add(e.getMessage());
            }
        }
        if (!done.isEmpty()) {
            audit.record("RESERVE_BULK_TRANSFER", "Product", null, Map.of("count", done.size(), "source", source));
        }
        return new BulkResult(done.size(), done, errors);
    }

    @Transactional
    public Row settings(UUID productId, SettingsRequest req) {
        ensureRow(productId);
        String loc = req.location() == null ? null : req.location().trim();
        if (req.location() != null) {
            jdbc.update("update product_reserves set location = ?, updated_at = now(), updated_by = ? where product_id = ?",
                    loc == null || loc.isEmpty() ? null : loc, TenantContext.actorName(), productId);
        }
        if (Boolean.TRUE.equals(req.clearShelfMin())) {
            jdbc.update("update product_reserves set shelf_min = null, updated_at = now() where product_id = ?", productId);
        } else if (req.shelfMin() != null) {
            jdbc.update("update product_reserves set shelf_min = ?, updated_at = now(), updated_by = ? where product_id = ?",
                    req.shelfMin(), TenantContext.actorName(), productId);
        }
        audit.record("RESERVE_SETTINGS", "Product", productId, Map.of("location", loc == null ? "" : loc,
                "shelfMin", req.shelfMin() == null ? "" : req.shelfMin()));
        return rowsFor(List.of(productId)).get(productId);
    }

    /**
     * Rangement à la réception (BL) : {@code reserve} -> tout en réserve ; {@code fill} -> compléter le rayon jusqu'au
     * double de son minimum, le reste en réserve ; {@code shelf} (défaut) -> rien ne bouge.
     */
    @Transactional
    public void storeReceipt(UUID productId, int boxes, String mode, String reference) {
        if (boxes <= 0 || mode == null || "shelf".equals(mode)) {
            return;
        }
        // le lot reçu vient d'être enregistré par JPA : il doit être écrit avant la lecture SQL
        em.flush();
        Row before = rowsFor(List.of(productId)).get(productId);
        if (before == null) {
            return;
        }
        int toReserve = boxes;
        if ("fill".equals(mode)) {
            BigDecimal shelfBefore = before.shelf().subtract(BigDecimal.valueOf(boxes));
            int need = Math.max(0, before.shelfMin() * 2 - shelfBefore.setScale(0, RoundingMode.FLOOR).intValue());
            toReserve = Math.max(0, boxes - need);
        }
        if (toReserve > 0) {
            doTransfer(productId, toReserve, Direction.TO_RESERVE, null, "Réception" + (reference == null ? "" : " " + reference), null);
        }
    }

    private TransferResult doTransfer(UUID productId, int boxes, Direction dir, String location, String source, String comment) {
        ensureRow(productId);
        // verrous : la ligne de réserve puis les lots (mêmes verrous que la caisse) pour des quantités exactes
        Integer stored = jdbc.queryForObject("select reserve_boxes from product_reserves where product_id = ? for update",
                Integer.class, productId);
        List<Batch> lots = batches.lockByProductFefo(productId);
        String name = jdbc.query("select name, dosage, units_per_box, retail_enabled from products where id = ?", rs -> {
            if (!rs.next()) {
                throw ApiException.notFound("Article");
            }
            String n = rs.getString(1);
            String d = rs.getString(2);
            return d != null && !d.isBlank() && !n.toLowerCase(Locale.ROOT).contains(d.toLowerCase(Locale.ROOT)) ? n + " " + d : n;
        }, productId);
        Integer upbRaw = jdbc.queryForObject("select case when retail_enabled then greatest(units_per_box, 1) else 1 end from products where id = ?",
                Integer.class, productId);
        int upb = upbRaw == null ? 1 : upbRaw;
        long sealed = 0;
        long sealedOk = 0;
        long loose = 0;
        for (Batch b : lots) {
            sealed += b.getSealedBoxes();
            loose += b.getLooseUnits();
            if (!b.isDeficit()) {
                sealedOk += b.getSealedBoxes();
            }
        }
        BigDecimal total = BigDecimal.valueOf(sealed).add(BigDecimal.valueOf(loose).divide(BigDecimal.valueOf(upb), 4, RoundingMode.HALF_UP));
        int reserve = effectiveReserve(stored == null ? 0 : stored, total, sealedOk);
        BigDecimal shelf = total.subtract(BigDecimal.valueOf(reserve));
        int newReserve;
        if (dir == Direction.TO_SHELF) {
            if (boxes > reserve) {
                throw new ApiException(ErrorCode.STOCK_INSUFFICIENT, "La réserve n'en a que " + reserve + " : " + name);
            }
            newReserve = reserve - boxes;
        } else {
            int movable = (int) Math.min(shelf.setScale(0, RoundingMode.FLOOR).longValue(), sealedOk - reserve);
            if (boxes > movable) {
                throw new ApiException(ErrorCode.STOCK_INSUFFICIENT, "Le rayon n'a que " + Math.max(0, movable)
                        + " boîte(s) fermée(s) à ranger en réserve : " + name);
            }
            newReserve = reserve + boxes;
        }
        BigDecimal shelfAfter = total.subtract(BigDecimal.valueOf(newReserve)).setScale(2, RoundingMode.HALF_UP);
        if (location != null) {
            String loc = location.trim();
            jdbc.update("update product_reserves set reserve_boxes = ?, location = ?, updated_at = now(), updated_by = ? where product_id = ?",
                    newReserve, loc.isEmpty() ? null : loc, TenantContext.actorName(), productId);
        } else {
            jdbc.update("update product_reserves set reserve_boxes = ?, updated_at = now(), updated_by = ? where product_id = ?",
                    newReserve, TenantContext.actorName(), productId);
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        String cmt = comment == null || comment.isBlank() ? null : comment.trim();
        jdbc.update("""
                insert into reserve_transfers (id, tenant_id, product_id, product_name, direction, boxes, shelf_after,
                                               reserve_after, source, comment, user_id, user_name, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), productId, name, dir.name(), boxes, shelfAfter, newReserve,
                source, cmt, TenantContext.actorId(), TenantContext.actorName(), Timestamp.from(now));
        Row row = rowsFor(List.of(productId)).get(productId);
        return new TransferResult(row, new TransferResponse(id, productId, name, dir, boxes, shelfAfter, newReserve, source,
                cmt, TenantContext.actorName(), now));
    }

    private void ensureRow(UUID productId) {
        jdbc.update("""
                insert into product_reserves (product_id, tenant_id, reserve_boxes)
                select id, tenant_id, 0 from products where id = ? on conflict (product_id) do nothing
                """, productId);
        Integer n = jdbc.queryForObject("select count(*) from product_reserves where product_id = ?", Integer.class, productId);
        if (n == null || n == 0) {
            throw ApiException.notFound("Article");
        }
    }

    /**
     * Après une sortie (vente, ajustement, déconditionnement, inventaire) : la réserve enregistrée est ramenée aux
     * boîtes fermées restantes. Sans réserve enregistrée, aucune requête de plus qu'une lecture par clé.
     */
    public void clampAfterExit(UUID productId) {
        if (productId == null) {
            return;
        }
        clampNow(productId);
    }

    private static final Object PENDING_CLAMPS = new Object();

    /**
     * Recalage différé à la fin de la transaction (avant validation) : une vente de plusieurs lignes ou lots du même
     * article ne déclenche qu'un calcul, fait après toutes les sorties de lots.
     */
    @SuppressWarnings("unchecked")
    public void clampAfterExitLater(UUID productId) {
        if (productId == null) {
            return;
        }
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            clampNow(productId);
            return;
        }
        java.util.Set<UUID> pending = (java.util.Set<UUID>) org.springframework.transaction.support
                .TransactionSynchronizationManager.getResource(PENDING_CLAMPS);
        if (pending == null) {
            java.util.Set<UUID> set = new java.util.LinkedHashSet<>();
            org.springframework.transaction.support.TransactionSynchronizationManager.bindResource(PENDING_CLAMPS, set);
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void beforeCommit(boolean readOnly) {
                            if (!readOnly) {
                                set.forEach(ShelfReserveService.this::clampNow);
                            }
                        }

                        @Override
                        public void afterCompletion(int status) {
                            org.springframework.transaction.support.TransactionSynchronizationManager.unbindResourceIfPossible(PENDING_CLAMPS);
                        }
                    });
            pending = set;
        }
        pending.add(productId);
    }

    private void clampNow(UUID productId) {
        List<Integer> stored = jdbc.queryForList("select reserve_boxes from product_reserves where product_id = ?",
                Integer.class, productId);
        if (stored.isEmpty() || stored.get(0) == null || stored.get(0) <= 0) {
            return;
        }
        // les lots modifiés par JPA doivent être écrits avant le calcul SQL
        em.flush();
        jdbc.update("""
                update product_reserves r set reserve_boxes = greatest(0, least(r.reserve_boxes,
                    (select coalesce(sum(b.sealed_boxes) filter (where not b.deficit), 0) from batches b where b.product_id = r.product_id),
                    (select floor(coalesce(sum(b.sealed_boxes), 0) + coalesce(sum(b.loose_units), 0)::numeric
                                  / (case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end))
                     from products p left join batches b on b.product_id = p.id where p.id = r.product_id group by p.id))),
                    updated_at = now()
                where r.product_id = ? and r.reserve_boxes > 0
                """, productId);
    }

    /** Résumé pour les écrans : nombre d'articles à réassortir. */
    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        List<Row> all = rows("all", null, false);
        long restock = all.stream().filter(Row::toRestock).count();
        long inReserve = all.stream().filter(r -> r.reserve() > 0).count();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("toRestock", restock);
        m.put("productsInReserve", inReserve);
        m.put("boxesInReserve", all.stream().mapToLong(Row::reserve).sum());
        return m;
    }
}
