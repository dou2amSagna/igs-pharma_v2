package com.igspharma.sync;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.inventory.InventoryService;
import com.igspharma.inventory.domain.InventoryCampaign;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.CustomerOrderService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.Tills;
import com.igspharma.sync.SyncService.Outcome;
import com.igspharma.sync.SyncService.OperationRequest;
import com.igspharma.sync.SyncOperation.Type;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Retour de connexion : envoi de la file hors ligne, doublons, conflits, reprise, abandon, données du poste. */
class SyncIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired CashSessionService sessions;
    @Autowired InventoryService inventory;
    @Autowired SyncService sync;
    @Autowired SyncDataService data;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.igspharma.platform.currency.TenantDenominationRepository denominations;

    private Tenant demo;
    private SellerContext cashier;
    private SellerContext owner;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        cashier = seller(account("sync.caisse", "CAISSIER"));
        owner = seller("titulaire");
        as(cashier, () -> {
            try {
                return sessions.current(cashier);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), cashier);
            }
        });
    }

    private <T> T as(SellerContext s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                s == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                s == null ? null : s.userId(), s == null ? "test" : s.name()), action);
    }

    private String account(String username, String role) {
        as(null, () -> new TransactionTemplate(txManager).execute(s -> users.findByUsernameIgnoreCase(username)
                .orElseGet(() -> {
                    User u = new User();
                    u.setUsername(username);
                    u.setFirstName("Poste");
                    u.setLastName(username);
                    u.setTeam("MATIN");
                    u.setPasswordHash("{noop}inutilisé");
                    u.setMustChangePassword(false);
                    u.setRoles(new HashSet<>(Set.of(roles.findByCode(role).orElseThrow())));
                    return users.save(u);
                })));
        return username;
    }

    private SellerContext seller(String username) {
        return as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private UUID product(String code, int boxes) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("SYNC " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 3000L, 4500L, false, 1, null, null, 0, 0, true,
                null, List.of(), null)).id());
        if (boxes == 0) {
            return id;
        }
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + code, LocalDate.now().plusYears(1), boxes,
                0, null, null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private static SaleDtos.SaleRequest sale(UUID clientUuid, UUID productId, int boxes) {
        return new SaleDtos.SaleRequest(clientUuid, SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(productId, null, SaleMode.BOX, boxes, null, null, null)), null, null,
                null, null, null, null, null, null,
                List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4500L * boxes, null)), null, null, null, null,
                null, null);
    }

    private static OperationRequest saleOp(SaleDtos.SaleRequest sale, String offlineNumber, Instant at) {
        return new OperationRequest(sale.clientUuid(), Type.SALE, offlineNumber, at, sale, null, null, null);
    }

    private SyncService.PushResponse push(SellerContext s, OperationRequest... ops) {
        return as(s, () -> sync.push(new SyncService.PushRequest(List.of(ops)), s));
    }

    @Test
    void offlineQueueIsReplayedWithConflictsAndDuplicates() {
        UUID pid = product("Q", 2);
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID u3 = UUID.randomUUID();
        var ok = saleOp(sale(u1, pid, 1), "OFF-POS1-0001", Instant.now().minus(Duration.ofHours(2)));
        var tooMuch = saleOp(sale(u2, pid, 5), "OFF-POS1-0002", Instant.now().minus(Duration.ofHours(1)));
        var invalid = new OperationRequest(u3, Type.SALE, "OFF-POS1-0003", Instant.now(),
                new SaleDtos.SaleRequest(u3, SaleKind.SALE, null, List.of(), null, null, null, null, null, null, null,
                        null, List.of(), null, null, null, null, null, null), null, null, null);

        var first = push(cashier, ok, tooMuch, invalid);
        assertThat(first.results()).extracting(SyncService.OperationResult::outcome)
                .containsExactly(Outcome.APPLIED, Outcome.CONFLICT, Outcome.REJECTED);
        var applied = first.results().get(0);
        assertThat(applied.number()).startsWith("V-");
        assertThat(first.results().get(1).errorCode()).isEqualTo(ErrorCode.STOCK_INSUFFICIENT.name());
        assertThat(first.conflicts()).isEqualTo(1);
        String stored = as(null, () -> jdbc.queryForObject("select offline_number from sales where id = ?", String.class,
                applied.resultId()));
        assertThat(stored).isEqualTo("OFF-POS1-0001");

        // Le poste renvoie toute sa file (réponse perdue) : rien n'est rejoué
        var again = push(cashier, ok, tooMuch, invalid);
        assertThat(again.results()).extracting(SyncService.OperationResult::outcome)
                .containsExactly(Outcome.DUPLICATE, Outcome.CONFLICT, Outcome.REJECTED);
        assertThat(again.results().get(0).resultId()).isEqualTo(applied.resultId());
        assertThat(as(null, () -> stock.productStock(pid)).totalUnits()).isEqualTo(1);

        // Le titulaire est prévenu ; la caissière corrige la quantité et reprend
        Long alerts = as(null, () -> jdbc.queryForObject("select count(*) from notifications where message_type = 'SYNC_CONFLICT'"
                + " and user_id = ?", Long.class, owner.userId()));
        assertThat(alerts).isPositive();
        UUID conflictId = first.results().get(1).operationId();
        var retried = as(cashier, () -> sync.retry(conflictId, new SyncService.RetryRequest(sale(u2, pid, 1), null), cashier));
        assertThat(retried.outcome()).isEqualTo(Outcome.APPLIED);
        assertThat(as(null, () -> stock.productStock(pid)).totalUnits()).isZero();
        assertThatThrownBy(() -> as(cashier, () -> sync.retry(conflictId, null, cashier)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.SYNC_STATE);

        var mine = as(cashier, () -> sync.list(SyncOperation.Status.REJECTED, false, CatalogService.page(0, 50)));
        assertThat(mine.content()).extracting(SyncService.OperationResponse::clientUuid).contains(u3);
    }

    /** Fond ou comptage : n billets de 1 000 (coupure activée pour la pharmacie de démonstration). */
    private List<CashSessionService.CountLineRequest> thousands(int n) {
        var d = as(null, () -> denominations.findEnabledForTenant(demo.getId())).stream()
                .filter(x -> x.getValue() == 1000).findFirst().orElseThrow();
        return n == 0 ? List.of() : List.of(new CashSessionService.CountLineRequest(d.getId(), n));
    }

    @Test
    void cashSessionOpenedAndClosedDuringAnOutageIsReplayedWithItsSales() {
        SellerContext night = seller(account("sync.coupure", "CAISSIER"));
        UUID pid = product("COUP", 3);
        UUID openUuid = UUID.randomUUID();
        UUID saleUuid = UUID.randomUUID();
        UUID closeUuid = UUID.randomUUID();
        // coupure commencée caisse fermée : c'est le poste hors ligne qui ouvre la caisse
        as(null, () -> Tills.closeAll(jdbc));
        Instant openedAt = Instant.now().minus(Duration.ofHours(3)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Instant closedAt = Instant.now().minus(Duration.ofHours(1)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var open = new OperationRequest(openUuid, Type.CASH_SESSION_OPEN, "HL-TEST-0001", openedAt, null, null,
                new SyncService.SessionOpenPayload("SOIR", thousands(2)), null);
        Instant soldAt = Instant.now().minus(Duration.ofHours(2)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var sold = saleOp(sale(saleUuid, pid, 1), "HL-TEST-0002", soldAt);
        // tiroir compté à 6 000 pour 2 000 de fond + 4 500 encaissés : écart de -500, sans justification possible
        var close = new OperationRequest(closeUuid, Type.CASH_SESSION_CLOSE, "HL-TEST-0003", closedAt, null, null, null,
                new SyncService.SessionClosePayload(null, openUuid, thousands(6), null, null, "Coupure Sénélec", null, null));

        var r = push(night, open, sold, close);
        assertThat(r.results()).extracting(SyncService.OperationResult::outcome)
                .containsExactly(Outcome.APPLIED, Outcome.APPLIED, Outcome.APPLIED);
        UUID sessionId = r.results().get(0).resultId();
        assertThat(r.results().get(0).number()).startsWith("SH");
        assertThat(r.results().get(2).resultId()).isEqualTo(sessionId);
        var row = as(null, () -> jdbc.queryForMap("select status, opened_at, closed_at, offline_number, opening_float,"
                + " expected_cash, counted_cash, cash_difference, difference_reason, team from cash_sessions where id = ?", sessionId));
        assertThat(row.get("status")).isEqualTo("CLOSED");
        assertThat(((java.sql.Timestamp) row.get("opened_at")).toInstant()).isEqualTo(openedAt);
        assertThat(((java.sql.Timestamp) row.get("closed_at")).toInstant()).isEqualTo(closedAt);
        assertThat(row.get("offline_number")).isEqualTo("HL-TEST-0001");
        assertThat(row.get("team")).isEqualTo("SOIR");
        assertThat(((Number) row.get("opening_float")).longValue()).isEqualTo(2000L);
        assertThat(((Number) row.get("expected_cash")).longValue()).isEqualTo(6500L);
        assertThat(((Number) row.get("cash_difference")).longValue()).isEqualTo(-500L);
        assertThat(row.get("difference_reason")).isEqualTo(CashSessionService.OFFLINE_GAP_REASON);
        UUID saleSession = as(null, () -> jdbc.queryForObject("select session_id from sales where id = ?", UUID.class,
                r.results().get(1).resultId()));
        assertThat(saleSession).as("la vente de la coupure est dans la caisse ouverte pendant la coupure").isEqualTo(sessionId);
        // la vente garde son heure réelle, comme ses paiements, sa sortie de stock et sa ligne d'ordonnancier éventuelle
        UUID saleId = r.results().get(1).resultId();
        Instant completedAt = as(null, () -> jdbc.queryForObject("select completed_at from sales where id = ?",
                java.sql.Timestamp.class, saleId)).toInstant();
        assertThat(completedAt).isEqualTo(soldAt);
        assertThat(as(null, () -> jdbc.queryForList("select created_at from sale_payments where sale_id = ?",
                java.sql.Timestamp.class, saleId))).isNotEmpty().allMatch(t -> t.toInstant().equals(soldAt));
        assertThat(as(null, () -> jdbc.queryForList("select m.created_at from stock_movements m join sales s"
                + " on m.reference_type = 'SALE' and m.reference_id = s.number where s.id = ?", java.sql.Timestamp.class, saleId)))
                .isNotEmpty().allMatch(t -> t.toInstant().equals(soldAt));
        assertThatThrownBy(() -> as(night, () -> sessions.current(night))).isInstanceOf(ApiException.class);

        // Le poste renvoie son journal (réponse perdue) : rien n'est rejoué
        assertThat(push(night, open, sold, close).results()).extracting(SyncService.OperationResult::outcome)
                .containsExactly(Outcome.DUPLICATE, Outcome.DUPLICATE, Outcome.DUPLICATE);

        // Ouverture refusée si une caisse est déjà ouverte sur le serveur ; la clôture qui en dépend attend le responsable
        as(owner, () -> sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), owner));
        UUID open2 = UUID.randomUUID();
        var again = push(cashier,
                new OperationRequest(open2, Type.CASH_SESSION_OPEN, "HL-TEST-0004", Instant.now(), null, null,
                        new SyncService.SessionOpenPayload("MATIN", List.of()), null),
                new OperationRequest(UUID.randomUUID(), Type.CASH_SESSION_CLOSE, "HL-TEST-0005", Instant.now(), null, null,
                        null, new SyncService.SessionClosePayload(null, open2, List.of(), null, null, null, null, null)));
        assertThat(again.results()).extracting(SyncService.OperationResult::outcome)
                .containsExactly(Outcome.CONFLICT, Outcome.CONFLICT);
        assertThat(again.results().get(0).errorCode()).isEqualTo(ErrorCode.CASH_SESSION_ALREADY_OPEN.name());
        assertThat(again.results().get(1).errorCode()).isEqualTo(ErrorCode.CASH_SESSION_STATE.name());
    }

    @Test
    void tooOldOperationsNeedAManagerWhoCanRetryOrDiscard() {
        UUID pid = product("OLD", 3);
        var old = saleOp(sale(UUID.randomUUID(), pid, 1), "OFF-POS1-0100", Instant.now().minus(Duration.ofHours(100)));
        var old2 = saleOp(sale(UUID.randomUUID(), pid, 1), "OFF-POS1-0101", Instant.now().minus(Duration.ofHours(90)));
        var r = push(cashier, old, old2);
        assertThat(r.results()).allMatch(x -> x.outcome() == Outcome.CONFLICT
                && ErrorCode.OFFLINE_TOO_OLD.name().equals(x.errorCode()));

        // La caissière ne peut pas lever le contrôle
        UUID id1 = r.results().get(0).operationId();
        assertThat(as(cashier, () -> sync.retry(id1, null, cashier)).outcome()).isEqualTo(Outcome.CONFLICT);
        // Le titulaire reprend : la vente est attribuée à la caissière (sa session)
        var byOwner = as(owner, () -> sync.retry(id1, null, owner));
        assertThat(byOwner.outcome()).isEqualTo(Outcome.APPLIED);
        String cashierOfSale = as(null, () -> jdbc.queryForObject("select cashier_name from sales where id = ?",
                String.class, byOwner.resultId()));
        assertThat(cashierOfSale).isEqualTo(cashier.name());
        // heure du poste antérieure à l'ouverture de la caisse : la vente est datée de l'ouverture
        Boolean atOpening = as(null, () -> jdbc.queryForObject("select s.completed_at = c.opened_at from sales s"
                + " join cash_sessions c on c.id = s.session_id where s.id = ?", Boolean.class, byOwner.resultId()));
        assertThat(atOpening).isTrue();

        // Abandon motivé de la seconde
        UUID id2 = r.results().get(1).operationId();
        var discarded = as(owner, () -> sync.discard(id2, new SyncService.DiscardRequest("Vente annulée par le client")));
        assertThat(discarded.status()).isEqualTo(SyncOperation.Status.DISCARDED);
        assertThat(discarded.resolvedBy()).isEqualTo(owner.name());
        assertThat(push(cashier, old2).results().get(0).outcome()).isEqualTo(Outcome.DISCARDED);
    }

    @Test
    void offlineAmountLimitOfTheProfileIsEnforced() {
        UUID pid = product("LIM", 3);
        UUID roleId = as(null, () -> jdbc.queryForObject("select id from roles where code = 'CAISSIER'", UUID.class));
        as(null, () -> jdbc.update("update roles set max_offline_amount = 5000 where id = ?", roleId));
        try {
            var big = saleOp(sale(UUID.randomUUID(), pid, 2), "OFF-POS1-0200", Instant.now());
            var small = saleOp(sale(UUID.randomUUID(), pid, 1), "OFF-POS1-0201", Instant.now());
            var r = push(cashier, big, small);
            assertThat(r.results()).extracting(SyncService.OperationResult::outcome)
                    .containsExactly(Outcome.CONFLICT, Outcome.APPLIED);
            assertThat(r.results().get(0).errorCode()).isEqualTo(ErrorCode.OFFLINE_LIMIT.name());
            var ref = as(cashier, () -> data.reference(cashier));
            assertThat(ref.limits().maxOfflineAmount()).isEqualTo(5000L);
        } finally {
            as(null, () -> jdbc.update("update roles set max_offline_amount = null where id = ?", roleId));
        }
    }

    @Test
    void inventoryCountsAreSynchronised() {
        UUID pid = product("INVSYNC", 2);
        var campaign = as(null, () -> inventory.create(new InventoryService.CampaignRequest("Sync inventaire",
                InventoryCampaign.Location.ALL, InventoryCampaign.Scope.PARTIAL, null, null)));
        as(null, () -> inventory.start(campaign.id()));
        try {
            var counts = new SyncService.CountsPayload(campaign.id(), List.of(
                    new InventoryService.CountRequest(UUID.randomUUID(), pid, null, null, 2, 0, null)));
            var op = new OperationRequest(UUID.randomUUID(), Type.INVENTORY_COUNTS, null, Instant.now(), null, counts,
                    null, null);
            var r = push(cashier, op);
            assertThat(r.results().get(0).outcome()).isEqualTo(Outcome.APPLIED);
            assertThat(r.results().get(0).number()).startsWith("1 comptage");
        } finally {
            as(null, () -> inventory.close(campaign.id()));
        }
    }

    @Test
    void postDataIsDeliveredByDelta() {
        UUID pid = product("DELTA", 4);
        var full = as(cashier, () -> data.catalog(null, 0, 500));
        assertThat(full.items()).isNotEmpty();
        Instant mark = Instant.now();
        var nothing = collect(mark);
        assertThat(nothing).doesNotContain(pid);
        // Une vente modifie le lot : l'article revient dans le delta, avec son stock
        push(cashier, saleOp(sale(UUID.randomUUID(), pid, 1), null, Instant.now()));
        var delta = as(cashier, () -> data.catalog(mark, 0, 500));
        var item = delta.items().stream().filter(i -> i.product().id().equals(pid)).findFirst().orElseThrow();
        assertThat(item.batches()).hasSize(1);
        assertThat(item.batches().get(0).sealedBoxes()).isEqualTo(3);

        var ref = as(cashier, () -> data.reference(cashier));
        assertThat(ref.openSession()).isNotNull();
        // caisse commune : un collègue reçoit la même caisse en cours ; rien quand la pharmacie n'en a pas d'ouverte
        SellerContext colleague = seller(account("sync.sans.session", "CAISSIER"));
        assertThat(as(colleague, () -> data.reference(colleague)).openSession()).as("caisse en cours partagée").isNotNull();
        as(null, () -> Tills.closeAll(jdbc));
        assertThat(as(colleague, () -> data.reference(colleague)).openSession()).as("aucune caisse ouverte").isNull();
        assertThat(ref.denominations()).isNotEmpty();
        assertThat(ref.limits().offlineMaxHours()).isEqualTo(72);
    }

    private List<UUID> collect(Instant since) {
        return as(cashier, () -> data.catalog(since, 0, 500)).items().stream().map(i -> i.product().id()).toList();
    }

    // ------------------------------------------------------------------ BL et avoirs faits pendant une coupure (V70)

    private int boxes(UUID productId) {
        return as(null, () -> jdbc.queryForObject("select coalesce(sum(sealed_boxes), 0) from batches where product_id = ?",
                Integer.class, productId));
    }

    private UUID supplierId() {
        return as(null, () -> jdbc.queryForObject("select id from suppliers where active order by code limit 1", UUID.class));
    }

    private static PurchasingDtos.DeliveryLineRequest blLine(UUID productId, int qty, LocalDate expiry) {
        return new PurchasingDtos.DeliveryLineRequest(productId, null, null, qty, 0, expiry == null ? null : "L-HL",
                expiry, 2500L, null, null, null, null);
    }

    @Test
    void deliveryEnteredOrLoadedDuringAnOutageIsReplayedWithItsStock() {
        UUID dated = product("BLHL1", 0);
        UUID undated = product("BLHL2", 0);
        UUID loaded = product("BLHL3", 0);
        UUID sup = supplierId();
        LocalDate exp = LocalDate.now().plusYears(2);
        Instant at = Instant.now().minus(Duration.ofHours(2)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        UUID entryUuid = UUID.randomUUID();
        String tag = entryUuid.toString().substring(0, 8);
        // saisi à la main : la ligne datée entre en stock, celle sans péremption attend sa complétion
        var entry = new OperationRequest(entryUuid, Type.PURCHASE_ENTRY, "HL-TEST-0101", at, null, null, null, null,
                new SyncService.PurchasePayload(SyncService.PurchaseMode.ENTRY, new PurchasingDtos.PurchaseEntryRequest(sup,
                        LocalDate.now(), "HL-FAC-" + tag, "Saisi pendant une coupure",
                        List.of(blLine(dated, 4, exp), blLine(undated, 2, null)), null, null, null), null, null),
                null, null, null, null);
        // chargé d'un fichier : péremption absente acceptée, comme au chargement en ligne
        var imported = new OperationRequest(UUID.randomUUID(), Type.PURCHASE_ENTRY, "HL-TEST-0102", at, null, null, null,
                null, new SyncService.PurchasePayload(SyncService.PurchaseMode.IMPORT, null, new PurchasingDtos.DeliveryRequest(
                        sup, null, "HL-IMP-" + tag, LocalDate.now(), "Import bl.csv", List.of(blLine(loaded, 3, null))), null),
                null, null, null, null);
        var r = push(owner, entry, imported);
        assertThat(r.results()).extracting(SyncService.OperationResult::outcome).containsExactly(Outcome.APPLIED, Outcome.APPLIED);
        assertThat(boxes(dated)).isEqualTo(4);
        assertThat(boxes(undated)).isZero();
        assertThat(boxes(loaded)).isEqualTo(3);
        Instant moved = as(null, () -> jdbc.queryForObject("select max(created_at) from stock_movements where reference_type"
                + " = 'DELIVERY' and reference_id = ?", Instant.class, r.results().get(0).number()));
        assertThat(moved).isEqualTo(at);
        // renvoi du journal : aucun doublon de stock
        var again = push(owner, entry);
        assertThat(again.results().get(0).outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(boxes(dated)).isEqualTo(4);
        // le caissier sans le droit « Achats » ne fait pas entrer de BL
        var refused = push(cashier, new OperationRequest(UUID.randomUUID(), Type.PURCHASE_ENTRY, "HL-TEST-0103", at, null,
                null, null, null, new SyncService.PurchasePayload(SyncService.PurchaseMode.ENTRY,
                new PurchasingDtos.PurchaseEntryRequest(sup, LocalDate.now(), null, null, List.of(blLine(dated, 1, exp)), null,
                        null, null), null, null), null, null, null, null));
        assertThat(refused.results().get(0).outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(boxes(dated)).isEqualTo(4);
    }

    @Test
    void avoirsMadeDuringAnOutageAreReplayedAndServedBySaleOfTheOutage() {
        UUID due = product("AVHL1", 0);
        String phone = "+221 77" + String.format("%07d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 10_000_000L));
        Instant at = Instant.now().minus(Duration.ofHours(1)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        UUID create = UUID.randomUUID();
        var avoir = new OperationRequest(create, Type.AVOIR_CREATE, "HL-TEST-0201", at, null, null, null, null, null,
                new CustomerOrderService.AvoirRequest(null, "Client Coupure", phone,
                        List.of(new CustomerOrderService.LineRequest(due, 2)), 4500L, PaymentMethod.CASH,
                        null, null, null, null), null, null, null);
        // reste payé pendant la même coupure, sur l'avoir créé hors ligne
        var pay = new OperationRequest(UUID.randomUUID(), Type.AVOIR_ACTION, "HL-TEST-0202", at, null, null, null, null, null,
                null, null, new SyncService.AvoirActionPayload(null, create, SyncService.AvoirAction.DEPOSIT,
                new CustomerOrderService.DepositRequest(4500L, PaymentMethod.CASH, null), null, null, null), null);
        var r = push(cashier, avoir, pay);
        assertThat(r.results()).extracting(SyncService.OperationResult::outcome).containsExactly(Outcome.APPLIED, Outcome.APPLIED);
        assertThat(r.results().get(0).number()).startsWith("BAV-");
        UUID orderId = r.results().get(0).resultId();
        assertThat(as(null, () -> jdbc.queryForObject("select deposit from customer_orders where id = ?", Long.class, orderId)))
                .isEqualTo(9000L);
        assertThat(as(null, () -> jdbc.queryForObject("select created_at from customer_orders where id = ?", Instant.class,
                orderId))).isEqualTo(at);
        UUID customerId = as(null, () -> jdbc.queryForObject("select customer_id from customer_orders where id = ?", UUID.class,
                orderId));
        assertThat(as(null, () -> jdbc.queryForObject("select count(*) from account_movements where account_id = ?"
                + " and created_at = ?", Long.class, customerId, java.sql.Timestamp.from(at)))).isEqualTo(2L);

        // le produit arrive, puis il est remis par une vente de la coupure payée avec l'avoir
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(due, "L-AVHL", LocalDate.now().plusYears(1), 2, 0, null,
                null, MovementType.RECEIPT, null, null)));
        UUID saleUuid = UUID.randomUUID();
        var served = new SaleDtos.SaleRequest(saleUuid, SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(due, null, SaleMode.BOX, 2, null, null, null)), null, null,
                customerId, null, null, null, null, null,
                List.of(new SaleDtos.PaymentRequest(PaymentMethod.CREDIT, 9000L, null)), null, null, null, null, null, null);
        var sold = push(cashier, new OperationRequest(saleUuid, Type.SALE, "HL-TEST-0203", Instant.now(), served, null, null,
                null, null, null, null, null, new SyncService.CustomerOrderLink(null, create)));
        assertThat(sold.results().get(0).outcome()).isEqualTo(Outcome.APPLIED);
        assertThat(sold.results().get(0).message()).isNull();
        assertThat(as(null, () -> jdbc.queryForObject("select status from customer_orders where id = ?", String.class, orderId)))
                .isEqualTo("COLLECTED");

        // avoir en argent ; action sur un avoir dont la création n'est pas arrivée : à reprendre
        var money = push(cashier, new OperationRequest(UUID.randomUUID(), Type.AVOIR_MONEY, "HL-TEST-0204", at, null, null,
                null, null, null, null, new CustomerOrderService.MoneyAvoirRequest(customerId, null, null,
                1000L, true, PaymentMethod.CASH, null, "Monnaie non rendue"), null, null));
        assertThat(money.results().get(0).outcome()).isEqualTo(Outcome.APPLIED);
        assertThat(money.results().get(0).resultId()).isEqualTo(customerId);
        var orphan = push(cashier, new OperationRequest(UUID.randomUUID(), Type.AVOIR_ACTION, "HL-TEST-0205", at, null, null,
                null, null, null, null, null, new SyncService.AvoirActionPayload(null, UUID.randomUUID(),
                SyncService.AvoirAction.CONTACT, null, new CustomerOrderService.ContactRequest("CALL", null), null, null), null));
        assertThat(orphan.results().get(0).outcome()).isEqualTo(Outcome.CONFLICT);
    }
}
