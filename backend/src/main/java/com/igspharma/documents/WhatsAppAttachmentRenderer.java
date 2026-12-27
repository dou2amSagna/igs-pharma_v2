package com.igspharma.documents;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinancialStatementService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.SellerContext;
import com.igspharma.whatsapp.WhatsAppAttachments;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * PDF joints aux messages WhatsApp : reçu ou facture du client, rapport de clôture et résumé financier du titulaire. Appelé par la file d'envoi dans le contexte de la pharmacie du message.
 */
@Service
@RequiredArgsConstructor
public class WhatsAppAttachmentRenderer implements WhatsAppAttachments {

    /** Le rapport de clôture part au titulaire : vue complète (écart compris), comme pour un responsable. */
    private static final SellerContext OWNER_VIEW = new SellerContext(null, "IGS", Set.of("cash:validate"), "SYSTEM", null);

    private final PosDocumentService documents;
    private final FinancialStatementService statements;
    private final PdfService pdf;
    private final PayerDocumentService payers;
    private final DocumentHeader header;
    private final TenantRepository tenants;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Override
    @Transactional(readOnly = true)
    public Attachment render(String kind, String ref) {
        if (kind == null || ref == null || ref.isBlank()) {
            return null;
        }
        return switch (kind) {
            case RECEIPT -> {
                UUID id = UUID.fromString(ref);
                yield new Attachment(documents.receipt(id), "Recu_" + safe(number("sales", id)) + ".pdf");
            }
            case INVOICE -> {
                UUID id = UUID.fromString(ref);
                yield new Attachment(documents.invoice(id), "Facture_" + safe(number("sales", id)) + ".pdf");
            }
            case CASH_REPORT -> {
                UUID id = UUID.fromString(ref);
                yield new Attachment(documents.cashReport(id, OWNER_VIEW), "Cloture_caisse_" + safe(number("cash_sessions", id)) + ".pdf");
            }
            case STATEMENT -> statement(ref);
            case PAYER_INVOICE -> {
                UUID id = UUID.fromString(ref);
                yield new Attachment(payers.claim(id), "Bordereau_" + safe(number("payer_invoices", id)) + ".pdf");
            }
            case PAYER_STATEMENT -> {
                String[] p = ref.split("\\|", 2);
                UUID payer = UUID.fromString(p[0]);
                yield new Attachment(payers.statement(payer, p[1]), "Recapitulatif_" + safe(payers.payer(payer).name()) + "_" + p[1] + ".pdf");
            }
            case PAYER_BILLS -> new Attachment(payers.bills(payers.billIdsFromRef(ref)), "Factures_patients.pdf");
            default -> null;
        };
    }

    private String number(String table, UUID id) {
        return jdbc.queryForList("select number from " + table + " where id = ?", String.class, id).stream()
                .findFirst().orElse(id.toString().substring(0, 8));
    }

    private static String safe(String s) {
        return s == null ? "" : s.replaceAll("[^\\w.-]+", "_");
    }

    /** Résumé financier d'un mois (2026-11) ou d'une année (2026), au format du PDF de Finances › Résumé financier. */
    private Attachment statement(String ref) {
        boolean month = ref.length() == 7;
        Map<String, Object> st = month ? statements.statement(YearMonth.parse(ref), null) : statements.statement(null, Year.parse(ref));
        Map<String, Object> model = new HashMap<>();
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        Fmt f = new Fmt(ZoneId.of(t.getTimezone()));
        model.put("h", header.current(DocumentDesign.Kind.REPORT));
        model.put("f", f);
        model.put("now", Instant.now());
        String label = month ? cap(YearMonth.parse(ref).getMonth().getDisplayName(TextStyle.FULL, Locale.FRENCH)) + " " + ref.substring(0, 4)
                : "Année " + ref;
        model.put("periodLabel", label);
        model.put("ca", st.get("ca"));
        model.put("margins", st.get("margins"));
        model.put("disp", st.get("dispensations"));
        model.put("rec", st.get("receptions"));
        model.put("byMode", st.get("byMode"));
        model.put("expenses", st.get("expenses"));
        model.put("deferred", st.get("deferredPayments"));
        model.put("other", st.get("otherReceipts"));
        model.put("suppliers", st.get("supplierPayments"));
        model.put("treasury", st.get("treasury"));
        Map<?, ?> evo = (Map<?, ?>) st.get("evolution");
        Object prev = evo == null ? null : evo.get("previousPct");
        Object ly = evo == null ? null : evo.get("lastYearPct");
        String e = (prev == null ? "" : signed(prev) + " % de CA sur la période précédente")
                + (ly == null ? "" : (prev == null ? "" : " · ") + signed(ly) + " % sur la même période l'an dernier");
        model.put("evolution", e.isEmpty() ? null : "Évolution : " + e + ".");
        return new Attachment(pdf.render("financial-statement", model), "Resume_financier_" + ref + ".pdf");
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String signed(Object v) {
        String s = v.toString().replace('.', ',');
        return s.startsWith("-") ? s : "+" + s;
    }
}
