package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinanceDtos.SupplierInvoiceRequest;
import com.igspharma.finance.FinanceDtos.SupplierInvoiceResponse;
import com.igspharma.finance.FinanceDtos.SupplierPaymentRequest;
import com.igspharma.finance.FinanceDtos.SupplierPaymentResponse;
import com.igspharma.finance.domain.BankAccount;
import com.igspharma.finance.domain.Cheque;
import com.igspharma.finance.domain.FinanceEnums.BankTxType;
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
import com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Factures fournisseurs (périodiques) rapprochées des BL de la période, règlements (espèces, chèque émis,
 * virement, mobile money) et état des dettes fournisseurs (échues, BL non facturés).
 */
@Service
@RequiredArgsConstructor
public class PayablesService {

    private final SupplierInvoiceRepository invoices;
    private final SupplierPaymentRepository payments;
    private final SupplierSettlementRepository settlements;
    private final SupplierRepository suppliers;
    private final DeliveryRepository deliveries;
    private final SupplierService supplierService;
    private final TreasuryService treasury;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    @Transactional
    public SupplierInvoiceResponse create(SupplierInvoiceRequest req) {
        Supplier s = supplierService.load(req.supplierId());
        checkNumberFree(s, req.supplierInvoiceNumber().trim(), null);
        Set<UUID> alreadyInvoiced = invoicedDeliveries();
        List<UUID> ids = new ArrayList<>(req.deliveryIds() == null ? List.of() : req.deliveryIds());
        if (Boolean.TRUE.equals(req.autoMatchDeliveries())) {
            if (req.periodFrom() == null || req.periodTo() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période obligatoire pour rattacher les BL");
            }
            deliveries.search(DeliveryStatus.VALIDATED, s.getId(), req.periodFrom(), req.periodTo(), Pageable.unpaged())
                    .forEach(d -> {
                        if (!alreadyInvoiced.contains(d.getId()) && !ids.contains(d.getId())) {
                            ids.add(d.getId());
                        }
                    });
        }
        long deliveriesTotal = 0;
        for (UUID id : ids) {
            Delivery d = deliveries.findById(id).orElseThrow(() -> ApiException.notFound("BL"));
            if (!d.getSupplierId().equals(s.getId()) || d.getStatus() != DeliveryStatus.VALIDATED) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "BL " + d.getNumber() + " : autre fournisseur ou non validé");
            }
            if (alreadyInvoiced.contains(id)) {
                throw new ApiException(ErrorCode.CONFLICT, "BL " + d.getNumber() + " déjà rattaché à une autre facture");
            }
            deliveriesTotal += d.getTotalTtc();
        }
        SupplierInvoice i = new SupplierInvoice();
        i.setNumber(numbers.next(DocumentNumberService.DocType.FF));
        i.setSupplierId(s.getId());
        i.setSupplierInvoiceNumber(req.supplierInvoiceNumber().trim());
        i.setInvoiceDate(req.invoiceDate());
        i.setDueDate(req.dueDate() != null ? req.dueDate() : req.invoiceDate().plusDays(s.getPaymentTermsDays()));
        i.setPeriodFrom(req.periodFrom());
        i.setPeriodTo(req.periodTo());
        i.setTotalHt(req.totalHt());
        i.setTotalVat(req.totalVat());
        i.setTotalTtc(req.totalHt() + req.totalVat());
        i.setDeliveryIds(ids);
        i.setDeliveriesTotal(deliveriesTotal);
        i.setAttachmentMediaId(req.attachmentMediaId());
        i.setNotes(req.notes());
        invoices.save(i);
        audit.record("SUPPLIER_INVOICE_RECORDED", "SupplierInvoice", i.getId(), Map.of("number", i.getNumber(),
                "supplier", s.getName(), "total", i.getTotalTtc(), "deliveries", ids.size(),
                "gap", i.getTotalTtc() - deliveriesTotal));
        return get(i.getId());
    }

    /** Le n° de facture du fournisseur n'est pas déjà pris par une autre facture (non annulée). */
    public void checkNumberFree(Supplier s, String number, UUID except) {
        invoices.findBySupplierIdAndSupplierInvoiceNumberIgnoreCaseAndStatusNot(s.getId(), number, SupplierInvoiceStatus.CANCELLED)
                .stream().filter(i -> !i.getId().equals(except)).findFirst().ifPresent(i -> {
                    throw new ApiException(ErrorCode.CONFLICT, "La facture n° " + number + " de " + s.getName()
                            + " est déjà enregistrée (" + i.getNumber() + " du " + i.getInvoiceDate()
                            + ") : vérifiez le numéro, ou modifiez l'achat concerné");
                });
    }

    /** Facture (non annulée) à laquelle un BL est rattaché. */
    @Transactional(readOnly = true)
    public java.util.Optional<SupplierInvoice> invoiceOfDelivery(UUID deliveryId) {
        return invoices.findByStatusNot(SupplierInvoiceStatus.CANCELLED).stream()
                .filter(i -> i.getDeliveryIds() != null && i.getDeliveryIds().contains(deliveryId)).findFirst();
    }

    /**
     * Facture d'un BL validé : celle qui le porte déjà, sinon une facture créée pour ce seul BL (n° du BL du
     * fournisseur, ou n° interne du BL si celui-ci est déjà pris), datée du jour de livraison, aux totaux du BL.
     */
    @Transactional
    public SupplierInvoice invoiceForDelivery(UUID deliveryId) {
        SupplierInvoice existing = invoiceOfDelivery(deliveryId).orElse(null);
        if (existing != null) {
            return existing;
        }
        Delivery d = deliveries.findById(deliveryId).orElseThrow(() -> ApiException.notFound("BL"));
        if (d.getStatus() != DeliveryStatus.VALIDATED) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "BL " + d.getNumber() + " non validé");
        }
        Supplier s = supplierService.load(d.getSupplierId());
        String ref = d.getSupplierReference() == null ? "" : d.getSupplierReference().trim();
        String number = ref.isEmpty() || invoices.existsBySupplierIdAndSupplierInvoiceNumberIgnoreCaseAndStatusNot(s.getId(),
                ref, SupplierInvoiceStatus.CANCELLED) ? d.getNumber() : ref;
        LocalDate date = d.getDeliveredOn() != null ? d.getDeliveredOn() : LocalDate.now();
        return load(create(new SupplierInvoiceRequest(s.getId(), number, date, null, null, null, d.getTotalHt(),
                d.getTotalVat(), List.of(d.getId()), false, null, null)).id());
    }

    /** Paiement d'une facture et ce que deviendra ce paiement si l'achat est supprimé. */
    public record PaymentUndo(UUID id, LocalDate date, String method, long amount, String reference, String effect,
                              String blocker) {
    }

    /** Facture d'un achat et ses paiements, avec ce qui empêche la suppression de l'achat (s'il y a lieu). */
    public record DeliveryInvoiceUndo(UUID invoiceId, String invoiceNumber, long totalTtc, long paidAmount,
                                      List<PaymentUndo> payments, List<String> blockers) {
    }

    /** Ce que la suppression d'un achat fera de sa facture et de ses paiements (aucune écriture). */
    @Transactional(readOnly = true)
    public java.util.Optional<DeliveryInvoiceUndo> undoPlan(UUID deliveryId) {
        return invoiceOfDelivery(deliveryId).map(i -> {
            List<String> blockers = new ArrayList<>();
            if (i.getDeliveryIds().size() > 1) {
                blockers.add("La facture " + i.getSupplierInvoiceNumber() + " regroupe " + i.getDeliveryIds().size()
                        + " BL : retirez d'abord ce BL de la facture (Finance › Factures fournisseurs)");
            }
            List<PaymentUndo> list = new ArrayList<>();
            for (SupplierPayment p : payments.findByInvoiceIdOrderByPaymentDate(i.getId())) {
                String effect;
                String blocker = null;
                SupplierSettlement group = p.getSettlementId() == null ? null : settlements.findById(p.getSettlementId()).orElse(null);
                if (group != null) {
                    // un seul chèque ou virement pour plusieurs factures : on ne le défait pas pour un seul BL
                    blocker = "Payé par le règlement groupé " + group.getNumber()
                            + (group.getSupplierInvoiceNumber() == null ? "" : " (facture " + group.getSupplierInvoiceNumber() + ")")
                            + " avec d'autres BL : annulez d'abord ce règlement (Factures fournisseurs › Règlements groupés)";
                    blockers.add(blocker);
                    list.add(new PaymentUndo(p.getId(), p.getPaymentDate(), p.getMethod().name(), p.getAmount(), p.getReference(),
                            "Part du règlement groupé " + group.getNumber(), blocker));
                    continue;
                }
                switch (p.getMethod()) {
                    case CHEQUE -> {
                        Cheque c = p.getChequeId() == null ? null : treasury.cheque(p.getChequeId());
                        if (c != null && c.getStatus() == com.igspharma.finance.domain.FinanceEnums.ChequeStatus.CASHED) {
                            blocker = "Chèque n° " + c.getNumber() + " déjà encaissé : il ne peut plus être annulé";
                            effect = "Chèque encaissé";
                        } else {
                            effect = c == null ? "Paiement retiré" : "Chèque n° " + c.getNumber() + " annulé (montant recrédité sur le compte)";
                        }
                    }
                    case TRANSFER -> effect = "Virement contre-passé : montant recrédité sur le compte";
                    default -> effect = "Paiement retiré";
                }
                if (blocker != null) {
                    blockers.add(blocker);
                }
                list.add(new PaymentUndo(p.getId(), p.getPaymentDate(), p.getMethod().name(), p.getAmount(), p.getReference(),
                        effect, blocker));
            }
            return new DeliveryInvoiceUndo(i.getId(), i.getSupplierInvoiceNumber(), i.getTotalTtc(), i.getPaidAmount(),
                    list, blockers);
        });
    }

    /**
     * Achat supprimé : sa facture est annulée et ses paiements retirés (chèque non encaissé annulé, virement
     * contre-passé sur le compte, autres moyens retirés) ; le journal d'audit garde le détail de chaque paiement.
     * Refusé si la facture regroupe d'autres BL ou si un chèque a déjà été encaissé.
     */
    @Transactional
    public DeliveryInvoiceUndo undoForDeletedDelivery(UUID deliveryId, String deliveryNumber, String reason) {
        DeliveryInvoiceUndo plan = undoPlan(deliveryId).orElse(null);
        if (plan == null) {
            return null;
        }
        if (!plan.blockers().isEmpty()) {
            throw new ApiException(ErrorCode.CONFLICT, String.join(" ; ", plan.blockers()));
        }
        SupplierInvoice i = load(plan.invoiceId());
        Supplier s = supplierService.load(i.getSupplierId());
        String why = "Achat " + deliveryNumber + " supprimé : " + reason;
        for (SupplierPayment p : payments.findByInvoiceIdOrderByPaymentDate(i.getId())) {
            if (p.getMethod() == SupplierPaymentMethod.CHEQUE && p.getChequeId() != null) {
                Cheque c = treasury.cheque(p.getChequeId());
                if (c != null && c.getStatus() == com.igspharma.finance.domain.FinanceEnums.ChequeStatus.ISSUED) {
                    treasury.cancelCheque(c.getId(), why.length() > 300 ? why.substring(0, 300) : why);
                }
            } else if (p.getMethod() == SupplierPaymentMethod.TRANSFER && p.getBankAccountId() != null) {
                treasury.bankTx(treasury.account(p.getBankAccountId()), LocalDate.now(), BankTxType.SUPPLIER_PAYMENT,
                        p.getAmount(), "Annulation virement " + s.getName() + " - facture " + i.getSupplierInvoiceNumber()
                                + " (achat " + deliveryNumber + " supprimé)", p.getReference(), null, "SUPPLIER_INVOICE", i.getId());
            }
            payments.delete(p);
        }
        i.setPaidAmount(0);
        i.setStatus(SupplierInvoiceStatus.CANCELLED);
        String notes = (i.getNotes() == null ? "" : i.getNotes() + " — ") + why;
        i.setNotes(notes.length() > 1000 ? notes.substring(0, 1000) : notes);
        invoices.save(i);
        audit.record("SUPPLIER_INVOICE_CANCELLED", "SupplierInvoice", i.getId(), Map.of("number", i.getNumber(),
                "supplierInvoiceNumber", i.getSupplierInvoiceNumber(), "reason", why,
                "paymentsRemoved", plan.payments().stream().map(p -> p.method() + " " + p.amount() + " du " + p.date()
                        + (p.reference() == null ? "" : " (" + p.reference() + ")")).toList()));
        return plan;
    }

    /**
     * Achat restauré depuis la corbeille : la facture annulée à sa suppression est rouverte (à payer, montant du BL) si
     * son n° est toujours libre. Les paiements retirés à la suppression ne sont pas recréés : ils sont à ressaisir.
     *
     * @return n° de la facture rouverte, ou null (pas de facture, ou n° repris entre-temps)
     */
    @Transactional
    public String reopenForRestoredDelivery(UUID deliveryId, String deliveryNumber, long totalHt, long totalVat) {
        SupplierInvoice i = invoices.findByStatusIn(List.of(SupplierInvoiceStatus.CANCELLED)).stream()
                .filter(x -> x.getDeliveryIds() != null && x.getDeliveryIds().contains(deliveryId))
                .max(java.util.Comparator.comparing(SupplierInvoice::getInvoiceDate, java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())))
                .orElse(null);
        if (i == null) {
            return null;
        }
        try {
            checkNumberFree(supplierService.load(i.getSupplierId()), i.getSupplierInvoiceNumber(), i.getId());
        } catch (ApiException e) {
            return null;
        }
        i.setTotalHt(totalHt);
        i.setTotalVat(totalVat);
        i.setTotalTtc(totalHt + totalVat);
        i.setDeliveriesTotal(totalHt + totalVat);
        i.setPaidAmount(0);
        i.setStatus(SupplierInvoiceStatus.UNPAID);
        String notes = (i.getNotes() == null ? "" : i.getNotes() + " — ") + "Rouverte : achat " + deliveryNumber + " restauré";
        i.setNotes(notes.length() > 1000 ? notes.substring(0, 1000) : notes);
        invoices.save(i);
        audit.record("SUPPLIER_INVOICE_REOPENED", "SupplierInvoice", i.getId(), Map.of("number", i.getNumber(),
                "supplierInvoiceNumber", i.getSupplierInvoiceNumber(), "delivery", deliveryNumber));
        return i.getSupplierInvoiceNumber();
    }

    /**
     * BL corrigé (prix, quantité, TVA) : la facture qui ne porte que ce BL et dont le montant était celui du BL suit les
     * nouveaux totaux, tant que ses paiements ne dépassent pas le nouveau montant.
     *
     * @return null si rien à faire ; sinon un message pour l'écran (facture mise à jour, ou à vérifier)
     */
    @Transactional
    public String syncDeliveryTotals(UUID deliveryId, long oldTtc, long totalHt, long totalVat) {
        SupplierInvoice i = invoiceOfDelivery(deliveryId).orElse(null);
        long ttc = totalHt + totalVat;
        if (i == null || i.isOpeningBalance() || oldTtc == ttc) {
            return null;
        }
        if (i.getDeliveryIds().size() != 1 || i.getTotalTtc() != oldTtc) {
            return "Facture " + i.getSupplierInvoiceNumber() + " inchangée (montant saisi à part) : vérifiez-la";
        }
        if (i.getPaidAmount() > ttc) {
            return "Facture " + i.getSupplierInvoiceNumber() + " déjà payée " + i.getPaidAmount() + " F, plus que le nouveau total "
                    + ttc + " F : régularisez avec le fournisseur (avoir)";
        }
        long before = i.getTotalTtc();
        i.setTotalHt(totalHt);
        i.setTotalVat(totalVat);
        i.setTotalTtc(ttc);
        i.setDeliveriesTotal(ttc);
        i.setStatus(i.getPaidAmount() == 0 ? SupplierInvoiceStatus.UNPAID
                : i.getPaidAmount() >= ttc ? SupplierInvoiceStatus.PAID : SupplierInvoiceStatus.PARTIAL);
        invoices.save(i);
        audit.record("SUPPLIER_INVOICE_RESYNCED", "SupplierInvoice", i.getId(), Map.of("number", i.getNumber(),
                "before", before, "after", ttc));
        return "Facture " + i.getSupplierInvoiceNumber() + " mise à jour : " + ttc + " F";
    }

    /** Corrige le n° de facture du fournisseur (saisi après coup ou mal saisi). */
    @Transactional
    public SupplierInvoiceResponse renumber(UUID invoiceId, String number) {
        SupplierInvoice i = load(invoiceId);
        String n = number == null ? "" : number.trim();
        if (n.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "N° de facture obligatoire");
        }
        if (n.equals(i.getSupplierInvoiceNumber())) {
            return get(invoiceId);
        }
        if (i.getStatus() == SupplierInvoiceStatus.CANCELLED) {
            throw new ApiException(ErrorCode.CONFLICT, "Facture annulée");
        }
        checkNumberFree(supplierService.load(i.getSupplierId()), n, i.getId());
        String before = i.getSupplierInvoiceNumber();
        i.setSupplierInvoiceNumber(n);
        invoices.save(i);
        audit.record("SUPPLIER_INVOICE_RENUMBERED", "SupplierInvoice", i.getId(), Map.of("number", i.getNumber(),
                "before", before, "after", n));
        return get(invoiceId);
    }

    /**
     * Corrige la facture telle que le fournisseur l'a émise : sa TVA (le TTC ne change pas, le HT suit), son n° et son
     * échéance. Les montants dus et payés ne bougent pas ; les règlements groupés qui la couvrent suivent (HT / TVA).
     * La TVA des déclarations et de la comptabilité reste celle des BL : la réponse le signale quand elles diffèrent.
     */
    @Transactional
    public FinanceDtos.SupplierInvoiceEditResponse edit(UUID invoiceId, FinanceDtos.SupplierInvoiceEditRequest req) {
        SupplierInvoice i = load(invoiceId);
        if (i.getStatus() == SupplierInvoiceStatus.CANCELLED) {
            throw new ApiException(ErrorCode.CONFLICT, "Facture annulée : rien à corriger");
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        if (req.supplierInvoiceNumber() != null) {
            String n = req.supplierInvoiceNumber().trim();
            if (n.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "N° de facture obligatoire");
            }
            if (!n.equals(i.getSupplierInvoiceNumber())) {
                checkNumberFree(supplierService.load(i.getSupplierId()), n, i.getId());
                changes.put("numberBefore", i.getSupplierInvoiceNumber());
                changes.put("numberAfter", n);
                i.setSupplierInvoiceNumber(n);
            }
        }
        if (req.totalVat() != null && req.totalVat() != i.getTotalVat()) {
            long vat = req.totalVat();
            if (vat > i.getTotalTtc()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "TVA de " + vat + " F supérieure au total de la facture ("
                        + i.getTotalTtc() + " F TTC)");
            }
            if (i.isOpeningBalance()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Solde fournisseur repris à l'ouverture : il n'a pas de TVA");
            }
            long delta = vat - i.getTotalVat();
            changes.put("vatBefore", i.getTotalVat());
            changes.put("vatAfter", vat);
            i.setTotalVat(vat);
            i.setTotalHt(i.getTotalTtc() - vat);
            for (SupplierSettlement st : settlements.search(i.getSupplierId(), Pageable.unpaged())) {
                if (SupplierSettlement.ACTIVE.equals(st.getStatus()) && st.getInvoiceIds().contains(i.getId())) {
                    st.setTotalVat(st.getTotalVat() + delta);
                    st.setTotalHt(st.getTotalHt() - delta);
                    settlements.save(st);
                }
            }
        }
        if (req.dueDate() != null && !req.dueDate().equals(i.getDueDate())) {
            if (req.dueDate().isBefore(i.getInvoiceDate())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "L'échéance ne peut pas précéder la date de la facture ("
                        + i.getInvoiceDate().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ")");
            }
            changes.put("dueBefore", String.valueOf(i.getDueDate()));
            changes.put("dueAfter", req.dueDate().toString());
            i.setDueDate(req.dueDate());
        }
        if (!changes.isEmpty()) {
            invoices.save(i);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("number", i.getNumber());
            details.putAll(changes);
            audit.record("SUPPLIER_INVOICE_EDITED", "SupplierInvoice", i.getId(), details);
        }
        return new FinanceDtos.SupplierInvoiceEditResponse(get(invoiceId), vatNote(i));
    }

    /** La TVA retenue par les déclarations vient des BL : avertit quand celle de la facture en diffère. */
    private String vatNote(SupplierInvoice i) {
        if (i.isOpeningBalance()) {
            return null;
        }
        if (i.getDeliveryIds().isEmpty()) {
            return i.getTotalVat() > 0 ? "Facture hors commande : sa TVA n'entre pas dans la déclaration de TVA, qui reprend "
                    + "la TVA des BL et des dépenses" : null;
        }
        long blVat = deliveries.findAllById(i.getDeliveryIds()).stream().mapToLong(Delivery::getTotalVat).sum();
        return blVat == i.getTotalVat() ? null : "TVA des BL : " + blVat + " F. Déclarations de TVA et comptabilité retiennent "
                + "celle des BL : si elle est fausse, corrigez la ligne du BL (bouton « Corriger » du BL)";
    }

    /** Solde d'ouverture d'un fournisseur (import des états financiers). */
    @Transactional
    public SupplierInvoice openingBalance(Supplier s, long amount, LocalDate date) {
        SupplierInvoice i = new SupplierInvoice();
        i.setNumber(numbers.next(DocumentNumberService.DocType.FF));
        i.setSupplierId(s.getId());
        i.setSupplierInvoiceNumber("OUVERTURE-" + date);
        i.setInvoiceDate(date);
        i.setDueDate(date);
        i.setTotalTtc(amount);
        i.setTotalHt(amount);
        i.setOpeningBalance(true);
        i.setNotes("Solde d'ouverture");
        return invoices.save(i);
    }

    @Transactional
    public SupplierInvoiceResponse pay(UUID invoiceId, SupplierPaymentRequest req) {
        SupplierInvoice i = load(invoiceId);
        if (i.getStatus() == SupplierInvoiceStatus.PAID || i.getStatus() == SupplierInvoiceStatus.CANCELLED) {
            throw new ApiException(ErrorCode.CONFLICT, "Facture déjà réglée ou annulée");
        }
        long remaining = i.getTotalTtc() - i.getPaidAmount();
        if (req.amount() > remaining) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Montant supérieur au reste dû (" + remaining + ")");
        }
        Supplier s = supplierService.load(i.getSupplierId());
        LocalDate date = req.paymentDate() == null ? LocalDate.now() : req.paymentDate();
        SupplierPayment p = new SupplierPayment();
        p.setId(UUID.randomUUID());
        p.setSupplierId(s.getId());
        p.setInvoiceId(i.getId());
        p.setPaymentDate(date);
        p.setAmount(req.amount());
        p.setMethod(req.method());
        p.setReference(req.reference());
        p.setCreatedBy(TenantContext.actorName());
        if (req.method() == SupplierPaymentMethod.CHEQUE || req.method() == SupplierPaymentMethod.TRANSFER) {
            BankAccount a = treasury.accountOrDefault(req.bankAccountId());
            p.setBankAccountId(a.getId());
            if (req.method() == SupplierPaymentMethod.CHEQUE) {
                Cheque c = treasury.issue(a, req.chequeNumber(), date, s.getName(), req.amount(),
                        "Règlement facture " + i.getSupplierInvoiceNumber(), "SUPPLIER_INVOICE", i.getId());
                p.setChequeId(c.getId());
            } else {
                treasury.bankTx(a, date, BankTxType.SUPPLIER_PAYMENT, -req.amount(), "Virement " + s.getName() + " - facture "
                        + i.getSupplierInvoiceNumber(), req.reference(), null, "SUPPLIER_INVOICE", i.getId());
            }
        }
        payments.save(p);
        i.setPaidAmount(i.getPaidAmount() + req.amount());
        i.setStatus(i.getPaidAmount() >= i.getTotalTtc() ? SupplierInvoiceStatus.PAID : SupplierInvoiceStatus.PARTIAL);
        invoices.save(i);
        audit.record("SUPPLIER_INVOICE_PAID", "SupplierInvoice", i.getId(), Map.of("number", i.getNumber(),
                "amount", req.amount(), "method", req.method().name()));
        return get(i.getId());
    }

    @Transactional
    public SupplierInvoiceResponse cancel(UUID invoiceId) {
        SupplierInvoice i = load(invoiceId);
        if (i.getPaidAmount() > 0 || i.getStatus() == SupplierInvoiceStatus.CANCELLED) {
            throw new ApiException(ErrorCode.CONFLICT, "Facture déjà (partiellement) réglée ou annulée");
        }
        i.setStatus(SupplierInvoiceStatus.CANCELLED);
        invoices.save(i);
        audit.record("SUPPLIER_INVOICE_CANCELLED", "SupplierInvoice", i.getId(), Map.of("number", i.getNumber()));
        return get(invoiceId);
    }

    @Transactional(readOnly = true)
    public SupplierInvoiceResponse get(UUID id) {
        SupplierInvoice i = load(id);
        return toResponse(i, suppliers.findById(i.getSupplierId()).map(Supplier::getName).orElse(""),
                payments.findByInvoiceIdOrderByPaymentDate(id));
    }

    @Transactional(readOnly = true)
    public PageResponse<SupplierInvoiceResponse> search(UUID supplierId, SupplierInvoiceStatus status, Pageable pageable) {
        Map<UUID, String> names = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        return PageResponse.of(invoices.search(supplierId, status, pageable),
                i -> toResponse(i, names.get(i.getSupplierId()), List.of()));
    }

    /** Dettes par fournisseur : factures restant dues (dont échues) et BL validés non encore facturés. */
    @Transactional(readOnly = true)
    public List<FinanceDtos.SupplierDebt> debts() {
        LocalDate today = LocalDate.now();
        Set<UUID> invoiced = invoicedDeliveries();
        Map<UUID, long[]> by = new LinkedHashMap<>();
        for (SupplierInvoice i : invoices.findByStatusIn(List.of(SupplierInvoiceStatus.UNPAID, SupplierInvoiceStatus.PARTIAL))) {
            long[] v = by.computeIfAbsent(i.getSupplierId(), k -> new long[3]);
            long remaining = i.getTotalTtc() - i.getPaidAmount();
            v[0] += remaining;
            if (i.getDueDate() != null && i.getDueDate().isBefore(today)) {
                v[1] += remaining;
            }
        }
        for (Delivery d : deliveries.search(DeliveryStatus.VALIDATED, null, null, null, Pageable.unpaged())) {
            if (!invoiced.contains(d.getId())) {
                by.computeIfAbsent(d.getSupplierId(), k -> new long[3])[2] += d.getTotalTtc();
            }
        }
        Map<UUID, String> names = suppliers.findAll().stream().collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        return by.entrySet().stream().map(e -> new FinanceDtos.SupplierDebt(e.getKey(), names.get(e.getKey()), e.getValue()[0],
                e.getValue()[1], e.getValue()[2])).toList();
    }

    Set<UUID> invoicedDeliveries() {
        Set<UUID> out = new HashSet<>();
        invoices.findByStatusNot(SupplierInvoiceStatus.CANCELLED).forEach(i -> out.addAll(i.getDeliveryIds()));
        return out;
    }

    private SupplierInvoice load(UUID id) {
        return invoices.findById(id).orElseThrow(() -> ApiException.notFound("Facture fournisseur"));
    }

    private static SupplierInvoiceResponse toResponse(SupplierInvoice i, String supplierName, List<SupplierPayment> ps) {
        return new SupplierInvoiceResponse(i.getId(), i.getNumber(), i.getSupplierId(), supplierName,
                i.getSupplierInvoiceNumber(), i.getInvoiceDate(), i.getDueDate(), i.getPeriodFrom(), i.getPeriodTo(),
                i.getTotalHt(), i.getTotalVat(), i.getTotalTtc(), i.getPaidAmount(), i.getTotalTtc() - i.getPaidAmount(),
                i.getStatus(), i.getDeliveryIds(), i.getDeliveriesTotal(),
                i.getDeliveryIds().isEmpty() ? 0 : i.getTotalTtc() - i.getDeliveriesTotal(), i.isOpeningBalance(),
                i.getAttachmentMediaId(), i.getNotes(),
                ps.stream().map(p -> new SupplierPaymentResponse(p.getId(), p.getInvoiceId(), p.getPaymentDate(), p.getAmount(),
                        p.getMethod(), p.getBankAccountId(), p.getChequeId(), p.getReference(), p.getCreatedBy(),
                        p.getSettlementId())).toList());
    }
}
