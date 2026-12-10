package com.igspharma.sync;

import com.igspharma.catalog.CatalogDtos.ProductResponse;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.Role;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.currency.CurrencyService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SellerContext;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Données gardées sur le poste pour travailler hors ligne (§9.2) : catalogue avec lots et stock
 * (par delta depuis la dernière synchronisation), clients et comptes, tiers payants, coupures,
 * plafonds de l'utilisateur, session de caisse en cours.
 */
@Service
@RequiredArgsConstructor
public class SyncDataService {

    static final int MAX_PAGE = 500;

    public record BatchLine(UUID id, String lotNumber, LocalDate expiryDate, int sealedBoxes, int looseUnits) {
    }

    /** reserve : boîtes rangées en réserve (null si l'article n'a pas de réserve enregistrée). */
    public record CatalogItem(ProductResponse product, List<BatchLine> batches,
                              com.igspharma.stock.ShelfReserveService.ReserveInfo reserve) {
    }

    /** {@code next} : valeur de {@code since} à utiliser une fois toutes les pages reçues. */
    /** totalPages : permet au poste de charger les pages suivantes en parallèle. */
    public record CatalogPage(List<CatalogItem> items, int page, boolean hasMore, Instant next, int totalPages) {
    }

    public record Limits(BigDecimal maxDiscountPct, Long maxCreditAmount, Long maxOfflineAmount, int offlineMaxHours) {
    }

    public record ReferenceData(Instant serverTime, String currency, String timezone, Limits limits,
                                CashSessionService.SessionResponse openSession,
                                List<AccountService.CustomerResponse> customers,
                                List<AccountService.PayerResponse> payers,
                                Map<UUID, List<AccountService.MemberResponse>> members,
                                List<CurrencyService.DenominationResponse> denominations) {
    }

    private final ProductRepository products;
    private final BatchRepository batches;
    private final CatalogService catalog;
    private final AccountService accounts;
    private final CurrencyService currencies;
    private final CashSessionService sessions;
    private final com.igspharma.pos.domain.CashSessionRepository cashSessions;
    private final TenantRepository tenants;
    private final UserRepository users;
    private final com.igspharma.stock.ShelfReserveService shelfReserve;

    @Transactional(readOnly = true)
    public CatalogPage catalog(Instant since, int page, int size) {
        Instant next = Instant.now();
        PageRequest pageable = PageRequest.of(page, Math.min(Math.max(size, 1), MAX_PAGE), Sort.by("id"));
        Page<Product> p = since == null ? products.findAll(pageable) : products.changedSince(since, pageable);
        List<ProductResponse> responses = catalog.responses(p.getContent());
        Map<UUID, List<BatchLine>> lots = batches.findByProductIdIn(p.getContent().stream().map(Product::getId).toList())
                .stream().filter(b -> b.getSealedBoxes() > 0 || b.getLooseUnits() > 0)
                .sorted(Comparator.comparing(Batch::getExpiryDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(Collectors.groupingBy(Batch::getProductId, Collectors.mapping(b -> new BatchLine(b.getId(),
                        b.getLotNumber(), b.getExpiryDate(), b.getSealedBoxes(), b.getLooseUnits()), Collectors.toList())));
        Map<UUID, com.igspharma.stock.ShelfReserveService.ReserveInfo> reserves =
                shelfReserve.reservesFor(p.getContent().stream().map(Product::getId).toList());
        List<CatalogItem> items = new ArrayList<>();
        for (ProductResponse r : responses) {
            items.add(new CatalogItem(r, lots.getOrDefault(r.id(), List.of()), reserves.get(r.id())));
        }
        return new CatalogPage(items, page, p.hasNext(), next, p.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ReferenceData reference(SellerContext seller) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
        // Sans session ouverte, la caisse hors ligne n'est pas disponible (pas d'exception : transaction en cours)
        CashSessionService.SessionResponse open = cashSessions.findByCashierIdAndStatus(seller.userId(),
                com.igspharma.pos.domain.PosEnums.SessionStatus.OPEN).isPresent() ? sessions.current(seller) : null;
        List<AccountService.PayerResponse> payers = accounts.listPayers();
        Map<UUID, List<AccountService.MemberResponse>> members = new java.util.LinkedHashMap<>();
        for (AccountService.PayerResponse payer : payers) {
            members.put(payer.id(), accounts.searchMembers(payer.id(), null, PageRequest.of(0, 2000)).content());
        }
        return new ReferenceData(Instant.now(), t.getCurrencyCode(), t.getTimezone(), limits(seller.userId(), t), open,
                accounts.searchCustomers(null, true, PageRequest.of(0, 5000)).content(), payers, members,
                currencies.enabledForCurrentTenant());
    }

    private Limits limits(UUID userId, Tenant t) {
        User u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        BigDecimal discount = BigDecimal.ZERO;
        boolean discountUnlimited = false;
        Long credit = 0L;
        boolean creditUnlimited = false;
        Long offline = 0L;
        boolean offlineUnlimited = false;
        for (Role r : u.getRoles()) {
            if (r.getMaxDiscountPct() == null) {
                discountUnlimited = true;
            } else {
                discount = discount.max(r.getMaxDiscountPct());
            }
            if (r.getMaxCreditAmount() == null) {
                creditUnlimited = true;
            } else {
                credit = Math.max(credit, r.getMaxCreditAmount());
            }
            if (r.getMaxOfflineAmount() == null) {
                offlineUnlimited = true;
            } else {
                offline = Math.max(offline, r.getMaxOfflineAmount());
            }
        }
        return new Limits(discountUnlimited ? null : discount, creditUnlimited ? null : credit,
                offlineUnlimited ? null : offline, t.getOfflineMaxHours());
    }
}
