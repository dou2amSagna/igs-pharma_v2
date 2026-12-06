package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.CounterService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.Counter;
import com.igspharma.pos.domain.DispensingTicket;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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

/** Comptoirs (panier en attente, transfert, libération à l'encaissement) et file de dispensation. */
class CounterDispensingIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired CounterService counters;
    @Autowired PlatformTransactionManager txManager;

    private Tenant demo;
    private SellerContext seller;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        String username = "comptoir.titulaire";
        as(null, () -> new TransactionTemplate(txManager).execute(s -> users.findByUsernameIgnoreCase(username).orElseGet(() -> {
            User u = new User();
            u.setUsername(username);
            u.setFirstName("Comptoir");
            u.setLastName("Titulaire");
            u.setTeam("MATIN");
            u.setPasswordHash("{noop}inutilisé");
            u.setMustChangePassword(false);
            u.setRoles(new HashSet<>(Set.of(roles.findByCode("TITULAIRE").orElseThrow())));
            return users.save(u);
        })));
        seller = as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
        as(seller, () -> {
            try {
                return sessions.current(seller);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), seller);
            }
        });
    }

    private <T> T as(SellerContext s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                s == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                s == null ? null : s.userId(), s == null ? "test" : s.name()), action);
    }

    private SaleDtos.SaleRequest cart(UUID pid, UUID heldId, List<SaleDtos.PaymentRequest> payments) {
        return new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, "COMPTOIR",
                List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 1, null, null, null)), null, null, null, null,
                null, null, null, null, payments, null, null, heldId, null, null, null);
    }

    @Test
    void basketWaitsOnACounterThenIsCashedAndTheCounterIsFreed() {
        String k = String.valueOf(System.nanoTime() % 1_000_000);
        UUID pid = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("COMPTOIR " + k, "CPT-" + k, null, null, null,
                null, null, null, null, null, null, null, false, null, 1000L, 2000L, false, 1, null, null, 0, 0, true,
                null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(pid, "L-CPT-" + k, LocalDate.now().plusYears(1), 5, 0,
                null, null, MovementType.RECEIPT, null, null)));
        var c1 = as(seller, () -> counters.save(null, new CounterService.CounterRequest("C1-" + k, "Salle", 1, null, null)));
        var c2 = as(seller, () -> counters.save(null, new CounterService.CounterRequest("C2-" + k, "Salle", 1, null, null)));
        assertThatThrownBy(() -> as(seller, () -> counters.save(null, new CounterService.CounterRequest("c1-" + k, null, null, null, null))))
                .isInstanceOf(ApiException.class).hasMessageContaining("existe déjà");

        // le pharmacien prépare le panier sur le comptoir 1 et envoie le ticket de préparation
        var held = as(seller, () -> sales.hold(cart(pid, null, null), seller));
        var onC1 = as(seller, () -> counters.assign(c1.id(), held.id()));
        assertThat(onC1.status()).isEqualTo(Counter.Status.OCCUPIED);
        assertThat(onC1.openSale().number()).isEqualTo(held.number());
        var ticket = as(seller, () -> counters.createTicket(new CounterService.TicketRequest(held.id(), null, null, "Urgent")));
        assertThat(ticket.number()).startsWith("DSP-");
        assertThat(ticket.counterNumber()).isEqualTo("C1-" + k);
        assertThat(ticket.lines()).hasSize(1);
        assertThat(as(seller, () -> counters.tickets(true))).extracting(CounterService.TicketResponse::id).contains(ticket.id());

        // transfert vers le comptoir 2 : le ticket suit, le comptoir 1 est libéré
        as(seller, () -> counters.assign(c2.id(), held.id()));
        var board = as(seller, () -> counters.board());
        assertThat(board.stream().filter(x -> x.id().equals(c1.id())).findFirst().orElseThrow().status()).isEqualTo(Counter.Status.AVAILABLE);
        assertThat(as(seller, () -> counters.tickets(true)).stream().filter(t -> t.id().equals(ticket.id())).findFirst()
                .orElseThrow().counterNumber()).isEqualTo("C2-" + k);
        assertThatThrownBy(() -> as(seller, () -> counters.setStatus(c2.id(), Counter.Status.AVAILABLE)))
                .isInstanceOf(ApiException.class);

        // préparation puis service
        as(seller, () -> counters.setTicketStatus(ticket.id(), DispensingTicket.Status.READY));
        as(seller, () -> counters.setTicketStatus(ticket.id(), DispensingTicket.Status.SERVED));
        assertThat(as(seller, () -> counters.tickets(true))).extracting(CounterService.TicketResponse::id).doesNotContain(ticket.id());

        // le caissier encaisse le panier : le comptoir 2 redevient libre
        as(seller, () -> sales.complete(cart(pid, held.id(), List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 2000, null))), seller));
        var after = as(seller, () -> counters.board()).stream().filter(x -> x.id().equals(c2.id())).findFirst().orElseThrow();
        assertThat(after.status()).isEqualTo(Counter.Status.AVAILABLE);
        assertThat(after.openSale()).isNull();
        as(seller, () -> counters.save(c1.id(), new CounterService.CounterRequest(c1.number(), null, null, null, false)));
        as(seller, () -> counters.save(c2.id(), new CounterService.CounterRequest(c2.number(), null, null, null, false)));
    }
}
