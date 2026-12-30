package com.igspharma.documents;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.PayerBillingService;
import com.igspharma.notification.MailTemplates;
import com.igspharma.notification.NotificationService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.whatsapp.WhatsAppAttachments;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Documents transmis par e-mail par la pharmacie, avec le PDF en pièce jointe :
 * <ul>
 *   <li>documents produits sur le poste (facture ou reçu d'une vente, proforma, facture manuelle...) ;</li>
 *   <li>documents d'un tiers payant (IPM...) : bordereau, récapitulatif mensuel ou annuel, factures des patients,
 *       produits au moment de l'envoi.</li>
 * </ul>
 * L'e-mail part de l'adresse d'IGS Pharma au nom de la pharmacie (« Pharmacie X via IGS Pharma »), les réponses
 * arrivant à l'adresse de la pharmacie. Plafond journalier par pharmacie contre les abus.
 */
@Service
@RequiredArgsConstructor
public class DocumentMailService {

    /** Envois de documents par pharmacie et par 24 h. */
    static final int DAILY_LIMIT = 300;
    /** Taille maximale d'un PDF fourni par le poste. */
    static final int MAX_PDF_BYTES = 8 * 1024 * 1024;
    static final String TYPE_DOCUMENT = "DOCUMENT";
    static final String TYPE_PAYER = "PAYER_DOCUMENTS";

    private final NotificationService notifications;
    private final TenantRepository tenants;
    private final PayerDocumentService payers;
    private final PayerBillingService billing;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /** Document produit sur le poste (PDF en base64). */
    public record DocumentMailRequest(@NotBlank @Email @Size(max = 160) String to,
                                      @NotBlank @Size(max = 120) String fileName,
                                      @NotBlank String pdfBase64,
                                      @Size(max = 200) String subject,
                                      @Size(max = 2000) String message,
                                      @Size(max = 80) String title,
                                      @Size(max = 40) String refType,
                                      @Size(max = 80) String refId) {
    }

    /**
     * Documents d'un tiers payant. {@code kind} : CLAIM (bordereau {@code claimId}), MONTH ou YEAR (récapitulatif de
     * {@code period} : 2026-11 ou 2026) ; {@code includeBills} joint aussi les factures des patients.
     */
    public record PayerMailRequest(@NotBlank @Email @Size(max = 160) String to,
                                   @NotBlank String kind,
                                   UUID claimId,
                                   @Size(max = 7) String period,
                                   boolean includeBills,
                                   @Size(max = 2000) String message) {
    }

    public record MailResult(UUID emailId, String to, List<String> attachments) {
    }

    @Transactional
    public MailResult sendDocument(DocumentMailRequest r) {
        requireUser();
        Tenant t = tenant();
        quota(t.getId());
        byte[] pdf = decodePdf(r.pdfBase64());
        String name = fileName(r.fileName());
        String title = blank(r.title()) == null ? "Document" : r.title().trim();
        String subject = blank(r.subject()) != null ? r.subject().trim() : title + " · " + t.getName();
        String html = MailTemplates.card(t.getName(), title)
                .hello(null)
                .para("Bonjour,")
                .para(blank(r.message()) != null ? r.message().trim()
                        : "Veuillez trouver ci-joint le document « " + title + " » de " + t.getName() + ".")
                .row("Pièce jointe", name)
                .row("Envoyé par", TenantContext.actorName())
                .para(contactLine(t))
                .footer(t.getName() + " · document envoyé avec IGS Pharma. Pour répondre, utilisez simplement « Répondre ».")
                .html();
        UUID id = notifications.queue(new NotificationService.Outgoing(t.getId(), TYPE_DOCUMENT, r.to().trim(), subject, html)
                .from(t.getName() + " via IGS Pharma", t.getEmail())
                .attach(List.of(NotificationService.Doc.pdf(name, pdf)))
                .about(blank(r.refType()), blank(r.refId()), TenantContext.actorName()));
        audit.record("DOCUMENT_EMAILED", blank(r.refType()) == null ? "Document" : r.refType().trim(), null,
                Map.of("to", r.to().trim(), "file", name, "ref", String.valueOf(r.refId())));
        return new MailResult(id, r.to().trim(), List.of(name));
    }

    @Transactional
    public MailResult sendPayer(UUID payerId, PayerMailRequest r) {
        requireUser();
        Tenant t = tenant();
        quota(t.getId());
        PayerDocumentService.Payer payer = payers.payer(payerId);
        String kind = r.kind() == null ? "" : r.kind().trim().toUpperCase();
        List<NotificationService.Doc> docs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        String title;
        String what;
        String refType;
        String refId;
        if ("CLAIM".equals(kind)) {
            if (r.claimId() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez le bordereau à transmettre");
            }
            Map<String, Object> c = payers.claimInfo(r.claimId());
            if (!payerId.equals(c.get("payer_id"))) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ce bordereau n'est pas celui de " + payer.name());
            }
            if ("CANCELLED".equals(c.get("status"))) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Bordereau annulé : il ne se transmet plus");
            }
            String number = (String) c.get("number");
            title = "Bordereau de facturation " + number;
            what = "le bordereau de facturation n° " + number + " (période du " + fr(c.get("period_from")) + " au "
                    + fr(c.get("period_to")) + ")";
            add(docs, names, WhatsAppAttachments.PAYER_INVOICE, r.claimId().toString(), "Bordereau_" + PayerDocumentService.safe(number) + ".pdf");
            if (r.includeBills()) {
                checkBills(payers.billIds(payerId, r.claimId(), null).size());
                add(docs, names, WhatsAppAttachments.PAYER_BILLS, PayerDocumentService.billsRef(payerId, r.claimId(), null),
                        "Factures_patients_" + PayerDocumentService.safe(number) + ".pdf");
            }
            refType = "PayerInvoice";
            refId = r.claimId().toString();
            if ("DRAFT".equals(c.get("status"))) {
                billing.send(r.claimId());
            }
        } else if ("MONTH".equals(kind) || "YEAR".equals(kind)) {
            PayerDocumentService.Period p = PayerDocumentService.Period.parse(r.period());
            if (p.month() != "MONTH".equals(kind)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "MONTH".equals(kind) ? "Mois attendu : AAAA-MM" : "Année attendue : AAAA");
            }
            title = (p.month() ? "Récapitulatif mensuel · " : "Récapitulatif annuel · ") + p.label();
            what = "le récapitulatif " + (p.month() ? "du mois de " + p.label().toLowerCase(java.util.Locale.FRENCH) : "de l'" + p.label().toLowerCase(java.util.Locale.FRENCH))
                    + " des ventes à votre charge";
            add(docs, names, WhatsAppAttachments.PAYER_STATEMENT, payerId + "|" + p.ref(),
                    "Recapitulatif_" + PayerDocumentService.safe(payer.name()) + "_" + p.ref() + ".pdf");
            if (r.includeBills()) {
                checkBills(payers.billIds(payerId, null, p.ref()).size());
                add(docs, names, WhatsAppAttachments.PAYER_BILLS, PayerDocumentService.billsRef(payerId, null, p.ref()),
                        "Factures_patients_" + p.ref() + ".pdf");
            }
            refType = "ThirdPartyPayer";
            refId = payerId.toString();
        } else {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Document à transmettre : CLAIM, MONTH ou YEAR");
        }
        String html = MailTemplates.card(t.getName(), title)
                .para("Bonjour,")
                .para(blank(r.message()) != null ? r.message().trim()
                        : "Veuillez trouver ci-joint " + what + ", établi par " + t.getName() + ".")
                .row("Organisme", payer.name())
                .row("Pièces jointes", String.join(", ", names))
                .row("Envoyé par", TenantContext.actorName())
                .para(contactLine(t))
                .footer(t.getName() + " · document envoyé avec IGS Pharma. Pour répondre, utilisez simplement « Répondre ».")
                .html();
        UUID id = notifications.queue(new NotificationService.Outgoing(t.getId(), TYPE_PAYER, r.to().trim(),
                title + " · " + t.getName(), html)
                .from(t.getName() + " via IGS Pharma", t.getEmail())
                .attach(docs)
                .about(refType, refId, TenantContext.actorName()));
        audit.record("PAYER_DOCUMENTS_EMAILED", refType, null, Map.of("payer", payer.name(), "to", r.to().trim(),
                "files", String.join(", ", names)));
        return new MailResult(id, r.to().trim(), names);
    }

    /**
     * Envoi automatique de fin de mois (PayerMonthEndJob, sans utilisateur connecté) : bordereau du mois, récapitulatif
     * détaillé par patient et factures des patients (si elles sont au plus {@link PayerDocumentService#MAX_BILLS}), à
     * l'adresse de la fiche de l'organisme. Le bordereau passe « envoyé ».
     */
    @Transactional
    public MailResult sendMonthEnd(UUID payerId, UUID claimId, java.time.YearMonth month) {
        Tenant t = tenant();
        quota(t.getId());
        PayerDocumentService.Payer payer = payers.payer(payerId);
        if (blank(payer.email()) == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "E-mail de " + payer.name() + " à renseigner");
        }
        Map<String, Object> c = payers.claimInfo(claimId);
        String number = (String) c.get("number");
        PayerDocumentService.Period p = PayerDocumentService.Period.parse(month.toString());
        List<NotificationService.Doc> docs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        add(docs, names, WhatsAppAttachments.PAYER_INVOICE, claimId.toString(), "Bordereau_" + PayerDocumentService.safe(number) + ".pdf");
        add(docs, names, WhatsAppAttachments.PAYER_STATEMENT, payerId + "|" + p.ref(),
                "Recapitulatif_" + PayerDocumentService.safe(payer.name()) + "_" + p.ref() + ".pdf");
        int bills = payers.billIds(payerId, claimId, null).size();
        boolean withBills = bills > 0 && bills <= PayerDocumentService.MAX_BILLS;
        if (withBills) {
            add(docs, names, WhatsAppAttachments.PAYER_BILLS, PayerDocumentService.billsRef(payerId, claimId, null),
                    "Factures_patients_" + PayerDocumentService.safe(number) + ".pdf");
        }
        String title = "Facturation " + p.label().toLowerCase(java.util.Locale.FRENCH) + " · bordereau " + number;
        String html = MailTemplates.card(t.getName(), title)
                .para("Bonjour,")
                .para("Veuillez trouver ci-joint le bordereau de facturation n° " + number + " des ventes du mois de "
                        + p.label().toLowerCase(java.util.Locale.FRENCH) + " à votre charge, établi par " + t.getName()
                        + ", avec le récapitulatif détaillé par patient" + (withBills ? " et les factures des patients." : ".")
                        + (bills > PayerDocumentService.MAX_BILLS ? " Les " + bills + " factures des patients sont disponibles sur demande." : ""))
                .row("Organisme", payer.name())
                .row("Période", "du " + fr(c.get("period_from")) + " au " + fr(c.get("period_to")))
                .row("Pièces jointes", String.join(", ", names))
                .para(contactLine(t))
                .footer(t.getName() + " · document envoyé avec IGS Pharma. Pour répondre, utilisez simplement « Répondre ».")
                .html();
        UUID id = notifications.queue(new NotificationService.Outgoing(t.getId(), TYPE_PAYER, payer.email().trim(),
                title + " · " + t.getName(), html)
                .from(t.getName() + " via IGS Pharma", t.getEmail())
                .attach(docs)
                .about("PayerInvoice", claimId.toString(), "Envoi automatique de fin de mois"));
        if ("DRAFT".equals(c.get("status"))) {
            billing.send(claimId);
        }
        audit.record("PAYER_DOCUMENTS_EMAILED", "PayerInvoice", claimId, Map.of("payer", payer.name(), "to", payer.email().trim(),
                "files", String.join(", ", names), "auto", true));
        return new MailResult(id, payer.email().trim(), names);
    }

    /** Derniers documents transmis pour une référence (historique affiché à l'écran). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(String refType, String refId) {
        return jdbc.queryForList("""
                select o.to_address as "to", o.subject, o.status, o.created_at as "createdAt", o.sent_at as "sentAt",
                       o.sent_by as "sentBy", o.last_error as "error",
                       (select string_agg(a.file_name, ', ' order by a.position) from email_attachments a where a.email_id = o.id) as files
                from email_outbox o
                where o.tenant_id = ? and o.ref_type = ? and o.ref_id = ?
                order by o.created_at desc limit 20""", TenantContext.requireTenantId(), refType, refId);
    }

    private static void add(List<NotificationService.Doc> docs, List<String> names, String kind, String ref, String name) {
        docs.add(NotificationService.Doc.rendered(kind, ref, name));
        names.add(name);
    }

    private static void checkBills(int n) {
        if (n == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune facture de patient sur cette sélection");
        }
        if (n > PayerDocumentService.MAX_BILLS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, n + " factures : au-delà de " + PayerDocumentService.MAX_BILLS
                    + ", transmettez le récapitulatif seul ou une période plus courte");
        }
    }

    private void quota(UUID tenantId) {
        Integer n = jdbc.queryForObject("""
                select count(*) from email_outbox where tenant_id = ? and message_type in (?, ?) and created_at > ?""",
                Integer.class, tenantId, TYPE_DOCUMENT, TYPE_PAYER, java.sql.Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)));
        if (n != null && n >= DAILY_LIMIT) {
            throw new ApiException(ErrorCode.TOO_MANY_REQUESTS, "Limite de " + DAILY_LIMIT
                    + " documents envoyés par e-mail en 24 h atteinte : réessayez plus tard");
        }
    }

    private static void requireUser() {
        if (TenantContext.get().actorType() != TenantContext.ActorType.USER) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Envoi réservé aux utilisateurs de la pharmacie");
        }
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    static byte[] decodePdf(String base64) {
        String b = base64.trim();
        int comma = b.indexOf(',');
        if (b.startsWith("data:") && comma > 0) {
            b = b.substring(comma + 1);
        }
        byte[] pdf;
        try {
            pdf = Base64.getDecoder().decode(b.replaceAll("\\s", ""));
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Pièce jointe illisible");
        }
        if (pdf.length > MAX_PDF_BYTES) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "PDF trop lourd (8 Mo au plus)");
        }
        if (pdf.length < 5 || pdf[0] != '%' || pdf[1] != 'P' || pdf[2] != 'D' || pdf[3] != 'F') {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seuls les documents PDF peuvent être envoyés");
        }
        return pdf;
    }

    static String fileName(String name) {
        String n = name.trim().replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "_");
        if (!n.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) {
            n = n + ".pdf";
        }
        return n.length() > 120 ? n.substring(n.length() - 120) : n;
    }

    private static String contactLine(Tenant t) {
        List<String> parts = new ArrayList<>();
        if (t.getPhone() != null && !t.getPhone().isBlank()) {
            parts.add("Tél. " + t.getPhone().trim());
        }
        if (t.getEmail() != null && !t.getEmail().isBlank()) {
            parts.add(t.getEmail().trim());
        }
        if (t.getAddress() != null && !t.getAddress().isBlank()) {
            parts.add(t.getAddress().trim());
        }
        return parts.isEmpty() ? null : t.getName() + " · " + String.join(" · ", parts);
    }

    private static String fr(Object d) {
        if (d instanceof java.sql.Date sd) {
            return java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy").format(sd.toLocalDate());
        }
        if (d instanceof java.time.LocalDate ld) {
            return java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy").format(ld);
        }
        return String.valueOf(d);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
