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
        DeliveryResponse d = deliveries.create(new DeliveryRequest(s.getId(), null, invoiceNo, date, req.notes(), req.lines()));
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
                        body.length() > 1000 ? body.substring(0, 997) + "..." : body, "/procurement?tab=purchases");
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
