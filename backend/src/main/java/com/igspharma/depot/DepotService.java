package com.igspharma.depot;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.stock.StockService;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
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

/**
 * Dépôts : points de vente rattachés à l'officine, avec leur stock (par lot, en boîtes), leur caisse, leurs ventes,
 * leurs dépenses et leurs versements au titulaire. Le stock arrive de l'officine par transfert (envoi, puis réception
 * par le gérant) ; le dépôt peut demander du stock ou en renvoyer (retour, réceptionné par l'officine).
 * <p>
 * {@code depot:manage} (titulaire) : tous les dépôts, envois, réception des retours, confirmation des versements.
 * {@code depot:operate} (gérant de dépôt) : son seul dépôt ({@code depot_users}). Chaque opération qui touche au stock
 * ou à la caisse verrouille la ligne du dépôt : les numéros et les quantités restent cohérents entre deux postes.
 */
@Service
@RequiredArgsConstructor
public class DepotService {

    static final Set<String> MODES = Set.of("CASH", "WAVE", "ORANGE_MONEY", "CARD", "CREDIT");
    static final int LOW_STOCK = 3;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ProductRepository products;
    private final BatchRepository batches;
    private final StockService stock;
    private final AuditService audit;

    // ------------------------------------------------------------------ échanges

    public record DepotRequest(@NotBlank @Size(max = 120) String name, @Size(max = 250) String address,
                               @Size(max = 30) String phone, @Size(max = 160) String managerName,
                               @Size(max = 500) String notes, Boolean active, List<UUID> managerUserIds) {
    }

    public record Manager(UUID userId, String name, String username) {
    }

    public record Depot(UUID id, String code, String name, String address, String phone, String managerName,
                        String notes, boolean active, Instant createdAt, List<Manager> managers) {
    }

    public record DepotCard(Depot depot, Stats stats) {
    }

    public record Lot(String lot, LocalDate expiry, int qty, long cost) {
    }

    public record StockRow(UUID productId, String name, String code, String barcode, String dci, int quantity,
                           long salePrice, long unitCost, LocalDate nextExpiry, List<Lot> lots) {
    }

    public record LineRequest(@NotNull UUID productId, @Min(1) int quantity) {
    }

    public record TransferRequest(@NotEmpty List<@Valid LineRequest> lines, @Size(max = 500) String note,
                                  UUID requestId) {
    }

    public record ReceiveLine(@NotNull UUID lineId, @Min(0) int receivedQty) {
    }

    public record ReceiveRequest(List<@Valid ReceiveLine> lines, @Size(max = 500) String note) {
    }

    public record ReasonRequest(@Size(max = 300) String reason) {
    }

    public record TransferLine(UUID id, UUID productId, String productName, int quantity, Integer receivedQty,
                               List<Lot> lots) {
    }

    public record Transfer(UUID id, UUID depotId, String depotName, String number, String kind, String status,
                           String note, UUID requestId, UUID servedBy, Instant createdAt, String createdBy,
                           Instant receivedAt, String receivedBy, String receiveNote, List<TransferLine> lines,
                           long value) {
    }

    public record Totals(int sales, long total, long cash, long wave, long orangeMoney, long card, long credit,
                         long expenses, long remittances, long expectedCash) {
    }

    public record Session(UUID id, String number, Instant openedAt, String openedBy, long openingFloat,
                          Instant closedAt, String closedBy, Long expectedCash, Long countedCash, Totals totals) {
    }

    public record OpenRequest(@Min(0) long openingFloat) {
    }

    public record CloseRequest(@Min(0) long countedCash) {
    }

    public record SaleRequest(@NotEmpty List<@Valid LineRequest> lines, @Size(max = 160) String customerName,
                              @NotBlank String paymentMode, Long paid) {
    }

    public record SaleLine(UUID productId, String productName, int quantity, long unitPrice, List<Lot> lots) {
    }

    public record Sale(UUID id, UUID depotId, String number, Instant soldAt, String soldBy, String customerName,
                       String paymentMode, long total, long costTotal, long paid, String status, String voidReason,
                       Instant voidedAt, String voidedBy, UUID sessionId, List<SaleLine> lines) {
    }

    public record ExpenseRequest(@NotBlank @Size(max = 200) String label, @Min(1) long amount) {
    }

    public record Expense(UUID id, String label, long amount, Instant createdAt, String createdBy) {
    }

    public record RemittanceRequest(@Min(1) long amount, @NotBlank @Size(max = 30) String method,
                                    @Size(max = 120) String reference) {
    }

    public record Remittance(UUID id, UUID depotId, long amount, String method, String reference, Instant declaredAt,
                             String declaredBy, Instant confirmedAt, String confirmedBy) {
    }

    public record AdjustRequest(@NotNull UUID productId, @Min(0) int countedQty,
                                @NotBlank @Size(max = 60) String reason) {
    }

    public record JournalEntry(Instant at, String actor, String action, String message) {
    }

    public record Top(String name, int quantity, long revenue) {
    }

    public record Stats(long revenue, int salesCount, long margin, Map<String, Long> modes, List<Top> top,
                        long expenses, long cashGaps, long cashDue, int remittancesWaiting, long stockValue,
                        long stockCost, int lowStock, int requestsWaiting, int returnsWaiting, int sendsWaiting,
                        long receivedValue, Session session) {
    }

    public record Pending(int requests, int returns, int remittances, int sends) {
    }

    public record Candidate(UUID userId, String name, String username, UUID depotId) {
    }

    public record Me(boolean manager, UUID depotId) {
    }

    private record Row(UUID id, String code, String name, boolean active) {
    }

    // ------------------------------------------------------------------ droits

    private static boolean can(String perm) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream().anyMatch(g -> ("PERM_" + perm).equals(g.getAuthority()));
    }

    public boolean isManager() {
        return can("depot:manage");
    }

    /** Dépôt du gérant connecté (null pour le titulaire ou un compte sans dépôt). */
    public UUID myDepot() {
        UUID me = TenantContext.actorId();
        if (me == null) {
            return null;
        }
        List<UUID> ids = jdbc.queryForList("select depot_id from depot_users where user_id = ?", UUID.class, me);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private void requireManager() {
        if (!isManager()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Réservé au titulaire (gestion des dépôts)");
        }
    }

    private void requireAccess(UUID depotId) {
        if (isManager()) {
            return;
        }
        if (!can("depot:operate") || !Objects.equals(depotId, myDepot())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Ce dépôt n'est pas le vôtre");
        }
    }

    /** Verrouille le dépôt pour une opération ; un dépôt désactivé n'est plus utilisable par son gérant. */
    private Row lock(UUID depotId) {
        List<Row> rows = jdbc.query("select id, code, name, active from depots where id = ? for update",
                (rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4)),
                depotId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Dépôt");
        }
        Row d = rows.get(0);
        if (!d.active() && !isManager()) {
            throw new ApiException(ErrorCode.CONFLICT, "Ce dépôt est désactivé");
        }
        return d;
    }

    @Transactional(readOnly = true)
    public Me me() {
        return new Me(isManager(), myDepot());
    }

    // ------------------------------------------------------------------ dépôts

    @Transactional(readOnly = true)
    public List<DepotCard> list() {
        UUID mine = isManager() ? null : myDepot();
        if (!isManager() && mine == null) {
            return List.of();
        }
        List<Depot> ds = jdbc.query("""
                select id, code, name, address, phone, manager_name, notes, active, created_at from depots
                where (cast(? as uuid) is null or id = cast(? as uuid)) order by active desc, code
                """, (rs, i) -> depot(rs, List.of()), mine, mine);
        Map<UUID, List<Manager>> managers = managers();
        Instant from = LocalDate.now().withDayOfMonth(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant();
        return ds.stream().map(d -> new DepotCard(withManagers(d, managers), stats(d.id(), from))).toList();
    }

    @Transactional(readOnly = true)
    public Depot get(UUID id) {
        requireAccess(id);
        List<Depot> ds = jdbc.query("""
                select id, code, name, address, phone, manager_name, notes, active, created_at from depots where id = ?
                """, (rs, i) -> depot(rs, List.of()), id);
        if (ds.isEmpty()) {
            throw ApiException.notFound("Dépôt");
        }
        return withManagers(ds.get(0), managers());
    }

    @Transactional
    public Depot create(DepotRequest req) {
        requireManager();
        UUID id = UUID.randomUUID();
        String code = nextDepotCode();
        jdbc.update("""
                insert into depots (id, tenant_id, code, name, address, phone, manager_name, notes, active, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), code, req.name().trim(), trim(req.address(), 250),
                trim(req.phone(), 30), trim(req.managerName(), 160), trim(req.notes(), 500),
                req.active() == null || req.active(), TenantContext.actorName());
        setManagers(id, req.managerUserIds());
        journal(id, "CREATE", "Création du dépôt " + req.name().trim());
        audit.record("DEPOT_CREATED", "Depot", id, Map.of("code", code, "name", req.name().trim()));
        return get(id);
    }

    @Transactional
    public Depot update(UUID id, DepotRequest req) {
        requireManager();
        Row d = lock(id);
        boolean active = req.active() == null ? d.active() : req.active();
        jdbc.update("""
                update depots set name = ?, address = ?, phone = ?, manager_name = ?, notes = ?, active = ? where id = ?
                """, req.name().trim(), trim(req.address(), 250), trim(req.phone(), 30), trim(req.managerName(), 160),
                trim(req.notes(), 500), active, id);
        if (req.managerUserIds() != null) {
            setManagers(id, req.managerUserIds());
        }
        if (active != d.active()) {
            journal(id, active ? "ENABLE" : "DISABLE", active ? "Dépôt réactivé" : "Dépôt désactivé");
        }
        audit.record("DEPOT_UPDATED", "Depot", id, Map.of("name", req.name().trim(), "active", active));
        return get(id);
    }

    /** Comptes pouvant gérer un dépôt : profil « Gérant de dépôt », avec le dépôt auquel ils sont déjà rattachés. */
    @Transactional(readOnly = true)
    public List<Candidate> candidates() {
        requireManager();
        return jdbc.query("""
                select u.id, trim(u.first_name || ' ' || u.last_name), u.username, du.depot_id
                from users u
                left join depot_users du on du.user_id = u.id
                where u.status = 'ACTIVE' and exists (select 1 from user_roles ur join roles r on r.id = ur.role_id
                                                      where ur.user_id = u.id and r.code = 'GERANT_DEPOT')
                order by u.first_name, u.last_name
                """, (rs, i) -> new Candidate(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getObject(4, UUID.class)));
    }

    private void setManagers(UUID depotId, List<UUID> userIds) {
        if (userIds == null) {
            return;
        }
        jdbc.update("delete from depot_users where depot_id = ?", depotId);
        for (UUID u : userIds.stream().filter(Objects::nonNull).distinct().toList()) {
            Integer n = jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, u);
            if (n == null || n == 0) {
                throw ApiException.notFound("Utilisateur");
            }
            // un gérant ne travaille que dans un dépôt : il quitte l'ancien
            jdbc.update("delete from depot_users where user_id = ?", u);
            jdbc.update("insert into depot_users (depot_id, user_id, tenant_id) values (?, ?, ?)", depotId, u,
                    TenantContext.requireTenantId());
        }
    }

    private Map<UUID, List<Manager>> managers() {
        Map<UUID, List<Manager>> m = new HashMap<>();
        jdbc.query("""
                select du.depot_id, u.id, trim(u.first_name || ' ' || u.last_name), u.username
                from depot_users du join users u on u.id = du.user_id order by u.first_name
                """, rs -> {
            m.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                    .add(new Manager(rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4)));
        });
        return m;
    }

    private String nextDepotCode() {
        List<String> codes = jdbc.queryForList("select code from depots", String.class);
        for (int i = codes.size() + 1; ; i++) {
            String c = "D" + (i < 10 ? "0" + i : String.valueOf(i));
            if (!codes.contains(c)) {
                return c;
            }
        }
    }

    // ------------------------------------------------------------------ stock du dépôt

    @Transactional(readOnly = true)
    public List<StockRow> stock(UUID depotId) {
        requireAccess(depotId);
        Map<UUID, List<Lot>> lots = new LinkedHashMap<>();
        Map<UUID, Object[]> info = new LinkedHashMap<>();
        jdbc.query("""
                select ds.product_id, p.name, p.internal_code,
                       (select b.code from product_barcodes b where b.product_id = p.id order by b.code limit 1),
                       p.dci, p.sale_price_box, ds.lot_number, ds.expiry_date, ds.quantity, ds.unit_cost
                from depot_stock ds join products p on p.id = ds.product_id
                where ds.depot_id = ? and ds.quantity > 0
                order by p.name, ds.expiry_date nulls last, ds.lot_number
                """, rs -> {
            UUID pid = rs.getObject(1, UUID.class);
            info.putIfAbsent(pid, new Object[]{rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                    rs.getLong(6)});
            lots.computeIfAbsent(pid, k -> new ArrayList<>()).add(new Lot(rs.getString(7), date(rs, 8), rs.getInt(9),
                    rs.getLong(10)));
        }, depotId);
        List<StockRow> out = new ArrayList<>();
        info.forEach((pid, o) -> {
            List<Lot> ls = lots.get(pid);
            int q = ls.stream().mapToInt(Lot::qty).sum();
            long cost = q == 0 ? 0 : Math.round(ls.stream().mapToDouble(l -> (double) l.qty() * l.cost()).sum() / q);
            LocalDate next = ls.stream().map(Lot::expiry).filter(Objects::nonNull).min(LocalDate::compareTo).orElse(null);
            out.add(new StockRow(pid, (String) o[0], (String) o[1], (String) o[2], (String) o[3], q, (Long) o[4], cost,
                    next, ls));
        });
        return out;
    }

    /** Correction du stock du dépôt (inventaire, casse, périmé...) : notée au journal avec le nom de son auteur. */
    @Transactional
    public List<StockRow> adjust(UUID depotId, AdjustRequest req) {
        requireAccess(depotId);
        lock(depotId);
        Product p = product(req.productId());
        int before = quantity(depotId, p.getId());
        int diff = req.countedQty() - before;
        if (diff == 0) {
            return stock(depotId);
        }
        if (diff < 0) {
            take(depotId, p, -diff, false);
        } else {
            put(depotId, p.getId(), List.of(new Lot("INVENTAIRE", null, diff, p.getPurchasePriceBox())));
        }
        journal(depotId, "STOCK_ADJUST", "Correction de stock : " + p.getName() + " " + before + " → "
                + req.countedQty() + " (" + req.reason().trim() + ")");
        audit.record("DEPOT_STOCK_ADJUSTED", "Depot", depotId, Map.of("product", p.getName(), "before", before,
                "after", req.countedQty(), "reason", req.reason().trim()));
        return stock(depotId);
    }

    private int quantity(UUID depotId, UUID productId) {
        Integer q = jdbc.queryForObject("select coalesce(sum(quantity), 0) from depot_stock where depot_id = ? and product_id = ?",
                Integer.class, depotId, productId);
        return q == null ? 0 : q;
    }

    /**
     * Sortie du stock du dépôt, lot qui périme le plus tôt d'abord.
     *
     * @param skipExpired vente : les lots périmés ne sont pas vendus
     */
    private List<Lot> take(UUID depotId, Product p, int qty, boolean skipExpired) {
        record L(UUID id, String lot, LocalDate exp, int q, long cost) {
        }
        List<L> rows = jdbc.query("""
                select id, lot_number, expiry_date, quantity, unit_cost from depot_stock
                where depot_id = ? and product_id = ? and quantity > 0
                order by expiry_date nulls last, lot_number nulls last for update
                """, (rs, i) -> new L(rs.getObject(1, UUID.class), rs.getString(2), date(rs, 3), rs.getInt(4),
                rs.getLong(5)), depotId, p.getId());
        LocalDate today = LocalDate.now();
        List<L> usable = rows.stream().filter(l -> !skipExpired || l.exp() == null || !l.exp().isBefore(today)).toList();
        int available = usable.stream().mapToInt(L::q).sum();
        if (available < qty) {
            int expired = rows.stream().mapToInt(L::q).sum() - available;
            throw new ApiException(ErrorCode.STOCK_INSUFFICIENT, "Stock du dépôt insuffisant pour " + p.getName() + " ("
                    + available + " disponible" + (available > 1 ? "s" : "") + (expired > 0 ? ", " + expired + " périmé(s)" : "") + ")",
                    Map.of("productId", p.getId(), "available", available));
        }
        List<Lot> taken = new ArrayList<>();
        int need = qty;
        for (L l : usable) {
            if (need <= 0) {
                break;
            }
            int t = Math.min(l.q(), need);
            if (t == l.q()) {
                jdbc.update("delete from depot_stock where id = ?", l.id());
            } else {
                jdbc.update("update depot_stock set quantity = quantity - ?, updated_at = now() where id = ?", t, l.id());
            }
            taken.add(new Lot(l.lot(), l.exp(), t, l.cost()));
            need -= t;
        }
        return taken;
    }

    /** Entrée dans le stock du dépôt, sur le lot de même numéro et même date. */
    private void put(UUID depotId, UUID productId, List<Lot> lots) {
        for (Lot l : lots) {
            if (l.qty() <= 0) {
                continue;
            }
            jdbc.update("""
                    insert into depot_stock (id, tenant_id, depot_id, product_id, lot_number, expiry_date, quantity, unit_cost)
                    values (?, ?, ?, ?, ?, ?, ?, ?)
                    on conflict (depot_id, product_id, coalesce(lot_number, ''), coalesce(expiry_date, DATE '1900-01-01'))
                    do update set quantity = depot_stock.quantity + excluded.quantity,
                                  unit_cost = case when excluded.unit_cost > 0 then excluded.unit_cost else depot_stock.unit_cost end,
                                  updated_at = now()
                    """, UUID.randomUUID(), TenantContext.requireTenantId(), depotId, productId, blank(l.lot()),
                    l.expiry() == null ? null : Date.valueOf(l.expiry()), l.qty(), Math.max(0, l.cost()));
        }
    }

    // ------------------------------------------------------------------ transferts

    @Transactional(readOnly = true)
    public List<Transfer> transfers(UUID depotId, int limit) {
        UUID scope = depotId;
        if (!isManager()) {
            scope = myDepot();
            if (scope == null || (depotId != null && !depotId.equals(scope))) {
                throw new ApiException(ErrorCode.FORBIDDEN, "Ce dépôt n'est pas le vôtre");
            }
        }
        return loadTransfers("(cast(? as uuid) is null or t.depot_id = cast(? as uuid))", Math.min(Math.max(limit, 1), 500),
                scope, scope);
    }

    @Transactional(readOnly = true)
    public Transfer transfer(UUID id) {
        List<Transfer> ts = loadTransfers("t.id = ?", 1, id);
        if (ts.isEmpty()) {
            throw ApiException.notFound("Transfert");
        }
        requireAccess(ts.get(0).depotId());
        return ts.get(0);
    }

    /** Envoi de stock de l'officine vers le dépôt (le stock quitte l'officine, lot par lot, à l'envoi). */
    @Transactional
    public Transfer send(UUID depotId, TransferRequest req) {
        requireManager();
        Row d = lock(depotId);
        if (!d.active()) {
            throw new ApiException(ErrorCode.CONFLICT, "Ce dépôt est désactivé");
        }
        String number = nextTransfer(d, "TR");
        UUID tid = insertTransfer(depotId, number, "SEND", "SENT", req.note(), req.requestId());
        for (Map.Entry<UUID, Integer> e : merge(req.lines()).entrySet()) {
            Product p = product(e.getKey());
            int q = e.getValue();
            List<Lot> lots;
            if (p.isTrackStock()) {
                List<Batch> locked = batches.lockByProductFefo(p.getId());
                List<StockService.Taken> taken;
                try {
                    taken = stock.removeFefo(p, locked, q, 0, MovementType.TRANSFER_OUT, "Transfert vers " + d.name(),
                            trim(req.note(), 200), "DEPOT_TRANSFER", number, LocalDate.now());
                } catch (ApiException ex) {
                    if (ex.code() == ErrorCode.STOCK_INSUFFICIENT || ex.code() == ErrorCode.BATCH_EXPIRED) {
                        throw new ApiException(ex.code(), "Stock de l'officine insuffisant pour " + p.getName()
                                + " (lots non périmés)", ex.details());
                    }
                    throw ex;
                }
                lots = taken.stream().filter(t -> t.boxes() > 0)
                        .map(t -> new Lot(t.lotNumber(), t.expiryDate(), t.boxes(), t.boxCost())).toList();
            } else {
                lots = List.of(new Lot(null, null, q, p.getPurchasePriceBox()));
            }
            insertLine(tid, p, q, lots);
        }
        if (req.requestId() != null) {
            int n = jdbc.update("""
                    update depot_transfers set status = 'SERVED', served_by = ?
                    where id = ? and depot_id = ? and kind = 'REQUEST' and status = 'REQUESTED'
                    """, tid, req.requestId(), depotId);
            if (n == 0) {
                throw new ApiException(ErrorCode.CONFLICT, "Cette demande de stock n'est plus en attente");
            }
        }
        Transfer t = transfer(tid);
        journal(depotId, "TRANSFER_SENT", "Transfert " + number + " envoyé par l'officine (" + t.lines().size() + " produit(s))");
        audit.record("DEPOT_TRANSFER_SENT", "Depot", depotId, Map.of("number", number, "lines", t.lines().size()));
        return t;
    }

    /** Demande de stock du dépôt à l'officine (rien ne bouge avant l'envoi). */
    @Transactional
    public Transfer request(UUID depotId, TransferRequest req) {
        requireAccess(depotId);
        Row d = lock(depotId);
        String number = nextTransfer(d, "DM");
        UUID tid = insertTransfer(depotId, number, "REQUEST", "REQUESTED", req.note(), null);
        for (Map.Entry<UUID, Integer> e : merge(req.lines()).entrySet()) {
            insertLine(tid, product(e.getKey()), e.getValue(), List.of());
        }
        journal(depotId, "REQUEST", "Demande de stock " + number);
        return transfer(tid);
    }

    /** Retour du dépôt vers l'officine : le stock quitte le dépôt maintenant, l'officine le réceptionne ensuite. */
    @Transactional
    public Transfer giveBack(UUID depotId, TransferRequest req) {
        requireAccess(depotId);
        Row d = lock(depotId);
        String number = nextTransfer(d, "RT");
        UUID tid = insertTransfer(depotId, number, "RETURN", "SENT", req.note(), null);
        for (Map.Entry<UUID, Integer> e : merge(req.lines()).entrySet()) {
            Product p = product(e.getKey());
            insertLine(tid, p, e.getValue(), take(depotId, p, e.getValue(), false));
        }
        journal(depotId, "RETURN", "Retour " + number + " vers l'officine");
        audit.record("DEPOT_RETURN_SENT", "Depot", depotId, Map.of("number", number));
        return transfer(tid);
    }

    /**
     * Réception d'un envoi (par le dépôt) ou d'un retour (par l'officine). Une quantité reçue inférieure à l'envoi est
     * notée comme écart (visible du titulaire) ; elle ne revient dans aucun stock.
     */
    @Transactional
    public Transfer receive(UUID transferId, ReceiveRequest req) {
        Transfer t = transfer(transferId);
        Row d = lock(t.depotId());
        jdbc.queryForObject("select id from depot_transfers where id = ? for update", UUID.class, transferId);
        t = transfer(transferId);
        if (!"SENT".equals(t.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "Ce transfert a déjà été traité (" + t.status() + ")");
        }
        boolean toDepot = "SEND".equals(t.kind());
        if (!toDepot && !"RETURN".equals(t.kind())) {
            throw new ApiException(ErrorCode.CONFLICT, "Une demande ne se réceptionne pas : envoyez le stock");
        }
        if (!toDepot) {
            requireManager();
        }
        Map<UUID, Integer> got = new HashMap<>();
        if (req != null && req.lines() != null) {
            req.lines().forEach(l -> got.put(l.lineId(), l.receivedQty()));
        }
        boolean gap = false;
        for (TransferLine l : t.lines()) {
            int rq = Math.max(0, Math.min(l.quantity(), got.getOrDefault(l.id(), l.quantity())));
            gap |= rq != l.quantity();
            List<Lot> lots = portion(l.lots(), rq, l.quantity());
            if (toDepot) {
                put(t.depotId(), l.productId(), lots);
            } else {
                Product p = product(l.productId());
                if (p.isTrackStock()) {
                    for (Lot x : lots) {
                        stock.receiveInternal(p, x.lot(), x.expiry(), x.qty(), 0, x.cost() > 0 ? x.cost() : null, null,
                                MovementType.TRANSFER_IN, "Retour du dépôt " + d.name(), "DEPOT_TRANSFER", t.number());
                    }
                }
            }
            jdbc.update("update depot_transfer_lines set received_qty = ? where id = ?", rq, l.id());
        }
        jdbc.update("""
                update depot_transfers set status = ?, received_at = now(), received_by = ?, receive_note = ? where id = ?
                """, gap ? "RECEIVED_GAP" : "RECEIVED", TenantContext.actorName(),
                trim(req == null ? null : req.note(), 500), transferId);
        journal(t.depotId(), "TRANSFER_RECEIVED", (toDepot ? "Réception du transfert " : "Réception du retour ")
                + t.number() + (gap ? " avec écart" : ""));
        audit.record(gap ? "DEPOT_TRANSFER_GAP" : "DEPOT_TRANSFER_RECEIVED", "Depot", t.depotId(),
                Map.of("number", t.number()));
        return transfer(transferId);
    }

    /**
     * Annulation : une demande en attente ; un envoi pas encore reçu (le stock revient à l'officine, titulaire) ; un
     * retour pas encore reçu (le stock revient au dépôt).
     */
    @Transactional
    public Transfer cancel(UUID transferId, ReasonRequest req) {
        Transfer t = transfer(transferId);
        Row d = lock(t.depotId());
        jdbc.queryForObject("select id from depot_transfers where id = ? for update", UUID.class, transferId);
        t = transfer(transferId);
        String why = req == null || req.reason() == null ? "" : req.reason().trim();
        switch (t.kind()) {
            case "REQUEST" -> {
                if (!"REQUESTED".equals(t.status())) {
                    throw new ApiException(ErrorCode.CONFLICT, "Cette demande n'est plus en attente");
                }
            }
            case "SEND" -> {
                requireManager();
                if (!"SENT".equals(t.status())) {
                    throw new ApiException(ErrorCode.CONFLICT, "Cet envoi a déjà été réceptionné");
                }
                for (TransferLine l : t.lines()) {
                    Product p = product(l.productId());
                    if (!p.isTrackStock()) {
                        continue;
                    }
                    for (Lot x : l.lots()) {
                        stock.receiveInternal(p, x.lot(), x.expiry(), x.qty(), 0, x.cost() > 0 ? x.cost() : null, null,
                                MovementType.TRANSFER_IN, "Transfert vers " + d.name() + " annulé", "DEPOT_TRANSFER", t.number());
                    }
                }
                if (t.requestId() != null) {
                    jdbc.update("update depot_transfers set status = 'REQUESTED', served_by = null where id = ? and status = 'SERVED'",
                            t.requestId());
                }
            }
            case "RETURN" -> {
                if (!"SENT".equals(t.status())) {
                    throw new ApiException(ErrorCode.CONFLICT, "Ce retour a déjà été réceptionné");
                }
                for (TransferLine l : t.lines()) {
                    put(t.depotId(), l.productId(), l.lots());
                }
            }
            default -> throw new ApiException(ErrorCode.CONFLICT, "Transfert inconnu");
        }
        jdbc.update("update depot_transfers set status = 'CANCELLED', receive_note = ?, received_at = now(), received_by = ? where id = ?",
                why.isEmpty() ? null : trim(why, 500), TenantContext.actorName(), transferId);
        journal(t.depotId(), "TRANSFER_CANCELLED", t.number() + " annulé" + (why.isEmpty() ? "" : " : " + why));
        audit.record("DEPOT_TRANSFER_CANCELLED", "Depot", t.depotId(), Map.of("number", t.number(), "reason", why));
        return transfer(transferId);
    }

    /** Part des lots d'une ligne correspondant à la quantité reçue (premiers lots d'abord). */
    private static List<Lot> portion(List<Lot> lots, int received, int sent) {
        List<Lot> out = new ArrayList<>();
        int rest = received;
        for (Lot l : lots) {
            if (rest <= 0) {
                break;
            }
            int t = Math.min(rest, l.qty());
            out.add(new Lot(l.lot(), l.expiry(), t, l.cost()));
            rest -= t;
        }
        if (rest > 0) {
            // ligne sans lot (article non suivi) : la quantité reçue entre sans numéro de lot
            out.add(new Lot(null, null, rest, lots.isEmpty() ? 0 : lots.get(0).cost()));
        }
        return out;
    }

    private Map<UUID, Integer> merge(Collection<LineRequest> lines) {
        Map<UUID, Integer> m = new LinkedHashMap<>();
        for (LineRequest l : lines) {
            if (l.quantity() <= 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Quantité invalide");
            }
            m.merge(l.productId(), l.quantity(), Integer::sum);
        }
        if (m.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ajoutez au moins un produit");
        }
        return m;
    }

    private UUID insertTransfer(UUID depotId, String number, String kind, String status, String note, UUID requestId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into depot_transfers (id, tenant_id, depot_id, number, kind, status, note, request_id, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), depotId, number, kind, status, trim(note, 500), requestId,
                TenantContext.actorName());
        return id;
    }

    private void insertLine(UUID transferId, Product p, int qty, List<Lot> lots) {
        jdbc.update("""
                insert into depot_transfer_lines (id, tenant_id, transfer_id, product_id, product_name, quantity, lots)
                values (?, ?, ?, ?, ?, ?, ?::jsonb)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), transferId, p.getId(), p.getName(), qty, json(lots));
    }

    private List<Transfer> loadTransfers(String where, int limit, Object... args) {
        // Arrays.asList : un paramètre peut être null (tous les dépôts)
        List<Object> params = new ArrayList<>(java.util.Arrays.asList(args));
        params.add(limit);
        List<Transfer> ts = jdbc.query("""
                select t.id, t.depot_id, d.name, t.number, t.kind, t.status, t.note, t.request_id, t.served_by, t.created_at,
                       t.created_by, t.received_at, t.received_by, t.receive_note
                from depot_transfers t join depots d on d.id = t.depot_id
                where """ + " " + where + " order by t.created_at desc limit ?",
                (rs, i) -> new Transfer(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getObject(8, UUID.class),
                        rs.getObject(9, UUID.class), instant(rs, 10), rs.getString(11), instant(rs, 12), rs.getString(13),
                        rs.getString(14), new ArrayList<>(), 0), params.toArray());
        if (ts.isEmpty()) {
            return ts;
        }
        Map<UUID, List<TransferLine>> lines = new HashMap<>();
        Map<UUID, Long> value = new HashMap<>();
        jdbc.query("""
                select l.transfer_id, l.id, l.product_id, l.product_name, l.quantity, l.received_qty, l.lots::text,
                       coalesce(p.sale_price_box, 0)
                from depot_transfer_lines l left join products p on p.id = l.product_id
                where l.transfer_id = any (?::uuid[]) order by l.product_name
                """, rs -> {
            UUID tid = rs.getObject(1, UUID.class);
            int q = rs.getInt(5);
            Integer rq = (Integer) rs.getObject(6);
            lines.computeIfAbsent(tid, k -> new ArrayList<>()).add(new TransferLine(rs.getObject(2, UUID.class),
                    rs.getObject(3, UUID.class), rs.getString(4), q, rq, lots(rs.getString(7))));
            value.merge(tid, (long) (rq == null ? q : rq) * rs.getLong(8), Long::sum);
        }, uuidArray(ts.stream().map(Transfer::id).toList()));
        return ts.stream().map(t -> new Transfer(t.id(), t.depotId(), t.depotName(), t.number(), t.kind(), t.status(),
                t.note(), t.requestId(), t.servedBy(), t.createdAt(), t.createdBy(), t.receivedAt(), t.receivedBy(),
                t.receiveNote(), lines.getOrDefault(t.id(), List.of()), value.getOrDefault(t.id(), 0L))).toList();
    }

    private String nextTransfer(Row d, String prefix) {
        Integer n = jdbc.queryForObject("update depots set seq_transfer = seq_transfer + 1 where id = ? returning seq_transfer",
                Integer.class, d.id());
        return prefix + "-" + d.code() + "-" + String.format("%04d", n == null ? 1 : n);
    }

    // ------------------------------------------------------------------ caisse du dépôt

    @Transactional(readOnly = true)
    public Session currentSession(UUID depotId) {
        requireAccess(depotId);
        return openSession(depotId);
    }

    private Session openSession(UUID depotId) {
        List<Session> s = jdbc.query("""
                select id, number, opened_at, opened_by, opening_float, closed_at, closed_by, expected_cash, counted_cash
                from depot_sessions where depot_id = ? and closed_at is null
                """, (rs, i) -> session(rs, null), depotId);
        if (s.isEmpty()) {
            return null;
        }
        Session x = s.get(0);
        return new Session(x.id(), x.number(), x.openedAt(), x.openedBy(), x.openingFloat(), null, null, null, null,
                totals(x.id(), x.openingFloat()));
    }

    @Transactional(readOnly = true)
    public List<Session> sessions(UUID depotId) {
        requireAccess(depotId);
        return jdbc.query("""
                select id, number, opened_at, opened_by, opening_float, closed_at, closed_by, expected_cash, counted_cash,
                       totals::text
                from depot_sessions where depot_id = ? order by opened_at desc limit 120
                """, (rs, i) -> {
            Session x = session(rs, rs.getString(10));
            return x.closedAt() == null ? new Session(x.id(), x.number(), x.openedAt(), x.openedBy(), x.openingFloat(),
                    null, null, null, null, totals(x.id(), x.openingFloat())) : x;
        }, depotId);
    }

    @Transactional
    public Session open(UUID depotId, OpenRequest req) {
        requireAccess(depotId);
        Row d = lock(depotId);
        if (openSession(depotId) != null) {
            throw new ApiException(ErrorCode.CASH_SESSION_ALREADY_OPEN, "La caisse de ce dépôt est déjà ouverte");
        }
        Integer n = jdbc.queryForObject("update depots set seq_session = seq_session + 1 where id = ? returning seq_session",
                Integer.class, depotId);
        String number = d.code() + "-S" + String.format("%04d", n == null ? 1 : n);
        jdbc.update("""
                insert into depot_sessions (id, tenant_id, depot_id, number, opened_by, opening_float) values (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), depotId, number, TenantContext.actorName(),
                Math.max(0, req.openingFloat()));
        journal(depotId, "SESSION_OPEN", "Ouverture de la caisse " + number + " (fond " + money(req.openingFloat()) + ")");
        return openSession(depotId);
    }

    @Transactional
    public Session close(UUID depotId, CloseRequest req) {
        requireAccess(depotId);
        lock(depotId);
        Session s = openSession(depotId);
        if (s == null) {
            throw new ApiException(ErrorCode.CASH_SESSION_REQUIRED, "Aucune caisse ouverte dans ce dépôt");
        }
        Totals t = s.totals();
        long diff = req.countedCash() - t.expectedCash();
        jdbc.update("""
                update depot_sessions set closed_at = now(), closed_by = ?, expected_cash = ?, counted_cash = ?, totals = ?::jsonb
                where id = ?
                """, TenantContext.actorName(), t.expectedCash(), req.countedCash(), json(t), s.id());
        journal(depotId, "SESSION_CLOSE", "Fermeture de la caisse " + s.number() + " : attendu " + money(t.expectedCash())
                + ", compté " + money(req.countedCash()) + (diff != 0 ? ", écart " + money(diff) : ""));
        if (diff != 0) {
            audit.record("DEPOT_CASH_GAP", "Depot", depotId, Map.of("session", s.number(), "expected", t.expectedCash(),
                    "counted", req.countedCash(), "gap", diff));
        }
        return sessions(depotId).stream().filter(x -> x.id().equals(s.id())).findFirst().orElse(s);
    }

    private Totals totals(UUID sessionId, long openingFloat) {
        Map<String, long[]> m = new HashMap<>();
        jdbc.query("""
                select payment_mode, count(*), coalesce(sum(total), 0) from depot_sales
                where session_id = ? and status = 'DONE' group by payment_mode
                """, rs -> {
            m.put(rs.getString(1), new long[]{rs.getLong(2), rs.getLong(3)});
        }, sessionId);
        long exp = sum("select coalesce(sum(amount), 0) from depot_expenses where session_id = ?", sessionId);
        long rem = sum("select coalesce(sum(amount), 0) from depot_remittances where session_id = ?", sessionId);
        int n = (int) m.values().stream().mapToLong(v -> v[0]).sum();
        long total = m.values().stream().mapToLong(v -> v[1]).sum();
        long cash = m.getOrDefault("CASH", new long[2])[1];
        return new Totals(n, total, cash, m.getOrDefault("WAVE", new long[2])[1],
                m.getOrDefault("ORANGE_MONEY", new long[2])[1], m.getOrDefault("CARD", new long[2])[1],
                m.getOrDefault("CREDIT", new long[2])[1], exp, rem, openingFloat + cash - exp - rem);
    }

    // ------------------------------------------------------------------ ventes

    @Transactional
    public Sale sell(UUID depotId, SaleRequest req) {
        requireAccess(depotId);
        Row d = lock(depotId);
        Session s = openSession(depotId);
        if (s == null) {
            throw new ApiException(ErrorCode.CASH_SESSION_REQUIRED, "Ouvrez d'abord la caisse du dépôt");
        }
        String mode = req.paymentMode().trim().toUpperCase();
        if (!MODES.contains(mode)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mode de paiement inconnu");
        }
        String customer = trim(req.customerName(), 160);
        if ("CREDIT".equals(mode) && customer == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le client pour une vente à crédit");
        }
        record Prepared(Product p, int q, long price, List<Lot> lots) {
        }
        List<Prepared> lines = new ArrayList<>();
        long total = 0;
        long cost = 0;
        for (Map.Entry<UUID, Integer> e : merge(req.lines()).entrySet()) {
            Product p = product(e.getKey());
            long price = p.getSalePriceBox();
            if (price <= 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Prix public non renseigné pour " + p.getName());
            }
            List<Lot> lots = take(depotId, p, e.getValue(), true);
            lines.add(new Prepared(p, e.getValue(), price, lots));
            total += price * e.getValue();
            cost += lots.stream().mapToLong(l -> (long) l.qty() * (l.cost() > 0 ? l.cost() : p.getPurchasePriceBox())).sum();
        }
        long paid;
        if ("CASH".equals(mode)) {
            paid = req.paid() == null ? total : req.paid();
            if (paid < total) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Montant reçu insuffisant");
            }
        } else {
            paid = "CREDIT".equals(mode) ? 0 : total;
        }
        Integer n = jdbc.queryForObject("update depots set seq_sale = seq_sale + 1 where id = ? returning seq_sale",
                Integer.class, depotId);
        String number = d.code() + "-" + String.format("%05d", n == null ? 1 : n);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into depot_sales (id, tenant_id, depot_id, session_id, number, sold_by, customer_name, payment_mode,
                                         total, cost_total, paid)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), depotId, s.id(), number, TenantContext.actorName(), customer, mode,
                total, cost, paid);
        for (Prepared l : lines) {
            jdbc.update("""
                    insert into depot_sale_lines (id, tenant_id, sale_id, product_id, product_name, quantity, unit_price, lots)
                    values (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                    """, UUID.randomUUID(), TenantContext.requireTenantId(), id, l.p().getId(), l.p().getName(), l.q(),
                    l.price(), json(l.lots()));
        }
        return sale(id);
    }

    @Transactional(readOnly = true)
    public Sale sale(UUID id) {
        List<Sale> s = loadSales("s.id = ?", 1, id);
        if (s.isEmpty()) {
            throw ApiException.notFound("Vente du dépôt");
        }
        requireAccess(s.get(0).depotId());
        return s.get(0);
    }

    @Transactional(readOnly = true)
    public List<Sale> sales(UUID depotId, LocalDate from, LocalDate to) {
        requireAccess(depotId);
        LocalDate f = from == null ? LocalDate.now().minusDays(30) : from;
        LocalDate t = to == null ? LocalDate.now() : to;
        return loadSales("s.depot_id = ? and s.sold_at >= ? and s.sold_at < ?", 1000, depotId,
                Timestamp.valueOf(f.atStartOfDay()), Timestamp.valueOf(t.plusDays(1).atStartOfDay()));
    }

    /** Annulation : les produits reviennent sur leurs lots. Le gérant n'annule que pendant la caisse de la vente. */
    @Transactional
    public Sale voidSale(UUID id, ReasonRequest req) {
        Sale s = sale(id);
        lock(s.depotId());
        s = sale(id);
        String why = req == null || req.reason() == null ? "" : req.reason().trim();
        if (why.length() < 3) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le motif de l'annulation");
        }
        if (!"DONE".equals(s.status())) {
            throw new ApiException(ErrorCode.SALE_STATE, "Cette vente est déjà annulée");
        }
        if (!isManager()) {
            Session open = openSession(s.depotId());
            if (open == null || !open.id().equals(s.sessionId())) {
                throw new ApiException(ErrorCode.SALE_STATE,
                        "La caisse de cette vente est fermée : seul le titulaire peut encore l'annuler");
            }
        }
        for (SaleLine l : s.lines()) {
            put(s.depotId(), l.productId(), l.lots());
        }
        jdbc.update("update depot_sales set status = 'VOID', void_reason = ?, voided_at = now(), voided_by = ? where id = ?",
                trim(why, 300), TenantContext.actorName(), id);
        journal(s.depotId(), "SALE_VOID", "Annulation de la vente " + s.number() + " (" + money(s.total()) + ") : " + why);
        audit.record("DEPOT_SALE_VOIDED", "Depot", s.depotId(), Map.of("number", s.number(), "total", s.total(),
                "reason", why));
        return sale(id);
    }

    private List<Sale> loadSales(String where, int limit, Object... args) {
        // Arrays.asList : un paramètre peut être null (tous les dépôts)
        List<Object> params = new ArrayList<>(java.util.Arrays.asList(args));
        params.add(limit);
        List<Sale> ss = jdbc.query("""
                select s.id, s.depot_id, s.number, s.sold_at, s.sold_by, s.customer_name, s.payment_mode, s.total, s.cost_total,
                       s.paid, s.status, s.void_reason, s.voided_at, s.voided_by, s.session_id
                from depot_sales s where """ + " " + where + " order by s.sold_at desc limit ?",
                (rs, i) -> new Sale(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        instant(rs, 4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getLong(9),
                        rs.getLong(10), rs.getString(11), rs.getString(12), instant(rs, 13), rs.getString(14),
                        rs.getObject(15, UUID.class), List.of()), params.toArray());
        if (ss.isEmpty()) {
            return ss;
        }
        Map<UUID, List<SaleLine>> lines = new HashMap<>();
        jdbc.query("""
                select sale_id, product_id, product_name, quantity, unit_price, lots::text from depot_sale_lines
                where sale_id = any (?::uuid[]) order by product_name
                """, rs -> {
            lines.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(new SaleLine(
                    rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getLong(5), lots(rs.getString(6))));
        }, uuidArray(ss.stream().map(Sale::id).toList()));
        return ss.stream().map(s -> new Sale(s.id(), s.depotId(), s.number(), s.soldAt(), s.soldBy(), s.customerName(),
                s.paymentMode(), s.total(), s.costTotal(), s.paid(), s.status(), s.voidReason(), s.voidedAt(), s.voidedBy(),
                s.sessionId(), lines.getOrDefault(s.id(), List.of()))).toList();
    }

    // ------------------------------------------------------------------ dépenses et versements

    @Transactional
    public Expense expense(UUID depotId, ExpenseRequest req) {
        requireAccess(depotId);
        lock(depotId);
        Session s = openSession(depotId);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into depot_expenses (id, tenant_id, depot_id, session_id, label, amount, created_by)
                values (?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), depotId, s == null ? null : s.id(), req.label().trim(),
                req.amount(), TenantContext.actorName());
        journal(depotId, "EXPENSE", "Dépense : " + req.label().trim() + " (" + money(req.amount()) + ")");
        return expenses(depotId).stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<Expense> expenses(UUID depotId) {
        requireAccess(depotId);
        return jdbc.query("""
                select id, label, amount, created_at, created_by from depot_expenses where depot_id = ?
                order by created_at desc limit 300
                """, (rs, i) -> new Expense(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3), instant(rs, 4),
                rs.getString(5)), depotId);
    }

    /** Versement des espèces au titulaire : déclaré par le gérant, confirmé par le titulaire à réception. */
    @Transactional
    public Remittance remit(UUID depotId, RemittanceRequest req) {
        requireAccess(depotId);
        lock(depotId);
        Session s = openSession(depotId);
        UUID id = UUID.randomUUID();
        boolean direct = isManager();
        jdbc.update("""
                insert into depot_remittances (id, tenant_id, depot_id, session_id, amount, method, reference, declared_by,
                                               confirmed_at, confirmed_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), depotId, s == null ? null : s.id(), req.amount(),
                req.method().trim(), trim(req.reference(), 120), TenantContext.actorName(),
                direct ? Timestamp.from(Instant.now()) : null, direct ? TenantContext.actorName() : null);
        journal(depotId, "REMITTANCE", "Versement déclaré : " + money(req.amount()) + " (" + req.method().trim() + ")");
        return remittance(id);
    }

    @Transactional
    public Remittance confirm(UUID remittanceId) {
        requireManager();
        Remittance r = remittance(remittanceId);
        if (r.confirmedAt() != null) {
            return r;
        }
        jdbc.update("update depot_remittances set confirmed_at = now(), confirmed_by = ? where id = ?",
                TenantContext.actorName(), remittanceId);
        journal(r.depotId(), "REMITTANCE_OK", "Versement de " + money(r.amount()) + " confirmé");
        audit.record("DEPOT_REMITTANCE_CONFIRMED", "Depot", r.depotId(), Map.of("amount", r.amount(), "method", r.method()));
        return remittance(remittanceId);
    }

    @Transactional(readOnly = true)
    public List<Remittance> remittances(UUID depotId) {
        UUID scope = depotId;
        if (!isManager()) {
            scope = myDepot();
            if (scope == null || (depotId != null && !depotId.equals(scope))) {
                throw new ApiException(ErrorCode.FORBIDDEN, "Ce dépôt n'est pas le vôtre");
            }
        }
        return jdbc.query("""
                select id, depot_id, amount, method, reference, declared_at, declared_by, confirmed_at, confirmed_by
                from depot_remittances where cast(? as uuid) is null or depot_id = cast(? as uuid)
                order by declared_at desc limit 300
                """, (rs, i) -> remittance(rs), scope, scope);
    }

    private Remittance remittance(UUID id) {
        List<Remittance> r = jdbc.query("""
                select id, depot_id, amount, method, reference, declared_at, declared_by, confirmed_at, confirmed_by
                from depot_remittances where id = ?
                """, (rs, i) -> remittance(rs), id);
        if (r.isEmpty()) {
            throw ApiException.notFound("Versement");
        }
        requireAccess(r.get(0).depotId());
        return r.get(0);
    }

    private static Remittance remittance(ResultSet rs) throws SQLException {
        return new Remittance(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3), rs.getString(4),
                rs.getString(5), instant(rs, 6), rs.getString(7), instant(rs, 8), rs.getString(9));
    }

    // ------------------------------------------------------------------ bilan, journal, à traiter

    @Transactional(readOnly = true)
    public Stats overview(UUID depotId, LocalDate from) {
        requireAccess(depotId);
        Instant f = (from == null ? LocalDate.now().withDayOfMonth(1) : from).atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant();
        return stats(depotId, f);
    }

    private Stats stats(UUID depotId, Instant from) {
        Timestamp ts = Timestamp.from(from);
        long[] sales = new long[3];
        Map<String, Long> modes = new LinkedHashMap<>();
        jdbc.query("""
                select payment_mode, count(*), coalesce(sum(total), 0), coalesce(sum(total - cost_total), 0)
                from depot_sales where depot_id = ? and status = 'DONE' and sold_at >= ? group by payment_mode
                """, rs -> {
            sales[0] += rs.getLong(2);
            sales[1] += rs.getLong(3);
            sales[2] += rs.getLong(4);
            modes.put(rs.getString(1), rs.getLong(3));
        }, depotId, ts);
        List<Top> top = jdbc.query("""
                select l.product_name, sum(l.quantity), sum(l.quantity * l.unit_price) from depot_sale_lines l
                join depot_sales s on s.id = l.sale_id
                where s.depot_id = ? and s.status = 'DONE' and s.sold_at >= ?
                group by l.product_name order by 3 desc limit 10
                """, (rs, i) -> new Top(rs.getString(1), rs.getInt(2), rs.getLong(3)), depotId, ts);
        long expenses = sum("select coalesce(sum(amount), 0) from depot_expenses where depot_id = ? and created_at >= ?", depotId, ts);
        long gaps = sum("""
                select coalesce(sum(counted_cash - expected_cash), 0) from depot_sessions
                where depot_id = ? and closed_at is not null and closed_at >= ?
                """, depotId, ts);
        long cashAll = sum("select coalesce(sum(total), 0) from depot_sales where depot_id = ? and status = 'DONE' and payment_mode = 'CASH'", depotId);
        long expAll = sum("select coalesce(sum(amount), 0) from depot_expenses where depot_id = ?", depotId);
        long remAll = sum("select coalesce(sum(amount), 0) from depot_remittances where depot_id = ?", depotId);
        int waiting = (int) sum("select count(*) from depot_remittances where depot_id = ? and confirmed_at is null", depotId);
        long[] stockV = new long[2];
        jdbc.query("""
                select coalesce(sum(ds.quantity * p.sale_price_box), 0), coalesce(sum(ds.quantity * ds.unit_cost), 0)
                from depot_stock ds join products p on p.id = ds.product_id where ds.depot_id = ?
                """, rs -> {
            stockV[0] = rs.getLong(1);
            stockV[1] = rs.getLong(2);
        }, depotId);
        int low = (int) sum("""
                select count(*) from (select product_id from depot_stock where depot_id = ? group by product_id
                                      having sum(quantity) between 1 and ?) x
                """, depotId, LOW_STOCK);
        Map<String, Integer> pending = new HashMap<>();
        jdbc.query("""
                select kind || ':' || status, count(*) from depot_transfers where depot_id = ?
                and status in ('REQUESTED', 'SENT') group by kind, status
                """, rs -> {
            pending.put(rs.getString(1), rs.getInt(2));
        }, depotId);
        long received = sum("""
                select coalesce(sum(coalesce(l.received_qty, l.quantity) * p.sale_price_box), 0)
                from depot_transfer_lines l join depot_transfers t on t.id = l.transfer_id join products p on p.id = l.product_id
                where t.depot_id = ? and t.kind = 'SEND' and t.status in ('RECEIVED', 'RECEIVED_GAP') and t.received_at >= ?
                """, depotId, ts);
        return new Stats(sales[1], (int) sales[0], sales[2], modes, top, expenses, gaps,
                Math.max(0, cashAll - expAll - remAll), waiting, stockV[0], stockV[1], low,
                pending.getOrDefault("REQUEST:REQUESTED", 0), pending.getOrDefault("RETURN:SENT", 0),
                pending.getOrDefault("SEND:SENT", 0), received, openSession(depotId));
    }

    @Transactional(readOnly = true)
    public List<JournalEntry> journal(UUID depotId) {
        requireAccess(depotId);
        return jdbc.query("""
                select at, actor, action, message from depot_journal where depot_id = ? order by at desc limit 400
                """, (rs, i) -> new JournalEntry(instant(rs, 1), rs.getString(2), rs.getString(3), rs.getString(4)), depotId);
    }

    /** À traiter : pour le titulaire, demandes, retours et versements en attente ; pour le gérant, envois à réceptionner. */
    @Transactional(readOnly = true)
    public Pending pending() {
        if (isManager()) {
            return new Pending((int) sum("select count(*) from depot_transfers where kind = 'REQUEST' and status = 'REQUESTED'"),
                    (int) sum("select count(*) from depot_transfers where kind = 'RETURN' and status = 'SENT'"),
                    (int) sum("select count(*) from depot_remittances where confirmed_at is null"),
                    (int) sum("select count(*) from depot_transfers where kind = 'SEND' and status = 'SENT'"));
        }
        UUID mine = myDepot();
        if (mine == null) {
            return new Pending(0, 0, 0, 0);
        }
        return new Pending(0, 0, 0, (int) sum(
                "select count(*) from depot_transfers where depot_id = ? and kind = 'SEND' and status = 'SENT'", mine));
    }

    private void journal(UUID depotId, String action, String message) {
        jdbc.update("""
                insert into depot_journal (id, tenant_id, depot_id, actor, action, message) values (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), depotId, TenantContext.actorName(), action,
                message.length() > 1000 ? message.substring(0, 1000) : message);
    }

    // ------------------------------------------------------------------ outils

    private Product product(UUID id) {
        return products.findById(id).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND, "Article introuvable"));
    }

    private long sum(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0 : v;
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Lot> lots(String s) {
        if (s == null || s.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(s, new TypeReference<List<Lot>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static Depot depot(ResultSet rs, List<Manager> managers) throws SQLException {
        return new Depot(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getBoolean(8), instant(rs, 9), managers);
    }

    private static Depot withManagers(Depot d, Map<UUID, List<Manager>> m) {
        return new Depot(d.id(), d.code(), d.name(), d.address(), d.phone(), d.managerName(), d.notes(), d.active(),
                d.createdAt(), m.getOrDefault(d.id(), List.of()));
    }

    private Session session(ResultSet rs, String totals) throws SQLException {
        Totals t = null;
        if (totals != null) {
            try {
                t = mapper.readValue(totals, Totals.class);
            } catch (Exception ignored) {
                // totaux illisibles : la session reste affichée sans détail
            }
        }
        return new Session(rs.getObject(1, UUID.class), rs.getString(2), instant(rs, 3), rs.getString(4), rs.getLong(5),
                instant(rs, 6), rs.getString(7), (Long) rs.getObject(8), (Long) rs.getObject(9), t);
    }

    private static Instant instant(ResultSet rs, int i) throws SQLException {
        Timestamp t = rs.getTimestamp(i);
        return t == null ? null : t.toInstant();
    }

    private static LocalDate date(ResultSet rs, int i) throws SQLException {
        Date d = rs.getDate(i);
        return d == null ? null : d.toLocalDate();
    }

    private static String money(long v) {
        return String.format("%,d", v).replace(',', ' ') + " FCFA";
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String uuidArray(Collection<UUID> ids) {
        StringBuilder b = new StringBuilder("{");
        for (UUID id : ids) {
            b.append(b.length() > 1 ? "," : "").append(id);
        }
        return b.append('}').toString();
    }
}
