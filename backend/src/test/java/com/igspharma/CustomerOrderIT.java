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
import com.igspharma.pos.AccountService;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.CustomerOrderService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CustomerOrder;
import com.igspharma.pos.domain.PosEnums.AccountType;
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

/** Commandes clients : acompte en avoir, disponibilité, retrait payé par l'avoir, annulation avec avoir rendu. */
class CustomerOrderIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired AccountService accounts;
    @Autowired CustomerOrderService orders;
    @Autowired PlatformTransactionManager txManager;

    private Tenant demo;
    private SellerContext cashier;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        String username = "cc.caisse";
        as(null, () -> new TransactionTemplate(txManager).execute(s -> users.findByUsernameIgnoreCase(username).orElseGet(() -> {
            User u = new User();
            u.setUsername(username);
            u.setFirstName("Caisse");
            u.setLastName("Commandes");
            u.setTeam("MATIN");
            u.setPasswordHash("{noop}inutilisé");
            u.setMustChangePassword(false);
            u.setRoles(new HashSet<>(Set.of(roles.findByCode("CAISSIER").orElseThrow())));
            return users.save(u);
        })));
        cashier = as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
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

    private UUID product(String code, int boxes) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("COMMANDE " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 2000L, 3000L, false, 1, null, null, 0, 0, true,
                null, List.of(), null)).id());
        if (boxes > 0) {
            as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + code, LocalDate.now().plusYears(1), boxes, 0,
                    null, null, MovementType.RECEIPT, null, null)));
        }
        return id;
    }

    private UUID customer(String name) {
        return as(null, () -> accounts.saveCustomer(null, new AccountService.CustomerRequest(name, null, "+221 77 111 22 33",
                null, null, null, null, 0L, true, null), true).id());
    }

    private long avoir(UUID customerId) {
        return Math.max(0, -as(null, () -> accounts.balance(AccountType.CUSTOMER, customerId)));
    }

    @Test
    void depositBecomesAvoirAndPaysTheCollection() {
        String k = String.valueOf(System.nanoTime() % 1_000_000);
        UUID pid = product("CC-" + k, 0);
        UUID cid = customer("Patient Commande " + k);

        var o = as(cashier, () -> orders.create(new CustomerOrderService.OrderRequest(cid,
                List.of(new CustomerOrderService.LineRequest(pid, 2)), "Urgent", 2000L, PaymentMethod.CASH), cashier));
        assertThat(o.number()).startsWith("CC-");
        assertThat(o.total()).isEqualTo(6000);
        assertThat(o.deposit()).isEqualTo(2000);
        assertThat(o.status()).isEqualTo(CustomerOrder.Status.PENDING);
        assertThat(avoir(cid)).isEqualTo(2000);

        // la livraison arrive : la commande passe « disponible »
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(pid, "L2-" + k, LocalDate.now().plusYears(1), 5, 0,
                null, null, MovementType.RECEIPT, null, null)));
        assertThat(as(cashier, () -> orders.get(o.id())).status()).isEqualTo(CustomerOrder.Status.AVAILABLE);
        assertThat(as(cashier, () -> orders.notified(o.id())).status()).isEqualTo(CustomerOrder.Status.NOTIFIED);

        // retrait par un caissier : l'avoir paie une partie, sans validation d'un responsable
        var sale = as(cashier, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 2, null, null, null)), null, null, cid, null,
                null, null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CREDIT, 2000, null),
                new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4000, null)), null, null, null, null, null, null), cashier));
        var done = as(cashier, () -> orders.collect(o.id(), sale.id()));
        assertThat(done.status()).isEqualTo(CustomerOrder.Status.COLLECTED);
        assertThat(avoir(cid)).isZero();

        // payer par l'avoir au-delà de ce qu'il reste : c'est un crédit ; depuis V39, le profil Caissier a le droit
        // « Crédit clients » (sans plafond de profil) et vend à crédit sans validation
        as(cashier, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE,
                null, List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 1, null, null, null)), null, null, cid, null,
                null, null, null, null, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CREDIT, 3000, null)), null, null,
                null, null, null, null), cashier));
        assertThat(as(null, () -> accounts.balance(AccountType.CUSTOMER, cid))).isEqualTo(3000);
        assertThatThrownBy(() -> as(cashier, () -> orders.notified(o.id()))).isInstanceOf(ApiException.class);
    }

    @Test
    void cancelledOrderGivesTheDepositBackInCash() {
        String k = String.valueOf(System.nanoTime() % 1_000_000);
        UUID pid = product("CX-" + k, 0);
        UUID cid = customer("Patient Annulation " + k);
        var o = as(cashier, () -> orders.create(new CustomerOrderService.OrderRequest(cid,
                List.of(new CustomerOrderService.LineRequest(pid, 1)), null, 1500L, PaymentMethod.CASH), cashier));
        assertThat(avoir(cid)).isEqualTo(1500);

        var cancelled = as(cashier, () -> orders.cancel(o.id(), new CustomerOrderService.CancelRequest("Trouvé ailleurs", true), cashier));
        assertThat(cancelled.status()).isEqualTo(CustomerOrder.Status.CANCELLED);
        assertThat(avoir(cid)).isZero();
        assertThat(as(cashier, () -> orders.list(true))).extracting(CustomerOrderService.OrderResponse::id).doesNotContain(o.id());

        // un avoir ne se rend pas au-delà de ce qui est disponible
        assertThatThrownBy(() -> as(cashier, () -> orders.refund(cid, new CustomerOrderService.RefundRequest(100, null), cashier)))
                .isInstanceOf(ApiException.class).hasMessageContaining("Avoir disponible");
    }
}
