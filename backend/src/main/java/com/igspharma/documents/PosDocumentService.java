package com.igspharma.documents;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.Tokens;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.ReceiptSigner;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CashCount;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Documents de caisse : ticket 80 mm, facture / proforma A4, rapport de caisse A4. */
@Service
@RequiredArgsConstructor
public class PosDocumentService {

    public static final Map<String, String> METHOD_LABELS = Map.of(
            "CASH", "Espèces", "WAVE", "Wave", "ORANGE_MONEY", "Orange Money", "FREE_MONEY", "Free Money",
            "CARD", "Carte bancaire", "CHEQUE", "Chèque", "TRANSFER", "Virement", "CREDIT", "Bon / moratoire",
            "THIRD_PARTY", "Tiers payant", "CUSTOMER_CREDIT", "Crédit client");

    public record DenominationRow(String label, long value, int opening, int closing) {
    }

    private final PdfService pdf;
    private final DocumentHeader header;
    private final SaleService sales;
    private final CashSessionService sessions;
    private final ReceiptSigner signer;
    private final TenantRepository tenants;

    @Transactional(readOnly = true)
    public byte[] receipt(UUID saleId) {
        SaleDtos.SaleResponse s = sales.get(saleId);
        if (s.status() != SaleStatus.COMPLETED && s.status() != SaleStatus.VOIDED) {
            throw new ApiException(ErrorCode.SALE_STATE, "Ticket disponible uniquement pour une vente encaissée");
        }
        Map<String, Object> model = base();
        model.put("s", s);
        model.put("title", "TICKET");
        model.put("qr", PdfService.qrDataUri(signer.verificationUrl(saleId), 220));
        int extra = s.lines().size() * 9 + s.payments().size() * 4 + (s.payerAmount() > 0 ? 10 : 0);
        // + 6 mm : ligne « Généré par IGS Pharma » ajoutée en bas de chaque document (PdfService)
        model.put("pageHeight", 141 + extra);
        return pdf.render("receipt", model);
    }

    @Transactional(readOnly = true)
    public byte[] invoice(UUID saleId) {
        SaleDtos.SaleResponse s = sales.get(saleId);
        Map<String, Object> model = base();
        model.put("s", s);
        boolean quote = s.status() == SaleStatus.QUOTE || s.status() == SaleStatus.CONVERTED;
        DocumentHeader.Header h = header.current(quote ? DocumentDesign.Kind.QUOTE : DocumentDesign.Kind.INVOICE);
        model.put("h", h);
        model.put("quote", quote);
        model.put("title", s.status() == SaleStatus.VOIDED ? "FACTURE (ANNULÉE)" : h.title(quote ? "FACTURE PROFORMA" : "FACTURE"));
        model.put("qr", quote || !h.showQr() ? null : PdfService.qrDataUri(signer.verificationUrl(saleId), 220));
        return pdf.render("invoice", model);
    }

    @Transactional(readOnly = true)
    public byte[] cashReport(UUID sessionId, SellerContext seller) {
        CashSessionService.ReportResponse r = sessions.report(sessionId, seller);
        Map<String, Object> model = base();
        model.put("h", header.current(DocumentDesign.Kind.REPORT));
        Map<String, Object> sum = r.live() == null ? Map.of() : r.live();
        model.put("r", r);
        model.put("sum", sum);
        model.put("now", Instant.now());
        long expected = number(sum.get("expectedCash"));
        long counted = sum.containsKey("countedCash") ? number(sum.get("countedCash")) : expected;
        model.put("diff", r.session().cashDifference() != null ? r.session().cashDifference() : counted - expected);
        // recette nette des ventes en espèces (fond de clôture - fond de départ, retraits rajoutés, apports retirés)
        long opening = r.session().openingFloat();
        long moves = number(sum.get("cashOut")) - number(sum.get("cashIn"));
        model.put("netTakings", r.session().countedCash() == null ? null : r.session().countedCash() - opening + moves);
        model.put("expectedNet", expected - opening + moves);
        model.put("floatSetAside", number(sum.get("floatSetAside")));
        model.put("statusLabel", switch (r.session().status()) {
            case OPEN -> "Ouverte";
            case CLOSED -> "Clôturée";
            case VALIDATED -> "Validée";
        });
        model.put("methodsTotals", castMap(sum.get("byPaymentMethod")));
        model.put("refunds", castMap(sum.get("refunds")));
        model.put("collected", castMap(sum.get("creditCollected")));
        // Tableau des coupures : ouverture / fermeture
        Map<String, DenominationRow> rows = new LinkedHashMap<>();
        long openingTotal = 0;
        long closingTotal = 0;
        for (CashSessionService.CountResponse c : r.counts()) {
            for (CashCount.Line l : c.lines()) {
                DenominationRow prev = rows.getOrDefault(l.label(), new DenominationRow(l.label(), l.value(), 0, 0));
                rows.put(l.label(), c.kind().name().equals("OPENING")
                        ? new DenominationRow(l.label(), l.value(), l.quantity(), prev.closing())
                        : new DenominationRow(l.label(), l.value(), prev.opening(), l.quantity()));
            }
            if (c.kind().name().equals("OPENING")) {
                openingTotal = c.total();
            } else {
                closingTotal = c.total();
            }
        }
        List<DenominationRow> sorted = new ArrayList<>(rows.values());
        sorted.sort((a, b) -> Long.compare(b.value(), a.value()));
        model.put("denominations", sorted);
        model.put("openingTotal", openingTotal);
        model.put("closingTotal", closingTotal);
        String fingerprint = Tokens.sha256(r.session().id() + "|" + r.session().status() + "|" + sum).substring(0, 16);
        model.put("fingerprint", fingerprint);
        model.put("qr", PdfService.qrDataUri("IGS|CAISSE|" + r.session().number() + "|" + fingerprint, 160));
        if (r.session().status() == SessionStatus.OPEN) {
            model.put("statusLabel", "Ouverte (provisoire)");
        }
        return pdf.render("cash-report", model);
    }

    private Map<String, Object> base() {
        Map<String, Object> model = new HashMap<>();
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        model.put("h", header.current());
        model.put("f", new Fmt(ZoneId.of(t.getTimezone())));
        model.put("methods", METHOD_LABELS);
        return model;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static long number(Object o) {
        return o instanceof Number n ? n.longValue() : 0;
    }
}
