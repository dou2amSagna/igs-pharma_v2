package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinanceDtos.SettlementAttachRequest;
import com.igspharma.finance.FinanceDtos.SettlementLine;
import com.igspharma.finance.FinanceDtos.SettlementRequest;
import com.igspharma.finance.FinanceDtos.SettlementResponse;
import com.igspharma.finance.domain.BankAccount;
import com.igspharma.finance.domain.Cheque;
import com.igspharma.finance.domain.FinanceEnums.BankTxType;
import com.igspharma.finance.domain.FinanceEnums.ChequeStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierInvoiceStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierPaymentMethod;
import com.igspharma.finance.domain.SupplierInvoice;
import com.igspharma.finance.domain.SupplierInvoiceRepository;
import com.igspharma.finance.domain.SupplierPayment;
import com.igspharma.finance.domain.SupplierPaymentRepository;
import com.igspharma.finance.domain.SupplierSettlement;
import com.igspharma.finance.domain.SupplierSettlementRepository;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.purchasing.domain.Delivery;
import com.igspharma.purchasing.domain.DeliveryRepository;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Règlements groupés : un fournisseur qui envoie une facture récapitulative (par quinzaine, par mois ou sur une période)
 * est payé en une fois pour tous les BL qu'elle couvre, en tout ou en partie. Un seul chèque ou virement pour le
 * montant réglé ; ce montant est réparti en paiements sur les factures et BL couverts, du plus ancien au plus récent
 * (le dernier peut rester payé en partie). Un BL validé encore sans facture reçoit sa facture au passage. La facture du
 * fournisseur (PDF ou photo) est jointe au règlement, à l'enregistrement ou après coup.
 */
@Service
@RequiredArgsConstructor
public class SupplierSettlementService {

    private final SupplierSettlementRepository settlements;
    private final SupplierInvoiceRepository invoices;
    private final SupplierPaymentRepository payments;
    private final DeliveryRepository deliveries;
    private final SupplierRepository suppliers;
    private final SupplierService supplierService;
    private final PayablesService payables;
    private final TreasuryService treasury;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    @Transactional
    public SettlementResponse create(SettlementRequest req) {
        Supplier s = supplierService.load(req.supplierId());
        LinkedHashMap<UUID, SupplierInvoice> chosen = new LinkedHashMap<>();
        for (UUID id : new LinkedHashSet<>(req.invoiceIds() == null ? List.<UUID>of() : req.invoiceIds())) {
            SupplierInvoice i = invoices.findById(id).orElseThrow(() -> ApiException.notFound("Facture fournisseur"));
            chosen.put(i.getId(), checkOpen(i, s));
        }
        for (UUID id : new LinkedHashSet<>(req.deliveryIds() == null ? List.<UUID>of() : req.deliveryIds())) {
            Delivery d = deliveries.findById(id).orElseThrow(() -> ApiException.notFound("BL"));
            if (!d.getSupplierId().equals(s.getId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "BL " + d.getNumber() + " : autre fournisseur");
            }
            SupplierInvoice i = payables.invoiceForDelivery(d.getId());
            chosen.putIfAbsent(i.getId(), checkOpen(i, s));
        }
        if (chosen.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez au moins un BL ou une facture à régler");
        }
        // du plus ancien au plus récent : un règlement partiel solde d'abord les plus vieux BL
        List<SupplierInvoice> list = new ArrayList<>(chosen.values());
        list.sort(Comparator.comparing(SupplierInvoice::getInvoiceDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(SupplierInvoice::getDueDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(SupplierInvoice::getNumber));
        long due = list.stream().mapToLong(i -> i.getTotalTtc() - i.getPaidAmount()).sum();
        if (req.amount() > due) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Montant (" + req.amount()
                    + ") supérieur au reste dû des BL choisis (" + due + ")");
        }
        LocalDate date = req.paymentDate() == null ? LocalDate.now() : req.paymentDate();
        String recap = blankToNull(req.supplierInvoiceNumber());

        SupplierSettlement st = new SupplierSettlement();
        st.setNumber(numbers.next(DocumentNumberService.DocType.RG));
        st.setSupplierId(s.getId());
        st.setSupplierInvoiceNumber(recap);
        st.setInvoiceDate(req.invoiceDate());
        st.setPeriodFrom(req.periodFrom());
        st.setPeriodTo(req.periodTo());
        st.setAttachmentMediaId(req.attachmentMediaId());
        st.setInvoiceIds(list.stream().map(SupplierInvoice::getId).toList());
        st.setTotalHt(list.stream().mapToLong(SupplierInvoice::getTotalHt).sum());
        st.setTotalVat(list.stream().mapToLong(SupplierInvoice::getTotalVat).sum());
        st.setTotalTtc(list.stream().mapToLong(SupplierInvoice::getTotalTtc).sum());
        st.setAmount(req.amount());
        st.setPaymentDate(date);
        st.setMethod(req.method());
        st.setReference(blankToNull(req.reference()));
        st.setNotes(blankToNull(req.notes()));
        settlements.saveAndFlush(st);

        // un seul mouvement de trésorerie pour le total réglé
        String label = "Règlement groupé " + st.getNumber() + (recap == null ? "" : " - facture " + recap)
                + " (" + list.size() + " BL)";
        if (req.method() == SupplierPaymentMethod.CHEQUE || req.method() == SupplierPaymentMethod.TRANSFER) {
            BankAccount a = treasury.accountOrDefault(req.bankAccountId());
            st.setBankAccountId(a.getId());
            if (req.method() == SupplierPaymentMethod.CHEQUE) {
                Cheque c = treasury.issue(a, req.chequeNumber(), date, s.getName(), req.amount(), cut(label, 300),
                        "SUPPLIER_SETTLEMENT", st.getId());
                st.setChequeId(c.getId());
            } else {
                treasury.bankTx(a, date, BankTxType.SUPPLIER_PAYMENT, -req.amount(), cut("Virement " + s.getName() + " - " + label, 300),
                        st.getReference(), st.getAttachmentMediaId(), "SUPPLIER_SETTLEMENT", st.getId());
            }
        }

        // répartition : chaque facture reçoit au plus son reste dû
        long left = req.amount();
        String ref = st.getReference() != null ? st.getReference() : st.getNumber();
        for (SupplierInvoice i : list) {
            if (left <= 0) {
                break;
            }
            long share = Math.min(left, i.getTotalTtc() - i.getPaidAmount());
            if (share <= 0) {
                continue;
            }
            SupplierPayment p = new SupplierPayment();
            p.setId(UUID.randomUUID());
            p.setSupplierId(s.getId());
            p.setInvoiceId(i.getId());
            p.setPaymentDate(date);
            p.setAmount(share);
            p.setMethod(req.method());
            p.setBankAccountId(st.getBankAccountId());
            p.setChequeId(st.getChequeId());
            p.setReference(ref);
            p.setSettlementId(st.getId());
            p.setCreatedBy(TenantContext.actorName());
            payments.save(p);
            i.setPaidAmount(i.getPaidAmount() + share);
            i.setStatus(i.getPaidAmount() >= i.getTotalTtc() ? SupplierInvoiceStatus.PAID : SupplierInvoiceStatus.PARTIAL);
            invoices.save(i);
            left -= share;
        }
        settlements.save(st);
        Map<String, Object> details = new HashMap<>();
        details.put("number", st.getNumber());
        details.put("supplier", s.getName());
        details.put("supplierInvoice", recap == null ? "" : recap);
        details.put("invoices", list.size());
        details.put("totalTtc", st.getTotalTtc());
        details.put("amount", st.getAmount());
        details.put("method", st.getMethod().name());
        audit.record("SUPPLIER_SETTLEMENT_RECORDED", "SupplierSettlement", st.getId(), details);
        return get(st.getId());
    }

    /**
     * Annule un règlement groupé : ses paiements sont retirés (factures rouvertes), le chèque non encaissé annulé ou le
     * virement contre-passé. Refusé si le chèque est déjà encaissé. Le règlement reste visible, barré, avec son motif.
     */
    @Transactional
    public SettlementResponse cancel(UUID id, String reason) {
        SupplierSettlement st = load(id);
        String why = blankToNull(reason);
        if (why == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Motif obligatoire");
        }
        if (SupplierSettlement.CANCELLED.equals(st.getStatus())) {
            throw new ApiException(ErrorCode.CONFLICT, "Règlement déjà annulé");
        }
        Cheque c = st.getChequeId() == null ? null : treasury.cheque(st.getChequeId());
        if (c != null && c.getStatus() == ChequeStatus.CASHED) {
            throw new ApiException(ErrorCode.CONFLICT, "Chèque n° " + c.getNumber()
                    + " déjà encaissé : le règlement ne peut plus être annulé (avoir à demander au fournisseur)");
        }
        Supplier s = supplierService.load(st.getSupplierId());
        String label = cut("Annulation règlement groupé " + st.getNumber() + " : " + why, 300);
        for (SupplierPayment p : payments.findBySettlementId(st.getId())) {
            SupplierInvoice i = p.getInvoiceId() == null ? null : invoices.findById(p.getInvoiceId()).orElse(null);
            if (i != null) {
                i.setPaidAmount(Math.max(0, i.getPaidAmount() - p.getAmount()));
                if (i.getStatus() != SupplierInvoiceStatus.CANCELLED) {
                    i.setStatus(i.getPaidAmount() == 0 ? SupplierInvoiceStatus.UNPAID
                            : i.getPaidAmount() >= i.getTotalTtc() ? SupplierInvoiceStatus.PAID : SupplierInvoiceStatus.PARTIAL);
                }
                invoices.save(i);
            }
            payments.delete(p);
        }
        if (c != null && c.getStatus() == ChequeStatus.ISSUED) {
            treasury.cancelCheque(c.getId(), label);
        } else if (st.getMethod() == SupplierPaymentMethod.TRANSFER && st.getBankAccountId() != null) {
            treasury.bankTx(treasury.account(st.getBankAccountId()), LocalDate.now(), BankTxType.SUPPLIER_PAYMENT, st.getAmount(),
                    cut("Annulation virement " + s.getName() + " - règlement groupé " + st.getNumber(), 300), st.getReference(),
                    null, "SUPPLIER_SETTLEMENT", st.getId());
        }
        st.setStatus(SupplierSettlement.CANCELLED);
        st.setCancelReason(cut(why, 300));
        st.setCancelledAt(Instant.now());
        st.setCancelledBy(TenantContext.actorName());
        settlements.save(st);
        audit.record("SUPPLIER_SETTLEMENT_CANCELLED", "SupplierSettlement", st.getId(), Map.of("number", st.getNumber(),
                "supplier", s.getName(), "amount", st.getAmount(), "reason", why));
        return get(id);
    }

    /** Facture récapitulative du fournisseur jointe ou complétée après coup (fichier, n°, date). */
    @Transactional
    public SettlementResponse attach(UUID id, SettlementAttachRequest req) {
        SupplierSettlement st = load(id);
        if (SupplierSettlement.CANCELLED.equals(st.getStatus())) {
            throw new ApiException(ErrorCode.CONFLICT, "Règlement annulé");
        }
        if (req.attachmentMediaId() != null) {
            st.setAttachmentMediaId(req.attachmentMediaId());
        }
        String recap = blankToNull(req.supplierInvoiceNumber());
        if (recap != null) {
            st.setSupplierInvoiceNumber(recap);
        }
        if (req.invoiceDate() != null) {
            st.setInvoiceDate(req.invoiceDate());
        }
        settlements.save(st);
        audit.record("SUPPLIER_SETTLEMENT_DOCUMENT", "SupplierSettlement", st.getId(), Map.of("number", st.getNumber(),
                "supplierInvoice", st.getSupplierInvoiceNumber() == null ? "" : st.getSupplierInvoiceNumber(),
                "attachment", st.getAttachmentMediaId() != null));
        return get(id);
    }

    @Transactional(readOnly = true)
    public SettlementResponse get(UUID id) {
        SupplierSettlement st = load(id);
        return toResponse(st, suppliers.findById(st.getSupplierId()).map(Supplier::getName).orElse(""),
                payments.findBySettlementId(st.getId()));
    }

    @Transactional(readOnly = true)
    public PageResponse<SettlementResponse> search(UUID supplierId, Pageable pageable) {
        var page = settlements.search(supplierId, pageable);
        Map<UUID, String> names = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        Map<UUID, List<SupplierPayment>> bySettlement = payments.findBySettlementIdIn(
                page.getContent().stream().map(SupplierSettlement::getId).toList()).stream()
                .collect(Collectors.groupingBy(SupplierPayment::getSettlementId));
        return PageResponse.of(page, st -> toResponse(st, names.getOrDefault(st.getSupplierId(), ""),
                bySettlement.getOrDefault(st.getId(), List.of())));
    }

    private SupplierInvoice checkOpen(SupplierInvoice i, Supplier s) {
        if (!i.getSupplierId().equals(s.getId())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Facture " + i.getSupplierInvoiceNumber() + " : autre fournisseur");
        }
        if (i.getStatus() == SupplierInvoiceStatus.CANCELLED || i.getStatus() == SupplierInvoiceStatus.PAID
                || i.getTotalTtc() - i.getPaidAmount() <= 0) {
            throw new ApiException(ErrorCode.CONFLICT, "Facture " + i.getSupplierInvoiceNumber() + " déjà réglée ou annulée");
        }
        return i;
    }

    private SettlementResponse toResponse(SupplierSettlement st, String supplierName, List<SupplierPayment> ps) {
        Map<UUID, Long> settled = ps.stream().filter(p -> p.getInvoiceId() != null)
                .collect(Collectors.groupingBy(SupplierPayment::getInvoiceId, Collectors.summingLong(SupplierPayment::getAmount)));
        Map<UUID, SupplierInvoice> invs = invoices.findAllById(st.getInvoiceIds()).stream()
                .collect(Collectors.toMap(SupplierInvoice::getId, i -> i));
        Map<UUID, String> blNumbers = deliveries.findAllById(invs.values().stream().flatMap(i -> i.getDeliveryIds().stream())
                        .distinct().toList()).stream()
                .collect(Collectors.toMap(Delivery::getId, Delivery::getNumber));
        List<SettlementLine> lines = new ArrayList<>();
        for (UUID invoiceId : st.getInvoiceIds()) {
            SupplierInvoice i = invs.get(invoiceId);
            if (i == null) {
                continue;
            }
            lines.add(new SettlementLine(i.getId(), i.getNumber(), i.getSupplierInvoiceNumber(), i.getInvoiceDate(),
                    i.getDeliveryIds().stream().map(d -> blNumbers.getOrDefault(d, "")).filter(n -> !n.isEmpty()).toList(),
                    i.getTotalHt(), i.getTotalVat(), i.getTotalTtc(), settled.getOrDefault(i.getId(), 0L),
                    i.getTotalTtc() - i.getPaidAmount(), i.getStatus()));
        }
        Cheque c = st.getChequeId() == null ? null : treasury.cheque(st.getChequeId());
        return new SettlementResponse(st.getId(), st.getNumber(), st.getSupplierId(), supplierName,
                st.getSupplierInvoiceNumber(), st.getInvoiceDate(), st.getPeriodFrom(), st.getPeriodTo(),
                st.getAttachmentMediaId(), st.getTotalHt(), st.getTotalVat(), st.getTotalTtc(), st.getAmount(),
                st.getPaymentDate(), st.getMethod(), st.getBankAccountId(), st.getChequeId(), c == null ? null : c.getNumber(),
                st.getReference(), st.getNotes(), st.getStatus(), st.getCancelReason(), st.getCreatedAt(), st.getCreatedBy(),
                lines);
    }

    private SupplierSettlement load(UUID id) {
        return settlements.findById(id).orElseThrow(() -> ApiException.notFound("Règlement groupé"));
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String cut(String v, int max) {
        return v.length() > max ? v.substring(0, max) : v;
    }
}
