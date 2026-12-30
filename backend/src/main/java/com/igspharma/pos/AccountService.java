package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.domain.AccountMovement;
import com.igspharma.pos.domain.AccountMovementRepository;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.Customer;
import com.igspharma.pos.domain.CustomerRepository;
import com.igspharma.pos.domain.PayerMember;
import com.igspharma.pos.domain.PayerMemberRepository;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.CustomerKind;
import com.igspharma.pos.domain.PosEnums.PayerKind;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.pos.domain.ThirdPartyPayer;
import com.igspharma.pos.domain.ThirdPartyPayerRepository;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Clients (bons / moratoires) et tiers payants (IPM, assurances, mutuelles) : fiches, adhérents,
 * comptes (dû = ventes à crédit - règlements - avoirs), règlements, relevés de compte.
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    public record CustomerRequest(@NotBlank @Size(max = 160) String name, @Size(max = 30) String code,
                                  @Size(max = 40) String phone, @Size(max = 40) String whatsapp,
                                  @Email @Size(max = 160) String email, @Size(max = 300) String address,
                                  CustomerKind kind, @Min(0) Long creditLimit, Boolean active,
                                  @Size(max = 1000) String notes) {
    }

    public record CustomerResponse(UUID id, String code, String name, String phone, String whatsapp, String email,
                                   String address, CustomerKind kind, long creditLimit, long balance,
                                   boolean active, String notes) {
    }

    public record PayerRequest(@NotBlank @Size(max = 160) String name, @Size(max = 40) String shortName,
                               @NotNull PayerKind kind, @DecimalMin("0") @DecimalMax("100") BigDecimal defaultCoveragePct,
                               String phone, @Email String email, String address, Boolean active,
                               @io.swagger.v3.oas.annotations.media.Schema(description = "Bordereau du mois écoulé établi et envoyé par e-mail le 1er du mois ; vide = inchangé")
                               Boolean autoMonthly) {

        public PayerRequest(String name, String shortName, PayerKind kind, BigDecimal defaultCoveragePct, String phone,
                            String email, String address, Boolean active) {
            this(name, shortName, kind, defaultCoveragePct, phone, email, address, active, null);
        }
    }

    public record PayerResponse(UUID id, String name, String shortName, PayerKind kind, BigDecimal defaultCoveragePct,
                                String phone, String email, String address, boolean active, long balance,
                                boolean autoMonthly) {
    }

    public record MemberRequest(@NotBlank @Size(max = 160) String name, @NotBlank @Size(max = 60) String memberNumber,
                                @Size(max = 60) String familyCode, UUID customerId,
                                @DecimalMin("0") @DecimalMax("100") BigDecimal coveragePct, LocalDate validUntil,
                                Boolean active) {
    }

    public record MemberResponse(UUID id, UUID payerId, String name, String memberNumber, String familyCode,
                                 UUID customerId, BigDecimal coveragePct, BigDecimal effectiveCoveragePct,
                                 LocalDate validUntil, boolean active) {
    }

    public record PaymentRequest(@Positive long amount, @NotNull PaymentMethod method, @Size(max = 100) String reference,
                                 @Size(max = 300) String comment) {
    }

    public record StatementLine(Instant date, AccountMovementType type, long amount, String method, String reference,
                                UUID saleId, String comment, long runningBalance, String userName, UUID id) {
    }

    public record Statement(UUID accountId, String name, long balance, List<StatementLine> lines) {
    }

    private final CustomerRepository customers;
    private final ThirdPartyPayerRepository payers;
    private final PayerMemberRepository members;
    private final AccountMovementRepository movements;
    private final CashSessionRepository sessions;
    private final AuditService audit;

    // -------------------------------------------------------------- clients

    @Transactional(readOnly = true)
    public PageResponse<CustomerResponse> searchCustomers(String q, Boolean active, Pageable pageable) {
        return PageResponse.of(customers.search(q == null || q.isBlank() ? null : q.trim(), active, pageable), this::toCustomer);
    }

    @Transactional(readOnly = true)
    public CustomerResponse getCustomer(UUID id) {
        return toCustomer(loadCustomer(id));
    }

    @Transactional
    public CustomerResponse saveCustomer(UUID id, CustomerRequest r, boolean canSetCredit) {
        Customer c = id == null ? new Customer() : loadCustomer(id);
        c.setName(r.name().trim());
        c.setCode(blank(r.code()));
        c.setPhone(blank(r.phone()));
        c.setWhatsapp(blank(r.whatsapp()) == null ? blank(r.phone()) : r.whatsapp().trim());
        c.setEmail(blank(r.email()));
        c.setAddress(blank(r.address()));
        c.setKind(r.kind() == null ? CustomerKind.INDIVIDUAL : r.kind());
        if (r.creditLimit() != null && r.creditLimit() != c.getCreditLimit()) {
            if (!canSetCredit) {
                throw new ApiException(ErrorCode.FORBIDDEN, "Modification du plafond de crédit non autorisée");
            }
            c.setCreditLimit(r.creditLimit());
        }
        c.setActive(r.active() == null || r.active());
        c.setNotes(r.notes());
        customers.save(c);
        audit.record(id == null ? "CUSTOMER_CREATED" : "CUSTOMER_UPDATED", "Customer", c.getId(),
                Map.of("name", c.getName(), "creditLimit", c.getCreditLimit()));
        return toCustomer(c);
    }

    public Customer loadCustomer(UUID id) {
        return customers.findById(id).orElseThrow(() -> ApiException.notFound("Client"));
    }

    /**
     * Client de passage (avoir gardé, avoir client) : retrouvé par son téléphone (9 derniers chiffres), sinon créé
     * avec son nom et son téléphone.
     */
    @Transactional
    public Customer walkInCustomer(String name, String phone, String address) {
        String n = blank(name);
        if (n == null || n.length() < 2) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le nom du client.");
        }
        String d = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (d.length() < 9) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le téléphone du client (9 chiffres au moins).");
        }
        return customers.findByPhoneDigits(d.substring(d.length() - 9)).orElseGet(() -> loadCustomer(saveCustomer(null,
                new CustomerRequest(n, null, phone.trim(), phone.trim(), null, blank(address), CustomerKind.INDIVIDUAL,
                        null, true, null), false).id()));
    }

    public long balance(AccountType type, UUID id) {
        return movements.balance(type, id);
    }

    /**
     * Règlement d'un bon / moratoire (remboursement d'un crédit client). En espèces, il entre dans la session de caisse
     * du vendeur (obligatoire) ; par Wave, Orange Money, carte... il y est rattaché si une session est ouverte, pour
     * apparaître au rapport de caisse.
     */
    @Transactional
    public Statement pay(AccountType type, UUID accountId, PaymentRequest req, SellerContext seller) {
        if (req.method() == PaymentMethod.CREDIT || req.method() == PaymentMethod.THIRD_PARTY) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mode de règlement invalide");
        }
        String name = type == AccountType.CUSTOMER ? loadCustomer(accountId).getName() : loadPayer(accountId).getName();
        UUID sessionId = sessions.findByCashierIdAndStatus(seller.userId(), SessionStatus.OPEN).map(CashSession::getId).orElse(null);
        if (req.method() == PaymentMethod.CASH && sessionId == null) {
            throw new ApiException(ErrorCode.CASH_SESSION_REQUIRED);
        }
        movement(type, accountId, AccountMovementType.PAYMENT, req.amount(), req.method().name(), req.reference(),
                null, sessionId, req.comment());
        audit.record(type == AccountType.CUSTOMER ? "CUSTOMER_PAYMENT" : "PAYER_PAYMENT", type.name(), accountId,
                Map.of("amount", req.amount(), "method", req.method().name(), "name", name));
        return statement(type, accountId);
    }

    @Transactional(readOnly = true)
    public Statement statement(AccountType type, UUID accountId) {
        String name = type == AccountType.CUSTOMER ? loadCustomer(accountId).getName() : loadPayer(accountId).getName();
        long running = 0;
        List<StatementLine> lines = new ArrayList<>();
        for (AccountMovement m : movements.findByAccountTypeAndAccountIdOrderByCreatedAt(type, accountId)) {
            running += signed(m);
            lines.add(new StatementLine(m.getCreatedAt(), m.getType(), m.getAmount(), m.getMethod(), m.getReference(),
                    m.getSaleId(), m.getComment(), running, m.getUserName(), m.getId()));
        }
        return new Statement(accountId, name, running, lines);
    }

    public AccountMovement movement(AccountType type, UUID accountId, AccountMovementType mt, long amount, String method,
                                    String reference, UUID saleId, UUID sessionId, String comment) {
        AccountMovement m = new AccountMovement();
        m.setId(UUID.randomUUID());
        m.setAccountType(type);
        m.setAccountId(accountId);
        m.setType(mt);
        m.setAmount(amount);
        m.setMethod(method);
        m.setReference(reference);
        m.setSaleId(saleId);
        m.setSessionId(sessionId);
        m.setComment(comment);
        m.setUserName(TenantContext.actorName());
        return movements.save(m);
    }

    static long signed(AccountMovement m) {
        return switch (m.getType()) {
            case CHARGE, ADJUSTMENT -> m.getAmount();
            case PAYMENT, CREDIT -> -m.getAmount();
        };
    }

    // -------------------------------------------------------- tiers payants

    @Transactional(readOnly = true)
    public List<PayerResponse> listPayers() {
        return payers.findAllByOrderByName().stream().map(this::toPayer).toList();
    }

    @Transactional
    public PayerResponse savePayer(UUID id, PayerRequest r) {
        ThirdPartyPayer p = id == null ? new ThirdPartyPayer() : loadPayer(id);
        p.setName(r.name().trim());
        p.setShortName(blank(r.shortName()));
        p.setKind(r.kind());
        p.setDefaultCoveragePct(r.defaultCoveragePct() == null ? new BigDecimal("80") : r.defaultCoveragePct());
        p.setPhone(blank(r.phone()));
        p.setEmail(blank(r.email()));
        p.setAddress(blank(r.address()));
        p.setActive(r.active() == null || r.active());
        if (r.autoMonthly() != null) {
            p.setAutoMonthly(r.autoMonthly());
        }
        payers.save(p);
        audit.record(id == null ? "PAYER_CREATED" : "PAYER_UPDATED", "ThirdPartyPayer", p.getId(),
                Map.of("name", p.getName(), "coverage", p.getDefaultCoveragePct()));
        return toPayer(p);
    }

    public ThirdPartyPayer loadPayer(UUID id) {
        return payers.findById(id).orElseThrow(() -> ApiException.notFound("Tiers payant"));
    }

    @Transactional(readOnly = true)
    public PageResponse<MemberResponse> searchMembers(UUID payerId, String q, Pageable pageable) {
        return PageResponse.of(members.search(payerId, q == null || q.isBlank() ? null : q.trim(), pageable),
                m -> toMember(m, loadPayer(m.getPayerId())));
    }

    @Transactional
    public MemberResponse saveMember(UUID payerId, UUID id, MemberRequest r) {
        ThirdPartyPayer payer = loadPayer(payerId);
        PayerMember m = id == null ? new PayerMember()
                : members.findById(id).filter(x -> x.getPayerId().equals(payerId))
                .orElseThrow(() -> ApiException.notFound("Adhérent"));
        m.setPayerId(payerId);
        m.setName(r.name().trim());
        m.setMemberNumber(r.memberNumber().trim());
        m.setFamilyCode(blank(r.familyCode()));
        if (r.customerId() != null) {
            loadCustomer(r.customerId());
        }
        m.setCustomerId(r.customerId());
        m.setCoveragePct(r.coveragePct());
        m.setValidUntil(r.validUntil());
        m.setActive(r.active() == null || r.active());
        members.save(m);
        audit.record(id == null ? "PAYER_MEMBER_CREATED" : "PAYER_MEMBER_UPDATED", "PayerMember", m.getId(),
                Map.of("payer", payer.getName(), "member", m.getMemberNumber()));
        return toMember(m, payer);
    }

    public PayerMember loadMember(UUID payerId, UUID memberId) {
        return members.findById(memberId).filter(x -> x.getPayerId().equals(payerId))
                .orElseThrow(() -> ApiException.notFound("Adhérent"));
    }

    // ------------------------------------------------------------ utilitaires

    private CustomerResponse toCustomer(Customer c) {
        return new CustomerResponse(c.getId(), c.getCode(), c.getName(), c.getPhone(), c.getWhatsapp(), c.getEmail(),
                c.getAddress(), c.getKind(), c.getCreditLimit(), movements.balance(AccountType.CUSTOMER, c.getId()),
                c.isActive(), c.getNotes());
    }

    private PayerResponse toPayer(ThirdPartyPayer p) {
        return new PayerResponse(p.getId(), p.getName(), p.getShortName(), p.getKind(), p.getDefaultCoveragePct(),
                p.getPhone(), p.getEmail(), p.getAddress(), p.isActive(), movements.balance(AccountType.PAYER, p.getId()),
                p.isAutoMonthly());
    }

    private static MemberResponse toMember(PayerMember m, ThirdPartyPayer p) {
        return new MemberResponse(m.getId(), m.getPayerId(), m.getName(), m.getMemberNumber(), m.getFamilyCode(),
                m.getCustomerId(), m.getCoveragePct(), m.getCoveragePct() != null ? m.getCoveragePct()
                : p.getDefaultCoveragePct(), m.getValidUntil(), m.isActive());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
