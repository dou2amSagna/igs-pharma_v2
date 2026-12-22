package com.igspharma.documents;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.purchasing.PurchaseOrderService;
import com.igspharma.purchasing.SupplierService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Documents d'approvisionnement : bon de commande A4. */
@Service
@RequiredArgsConstructor
public class PurchasingDocumentService {

    private final PdfService pdf;
    private final DocumentHeader header;
    private final PurchaseOrderService orders;
    private final SupplierService suppliers;
    private final TenantRepository tenants;
    private final com.igspharma.finance.PayerBillingService payerBilling;

    @Transactional(readOnly = true)
    public byte[] purchaseOrder(UUID orderId) {
        var o = orders.get(orderId);
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        Map<String, Object> model = new HashMap<>();
        model.put("h", header.current(DocumentDesign.Kind.REPORT));
        model.put("f", new Fmt(ZoneId.of(t.getTimezone())));
        model.put("o", o);
        model.put("account", suppliers.load(o.supplierId()).getCustomerAccount());
        return pdf.render("purchase-order", model);
    }

    /** Bordereau de facturation d'un tiers payant (IPM, assurance, mutuelle). */
    @Transactional(readOnly = true)
    public byte[] payerInvoice(UUID invoiceId) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        Map<String, Object> model = new HashMap<>();
        model.put("h", header.current(DocumentDesign.Kind.INVOICE));
        model.put("f", new Fmt(ZoneId.of(t.getTimezone())));
        model.put("i", payerBilling.get(invoiceId));
        return pdf.render("payer-invoice", model);
    }
}
