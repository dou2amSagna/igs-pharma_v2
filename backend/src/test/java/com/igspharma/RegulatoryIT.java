package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.duty.DutyService;
import com.igspharma.duty.domain.PharmacyDuty;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.regulatory.RxRegisterService;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Ordonnancier (inscription à la vente, stupéfiants, annulation, registre non modifiable) et gardes. */
class RegulatoryIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired CashSessionService sessions;
    @Autowired RxRegisterService rxRegister;
    @Autowired DutyService duties;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;
    private SellerContext owner;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        String username = "ordo.titulaire";
        as(null, () -> new TransactionTemplate(txManager).execute(s -> users.findByUsernameIgnoreCase(username).orElseGet(() -> {
            User u = new User();
            u.setUsername(username);
            u.setFirstName("Ordo");
            u.setLastName("Titulaire");
            u.setTeam("MATIN");
            u.setPasswordHash("{noop}inutilisé");
            u.setMustChangePassword(false);
            u.setRoles(new HashSet<>(Set.of(roles.findByCode("TITULAIRE").orElseThrow())));
            return users.save(u);
        })));
        owner = as(null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
        as(owner, () -> {
            try {
                return sessions.current(owner);
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, List.of()), owner);
            }
        });
    }

    private <T> T as(SellerContext s, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                s == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                s == null ? null : s.userId(), s == null ? "test" : s.name()), action);
    }

    private UUID product(String code, DrugSchedule schedule) {
        UUID id = as(null, () -> catalog.create(new CatalogDtos.ProductRequest("ORDO " + code, code, null, null, null,
                null, null, null, null, schedule, null, null, false, null, 1000L, 2000L, false, 1, null, null, 0, 0, true,
                null, List.of(), null)).id());
        as(null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L-" + code, LocalDate.now().plusYears(1), 10, 0,
                null, null, MovementType.RECEIPT, null, null)));
        return id;
    }

    private SaleDtos.SaleResponse sell(UUID pid, SaleDtos.PrescriptionRequest rx) {
        return as(owner, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(pid, null, SaleMode.BOX, 2, null, null, null)), null, null, null, null,
                null, null, null, rx, List.of(new SaleDtos.PaymentRequest(PaymentMethod.CASH, 4000, null)), null, null,
                null, null, null, null), owner));
    }

    @Test
    void listedMedicinesAreRecordedWithTheDispensation() {
        UUID listI = product("ORD-A-" + System.nanoTime() % 100000, DrugSchedule.A);
        UUID other = product("ORD-N-" + System.nanoTime() % 100000, DrugSchedule.NONE);
        var rx = new SaleDtos.PrescriptionRequest(true, "RX-778", "Dr Ndiaye", "Moussa Fall", "Médina", null,
                "Généraliste", LocalDate.now());

        var sale = sell(listI, rx);
        sell(other, null);

        var page = as(owner, () -> rxRegister.search(LocalDate.now(ZoneId.of("Africa/Dakar")), null, null, sale.number(), 0, 50));
        assertThat(page.content()).hasSize(1);
        var e = page.content().get(0);
        assertThat(e.registerNumber()).startsWith("ORD-");
        assertThat(e.patientName()).isEqualTo("Moussa Fall");
        assertThat(e.prescriberName()).isEqualTo("Dr Ndiaye");
        assertThat(e.rxReference()).isEqualTo("RX-778");
        assertThat(e.drugSchedule()).isEqualTo("A");
        assertThat(e.quantity()).isEqualTo(2);
        assertThat(e.lotNumbers()).startsWith("L-ORD-A-");

        // annulation : l'inscription reste, marquée
        as(owner, () -> sales.voidSale(sale.id(), new SaleDtos.VoidRequest("Erreur de saisie", null), owner));
        var after = as(owner, () -> rxRegister.search(null, null, null, sale.number(), 0, 50)).content().get(0);
        assertThat(after.voided()).isTrue();
        assertThat(after.voidReason()).isEqualTo("Erreur de saisie");

        // registre réglementaire : ni modification ni suppression, même en SQL direct
        assertThatThrownBy(() -> as(null, () -> jdbc.update("update rx_register_entries set patient_name = 'X' where id = ?", e.id())))
                .hasMessageContaining("ne se modifie pas");
        assertThatThrownBy(() -> as(null, () -> jdbc.update("delete from rx_register_entries where id = ?", e.id())))
                .hasMessageContaining("ne se supprime pas");
    }

    @Test
    void narcoticsRequirePatientAndPrescriber() {
        UUID narcotic = product("ORD-B-" + System.nanoTime() % 100000, DrugSchedule.B);
        assertThatThrownBy(() -> sell(narcotic, new SaleDtos.PrescriptionRequest(true, "RX-1", null)))
                .isInstanceOf(ApiException.class)
                .extracting(x -> ((ApiException) x).code()).isEqualTo(ErrorCode.RX_REGISTER_INCOMPLETE);

        var doctor = as(owner, () -> rxRegister.savePrescriber(null,
                new RxRegisterService.PrescriberRequest("Dr Sarr", "Psychiatre", "ORD-123", null, "CHU Fann", true), "test"));
        var sale = sell(narcotic, new SaleDtos.PrescriptionRequest(true, "RX-2", null, "Awa Ba", null, doctor.id(), null,
                LocalDate.now()));
        var e = as(owner, () -> rxRegister.search(null, null, "B", sale.number(), 0, 10)).content().get(0);
        assertThat(e.prescriberName()).isEqualTo("Dr Sarr");
        assertThat(e.prescriberSpecialty()).isEqualTo("Psychiatre");
        assertThat(as(owner, () -> rxRegister.listPrescribers())).extracting(RxRegisterService.PrescriberResponse::name)
                .contains("Dr Sarr");
    }

    @Test
    void dutiesDoNotOverlapAndAreAnnounced() {
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Dakar"));
        LocalDate start = today.plusDays(1 + (System.nanoTime() % 300));
        var night = as(owner, () -> duties.save(null, new DutyService.DutyRequest(PharmacyDuty.Kind.NIGHT, start, start.plusDays(6),
                null, null, List.of("Awa Diop", "Fatou Sow"), "+221 77 000 00 00", "Garde de la semaine")));
        assertThat(night.startTime()).hasToString("20:00");
        assertThat(night.team()).containsExactly("Awa Diop", "Fatou Sow");

        assertThatThrownBy(() -> as(owner, () -> duties.save(null, new DutyService.DutyRequest(PharmacyDuty.Kind.NIGHT,
                start.plusDays(2), null, null, null, null, null, null))))
                .isInstanceOf(ApiException.class).hasMessageContaining("déjà enregistrée");
        // un autre type le même jour est accepté
        var day = as(owner, () -> duties.save(null, new DutyService.DutyRequest(PharmacyDuty.Kind.DAY, start, null, null,
                null, null, null, null)));

        as(owner, () -> duties.setAlertDays(30));
        assertThat(as(owner, () -> duties.list(start, start))).extracting(DutyService.DutyResponse::id)
                .contains(night.id(), day.id());
        if (!start.isAfter(today.plusDays(30))) {
            assertThat(as(owner, () -> duties.upcoming()).soon()).extracting(DutyService.DutyResponse::id).contains(night.id());
        }
        assertThat(as(owner, () -> duties.markShared(night.id(), "whatsapp")).sharedAt()).isNotNull();
        as(owner, () -> { duties.delete(day.id()); duties.delete(night.id()); return null; });
        as(owner, () -> duties.setAlertDays(2));
    }
}
