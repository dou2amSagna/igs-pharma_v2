package com.igspharma.purchasing;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.PayablesService;
import com.igspharma.finance.domain.SupplierInvoice;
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
        d = deliveries.validate(d.id(), new PurchasingDtos.ValidateRequest(false, true));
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

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static boolean hasAuthority(String authority) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream().anyMatch(g -> authority.equals(g.getAuthority()));
    }
}
