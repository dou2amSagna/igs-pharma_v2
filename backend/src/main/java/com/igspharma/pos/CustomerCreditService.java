package com.igspharma.pos;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.domain.AccountMovement;
import com.igspharma.pos.domain.AccountMovementRepository;
import com.igspharma.pos.domain.Customer;
import com.igspharma.pos.domain.CustomerRepository;
import com.igspharma.pos.domain.PayerMember;
import com.igspharma.pos.domain.PayerMemberRepository;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleRepository;
import com.igspharma.pos.domain.ThirdPartyPayer;
import com.igspharma.pos.domain.ThirdPartyPayerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Crédits clients : clients à qui la pharmacie vend à crédit (plafond accordé) et qui remboursent petit à petit.
 * La dette est le solde du compte client (ventes à crédit − règlements − avoirs) ; les règlements soldent d'abord
 * les ventes à crédit les plus anciennes, ce qui donne les ventes restant à payer et l'ancienneté de la dette.
 */
@Service
@RequiredArgsConstructor
public class CustomerCreditService {

    /** Dette de plus de N jours : signalée « en retard ». */
    static final int OVERDUE_DAYS = 30;

    public record CreditRow(UUID customerId, String name, String phone, String whatsapp, boolean active, long creditLimit,
                            long balance, long debt, long avoir, long available, long charged, long paid, int creditSales,
                            Instant lastChargeAt, Instant lastPaymentAt, Instant debtSince, long overdue, String insurer) {
    }

    public record CreditOverview(long totalDebt, long totalAvoir, int debtors, int creditClients, long totalLimits,
                                 long overdue, int overdueClients, long paidThisMonth, int overdueDays,
                                 List<CreditRow> rows) {
    }

    public record OpenCredit(UUID saleId, String saleNumber, Instant date, long amount, long remaining, String comment) {
    }

    public record CreditDetail(AccountService.CustomerResponse customer, long debt, long avoir, long available,
                               Instant debtSince, String insurer, List<OpenCredit> openCredits,
                               AccountService.Statement statement) {
    }

    /** Vente à crédit (ou ajustement) pas encore entièrement remboursée. */
    record Open(AccountMovement charge, long remaining) {
    }

    private final AccountMovementRepository movements;
    private final CustomerRepository customers;
    private final PayerMemberRepository members;
    private final ThirdPartyPayerRepository payers;
    private final SaleRepository sales;
    private final TenantRepository tenants;
    private final AccountService accounts;

    @Transactional(readOnly = true)
    public CreditOverview overview() {
        Map<UUID, List<AccountMovement>> byCustomer = movements.findByAccountTypeOrderByCreatedAt(AccountType.CUSTOMER)
                .stream().collect(Collectors.groupingBy(AccountMovement::getAccountId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, String> insurers = insurerByCustomer();
        Instant now = Instant.now();
        Instant overdueBefore = now.minus(OVERDUE_DAYS, ChronoUnit.DAYS);
        ZoneId zone = zone();
        Instant monthStart = LocalDate.now(zone).withDayOfMonth(1).atStartOfDay(zone).toInstant();
        List<CreditRow> rows = new ArrayList<>();
        // remboursements du mois : tous les clients, y compris ceux qui ont tout remboursé et n'ont plus de crédit accordé
        long paidThisMonth = byCustomer.values().stream().flatMap(List::stream)
                .filter(m -> m.getType() == AccountMovementType.PAYMENT && m.getCreatedAt() != null && !m.getCreatedAt().isBefore(monthStart))
                .mapToLong(AccountMovement::getAmount).sum();
        for (Customer c : customers.findAll()) {
            List<AccountMovement> ms = byCustomer.getOrDefault(c.getId(), List.of());
            long balance = ms.stream().mapToLong(AccountService::signed).sum();
            if (c.getCreditLimit() <= 0 && balance == 0) {
                continue; // ni crédit accordé, ni dette, ni avoir
            }
            long charged = 0;
            long paid = 0;
            int creditSales = 0;
            Instant lastCharge = null;
            Instant lastPayment = null;
            for (AccountMovement m : ms) {
                if (m.getType() == AccountMovementType.CHARGE) {
                    charged += m.getAmount();
                    creditSales++;
                    lastCharge = m.getCreatedAt();
                } else if (m.getType() == AccountMovementType.PAYMENT) {
                    paid += m.getAmount();
                    lastPayment = m.getCreatedAt();
                }
            }
            List<Open> open = openCharges(ms);
            Instant since = open.isEmpty() ? null : open.get(0).charge().getCreatedAt();
            long overdue = open.stream().filter(o -> o.charge().getCreatedAt() != null && o.charge().getCreatedAt().isBefore(overdueBefore))
                    .mapToLong(Open::remaining).sum();
            long debt = Math.max(0, balance);
            rows.add(new CreditRow(c.getId(), c.getName(), c.getPhone(), c.getWhatsapp(), c.isActive(), c.getCreditLimit(),
                    balance, debt, Math.max(0, -balance), Math.max(0, c.getCreditLimit() - debt), charged, paid, creditSales,
                    lastCharge, lastPayment, since, overdue, insurers.get(c.getId())));
        }
        rows.sort(Comparator.comparingLong(CreditRow::debt).reversed().thenComparing(CreditRow::name, String.CASE_INSENSITIVE_ORDER));
        return new CreditOverview(rows.stream().mapToLong(CreditRow::debt).sum(), rows.stream().mapToLong(CreditRow::avoir).sum(),
                (int) rows.stream().filter(r -> r.debt() > 0).count(), (int) rows.stream().filter(r -> r.creditLimit() > 0).count(),
                rows.stream().mapToLong(CreditRow::creditLimit).sum(), rows.stream().mapToLong(CreditRow::overdue).sum(),
                (int) rows.stream().filter(r -> r.overdue() > 0).count(), paidThisMonth, OVERDUE_DAYS, rows);
    }

    @Transactional(readOnly = true)
    public CreditDetail detail(UUID customerId) {
        AccountService.CustomerResponse c = accounts.getCustomer(customerId);
        List<AccountMovement> ms = movements.findByAccountTypeAndAccountIdOrderByCreatedAt(AccountType.CUSTOMER, customerId);
        List<Open> open = openCharges(ms);
        List<UUID> saleIds = open.stream().map(o -> o.charge().getSaleId()).filter(java.util.Objects::nonNull).toList();
        Map<UUID, String> numbers = saleIds.isEmpty() ? Map.of()
                : sales.findAllById(saleIds).stream().collect(Collectors.toMap(Sale::getId, Sale::getNumber));
        List<OpenCredit> credits = open.stream().map(o -> new OpenCredit(o.charge().getSaleId(),
                o.charge().getSaleId() == null ? null : numbers.get(o.charge().getSaleId()), o.charge().getCreatedAt(),
                o.charge().getAmount(), o.remaining(), o.charge().getComment())).toList();
        long debt = Math.max(0, c.balance());
        return new CreditDetail(c, debt, Math.max(0, -c.balance()), Math.max(0, c.creditLimit() - debt),
                open.isEmpty() ? null : open.get(0).charge().getCreatedAt(), insurerByCustomer().get(customerId), credits,
                accounts.statement(AccountType.CUSTOMER, customerId));
    }

    /**
     * Ventes à crédit restant à payer : les règlements et avoirs soldent d'abord les plus anciennes (premier entré,
     * premier remboursé) ; un avoir antérieur à une vente à crédit la règle à son tour.
     */
    static List<Open> openCharges(List<AccountMovement> ms) {
        Deque<long[]> open = new ArrayDeque<>(); // [index du mouvement, reste]
        long advance = 0; // versé d'avance (avoir) pas encore consommé
        for (int i = 0; i < ms.size(); i++) {
            AccountMovement m = ms.get(i);
            long signed = AccountService.signed(m);
            if (signed > 0) {
                long rest = signed;
                long used = Math.min(advance, rest);
                advance -= used;
                rest -= used;
                if (rest > 0) {
                    open.addLast(new long[] {i, rest});
                }
            } else if (signed < 0) {
                long pay = -signed;
                while (pay > 0 && !open.isEmpty()) {
                    long[] first = open.peekFirst();
                    long take = Math.min(pay, first[1]);
                    first[1] -= take;
                    pay -= take;
                    if (first[1] == 0) {
                        open.removeFirst();
                    }
                }
                advance += pay;
            }
        }
        List<Open> out = new ArrayList<>();
        open.forEach(o -> out.add(new Open(ms.get((int) o[0]), o[1])));
        return out;
    }

    /** Tiers payant (IPM, assurance, mutuelle) auquel le client est rattaché comme adhérent. */
    private Map<UUID, String> insurerByCustomer() {
        Map<UUID, String> names = new HashMap<>();
        for (ThirdPartyPayer p : payers.findAll()) {
            names.put(p.getId(), p.getShortName() == null || p.getShortName().isBlank() ? p.getName() : p.getShortName());
        }
        Map<UUID, String> out = new HashMap<>();
        for (PayerMember m : members.findAll()) {
            if (m.getCustomerId() != null && m.isActive() && names.containsKey(m.getPayerId())) {
                out.merge(m.getCustomerId(), names.get(m.getPayerId()), (a, b) -> a.contains(b) ? a : a + ", " + b);
            }
        }
        return out;
    }

    private ZoneId zone() {
        return tenants.findById(TenantContext.requireTenantId()).map(t -> ZoneId.of(t.getTimezone())).orElse(ZoneId.of("UTC"));
    }
}
