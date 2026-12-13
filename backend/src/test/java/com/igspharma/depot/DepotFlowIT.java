package com.igspharma.depot;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.depot.DepotService.LineRequest;
import com.igspharma.depot.DepotService.TransferRequest;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Dépôts : envoi de stock, réception, vente FEFO, annulation, retour à l'officine, caisse et droits du gérant. */
class DepotFlowIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired DepotService depots;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PlatformTransactionManager txManager;

    private Tenant demo;
    private UUID gerantId;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        gerantId = asSystem(() -> new TransactionTemplate(txManager).execute(s -> users.findByUsernameIgnoreCase("depot.gerant.it")
                .orElseGet(() -> {
                    User u = new User();
                    u.setUsername("depot.gerant.it");
                    u.setFirstName("Gérant");
                    u.setLastName("Dépôt");
                    u.setTeam("MATIN");
                    u.setPasswordHash("{noop}inutilisé");
                    u.setMustChangePassword(false);
                    u.setRoles(new HashSet<>(Set.of(roles.findByCode("GERANT_DEPOT").orElseThrow())));
                    return users.save(u);
                }).getId()));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    private <T> T asSystem(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                TenantContext.ActorType.SYSTEM, null, "test"), action);
    }

    private <T> T as(UUID userId, String name, String perm, Supplier<T> action) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(name, null,
                List.of(new SimpleGrantedAuthority("PERM_" + perm))));
        try {
            return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                    TenantContext.ActorType.USER, userId, name), action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private <T> T owner(Supplier<T> action) {
        return as(null, "Titulaire", "depot:manage", action);
    }

    private <T> T gerant(Supplier<T> action) {
        return as(gerantId, "Gérant Dépôt", "depot:operate", action);
    }

    private UUID newProduct(String code) {
        return asSystem(() -> catalog.create(new CatalogDtos.ProductRequest("Dépôt " + code, code, "Molécule", "10 mg",
                "Comprimé", "B/30", null, null, null, null, null, false, false, null, 3000L, 4500L, true, 3,
                "plaquette", 1600L, 2, 10, true, null, List.of(), null)).id());
    }

    private int officineBoxes(UUID pid) {
        return asSystem(() -> stock.productStock(pid)).totalUnits() / 3;
    }

    private DepotService.Depot newDepot(String name) {
        return owner(() -> depots.create(new DepotService.DepotRequest(name, "Marché central", "770000000", "Gérant",
                null, true, List.of(gerantId))));
    }

    @Test
    void depotLifecycleFromTransferToSaleReturnAndCash() {
        UUID pid = newProduct("IT-DEP-1");
        LocalDate soon = LocalDate.now().plusMonths(3);
        asSystem(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "SOON", soon, 3, 0, null, null,
                MovementType.OPENING, null, null)));
        asSystem(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "LATE", LocalDate.now().plusYears(2), 5, 0, null,
                null, MovementType.OPENING, null, null)));
        var depot = newDepot("Dépôt IT marché");
        assertThat(depot.code()).startsWith("D");
        assertThat(depot.managers()).extracting(DepotService.Manager::userId).containsExactly(gerantId);
        assertThat(gerant(depots::me).depotId()).isEqualTo(depot.id());

        // le gérant demande 4 boîtes, le titulaire sert la demande : le stock quitte l'officine (FEFO)
        var dem = gerant(() -> depots.request(depot.id(), new TransferRequest(List.of(new LineRequest(pid, 4)), "urgent", null)));
        assertThat(dem.number()).startsWith("DM-").contains(depot.code());
        assertThat(dem.status()).isEqualTo("REQUESTED");
        var sent = owner(() -> depots.send(depot.id(), new TransferRequest(List.of(new LineRequest(pid, 4)), null, dem.id())));
        assertThat(sent.number()).startsWith("TR-");
        assertThat(sent.lines().getFirst().lots()).extracting(DepotService.Lot::lot).containsExactly("SOON", "LATE");
        assertThat(officineBoxes(pid)).isEqualTo(4);
        assertThat(owner(() -> depots.transfer(dem.id())).status()).isEqualTo("SERVED");
        // titulaire : liste de tous les dépôts (sans filtre) ; gérant : la sienne
        assertThat(owner(() -> depots.transfers(null, 50))).extracting(DepotService.Transfer::id).contains(sent.id(), dem.id());
        assertThat(gerant(() -> depots.transfers(null, 50))).allMatch(t -> t.depotId().equals(depot.id()));
        assertThat(owner(() -> depots.remittances(null))).isNotNull();

        // réception par le gérant : le stock du dépôt garde les lots et leurs dates
        var recv = gerant(() -> depots.receive(sent.id(), null));
        assertThat(recv.status()).isEqualTo("RECEIVED");
        var rows = gerant(() -> depots.stock(depot.id()));
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().quantity()).isEqualTo(4);
        assertThat(rows.getFirst().nextExpiry()).isEqualTo(soon);

        // pas de vente sans caisse ouverte
        var cart = new DepotService.SaleRequest(List.of(new LineRequest(pid, 2)), null, "CASH", 10_000L);
        assertThatThrownBy(() -> gerant(() -> depots.sell(depot.id(), cart))).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.CASH_SESSION_REQUIRED);
        gerant(() -> depots.open(depot.id(), new DepotService.OpenRequest(10_000)));
        var sale = gerant(() -> depots.sell(depot.id(), cart));
        assertThat(sale.total()).isEqualTo(9_000);
        assertThat(sale.costTotal()).isEqualTo(6_000);
        assertThat(sale.lines().getFirst().lots()).extracting(DepotService.Lot::lot).containsExactly("SOON");
        assertThat(gerant(() -> depots.stock(depot.id())).getFirst().quantity()).isEqualTo(2);

        // annulation : motif obligatoire, les boîtes reviennent sur leur lot
        assertThatThrownBy(() -> gerant(() -> depots.voidSale(sale.id(), new DepotService.ReasonRequest(""))))
                .isInstanceOf(ApiException.class);
        assertThat(gerant(() -> depots.voidSale(sale.id(), new DepotService.ReasonRequest("erreur de produit"))).status())
                .isEqualTo("VOID");
        assertThat(gerant(() -> depots.stock(depot.id())).getFirst().quantity()).isEqualTo(4);

        gerant(() -> depots.sell(depot.id(), new DepotService.SaleRequest(List.of(new LineRequest(pid, 1)), null, "WAVE", null)));
        gerant(() -> depots.expense(depot.id(), new DepotService.ExpenseRequest("Sachets", 1_000)));
        assertThatThrownBy(() -> gerant(() -> depots.sell(depot.id(), new DepotService.SaleRequest(
                List.of(new LineRequest(pid, 1)), null, "CREDIT", null)))).isInstanceOf(ApiException.class);

        // retour d'une boîte : elle quitte le dépôt, seul le titulaire la réceptionne à l'officine
        var ret = gerant(() -> depots.giveBack(depot.id(), new TransferRequest(List.of(new LineRequest(pid, 1)), "trop", null)));
        assertThat(gerant(() -> depots.stock(depot.id())).getFirst().quantity()).isEqualTo(2);
        assertThatThrownBy(() -> gerant(() -> depots.receive(ret.id(), null))).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.FORBIDDEN);
        owner(() -> depots.receive(ret.id(), null));
        assertThat(officineBoxes(pid)).isEqualTo(5);

        // caisse : fond 10 000 + espèces 0 (vente annulée) - dépense 1 000 = 9 000 attendus, 8 500 comptés
        var closed = gerant(() -> depots.close(depot.id(), new DepotService.CloseRequest(8_500)));
        assertThat(closed.expectedCash()).isEqualTo(9_000);
        assertThat(closed.countedCash()).isEqualTo(8_500);
        assertThat(closed.totals().wave()).isEqualTo(4_500);

        var stats = owner(() -> depots.overview(depot.id(), LocalDate.now().minusDays(1)));
        assertThat(stats.revenue()).isEqualTo(4_500);
        assertThat(stats.salesCount()).isEqualTo(1);
        assertThat(stats.cashGaps()).isEqualTo(-500);
        assertThat(stats.stockValue()).isEqualTo(2 * 4_500);
        assertThat(stats.session()).isNull();

        // versement déclaré par le gérant, confirmé par le titulaire
        var rem = gerant(() -> depots.remit(depot.id(), new DepotService.RemittanceRequest(8_500, "Wave", "TX-1")));
        assertThat(rem.confirmedAt()).isNull();
        assertThat(owner(depots::pending).remittances()).isGreaterThanOrEqualTo(1);
        assertThat(owner(() -> depots.confirm(rem.id())).confirmedAt()).isNotNull();
        assertThat(gerant(() -> depots.journal(depot.id()))).isNotEmpty();
    }

    @Test
    void gerantOnlySeesHisDepotAndUnreceivedSendCanBeCancelled() {
        UUID pid = newProduct("IT-DEP-2");
        asSystem(() -> stock.receive(new StockDtos.ReceiptRequest(pid, "L1", LocalDate.now().plusYears(1), 4, 0, null,
                null, MovementType.OPENING, null, null)));
        var mine = newDepot("Dépôt IT gare");
        var other = owner(() -> depots.create(new DepotService.DepotRequest("Dépôt IT autre", null, null, null, null,
                true, List.of())));

        assertThat(gerant(depots::list)).extracting(c -> c.depot().id()).containsExactly(mine.id());
        assertThatThrownBy(() -> gerant(() -> depots.stock(other.id()))).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.FORBIDDEN);
        // le gérant n'envoie pas de stock de l'officine
        assertThatThrownBy(() -> gerant(() -> depots.send(mine.id(), new TransferRequest(List.of(new LineRequest(pid, 1)),
                null, null)))).isInstanceOf(ApiException.class);
        // pas plus que le stock de l'officine
        assertThatThrownBy(() -> owner(() -> depots.send(mine.id(), new TransferRequest(List.of(new LineRequest(pid, 9)),
                null, null)))).isInstanceOf(ApiException.class);
        assertThat(officineBoxes(pid)).isEqualTo(4);

        var sent = owner(() -> depots.send(mine.id(), new TransferRequest(List.of(new LineRequest(pid, 3)), null, null)));
        assertThat(officineBoxes(pid)).isEqualTo(1);
        assertThat(gerant(depots::pending).sends()).isEqualTo(1);
        var cancelled = owner(() -> depots.cancel(sent.id(), new DepotService.ReasonRequest("mauvais dépôt")));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(officineBoxes(pid)).isEqualTo(4);
        assertThatThrownBy(() -> gerant(() -> depots.receive(sent.id(), null))).isInstanceOf(ApiException.class);

        // envoi reçu avec écart : 2 boîtes arrivées sur 3
        var sent2 = owner(() -> depots.send(mine.id(), new TransferRequest(List.of(new LineRequest(pid, 3)), null, null)));
        var got = gerant(() -> depots.receive(sent2.id(), new DepotService.ReceiveRequest(List.of(
                new DepotService.ReceiveLine(sent2.lines().getFirst().id(), 2)), "une boîte cassée")));
        assertThat(got.status()).isEqualTo("RECEIVED_GAP");
        assertThat(gerant(() -> depots.stock(mine.id())).getFirst().quantity()).isEqualTo(2);

        // dépôt désactivé : le gérant ne peut plus vendre
        owner(() -> depots.update(mine.id(), new DepotService.DepotRequest("Dépôt IT gare", null, null, null, null, false, null)));
        assertThatThrownBy(() -> gerant(() -> depots.open(mine.id(), new DepotService.OpenRequest(0))))
                .isInstanceOf(ApiException.class);
    }
}
