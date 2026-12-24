package com.igspharma.purchasing;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.PayablesService;
import com.igspharma.finance.domain.SupplierInvoice;
import com.igspharma.iam.User;
import com.igspharma.purchasing.PurchasingDtos.DeliveryRequest;
import com.igspharma.purchasing.PurchasingDtos.DeliveryResponse;
import com.igspharma.purchasing.PurchasingDtos.PurchaseEntryRequest;
import com.igspharma.purchasing.domain.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Achat saisi en une fois (écran « Achats ») : BL, entrée en stock des lignes complètes, facture du fournisseur et
 * paiement éventuel, dans une seule transaction. Si une étape est refusée (n° de facture déjà pris, compte bancaire
 * manquant…), rien n'est enregistré : pas de stock entré sans facture, pas de brouillon qui bloque la nouvelle saisie.
 * Les lignes sans péremption valide sont enregistrées en attente de complétion, hors stock.
 */
@Service
@RequiredArgsConstructor
public class PurchaseEntryService {

    private final DeliveryService deliveries;
    private final SupplierService suppliers;
    private final PayablesService payables;
    private final com.igspharma.audit.AuditService audit;
    private final com.igspharma.notification.NotificationService notifications;
    private final com.igspharma.iam.UserRepository users;
    private final com.igspharma.pos.ApprovalService approvals;

    @Transactional
    public DeliveryResponse record(PurchaseEntryRequest req) {
        Supplier s = suppliers.load(req.supplierId());
        String invoiceNo = blankToNull(req.invoiceNumber());
        LocalDate date = req.deliveredOn() == null ? LocalDate.now() : req.deliveredOn();
        long paid = req.payment() == null ? 0 : req.payment().amount();
        if (paid > 0 && !hasAuthority("PERM_finance:write")) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Enregistrer un paiement demande le droit de saisie en finance");
        }
        if (invoiceNo != null) {
            payables.checkNumberFree(s, invoiceNo, null);
        }
        DeliveryResponse d = deliveries.create(new DeliveryRequest(s.getId(), req.orderId(), invoiceNo, date, req.notes(), req.lines()));
        d = deliveries.validate(d.id(), new PurchasingDtos.ValidateRequest(false, true, req.storeMode()));
        if (invoiceNo != null || paid > 0) {
            if (paid > d.totalTtc()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Paiement (" + paid + ") supérieur au total de l'achat ("
                        + d.totalTtc() + ")");
            }
            FinanceDtos.SupplierInvoiceResponse inv = payables.create(new FinanceDtos.SupplierInvoiceRequest(s.getId(),
                    invoiceNo != null ? invoiceNo : d.number(), date, null, null, null, d.totalHt(), d.totalVat(),
                    List.of(d.id()), false, null, req.notes()));
            if (paid > 0) {
                FinanceDtos.SupplierPaymentRequest p = req.payment();
                payables.pay(inv.id(), new FinanceDtos.SupplierPaymentRequest(p.paymentDate() == null ? date : p.paymentDate(),
                        p.amount(), p.method(), p.bankAccountId(), p.chequeNumber(), p.reference()));
            }
        }
        return d;
    }

    /**
     * Modifie un achat enregistré : n° de facture du fournisseur (référence du BL et facture rattachée) et notes.
     * Le n° reste unique par fournisseur.
     */
    @Transactional
    public DeliveryResponse update(UUID deliveryId, PurchasingDtos.PurchaseUpdateRequest req) {
        DeliveryResponse current = deliveries.get(deliveryId);
        Supplier s = suppliers.load(current.supplierId());
        String invoiceNo = blankToNull(req.invoiceNumber());
        SupplierInvoice inv = payables.invoiceOfDelivery(deliveryId).orElse(null);
        if (invoiceNo != null) {
            payables.checkNumberFree(s, invoiceNo, inv == null ? null : inv.getId());
        }
        DeliveryResponse d = deliveries.updateHeader(deliveryId, invoiceNo, blankToNull(req.notes()));
        if (inv != null && invoiceNo != null) {
            payables.renumber(inv.getId(), invoiceNo);
        }
        return d;
    }

    /** Correction d'une ligne d'un BL enregistré, puis facture du fournisseur alignée sur les nouveaux totaux. */
    @Transactional
    public PurchasingDtos.CorrectedLine correctLine(UUID deliveryId, UUID lineId, PurchasingDtos.CorrectLineRequest req) {
        long before = deliveries.get(deliveryId).totalTtc();
        DeliveryResponse d = deliveries.correctLine(deliveryId, lineId, req);
        String note = payables.syncDeliveryTotals(deliveryId, before, d.totalHt(), d.totalVat());
        return new PurchasingDtos.CorrectedLine(d, note);
    }

    /** Produits oubliés ajoutés à un BL enregistré, puis facture du fournisseur alignée sur les nouveaux totaux. */
    @Transactional
    public PurchasingDtos.CorrectedLine addLines(UUID deliveryId, PurchasingDtos.AddLinesRequest req) {
        long before = deliveries.get(deliveryId).totalTtc();
        DeliveryResponse d = deliveries.addRecordedLines(deliveryId, req);
        String note = payables.syncDeliveryTotals(deliveryId, before, d.totalHt(), d.totalVat());
        return new PurchasingDtos.CorrectedLine(d, note);
    }

    /**
     * Complète les lignes en attente d'un BL enregistré. Quantités, prix cession ou TVA changés : la ligne est d'abord
     * corrigée (totaux, facture non réglée, titulaire prévenu), puis elle entre en stock ; tout ou rien.
     */
    @Transactional
    public DeliveryResponse complete(UUID deliveryId, PurchasingDtos.CompleteRequest req) {
        java.util.Map<UUID, PurchasingDtos.DeliveryLineResponse> byId = new java.util.HashMap<>();
        deliveries.get(deliveryId).lines().forEach(l -> byId.put(l.id(), l));
        for (PurchasingDtos.CompleteLineRequest r : req.lines()) {
            PurchasingDtos.DeliveryLineResponse l = byId.get(r.lineId());
            if (l != null && l.awaitingCompletion() && (r.quantity() != null && r.quantity() != l.quantity()
                    || r.freeQuantity() != null && r.freeQuantity() != l.freeQuantity()
                    || r.unitPrice() != null && r.unitPrice() != l.unitPrice()
                    || r.vatRate() != null && r.vatRate().compareTo(l.vatRate()) != 0)) {
                correctLine(deliveryId, r.lineId(), new PurchasingDtos.CorrectLineRequest(r.quantity(), r.freeQuantity(), null,
                        null, null, "Complétion de la ligne en attente", r.unitPrice(), r.vatRate(), null, null, null));
            }
        }
        return deliveries.complete(deliveryId, req);
    }

    // ------------------------------------------------------------------ corbeille

    @Transactional(readOnly = true)
    public List<PurchasingDtos.TrashedDelivery> trash() {
        return deliveries.trash();
    }

    /**
     * Restaure un achat de la corbeille (même droit que la suppression : « Supprimer un achat », ou validation par PIN
     * d'un utilisateur qui l'a) : stock remis, commande remise à jour, facture rouverte si son n° est libre. Les
     * paiements retirés à la suppression sont à ressaisir. Le titulaire est prévenu.
     */
    @Transactional
    public PurchasingDtos.RestoreResult restore(UUID deliveryId, String approvalToken) {
        String approverId = hasAuthority("PERM_purchase:delete") ? null
                : approvals.require(approvalToken, "purchase:delete").approverId();
        String approverName = approverId == null ? null
                : users.findById(UUID.fromString(approverId)).map(User::fullName).orElse(approverId);
        List<java.util.Map<String, Object>> back = deliveries.restoreRecorded(deliveryId);
        DeliveryResponse d = deliveries.get(deliveryId);
        String invoice = null;
        String note = null;
        if (d.status() == com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus.VALIDATED) {
            invoice = payables.reopenForRestoredDelivery(deliveryId, d.number(), d.totalHt(), d.totalVat());
            note = invoice == null ? null : "Facture " + invoice + " rouverte (à payer) : ressaisissez les paiements éventuels";
        }
        java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("number", d.number());
        details.put("supplier", d.supplierName());
        details.put("status", d.status().name());
        details.put("stockBack", back);
        if (invoice != null) {
            details.put("invoice", invoice);
        }
        if (approverName != null) {
            details.put("approvedBy", approverName);
        }
        audit.record("PURCHASE_RESTORED", "Delivery", deliveryId, details);
        java.util.UUID actor = com.igspharma.common.tenant.TenantContext.actorId();
        String body = com.igspharma.common.tenant.TenantContext.actorName() + " · " + d.supplierName()
                + (d.supplierReference() == null ? "" : " n° " + d.supplierReference()) + " · " + d.totalTtc() + " F"
                + (approverName == null ? "" : " · validé par " + approverName)
                + (back.isEmpty() ? "" : " · stock remis : " + back.stream().map(m -> m.get("product") + " +" + m.get("boxes"))
                .collect(java.util.stream.Collectors.joining(", ")));
        for (User u : users.findAll()) {
            if (u.getStatus() == User.Status.ACTIVE && !u.getId().equals(actor)
                    && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()))) {
                notifications.notifyUser(u.getId(), "PURCHASE_DELETED", "Achat restauré · " + d.number(),
                        body.length() > 1000 ? body.substring(0, 997) + "..." : body, "/purchasing?tab=purchases");
            }
        }
        return new PurchasingDtos.RestoreResult(d.id(), d.number(), d.status().name(), back, invoice, note);
    }

    // ------------------------------------------------------------------ suppression

    /** Récapitulatif d'un achat avant suppression : lignes et stock avant / après, facture, paiements, blocages. */
    @Transactional(readOnly = true)
    public PurchasingDtos.PurchaseDeletionPreview deletionPreview(UUID deliveryId) {
        DeliveryResponse d = deliveries.get(deliveryId);
        List<String> blockers = new java.util.ArrayList<>();
        if (d.status() == com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus.CANCELLED) {
            blockers.add("Achat déjà supprimé");
        }
        var undo = payables.undoPlan(deliveryId).orElse(null);
        if (undo != null) {
            blockers.addAll(undo.blockers());
        }
        return new PurchasingDtos.PurchaseDeletionPreview(d.id(), d.number(), d.supplierName(), d.supplierReference(),
                d.deliveredOn(), d.totalHt(), d.totalVat(), d.totalTtc(), d.validatedBy(), d.validatedAt(), d.notes(),
                deliveries.deletionLines(deliveryId), undo == null ? null : undo.invoiceNumber(),
                undo == null ? 0 : undo.totalTtc(), undo == null ? 0 : undo.paidAmount(),
                undo == null ? List.of() : undo.payments(), blockers);
    }

    /**
     * Supprime un achat enregistré (droit « Supprimer un achat », titulaire par défaut) : stock retiré (stock négatif
     * si les produits ont déjà été vendus), facture annulée, paiements retirés ; le titulaire est prévenu quand un autre
     * utilisateur supprime un achat. Tout ou rien.
     */
    @Transactional
    public PurchasingDtos.PurchaseDeletionPreview delete(UUID deliveryId, String reason, String approvalToken) {
        String why = blankToNull(reason);
        if (why == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le motif de la suppression");
        }
        // sans le droit « Supprimer un achat » : validation (identifiant + PIN) d'un utilisateur qui l'a, le titulaire par défaut
        String approverId = hasAuthority("PERM_purchase:delete") ? null
                : approvals.require(approvalToken, "purchase:delete").approverId();
        String approverName = approverId == null ? null
                : users.findById(UUID.fromString(approverId)).map(User::fullName).orElse(approverId);
        PurchasingDtos.PurchaseDeletionPreview before = deletionPreview(deliveryId);
        if (!before.blockers().isEmpty()) {
            throw new ApiException(ErrorCode.CONFLICT, String.join(" ; ", before.blockers()));
        }
        payables.undoForDeletedDelivery(deliveryId, before.number(), why);
        List<java.util.Map<String, Object>> out = deliveries.deleteRecorded(deliveryId, why);
        java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("number", before.number());
        details.put("supplier", before.supplierName());
        details.put("reference", before.supplierReference() == null ? "" : before.supplierReference());
        details.put("deliveredOn", String.valueOf(before.deliveredOn()));
        details.put("totalTtc", before.totalTtc());
        details.put("reason", why);
        details.put("stockOut", out);
        details.put("paymentsRemoved", before.payments().size());
        if (approverName != null) {
            details.put("approvedBy", approverName);
        }
        audit.record("PURCHASE_DELETED", "Delivery", deliveryId, details);
        notifyOwners(before, why, out, approverName);
        return before;
    }

    /** Achat supprimé par un autre utilisateur que le titulaire : le titulaire est prévenu. */
    private void notifyOwners(PurchasingDtos.PurchaseDeletionPreview d, String why, List<java.util.Map<String, Object>> out,
                              String approverName) {
        java.util.UUID actor = com.igspharma.common.tenant.TenantContext.actorId();
        String stockOut = out.stream().map(m -> m.get("product") + " −" + m.get("boxes")).collect(java.util.stream.Collectors.joining(", "));
        String body = com.igspharma.common.tenant.TenantContext.actorName() + " · " + d.supplierName()
                + (d.supplierReference() == null ? "" : " n° " + d.supplierReference()) + " du " + d.deliveredOn()
                + " · " + d.totalTtc() + " F · motif : " + why + (approverName == null ? "" : " · validé par " + approverName)
                + (stockOut.isEmpty() ? "" : " · stock retiré : " + stockOut);
        for (User u : users.findAll()) {
            if (u.getStatus() == User.Status.ACTIVE && !u.getId().equals(actor)
                    && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()))) {
                notifications.notifyUser(u.getId(), "PURCHASE_DELETED", "Achat supprimé · " + d.number(),
                        body.length() > 1000 ? body.substring(0, 997) + "..." : body, "/purchasing?tab=purchases");
            }
        }
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static boolean hasAuthority(String authority) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream().anyMatch(g -> authority.equals(g.getAuthority()));
    }
}
