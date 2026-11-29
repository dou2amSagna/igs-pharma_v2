package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinanceDtos.PayerInvoiceLineResponse;
import com.igspharma.finance.FinanceDtos.PayerInvoiceResponse;
import com.igspharma.finance.domain.BankAccount;
import com.igspharma.finance.domain.FinanceEnums.BankTxType;
import com.igspharma.finance.domain.FinanceEnums.PayerInvoiceStatus;
import com.igspharma.finance.domain.PayerInvoice;
import com.igspharma.finance.domain.PayerInvoiceLine;
import com.igspharma.finance.domain.PayerInvoiceLineRepository;
import com.igspharma.finance.domain.PayerInvoiceRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleRepository;
import com.igspharma.pos.domain.ThirdPartyPayer;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Facturation mensuelle des tiers payants : bordereau des ventes de la période (part prise en charge),
 * envoi, versements reçus, rejets (déduits du compte du tiers payant, éventuellement reportés sur le client).
 */
@Service
@RequiredArgsConstructor
public class PayerBillingService {

    private final PayerInvoiceRepository invoices;
    private final PayerInvoiceLineRepository lines;
    private final SaleRepository sales;
    private final TenantRepository tenants;
    private final AccountService accounts;
    private final TreasuryService treasury;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    /** Crée le bordereau avec toutes les ventes de la période non encore facturées à ce tiers payant. */
    @Transactional
    public PayerInvoiceResponse create(FinanceDtos.PayerInvoiceRequest req) {
        ThirdPartyPayer payer = accounts.loadPayer(req.payerId());
        if (req.periodTo().isBefore(req.periodFrom())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période invalide");
        }
        ZoneId zone = zone();
        Instant from = req.periodFrom().atStartOfDay(zone).toInstant();
        Instant to = req.periodTo().plusDays(1).atStartOfDay(zone).toInstant();
        PayerInvoice inv = new PayerInvoice();
        inv.setNumber(numbers.next(DocumentNumberService.DocType.FT));
        inv.setPayerId(payer.getId());
        inv.setPeriodFrom(req.periodFrom());
        inv.setPeriodTo(req.periodTo());
        inv.setNotes(req.notes());
        invoices.save(inv);
        long[] total = {0};
        jdbc.query("""
                select s.id, s.number, s.completed_at, s.total, s.payer_amount, m.name, m.member_number
                from sales s
                         left join payer_members m on m.id = s.member_id
                where s.payer_id = ? and s.status = 'COMPLETED' and s.payer_amount > 0
                  and s.completed_at >= ? and s.completed_at < ?
                  and not exists (select 1 from payer_invoice_lines l where l.sale_id = s.id)
                order by s.completed_at
                """, rs -> {
            PayerInvoiceLine l = new PayerInvoiceLine();
            l.setId(UUID.randomUUID());
            l.setInvoiceId(inv.getId());
            l.setSaleId(rs.getObject(1, UUID.class));
            l.setSaleNumber(rs.getString(2));
            l.setSaleDate(rs.getTimestamp(3).toInstant());
            l.setSaleTotal(rs.getLong(4));
            l.setAmount(rs.getLong(5));
            l.setMemberName(rs.getString(6));
            l.setMemberNumber(rs.getString(7));
            lines.save(l);
            total[0] += l.getAmount();
        }, payer.getId(), Timestamp.from(from), Timestamp.from(to));
        if (total[0] == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune vente à facturer à " + payer.getName()
                    + " sur la période");
        }
        inv.setTotal(total[0]);
        invoices.save(inv);
        audit.record("PAYER_INVOICE_CREATED", "PayerInvoice", inv.getId(), Map.of("number", inv.getNumber(),
                "payer", payer.getName(), "total", inv.getTotal()));
        return get(inv.getId());
    }

    @Transactional
    public PayerInvoiceResponse send(UUID id) {
        PayerInvoice inv = load(id);
        if (inv.getStatus() != PayerInvoiceStatus.DRAFT) {
            throw new ApiException(ErrorCode.CONFLICT, "Bordereau déjà envoyé");
        }
        inv.setStatus(PayerInvoiceStatus.SENT);
        inv.setSentAt(Instant.now());
        invoices.save(inv);
        audit.record("PAYER_INVOICE_SENT", "PayerInvoice", inv.getId(), Map.of("number", inv.getNumber()));
        return get(id);
    }

    /** Annulation d'un bordereau non envoyé : les ventes redeviennent facturables. */
    @Transactional
    public void cancel(UUID id) {
        PayerInvoice inv = load(id);
        if (inv.getStatus() != PayerInvoiceStatus.DRAFT) {
            throw new ApiException(ErrorCode.CONFLICT, "Seul un bordereau non envoyé peut être annulé");
        }
        lines.deleteByInvoiceId(id);
        inv.setStatus(PayerInvoiceStatus.CANCELLED);
        invoices.save(inv);
        audit.record("PAYER_INVOICE_CANCELLED", "PayerInvoice", inv.getId(), Map.of("number", inv.getNumber()));
    }

    /** Versement du tiers payant : crédité sur son compte (et sur le compte bancaire s'il est précisé). */
    @Transactional
    public PayerInvoiceResponse pay(UUID id, FinanceDtos.PayerPaymentRequest req) {
        PayerInvoice inv = sentInvoice(id);
        long remaining = inv.getTotal() - inv.getRejectedAmount() - inv.getPaidAmount();
        if (req.amount() > remaining) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Montant supérieur au reste dû (" + remaining + ")");
        }
        accounts.movement(AccountType.PAYER, inv.getPayerId(), AccountMovementType.PAYMENT, req.amount(), req.method(),
                req.reference(), null, null, "Règlement bordereau " + inv.getNumber());
        if (req.bankAccountId() != null) {
            BankAccount a = treasury.account(req.bankAccountId());
            treasury.bankTx(a, req.paymentDate() == null ? LocalDate.now() : req.paymentDate(), BankTxType.PAYER_PAYMENT,
                    req.amount(), "Règlement " + accounts.loadPayer(inv.getPayerId()).getName() + " - " + inv.getNumber(),
                    req.reference(), null, "PAYER_INVOICE", inv.getId());
        }
        inv.setPaidAmount(inv.getPaidAmount() + req.amount());
        updateStatus(inv);
        audit.record("PAYER_INVOICE_PAID", "PayerInvoice", inv.getId(), Map.of("number", inv.getNumber(),
                "amount", req.amount()));
        return get(id);
    }

    /** Rejet (total ou partiel) d'une ligne par le tiers payant. */
    @Transactional
    public PayerInvoiceResponse reject(UUID id, UUID lineId, FinanceDtos.RejectRequest req) {
        PayerInvoice inv = sentInvoice(id);
        PayerInvoiceLine l = lines.findById(lineId).filter(x -> x.getInvoiceId().equals(id))
                .orElseThrow(() -> ApiException.notFound("Ligne du bordereau"));
        if (l.getRejectedAmount() + req.amount() > l.getAmount()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Rejet supérieur au montant de la ligne");
        }
        l.setRejectedAmount(l.getRejectedAmount() + req.amount());
        l.setRejectReason(req.reason());
        lines.save(l);
        accounts.movement(AccountType.PAYER, inv.getPayerId(), AccountMovementType.CREDIT, req.amount(), "REJECT", l.getSaleNumber(),
                l.getSaleId(), null, "Rejet " + inv.getNumber() + " : " + req.reason());
        if (Boolean.TRUE.equals(req.chargeCustomer())) {
            Sale s = sales.findById(l.getSaleId()).orElseThrow();
            if (s.getCustomerId() == null) {
                throw new ApiException(ErrorCode.CUSTOMER_REQUIRED, "La vente " + s.getNumber() + " n'a pas de client");
            }
            accounts.movement(AccountType.CUSTOMER, s.getCustomerId(), AccountMovementType.CHARGE, req.amount(), "REJECT",
                    s.getNumber(), s.getId(), null, "Part rejetée par le tiers payant (" + req.reason() + ")");
        }
        inv.setRejectedAmount(inv.getRejectedAmount() + req.amount());
        updateStatus(inv);
        audit.record("PAYER_INVOICE_REJECT", "PayerInvoice", inv.getId(), Map.of("number", inv.getNumber(),
                "sale", l.getSaleNumber(), "amount", req.amount(), "reason", req.reason()));
        return get(id);
    }

    @Transactional(readOnly = true)
    public PayerInvoiceResponse get(UUID id) {
        PayerInvoice inv = load(id);
        return toResponse(inv, accounts.loadPayer(inv.getPayerId()).getName(), lines.findByInvoiceIdOrderBySaleDate(id));
    }

    @Transactional(readOnly = true)
    public PageResponse<PayerInvoiceResponse> list(Pageable pageable) {
        return PageResponse.of(invoices.findAllByOrderByCreatedAtDesc(pageable),
                i -> toResponse(i, accounts.loadPayer(i.getPayerId()).getName(), List.of()));
    }

    private void updateStatus(PayerInvoice inv) {
        long settled = inv.getPaidAmount() + inv.getRejectedAmount();
        inv.setStatus(settled >= inv.getTotal() ? PayerInvoiceStatus.PAID
                : inv.getPaidAmount() > 0 ? PayerInvoiceStatus.PARTIAL : inv.getStatus());
        invoices.save(inv);
    }

    private PayerInvoice sentInvoice(UUID id) {
        PayerInvoice inv = load(id);
        if (inv.getStatus() == PayerInvoiceStatus.DRAFT || inv.getStatus() == PayerInvoiceStatus.CANCELLED
                || inv.getStatus() == PayerInvoiceStatus.PAID) {
            throw new ApiException(ErrorCode.CONFLICT, "Bordereau " + inv.getNumber() + " : statut " + inv.getStatus());
        }
        return inv;
    }

    private PayerInvoice load(UUID id) {
        return invoices.findById(id).orElseThrow(() -> ApiException.notFound("Bordereau"));
    }

    ZoneId zone() {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        return ZoneId.of(t.getTimezone());
    }

    static PayerInvoiceResponse toResponse(PayerInvoice i, String payerName, List<PayerInvoiceLine> ls) {
        return new PayerInvoiceResponse(i.getId(), i.getNumber(), i.getPayerId(), payerName, i.getPeriodFrom(),
                i.getPeriodTo(), i.getTotal(), i.getRejectedAmount(), i.getPaidAmount(),
                i.getTotal() - i.getRejectedAmount() - i.getPaidAmount(), i.getStatus(), i.getSentAt(), i.getNotes(),
                i.getCreatedAt(), ls.stream().map(l -> new PayerInvoiceLineResponse(l.getId(), l.getSaleId(),
                l.getSaleNumber(), l.getSaleDate(), l.getMemberName(), l.getMemberNumber(), l.getSaleTotal(), l.getAmount(),
                l.getRejectedAmount(), l.getRejectReason())).toList());
    }
}
