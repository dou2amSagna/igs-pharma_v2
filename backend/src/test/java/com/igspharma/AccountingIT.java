package com.igspharma;

import com.igspharma.accounting.AccountingEntries;
import com.igspharma.accounting.AccountingService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Comptabilité : écritures automatiques équilibrées pièce par pièce, écritures manuelles, verrouillage, états, TVA. */
class AccountingIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired AccountingService accounting;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false, TenantContext.ActorType.SYSTEM,
                null, "Compta test"), action);
    }

    @Test
    void everyGeneratedPieceIsBalanced() {
        List<AccountingEntries.Line> all = as(() -> accounting.lines(LocalDate.of(2020, 1, 1), LocalDate.of(2099, 12, 31), true));
        Map<String, Long> byPiece = all.stream().collect(Collectors.groupingBy(l -> l.journal() + "|" + l.piece() + "|" + l.date(),
                Collectors.summingLong(l -> l.debit() - l.credit())));
        assertThat(byPiece).allSatisfy((k, v) -> assertThat(v).as(k).isZero());
        assertThat(all).allSatisfy(l -> assertThat(l.account()).matches("[1-9]\\d{2,9}"));
        var st = as(() -> accounting.statements(LocalDate.of(2020, 1, 1), LocalDate.of(2099, 12, 31)));
        assertThat(st.balanced()).isTrue();
        var bal = as(() -> accounting.balance(LocalDate.of(2020, 1, 1), LocalDate.of(2099, 12, 31)));
        assertThat(bal.totals().get("movementDebit")).isEqualTo(bal.totals().get("movementCredit"));
    }

    @Test
    void manualEntriesLockAndVat() {
        LocalDate d = LocalDate.of(2031, 1, 15);
        var ok = new AccountingService.EntryRequest(d, "AN", "AN-2031", List.of(
                new AccountingService.EntryLine("5211", "Solde banque à l'ouverture", 1_000_000, 0),
                new AccountingService.EntryLine("1010", "Capital", 0, 1_000_000)));
        UUID id = as(() -> accounting.saveEntry(ok));
        var j = as(() -> accounting.journal(d, d, "AN", null, null, false));
        assertThat(j.rows()).anyMatch(r -> id.equals(r.entryId()) && r.debit() == 1_000_000 && "manuel".equals(r.source()));
        var ledger = as(() -> accounting.ledger(d, d, "1010"));
        assertThat(ledger.closing() - ledger.opening()).isEqualTo(-1_000_000);
        // déséquilibrée, compte hors plan : refusées
        assertThatThrownBy(() -> as(() -> accounting.saveEntry(new AccountingService.EntryRequest(d, "OD", null, List.of(
                new AccountingService.EntryLine("6222", "Loyer", 100_000, 0), new AccountingService.EntryLine("5211", "Loyer", 0, 90_000))))))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> as(() -> accounting.saveEntry(new AccountingService.EntryRequest(d, "OD", null, List.of(
                new AccountingService.EntryLine("9999", "x", 100, 0), new AccountingService.EntryLine("5211", "x", 0, 100))))))
                .isInstanceOf(ApiException.class);
        // période verrouillée : ni saisie ni annulation
        as(() -> accounting.lock(LocalDate.of(2031, 1, 31)));
        assertThatThrownBy(() -> as(() -> accounting.saveEntry(ok))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> as(() -> {
            accounting.cancelEntry(id, "test");
            return null;
        })).isInstanceOf(ApiException.class);
        as(() -> accounting.lock(null));
        as(() -> {
            accounting.cancelEntry(id, "test");
            return null;
        });
        assertThat(as(() -> accounting.journal(d, d, "AN", null, null, false)).rows()).noneMatch(r -> id.equals(r.entryId()));
        // plan modifiable, TVA mensuelle
        assertThat(as(() -> accounting.savePlan(Map.of("expLoyer", "6223"))).get("expLoyer")).isEqualTo("6223");
        as(() -> accounting.savePlan(Map.of()));
        var vat = as(() -> accounting.vat("2026-11", 0L));
        assertThat(vat.lines()).anyMatch(l -> l.line() == 110).anyMatch(l -> l.line() == 70);
    }
}
