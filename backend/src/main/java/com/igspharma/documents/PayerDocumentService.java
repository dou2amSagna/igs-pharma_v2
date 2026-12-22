package com.igspharma.documents;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Documents d'un tiers payant (IPM, assurance, mutuelle) transmis par e-mail ou téléchargés : bordereau de facturation,
 * récapitulatif mensuel ou annuel des ventes à sa charge, et factures des patients réunies dans un seul PDF.
 */
@Service
@RequiredArgsConstructor
public class PayerDocumentService {

    /** Au-delà, les factures des patients ne sont pas jointes (taille du message) : le récapitulatif les liste. */
    public static final int MAX_BILLS = 150;

    private final PdfService pdf;
    private final DocumentHeader header;
    private final TenantRepository tenants;
    private final JdbcTemplate jdbc;
    private final PosDocumentService pos;
    private final PurchasingDocumentService purchasing;

    /** Période d'un récapitulatif : mois (2026-11) ou année (2026). */
    public record Period(LocalDate from, LocalDate toExclusive, String ref, String label) {
        public static Period parse(String ref) {
            if (ref != null && ref.matches("\\d{4}-\\d{2}")) {
                YearMonth m = YearMonth.parse(ref);
                String name = m.getMonth().getDisplayName(TextStyle.FULL, Locale.FRENCH);
                return new Period(m.atDay(1), m.plusMonths(1).atDay(1), ref,
                        Character.toUpperCase(name.charAt(0)) + name.substring(1) + " " + m.getYear());
            }
            if (ref != null && ref.matches("\\d{4}")) {
                Year y = Year.parse(ref);
                return new Period(y.atDay(1), y.plusYears(1).atDay(1), ref, "Année " + ref);
            }
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Période invalide : mois AAAA-MM ou année AAAA");
        }

        public boolean month() {
            return ref.length() == 7;
        }
    }

    public record Payer(UUID id, String name, String kind, String email, String phone, String address) {
    }

    @Transactional(readOnly = true)
    public Payer payer(UUID id) {
        return jdbc.query("select id, name, kind, email, phone, address from third_party_payers where id = ?",
                        (rs, i) -> new Payer(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("kind"),
                                rs.getString("email"), rs.getString("phone"), rs.getString("address")), id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Tiers payant"));
    }

    /** Bordereau de facturation (modèle existant). */
    public byte[] claim(UUID invoiceId) {
        return purchasing.payerInvoice(invoiceId);
    }

    /** Numéro et organisme d'un bordereau. */
    @Transactional(readOnly = true)
    public Map<String, Object> claimInfo(UUID invoiceId) {
        return jdbc.queryForList("select number, payer_id, status, period_from, period_to from payer_invoices where id = ?", invoiceId)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Bordereau"));
    }

    /** Récapitulatif des ventes à la charge de l'organisme sur la période (A4 paysage). */
    @Transactional(readOnly = true)
    public byte[] statement(UUID payerId, String periodRef) {
        Period p = Period.parse(periodRef);
        Payer payer = payer(payerId);
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        ZoneId zone = ZoneId.of(t.getTimezone());
        List<Map<String, Object>> rows = rows(payerId, p, zone);
        Map<String, Object> totals = new LinkedHashMap<>();
        long sales = 0, share = 0, paid = 0, rejected = 0;
        for (Map<String, Object> r : rows) {
            sales += (long) r.get("total");
            share += (long) r.get("payer");
            paid += (long) r.get("paid");
            rejected += (long) r.get("rejected");
        }
        totals.put("count", rows.size());
        totals.put("sales", sales);
        totals.put("payer", share);
        totals.put("paid", paid);
        totals.put("rejected", rejected);
        totals.put("remaining", Math.max(0, share - rejected - paid));
        Map<String, Object> model = new HashMap<>();
        model.put("h", header.current(DocumentDesign.Kind.REPORT));
        model.put("f", new Fmt(zone));
        model.put("now", Instant.now());
        model.put("title", p.month() ? "RÉCAPITULATIF MENSUEL" : "RÉCAPITULATIF ANNUEL");
        model.put("periodLabel", p.label());
        Map<String, Object> pm = new HashMap<>();
        pm.put("name", payer.name());
        pm.put("kind", payer.kind());
        pm.put("address", payer.address());
        model.put("payer", pm);
        model.put("payerLabel", "IPM".equals(payer.kind()) ? "IPM" : "organisme");
        model.put("rows", rows);
        model.put("totals", totals);
        return pdf.render("payer-statement", model);
    }

    /** Ventes de la période à la charge de l'organisme, avec leur bordereau et la part déjà réglée. */
    private List<Map<String, Object>> rows(UUID payerId, Period p, ZoneId zone) {
        Instant from = p.from().atStartOfDay(zone).toInstant();
        Instant to = p.toExclusive().atStartOfDay(zone).toInstant();
        return jdbc.query("""
                select s.id, s.number, coalesce(s.completed_at, s.created_at) as at, s.total, s.payer_amount,
                       s.prescription_number, coalesce(m.name, s.customer_name) as member, m.member_number,
                       pi.number as claim, pi.total as claim_total, pi.paid_amount as claim_paid,
                       coalesce(pl.amount, 0) as claimed, coalesce(pl.rejected_amount, 0) as rejected
                from sales s
                left join payer_members m on m.id = s.member_id
                left join payer_invoice_lines pl on pl.sale_id = s.id
                left join payer_invoices pi on pi.id = pl.invoice_id and pi.status <> 'CANCELLED'
                where s.payer_id = ? and s.status = 'COMPLETED' and s.payer_amount > 0
                  and coalesce(s.completed_at, s.created_at) >= ? and coalesce(s.completed_at, s.created_at) < ?
                order by coalesce(s.completed_at, s.created_at), s.number""", (rs, i) -> {
            Map<String, Object> r = new HashMap<>();
            r.put("id", rs.getObject("id", UUID.class));
            r.put("number", rs.getString("number"));
            Timestamp at = rs.getTimestamp("at");
            r.put("at", at == null ? null : at.toInstant());
            r.put("total", rs.getLong("total"));
            r.put("payer", rs.getLong("payer_amount"));
            r.put("voucher", rs.getString("prescription_number"));
            r.put("member", rs.getString("member"));
            r.put("memberNumber", rs.getString("member_number"));
            String claim = rs.getString("claim");
            long claimTotal = rs.getLong("claim_total");
            long claimed = rs.getLong("claimed");
            r.put("claim", claim);
            r.put("rejected", claim == null ? 0L : rs.getLong("rejected"));
            r.put("paid", claim == null || claimTotal <= 0 ? 0L : Math.round((double) claimed * rs.getLong("claim_paid") / claimTotal));
            return r;
        }, payerId, Timestamp.from(from), Timestamp.from(to));
    }

    /** Ventes d'un bordereau ou d'une période (pour joindre les factures des patients). */
    @Transactional(readOnly = true)
    public List<UUID> billIds(UUID payerId, UUID claimId, String periodRef) {
        if (claimId != null) {
            return jdbc.queryForList("select sale_id from payer_invoice_lines where invoice_id = ? order by sale_date", UUID.class, claimId);
        }
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        return rows(payerId, Period.parse(periodRef), ZoneId.of(t.getTimezone())).stream().map(r -> (UUID) r.get("id")).toList();
    }

    /** Factures A4 des patients réunies dans un seul PDF (une facture par page ou plus). */
    @Transactional(readOnly = true)
    public byte[] bills(List<UUID> saleIds) {
        if (saleIds.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune facture à joindre");
        }
        if (saleIds.size() > MAX_BILLS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, saleIds.size() + " factures : au-delà de " + MAX_BILLS
                    + ", envoyez le récapitulatif seul ou une période plus courte");
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDFMergerUtility merger = new PDFMergerUtility();
            for (UUID id : saleIds) {
                merger.addSource(new RandomAccessReadBuffer(pos.invoice(id)));
            }
            merger.setDestinationStream(out);
            merger.mergeDocuments(IOUtils.createMemoryOnlyStreamCache());
            return out.toByteArray();
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Factures des patients non réunies en PDF");
        }
    }

    /** Références des pièces jointes à produire au moment de l'envoi (voir WhatsAppAttachments). */
    public static String billsRef(UUID payerId, UUID claimId, String period) {
        return claimId != null ? "claim:" + claimId : payerId + "|" + period;
    }

    /** Liste inverse de {@link #billsRef}. */
    public List<UUID> billIdsFromRef(String ref) {
        if (ref.startsWith("claim:")) {
            return billIds(null, UUID.fromString(ref.substring(6)), null);
        }
        String[] p = ref.split("\\|", 2);
        return billIds(UUID.fromString(p[0]), null, p[1]);
    }

    static String safe(String s) {
        return s == null ? "" : s.replaceAll("[^\\w.-]+", "_");
    }

    static List<String> list(String... s) {
        return new ArrayList<>(List.of(s));
    }
}
