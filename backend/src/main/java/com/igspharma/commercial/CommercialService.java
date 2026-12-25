package com.igspharma.commercial;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.commercial.CommercialModel.Attachment;
import com.igspharma.commercial.CommercialModel.Client;
import com.igspharma.commercial.CommercialModel.ContractAnswers;
import com.igspharma.commercial.CommercialModel.Document;
import com.igspharma.commercial.CommercialModel.DocumentRequest;
import com.igspharma.commercial.CommercialModel.Dunning;
import com.igspharma.commercial.CommercialModel.Group;
import com.igspharma.commercial.CommercialModel.InvoiceRef;
import com.igspharma.commercial.CommercialModel.Kind;
import com.igspharma.commercial.CommercialModel.Letter;
import com.igspharma.commercial.CommercialModel.Line;
import com.igspharma.commercial.CommercialModel.MailDraft;
import com.igspharma.commercial.CommercialModel.MailRequest;
import com.igspharma.commercial.CommercialModel.MonthlyCandidate;
import com.igspharma.commercial.CommercialModel.Offer;
import com.igspharma.commercial.CommercialModel.Payment;
import com.igspharma.commercial.CommercialModel.Row;
import com.igspharma.commercial.CommercialModel.Send;
import com.igspharma.commercial.CommercialModel.TenantDocument;
import com.igspharma.commercial.CommercialModel.Totals;
import com.igspharma.commercial.CommercialSettings.Issuer;
import com.igspharma.commercial.CommercialSettings.Prices;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.NotificationService;
import com.igspharma.notification.NotificationService.Doc;
import com.igspharma.notification.NotificationService.Outgoing;
import com.igspharma.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static com.igspharma.commercial.CommercialFormat.blank;

/**
 * Documents commerciaux de DIXIT Groupe : devis proforma et factures (nouvelles pharmacies et pharmacies connectées),
 * mensualités, paiements (qui prolongent l'abonnement de la pharmacie), relances et mises en demeure selon les articles
 * 6 et 12 du contrat, contrats remplis par questionnaire, bibliothèque de documents et envois par e-mail.
 * Les appels de la console passent par {@link TenantContext#asPlatform} ; la pharmacie ne lit que ses propres factures
 * et courriers (RLS sur tenant_id).
 */
@Service
@RequiredArgsConstructor
public class CommercialService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final DateTimeFormatter FR_DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Contrat, article 6 : suspension possible après une relance restée sans effet pendant quinze jours. */
    static final int REMINDER_DELAY = 15;
    /** Contrat, article 12 : résiliation après une mise en demeure restée sans effet pendant trente jours. */
    static final int NOTICE_DELAY = 30;
    static final String GROUP_SUBSCRIPTION = "Abonnement, payable d'avance";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CommercialPdf sheets;
    private final CommercialContract contracts;
    private final NotificationService notifications;
    private final AuditService audit;

    static LocalDate today() {
        return LocalDate.now(DAKAR);
    }

    // ============================================================================================ réglages et numéros

    @Transactional(readOnly = true)
    public Issuer issuer() {
        String json = jdbc.queryForObject("select issuer::text from commercial_settings where id = 1", String.class);
        return read(json, Issuer.class, Issuer.defaults()).orDefaults();
    }

    @Transactional(readOnly = true)
    public Prices prices() {
        String json = jdbc.queryForObject("select prices::text from commercial_settings where id = 1", String.class);
        Prices p = read(json, Prices.class, null);
        return p == null ? Prices.defaults() : p.orDefaults();
    }

    @Transactional(readOnly = true)
    public CommercialModel.SettingsView settings() {
        int year = today().getYear();
        Map<String, Integer> next = new LinkedHashMap<>();
        for (Kind k : Kind.values()) {
            Integer last = jdbc.query("select last from commercial_counters where kind = ? and year = ?",
                    rs -> rs.next() ? rs.getInt(1) : 0, k.prefix, year);
            next.put(k.prefix, Math.max(last == null ? 0 : last, maxUsed(k, year)) + 1);
        }
        return new CommercialModel.SettingsView(issuer(), prices(), next, year);
    }

    @Transactional
    public CommercialModel.SettingsView saveSettings(CommercialModel.SettingsRequest r) {
        Issuer em = r.issuer().orDefaults();
        Prices p = r.prices().orDefaults();
        jdbc.update("update commercial_settings set issuer = ?::jsonb, prices = ?::jsonb, updated_at = now(), updated_by = ? where id = 1",
                json(em), json(p), CurrentUser.name());
        int year = today().getYear();
        if (r.next() != null) {
            for (Kind k : Kind.values()) {
                Integer n = r.next().get(k.prefix);
                if (n == null) {
                    continue;
                }
                int used = maxUsed(k, year);
                if (n <= used) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le prochain numéro " + k.prefix + " doit être supérieur à " + used
                            + " : ce numéro est déjà utilisé cette année.");
                }
                jdbc.update("""
                        insert into commercial_counters (kind, year, last) values (?, ?, ?)
                        on conflict (kind, year) do update set last = excluded.last""", k.prefix, year, n - 1);
            }
        }
        audit.record(null, "COMMERCIAL_SETTINGS_UPDATED", "CommercialSettings", 1, Map.of("next", r.next() == null ? Map.of() : r.next()));
        return settings();
    }

    private int maxUsed(Kind k, int year) {
        Integer m = jdbc.queryForObject("""
                select coalesce(max(substring(number from '([0-9]+)$')::int), 0) from commercial_documents where number like ?""",
                Integer.class, k.prefix + "-" + year + "-%");
        return m == null ? 0 : m;
    }

    String nextNumber(Kind k, LocalDate date) {
        int year = date.getYear();
        for (int i = 0; i < 1000; i++) {
            Integer n = jdbc.queryForObject("""
                    insert into commercial_counters (kind, year, last) values (?, ?, 1)
                    on conflict (kind, year) do update set last = commercial_counters.last + 1 returning last""", Integer.class, k.prefix, year);
            String number = k.prefix + "-" + year + "-" + String.format("%03d", n);
            Boolean used = jdbc.queryForObject("select exists (select 1 from commercial_documents where number = ?)", Boolean.class, number);
            if (!Boolean.TRUE.equals(used)) {
                return number;
            }
        }
        throw new ApiException(ErrorCode.CONFLICT, "Numérotation saturée");
    }

    // ============================================================================================ pharmacies connectées

    /** Pharmacies connectées (pour choisir le destinataire et reprendre sa fiche). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> clients() {
        Map<UUID, String> owners = owners(null);
        return jdbc.query("""
                select id, code, name, address, city, phone, email, ninea, rc_number, subscription_plan, subscription_amount,
                       subscription_end, status, legal_name, arrete_number, authorization_date
                from tenants order by name""", (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            UUID id = rs.getObject("id", UUID.class);
            m.put("id", id);
            m.put("code", rs.getString("code"));
            m.put("name", rs.getString("name"));
            m.put("titulaire", owners.get(id));
            m.put("address", rs.getString("address"));
            m.put("city", rs.getString("city"));
            m.put("phone", rs.getString("phone"));
            m.put("email", rs.getString("email"));
            m.put("ninea", rs.getString("ninea"));
            m.put("rccm", rs.getString("rc_number"));
            m.put("plan", rs.getString("subscription_plan"));
            m.put("fee", rs.getObject("subscription_amount"));
            m.put("paidUntil", day(rs, "subscription_end"));
            m.put("status", rs.getString("status"));
            m.put("legalName", rs.getString("legal_name"));
            m.put("arreteNumber", rs.getString("arrete_number"));
            m.put("authorizationDate", day(rs, "authorization_date"));
            return m;
        });
    }

    private Map<UUID, String> owners(UUID only) {
        Map<UUID, String> out = new LinkedHashMap<>();
        jdbc.query("""
                select distinct on (u.tenant_id) u.tenant_id, trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, ''))
                from users u join user_roles ur on ur.user_id = u.id join roles r on r.id = ur.role_id
                where r.code = 'TITULAIRE'""" + (only == null ? "" : " and u.tenant_id = ?") + " order by u.tenant_id, u.created_at",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out.put(rs.getObject(1, UUID.class), rs.getString(2)),
                only == null ? new Object[0] : new Object[]{only});
        return out;
    }

    private record TenantInfo(UUID id, String code, String name, String address, String city, String phone, String email,
                              String ninea, String rccm, String plan, Long fee, LocalDate start, LocalDate end, String notes,
                              String status, String legalName, String arreteNumber, LocalDate authorizationDate, String titulaire) {
        Client client() {
            return new Client(name, titulaire, address, city, phone, email, ninea, rccm, code);
        }
    }

    private TenantInfo tenant(UUID id) {
        List<TenantInfo> l = jdbc.query("""
                select id, code, name, address, city, phone, email, ninea, rc_number, subscription_plan, subscription_amount,
                       subscription_start, subscription_end, subscription_notes, status, legal_name, arrete_number, authorization_date
                from tenants where id = ?""", (rs, i) -> new TenantInfo(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("address"), rs.getString("city"), rs.getString("phone"), rs.getString("email"), rs.getString("ninea"),
                rs.getString("rc_number"), rs.getString("subscription_plan"), (Long) rs.getObject("subscription_amount", Long.class),
                day(rs, "subscription_start"), day(rs, "subscription_end"), rs.getString("subscription_notes"), rs.getString("status"),
                rs.getString("legal_name"), rs.getString("arrete_number"), day(rs, "authorization_date"), null), id);
        if (l.isEmpty()) {
            throw new ApiException(ErrorCode.TENANT_NOT_FOUND);
        }
        TenantInfo t = l.get(0);
        String owner = owners(id).get(id);
        return new TenantInfo(t.id, t.code, t.name, t.address, t.city, t.phone, t.email, t.ninea, t.rccm, t.plan, t.fee, t.start, t.end,
                t.notes, t.status, t.legalName, t.arreteNumber, t.authorizationDate, owner);
    }

    /** Fiche de la pharmacie connectée complétée par la saisie (un champ saisi l'emporte sur la fiche). */
    private Client resolveClient(UUID tenantId, Client given) {
        Client g = given == null ? Client.EMPTY : given;
        if (tenantId == null) {
            return trim(g);
        }
        Client t = tenant(tenantId).client();
        return trim(new Client(pick(g.pharmacie(), t.pharmacie()), pick(g.titulaire(), t.titulaire()), pick(g.adresse(), t.adresse()),
                pick(g.ville(), t.ville()), pick(g.tel(), t.tel()), pick(g.email(), t.email()), pick(g.ninea(), t.ninea()),
                pick(g.rccm(), t.rccm()), t.code()));
    }

    private static String pick(String a, String b) {
        return blank(a) ? b : a;
    }

    private static Client trim(Client c) {
        return new Client(t(c.pharmacie()), t(c.titulaire()), t(c.adresse()), t(c.ville()), t(c.tel()), t(c.email()), t(c.ninea()),
                t(c.rccm()), t(c.code()));
    }

    private static String t(String s) {
        return blank(s) ? null : s.trim();
    }

    // ============================================================================================ devis et factures

    private static String defaultObject(Offer o, List<Group> groups) {
        boolean adhesion = Boolean.TRUE.equals(o.adhesion());
        boolean sub = groups.stream().anyMatch(g -> GROUP_SUBSCRIPTION.equals(g.group()));
        boolean mat = groups.stream().anyMatch(g -> g.group().startsWith("Matériel"));
        if (adhesion) {
            return "Adhésion et abonnement au logiciel de gestion d'officine IGS Pharma" + (mat ? ", matériel" : "");
        }
        if (sub) {
            return "Abonnement au logiciel de gestion d'officine IGS Pharma" + (blank(o.periode()) ? "" : ", " + o.periode());
        }
        if (mat) {
            return "Matériel pour la pharmacie";
        }
        return "Prestations IGS Pharma";
    }

    private Map<String, Object> content(Offer o, Prices t, String refProforma) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("offer", o);
        m.put("tarifs", Map.of("pro", t.pro(), "premium", t.premium()));
        if (refProforma != null) {
            m.put("refProforma", refProforma);
        }
        return m;
    }

    @Transactional
    public Document create(DocumentRequest r) {
        if (r.kind() != Kind.QUOTE && r.kind() != Kind.INVOICE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seuls les devis et les factures se saisissent ici");
        }
        return insertSheet(r.kind(), "MANUAL", r.tenantId(), r.client(), r.issueDate(), r.object(), r.offer(), null, null, null, null);
    }

    private Document insertSheet(Kind kind, String origin, UUID tenantId, Client given, LocalDate issueDate, String object, Offer offer,
                                 LocalDate periodStart, LocalDate periodEnd, UUID refId, String refProforma) {
        Prices t = prices();
        Client c = resolveClient(tenantId, given);
        if (blank(c.pharmacie())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez la pharmacie destinataire");
        }
        List<Group> groups = CommercialPdf.lines(offer, t);
        if (groups.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ajoutez au moins une prestation");
        }
        Totals tot = CommercialPdf.totals(groups, offer);
        LocalDate date = issueDate == null ? today() : issueDate;
        int validity = offer.validite() == null ? 30 : offer.validite();
        UUID id = UUID.randomUUID();
        String number = nextNumber(kind, date);
        jdbc.update("""
                        insert into commercial_documents (id, tenant_id, kind, number, status, origin, issue_date, due_date, period_start, period_end,
                          ref_id, client, content, lines, issuer, object, subtotal, discount, vat_rate, vat, total, paid, created_by, updated_by)
                        values (?, ?, ?, ?, 'ISSUED', ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?, 0, ?, ?)""",
                id, tenantId, kind.name(), number, origin, Date.valueOf(date),
                Date.valueOf(kind == Kind.QUOTE ? date.plusDays(validity) : date), sqlDate(periodStart), sqlDate(periodEnd), refId,
                json(c), json(content(offer, t, refProforma)), json(groups), json(issuer()),
                blank(object) ? defaultObject(offer, groups) : object.trim(), tot.sub(), tot.remise(),
                offer.tva() == null ? BigDecimal.ZERO : offer.tva(), tot.tva(), tot.ttc(), CurrentUser.name(), CurrentUser.name());
        audit.record(tenantId, kind == Kind.QUOTE ? "COMMERCIAL_QUOTE_CREATED" : "COMMERCIAL_INVOICE_CREATED", "CommercialDocument", id,
                Map.of("number", number, "total", tot.ttc(), "client", String.valueOf(c.pharmacie()), "origin", origin));
        return get(id);
    }

    @Transactional
    public Document update(UUID id, DocumentRequest r) {
        Stored d = load(id);
        if (d.kind != Kind.QUOTE && d.kind != Kind.INVOICE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ce document ne se modifie pas");
        }
        if (!Set.of("ISSUED", "SENT").contains(d.status) || d.paid > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "Document " + statusLabel(d.status) + " : il ne se modifie plus");
        }
        Prices t = prices();
        UUID tenantId = r.tenantId();
        Client c = resolveClient(tenantId, r.client());
        if (blank(c.pharmacie())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez la pharmacie destinataire");
        }
        List<Group> groups = CommercialPdf.lines(r.offer(), t);
        if (groups.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ajoutez au moins une prestation");
        }
        Totals tot = CommercialPdf.totals(groups, r.offer());
        LocalDate date = r.issueDate() == null ? d.issueDate : r.issueDate();
        int validity = r.offer().validite() == null ? 30 : r.offer().validite();
        Object refProforma = d.content.get("refProforma");
        jdbc.update("""
                        update commercial_documents set tenant_id = ?, issue_date = ?, due_date = ?, client = ?::jsonb, content = ?::jsonb,
                          lines = ?::jsonb, issuer = ?::jsonb, object = ?, subtotal = ?, discount = ?, vat_rate = ?, vat = ?, total = ?,
                          updated_at = now(), updated_by = ? where id = ?""",
                tenantId, Date.valueOf(date), Date.valueOf(d.kind == Kind.QUOTE ? date.plusDays(validity) : date), json(c),
                json(content(r.offer(), t, refProforma == null ? null : refProforma.toString())), json(groups), json(issuer()),
                blank(r.object()) ? defaultObject(r.offer(), groups) : r.object().trim(), tot.sub(), tot.remise(),
                r.offer().tva() == null ? BigDecimal.ZERO : r.offer().tva(), tot.tva(), tot.ttc(), CurrentUser.name(), id);
        audit.record(tenantId, "COMMERCIAL_DOCUMENT_UPDATED", "CommercialDocument", id, Map.of("number", d.number, "total", tot.ttc()));
        return get(id);
    }

    /** Devis accepté : facture au même contenu (prix du devis), le devis passe à « accepté ». */
    @Transactional
    public Document invoiceFromQuote(UUID quoteId) {
        Stored q = load(quoteId);
        if (q.kind != Kind.QUOTE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ce document n'est pas un devis");
        }
        if ("ACCEPTED".equals(q.status)) {
            String inv = jdbc.query("select number from commercial_documents where ref_id = ? and kind = 'INVOICE' and status <> 'CANCELLED' limit 1",
                    rs -> rs.next() ? rs.getString(1) : null, quoteId);
            throw new ApiException(ErrorCode.CONFLICT, "Devis déjà transformé en facture" + (inv == null ? "" : " n° " + inv));
        }
        if ("CANCELLED".equals(q.status)) {
            throw new ApiException(ErrorCode.CONFLICT, "Devis annulé");
        }
        LocalDate date = today();
        UUID id = UUID.randomUUID();
        String number = nextNumber(Kind.INVOICE, date);
        Map<String, Object> content = new LinkedHashMap<>(q.content);
        content.put("refProforma", q.number);
        jdbc.update("""
                        insert into commercial_documents (id, tenant_id, kind, number, status, origin, issue_date, due_date, ref_id, client, content,
                          lines, issuer, object, subtotal, discount, vat_rate, vat, total, paid, created_by, updated_by)
                        select ?, tenant_id, 'INVOICE', ?, 'ISSUED', 'QUOTE', ?, ?, id, client, ?::jsonb, lines, ?::jsonb, object, subtotal, discount,
                          vat_rate, vat, total, 0, ?, ? from commercial_documents where id = ?""",
                id, number, Date.valueOf(date), Date.valueOf(date), json(content), json(issuer()), CurrentUser.name(), CurrentUser.name(), quoteId);
        jdbc.update("update commercial_documents set status = 'ACCEPTED', updated_at = now(), updated_by = ? where id = ?", CurrentUser.name(), quoteId);
        audit.record(q.tenantId, "COMMERCIAL_QUOTE_ACCEPTED", "CommercialDocument", quoteId, Map.of("quote", q.number, "invoice", number));
        return get(id);
    }

    @Transactional
    public Document cancel(UUID id, String reason) {
        Stored d = load(id);
        if ("CANCELLED".equals(d.status)) {
            return get(id);
        }
        if (d.paid > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "Un paiement est enregistré sur cette facture : elle ne s'annule pas");
        }
        jdbc.update("update commercial_documents set status = 'CANCELLED', cancel_reason = ?, updated_at = now(), updated_by = ? where id = ?",
                reason.trim(), CurrentUser.name(), id);
        audit.record(d.tenantId, "COMMERCIAL_DOCUMENT_CANCELLED", "CommercialDocument", id, Map.of("number", d.number, "reason", reason.trim()));
        return get(id);
    }

    // ============================================================================================ paiements et abonnement

    @Transactional
    public Document addPayment(UUID id, CommercialModel.PaymentRequest r) {
        Stored d = load(id);
        if (d.kind != Kind.INVOICE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Les paiements s'enregistrent sur une facture");
        }
        if ("CANCELLED".equals(d.status) || "PAID".equals(d.status)) {
            throw new ApiException(ErrorCode.CONFLICT, "Facture " + statusLabel(d.status));
        }
        long rest = d.total - d.paid;
        if (r.amount() > rest) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le montant dépasse le reste à payer (" + CommercialFormat.money(rest) + " F CFA)");
        }
        LocalDate paidOn = r.paidOn() == null ? today() : r.paidOn();
        jdbc.update("insert into commercial_payments (id, document_id, tenant_id, amount, paid_on, method, reference, created_by) values (?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), id, d.tenantId, r.amount(), Date.valueOf(paidOn), r.method().trim(), t(r.reference()), CurrentUser.name());
        long paid = d.paid + r.amount();
        String status = paid >= d.total ? "PAID" : "PARTIAL";
        jdbc.update("update commercial_documents set paid = ?, status = ?, updated_at = now(), updated_by = ? where id = ?", paid, status, CurrentUser.name(), id);
        audit.record(d.tenantId, "COMMERCIAL_PAYMENT_RECORDED", "CommercialDocument", id,
                Map.of("number", d.number, "amount", r.amount(), "method", r.method(), "status", status));
        if ("PAID".equals(status) && d.tenantId != null) {
            int months = subscriptionMonths(d.lines);
            if (months > 0) {
                extendSubscription(d.tenantId, months, d.periodEnd, paid, r.method(), d.number, paidOn);
            }
        }
        return get(id);
    }

    private static int subscriptionMonths(List<Group> groups) {
        return groups.stream().filter(g -> GROUP_SUBSCRIPTION.equals(g.group())).flatMap(g -> g.items().stream())
                .filter(l -> "mois".equals(l.unit())).mapToInt(Line::q).sum();
    }

    /**
     * Prolonge l'abonnement de la pharmacie (« payé jusqu'au ») et ajoute la ligne de paiement aux notes, au format lu par
     * l'onglet Abonnement de la console (« Paiement N F (moyen, réf. X) le jj/mm/aaaa · N mois · jusqu'au aaaa-mm-jj »).
     */
    private LocalDate extendSubscription(UUID tenantId, int months, LocalDate periodEnd, long amount, String method, String ref, LocalDate paidOn) {
        TenantInfo t = tenant(tenantId);
        LocalDate today = today();
        LocalDate end;
        if (periodEnd != null) {
            end = t.end != null && t.end.isAfter(periodEnd) ? t.end : periodEnd;
        } else {
            LocalDate base = t.end != null && t.end.isAfter(today) ? t.end : today;
            end = base.plusMonths(months);
        }
        String line = "Paiement " + amount + " F (" + clean(method) + (blank(ref) ? "" : ", réf. " + clean(ref)) + ") le " + FR_DAY.format(paidOn)
                + " · " + months + " mois · jusqu'au " + end;
        String notes = appendNote(t.notes, line);
        jdbc.update("update tenants set subscription_end = ?, subscription_start = coalesce(subscription_start, ?), subscription_notes = ?, updated_at = now() where id = ?",
                Date.valueOf(end), Date.valueOf(paidOn), notes, tenantId);
        audit.record(tenantId, "TENANT_SUBSCRIPTION_UPDATED", "Tenant", tenantId,
                Map.of("before", Map.of("end", String.valueOf(t.end)), "end", end.toString(), "payment", line));
        return end;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[()\\n\\r]", " ").trim();
    }

    /** Ajoute une ligne aux notes (1 000 caractères au plus : les plus anciennes lignes de paiement cèdent la place). */
    static String appendNote(String notes, String line) {
        List<String> lines = new ArrayList<>(blank(notes) ? List.of() : Arrays.asList(notes.split("\n")));
        lines.add(line);
        String out = String.join("\n", lines);
        while (out.length() > 1000) {
            int i = -1;
            for (int k = 0; k < lines.size() - 1; k++) {
                if (lines.get(k).startsWith("Paiement ")) {
                    i = k;
                    break;
                }
            }
            if (i < 0) {
                lines.remove(0);
            } else {
                lines.remove(i);
            }
            out = String.join("\n", lines);
        }
        return out;
    }

    /** Paiement d'abonnement encaissé depuis Pharmacies › Abonnement : facture réglée, échéance prolongée. */
    @Transactional
    public Map<String, Object> subscriptionPayment(CommercialModel.SubscriptionPaymentRequest r) {
        TenantInfo t = tenant(r.tenantId());
        LocalDate today = today();
        LocalDate paidOn = r.paidOn() == null ? today : r.paidOn();
        boolean ahead = t.end != null && t.end.isAfter(today);
        LocalDate start = ahead ? t.end.plusDays(1) : today;
        LocalDate end = (ahead ? t.end : today).plusMonths(r.months());
        String formule = CommercialSettings.planOf(t.plan);
        boolean even = r.amount() % r.months() == 0;
        Offer offer = new Offer(false, false, formule, even ? r.months() : 1, Map.of(), Map.of(), List.of(), 0L, BigDecimal.ZERO, null,
                even ? r.amount() / r.months() : r.amount(),
                "du " + CommercialFormat.date(start) + " au " + CommercialFormat.date(end) + (even ? "" : ", " + r.months() + " mois"));
        Document inv = insertSheet(Kind.INVOICE, "PAYMENT", t.id, null, paidOn, "Abonnement IGS Pharma, " + r.months() + " mois", offer, start, end, null, null);
        // l'échéance et la note de l'onglet Abonnement suivent le paiement encaissé (même calcul qu'avant ce module)
        jdbc.update("insert into commercial_payments (id, document_id, tenant_id, amount, paid_on, method, reference, created_by) values (?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), inv.id(), t.id, r.amount(), Date.valueOf(paidOn), r.method().trim(), t(r.reference()), CurrentUser.name());
        jdbc.update("update commercial_documents set paid = total, status = 'PAID' where id = ?", inv.id());
        String ref = inv.number() + (blank(r.reference()) ? "" : " / " + r.reference().trim());
        LocalDate newEnd = extendSubscription(t.id, r.months(), end, r.amount(), r.method(), ref, paidOn);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoiceId", inv.id());
        out.put("invoice", inv.number());
        out.put("expiresAt", newEnd.toString());
        return out;
    }

    // ============================================================================================ mensualités

    public static YearMonth period(String p) {
        try {
            return YearMonth.parse(p);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mois attendu au format AAAA-MM");
        }
    }

    @Transactional(readOnly = true)
    public List<MonthlyCandidate> monthlyCandidates(YearMonth p) {
        LocalDate first = p.atDay(1);
        LocalDate last = p.atEndOfMonth();
        return jdbc.query("""
                select t.id, t.code, t.name, t.status, t.subscription_plan, t.subscription_amount, t.subscription_end, t.email,
                       (select d.number from commercial_documents d where d.tenant_id = t.id and d.origin = 'MONTHLY' and d.period_start = ?
                          and d.status <> 'CANCELLED' limit 1) as invoiced
                from tenants t
                where t.status in ('ACTIVE', 'TRIAL') and upper(coalesce(t.subscription_plan, '')) <> 'DEMO' and coalesce(t.subscription_amount, 0) > 0
                order by t.name""", (rs, i) -> {
            LocalDate end = day(rs, "subscription_end");
            return new MonthlyCandidate(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getString("status"),
                    CommercialSettings.planOf(rs.getString("subscription_plan")), rs.getLong("subscription_amount"), end, rs.getString("email"),
                    rs.getString("invoiced"), end != null && !end.isBefore(last));
        }, Date.valueOf(first));
    }

    @Transactional
    public List<Row> generateMonthly(CommercialModel.MonthlyRequest r) {
        YearMonth p = period(r.period());
        Map<UUID, MonthlyCandidate> byId = new LinkedHashMap<>();
        monthlyCandidates(p).forEach(c -> byId.put(c.tenantId(), c));
        List<UUID> created = new ArrayList<>();
        String month = CommercialFormat.month(p);
        for (UUID id : new LinkedHashSet<>(r.tenantIds())) {
            MonthlyCandidate c = byId.get(id);
            if (c == null || c.invoiced() != null) {
                continue;
            }
            Offer offer = new Offer(false, false, c.plan(), 1, Map.of(), Map.of(), List.of(), 0L, BigDecimal.ZERO, null, c.fee(), month);
            created.add(insertSheet(Kind.INVOICE, "MONTHLY", id, null, today(), "Abonnement IGS Pharma, " + month, offer, p.atDay(1),
                    p.atEndOfMonth(), null, null).id());
        }
        return created.isEmpty() ? List.of() : rows("d.id = any(?::uuid[])", new Object[]{ids(created)}, 500);
    }

    // ============================================================================================ relances et mises en demeure

    @Transactional(readOnly = true)
    public Dunning dunning() {
        int delay = issuer().relanceJours();
        LocalDate today = today();
        String unpaid = "d.kind = 'INVOICE' and d.status in ('ISSUED', 'SENT', 'PARTIAL') and d.total > d.paid";
        String hasLetter = "exists (select 1 from commercial_documents l where l.kind = '%s' and l.status <> 'CANCELLED'"
                + " and l.content -> 'invoices' @> jsonb_build_array(jsonb_build_object('id', d.id::text))%s)";
        List<Row> toRemind = rows(unpaid + " and d.issue_date <= ? and not " + hasLetter.formatted("REMINDER", "") + " and not " + hasLetter.formatted("FORMAL_NOTICE", ""),
                new Object[]{Date.valueOf(today.minusDays(delay))}, 500);
        List<Row> toNotice = rows(unpaid + " and " + hasLetter.formatted("REMINDER", " and l.issue_date <= ?") + " and not " + hasLetter.formatted("FORMAL_NOTICE", ""),
                new Object[]{Date.valueOf(today.minusDays(REMINDER_DELAY))}, 500);
        List<Row> letters = rows("d.kind in ('REMINDER', 'FORMAL_NOTICE')", new Object[0], 300);
        return new Dunning(toRemind, toNotice, letters);
    }

    @Transactional
    public Document letter(CommercialModel.LetterRequest r) {
        if (r.kind() != Kind.REMINDER && r.kind() != Kind.FORMAL_NOTICE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Courrier attendu : relance ou mise en demeure");
        }
        List<Stored> invoices = new LinkedHashSet<>(r.invoiceIds()).stream().map(this::load).toList();
        Stored first = invoices.get(0);
        for (Stored i : invoices) {
            if (i.kind != Kind.INVOICE || !Set.of("ISSUED", "SENT", "PARTIAL").contains(i.status) || i.total <= i.paid) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "La facture " + i.number + " n'est pas impayée");
            }
            if (!Objects.equals(i.tenantId, first.tenantId)
                    || i.tenantId == null && !Objects.equals(i.client.pharmacie(), first.client.pharmacie())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Un courrier porte sur les factures d'une seule pharmacie");
            }
        }
        List<InvoiceRef> refs = invoices.stream().map(i -> new InvoiceRef(i.id, i.number, i.issueDate, i.object, i.total, i.paid)).toList();
        UUID reminderId = null;
        String reminderNumber = null;
        LocalDate reminderDate = null;
        if (r.kind() == Kind.FORMAL_NOTICE) {
            for (Stored i : invoices) {
                List<Object[]> rem = jdbc.query("""
                        select l.id, l.number, l.issue_date from commercial_documents l where l.kind = 'REMINDER' and l.status <> 'CANCELLED'
                          and l.content -> 'invoices' @> jsonb_build_array(jsonb_build_object('id', ?::text)) order by l.issue_date desc limit 1""",
                        (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2), rs.getDate(3).toLocalDate()}, i.id.toString());
                if (!rem.isEmpty() && (reminderDate == null || ((LocalDate) rem.get(0)[2]).isAfter(reminderDate))) {
                    reminderId = (UUID) rem.get(0)[0];
                    reminderNumber = (String) rem.get(0)[1];
                    reminderDate = (LocalDate) rem.get(0)[2];
                }
            }
        }
        Letter letter = new Letter(refs, reminderId, reminderNumber, reminderDate, r.kind() == Kind.REMINDER ? REMINDER_DELAY : NOTICE_DELAY, t(r.note()));
        LocalDate date = today();
        UUID id = UUID.randomUUID();
        String number = nextNumber(r.kind(), date);
        String nums = String.join(", ", refs.stream().map(InvoiceRef::number).toList());
        String object = (r.kind() == Kind.REMINDER ? "Relance, " : "Mise en demeure, ") + (refs.size() > 1 ? "factures n° " : "facture n° ") + nums;
        Client client = first.tenantId == null ? first.client : resolveClient(first.tenantId, first.client);
        jdbc.update("""
                        insert into commercial_documents (id, tenant_id, kind, number, status, origin, issue_date, due_date, ref_id, client, content,
                          issuer, object, subtotal, total, paid, created_by, updated_by)
                        values (?, ?, ?, ?, 'ISSUED', 'MANUAL', ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?, 0, ?, ?)""",
                id, first.tenantId, r.kind().name(), number, Date.valueOf(date), Date.valueOf(date.plusDays(letter.delayDays())),
                reminderId != null ? reminderId : first.id, json(client), json(letter), json(issuer()), object, letter.rest(), letter.rest(),
                CurrentUser.name(), CurrentUser.name());
        audit.record(first.tenantId, r.kind() == Kind.REMINDER ? "COMMERCIAL_REMINDER_CREATED" : "COMMERCIAL_FORMAL_NOTICE_CREATED",
                "CommercialDocument", id, Map.of("number", number, "invoices", nums, "rest", letter.rest()));
        return get(id);
    }

    // ============================================================================================ contrats

    @Transactional
    public Document createContract(CommercialModel.ContractRequest r) {
        ContractAnswers a = r.answers();
        String code = r.tenantId() == null ? null : tenant(r.tenantId()).code;
        Client c = trim(new Client(a.pharmacie(), a.titulaire(), a.adresse(), null, a.tel(), a.email(), a.ninea(), a.rccm(), code));
        if (blank(c.pharmacie())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez la pharmacie");
        }
        LocalDate date = a.faitLe() == null ? today() : a.faitLe();
        UUID id = UUID.randomUUID();
        String number = nextNumber(Kind.CONTRACT, date);
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("answers", a);
        content.put("tenantCode", code);
        jdbc.update("""
                        insert into commercial_documents (id, tenant_id, kind, number, status, origin, issue_date, ref_id, client, content, issuer, object,
                          created_by, updated_by) values (?, ?, 'CONTRACT', ?, 'ISSUED', 'MANUAL', ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?)""",
                id, r.tenantId(), number, Date.valueOf(date), r.quoteId(), json(c), json(content), json(issuer()),
                "Contrat d'abonnement et de services IGS Pharma", CurrentUser.name(), CurrentUser.name());
        audit.record(r.tenantId(), "COMMERCIAL_CONTRACT_CREATED", "CommercialDocument", id, Map.of("number", number, "client", c.pharmacie()));
        return get(id);
    }

    /** Réponses proposées pour le questionnaire, reprises d'un devis et (ou) de la fiche de la pharmacie. */
    @Transactional(readOnly = true)
    public ContractAnswers prefill(UUID quoteId, UUID tenantId) {
        Client c = Client.EMPTY;
        String devis = null;
        String formule = null;
        Boolean inventaire = null;
        Integer mois = null;
        Long materiel = null;
        String autreLabel = null;
        Long autrePrix = null;
        Integer autreQte = null;
        Long remise = null;
        String arrete = null;
        LocalDate arreteDate = null;
        String societe = null;
        UUID tid = tenantId;
        if (quoteId != null) {
            Stored q = load(quoteId);
            c = q.client;
            devis = q.number;
            tid = tid == null ? q.tenantId : tid;
            Offer o = mapper.convertValue(q.content.get("offer"), Offer.class);
            if (o != null) {
                formule = blank(o.formule()) ? null : o.formule();
                inventaire = Boolean.TRUE.equals(o.inventaire());
                mois = o.mois();
                remise = o.remise();
            }
            long mat = q.lines.stream().filter(g -> g.group().startsWith("Matériel")).flatMap(g -> g.items().stream()).mapToLong(Line::amount).sum();
            materiel = mat;
            Line other = q.lines.stream().filter(g -> g.group().startsWith("Autres")).flatMap(g -> g.items().stream()).findFirst().orElse(null);
            if (other != null) {
                autreLabel = other.label();
                autrePrix = other.pu();
                autreQte = other.q();
            }
        }
        if (tid != null) {
            TenantInfo t = tenant(tid);
            Client tc = t.client();
            c = new Client(pick(c.pharmacie(), tc.pharmacie()), pick(c.titulaire(), tc.titulaire()), pick(c.adresse(), tc.adresse()),
                    pick(c.ville(), tc.ville()), pick(c.tel(), tc.tel()), pick(c.email(), tc.email()), pick(c.ninea(), tc.ninea()),
                    pick(c.rccm(), tc.rccm()), tc.code());
            arrete = t.arreteNumber;
            arreteDate = t.authorizationDate;
            societe = t.legalName != null && !t.legalName.equalsIgnoreCase(t.name) ? t.legalName : null;
            if (formule == null && t.plan != null && !"DEMO".equalsIgnoreCase(t.plan)) {
                formule = CommercialSettings.planOf(t.plan);
            }
        }
        String adresse = Arrays.asList(c.adresse(), c.ville()).stream().filter(s -> !blank(s)).reduce((a, b) -> a + ", " + b).orElse(null);
        return new ContractAnswers(c.pharmacie(), c.titulaire(), societe == null ? null : "SOCIETE", societe, arrete, arreteDate, adresse,
                c.ninea(), c.rccm(), c.tel(), c.email(), devis, formule, inventaire, mois, materiel, autreLabel, autrePrix, autreQte, remise,
                null, null, null, null, c.email(), null, "Dakar", today(), null, null, null, null, null);
    }

    // ============================================================================================ lecture

    /** Document tel qu'enregistré. */
    record Stored(UUID id, UUID tenantId, String tenantCode, Kind kind, String number, String status, String origin, LocalDate issueDate,
                  LocalDate dueDate, LocalDate periodStart, LocalDate periodEnd, UUID refId, Client client, Map<String, Object> content,
                  List<Group> lines, Issuer issuer, String object, long subtotal, long discount, BigDecimal vatRate, long vat, long total,
                  long paid, String cancelReason, Instant sentAt, Instant createdAt, String createdBy) {
    }

    private static final String SELECT = """
            select d.*, t.code as tenant_code from commercial_documents d left join tenants t on t.id = d.tenant_id""";

    private final RowMapper<Stored> storedMapper = (rs, i) -> new Stored(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
            rs.getString("tenant_code"), Kind.valueOf(rs.getString("kind")), rs.getString("number"), rs.getString("status"), rs.getString("origin"),
            day(rs, "issue_date"), day(rs, "due_date"), day(rs, "period_start"), day(rs, "period_end"), rs.getObject("ref_id", UUID.class),
            read(rs.getString("client"), Client.class, Client.EMPTY), readMap(rs.getString("content")), readLines(rs.getString("lines")),
            read(rs.getString("issuer"), Issuer.class, Issuer.defaults()).orDefaults(), rs.getString("object"), rs.getLong("subtotal"),
            rs.getLong("discount"), rs.getBigDecimal("vat_rate"), rs.getLong("vat"), rs.getLong("total"), rs.getLong("paid"),
            rs.getString("cancel_reason"), ts(rs, "sent_at"), ts(rs, "created_at"), rs.getString("created_by"));

    Stored load(UUID id) {
        List<Stored> l = jdbc.query(SELECT + " where d.id = ?", storedMapper, id);
        if (l.isEmpty()) {
            throw ApiException.notFound("Document");
        }
        return l.get(0);
    }

    @Transactional(readOnly = true)
    public Document get(UUID id) {
        Stored d = load(id);
        String refNumber = d.refId == null ? null
                : jdbc.query("select number from commercial_documents where id = ?", rs -> rs.next() ? rs.getString(1) : null, d.refId);
        List<Payment> payments = jdbc.query("""
                select id, amount, paid_on, method, reference, created_at, created_by from commercial_payments where document_id = ? order by paid_on, created_at""",
                (rs, i) -> new Payment(rs.getObject(1, UUID.class), rs.getLong(2), rs.getDate(3).toLocalDate(), rs.getString(4), rs.getString(5),
                        ts(rs, "created_at"), rs.getString(7)), id);
        List<Send> sends = jdbc.query("""
                select s.id, s.to_address, s.subject, s.library, s.sent_by, s.created_at,
                       (select string_agg(distinct coalesce(e.status, ''), ',') from email_outbox e where e.id = any(s.email_ids)) as mail_status
                from commercial_sends s where ? = any(s.document_ids) order by s.created_at desc""",
                (rs, i) -> new Send(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), arr(rs.getArray(4)), rs.getString(5),
                        ts(rs, "created_at"), rs.getString("mail_status")), id);
        return new Document(d.id, d.tenantId, d.tenantCode, d.kind, d.number, d.status, d.origin, d.issueDate, d.dueDate, d.periodStart, d.periodEnd,
                d.refId, refNumber, d.client, d.content, d.lines, d.issuer, d.object, d.subtotal, d.discount, d.vatRate, d.vat, d.total, d.paid,
                d.cancelReason, d.sentAt, d.createdAt, d.createdBy, payments, sends);
    }

    @Transactional(readOnly = true)
    public List<Row> list(String kind, String status, UUID tenantId, String q) {
        List<String> where = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (!blank(kind)) {
            where.add("d.kind = any(?::text[])");
            args.add(Arrays.stream(kind.split(",")).map(String::trim).toArray(String[]::new));
        }
        if (!blank(status)) {
            if ("UNPAID".equals(status)) {
                where.add("d.kind = 'INVOICE' and d.status in ('ISSUED', 'SENT', 'PARTIAL') and d.total > d.paid");
            } else {
                where.add("d.status = ?");
                args.add(status);
            }
        }
        if (tenantId != null) {
            where.add("d.tenant_id = ?");
            args.add(tenantId);
        }
        if (!blank(q)) {
            where.add("(d.number ilike ? or d.client ->> 'pharmacie' ilike ? or coalesce(t.code, '') ilike ? or coalesce(d.object, '') ilike ?)");
            String like = "%" + q.trim().replace("%", "") + "%";
            args.addAll(List.of(like, like, like, like));
        }
        return rows(where.isEmpty() ? "true" : String.join(" and ", where), args.toArray(), 500);
    }

    private List<Row> rows(String where, Object[] args, int limit) {
        int delay = issuer().relanceJours();
        LocalDate overdueBefore = today().minusDays(delay);
        return jdbc.query("""
                select d.id, d.tenant_id, t.code as tenant_code, d.kind, d.number, d.status, d.origin, d.issue_date, d.period_start,
                       d.client ->> 'pharmacie' as pharmacie, d.client ->> 'email' as email, d.object, d.total, d.paid,
                       (select r.number from commercial_documents r where r.id = d.ref_id) as ref_number, d.sent_at, d.created_by
                from commercial_documents d left join tenants t on t.id = d.tenant_id
                where """ + " " + where + " order by d.issue_date desc, d.number desc limit " + limit, (rs, i) -> {
            Kind k = Kind.valueOf(rs.getString("kind"));
            String st = rs.getString("status");
            LocalDate issued = day(rs, "issue_date");
            boolean overdue = k == Kind.INVOICE && Set.of("ISSUED", "SENT", "PARTIAL").contains(st) && rs.getLong("total") > rs.getLong("paid")
                    && issued != null && !issued.isAfter(overdueBefore);
            return new Row(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("tenant_code"), k,
                    rs.getString("number"), st, rs.getString("origin"), issued, day(rs, "period_start"), rs.getString("pharmacie"),
                    rs.getString("email"), rs.getString("object"), rs.getLong("total"), rs.getLong("paid"), rs.getString("ref_number"),
                    ts(rs, "sent_at"), rs.getString("created_by"), overdue);
        }, args);
    }

    // ============================================================================================ PDF

    public record Pdf(byte[] bytes, String fileName) {
    }

    @Transactional(readOnly = true)
    public Pdf pdf(UUID id) {
        return pdf(load(id));
    }

    private Pdf pdf(Stored d) {
        byte[] bytes = switch (d.kind) {
            case QUOTE, INVOICE -> sheets.sheet(sheet(d), false);
            case REMINDER, FORMAL_NOTICE -> sheets.letter(new CommercialPdf.LetterSheet(d.kind, d.number, d.issueDate, d.client,
                    mapper.convertValue(d.content, Letter.class), d.issuer, "CANCELLED".equals(d.status)));
            case CONTRACT -> contracts.render(mapper.convertValue(d.content.get("answers"), ContractAnswers.class), d.number,
                    d.content.get("tenantCode") == null ? d.tenantCode : d.content.get("tenantCode").toString(), d.issuer, prices());
        };
        return new Pdf(bytes, fileName(d.kind, d.number, d.client.pharmacie()));
    }

    static String fileName(Kind k, String number, String pharmacie) {
        String base = switch (k) {
            case QUOTE -> "Devis";
            case INVOICE -> "Facture";
            case REMINDER -> "Relance";
            case FORMAL_NOTICE -> "Mise_en_demeure";
            case CONTRACT -> "Contrat";
        };
        String ph = pharmacie == null ? "" : "_" + java.text.Normalizer.normalize(pharmacie, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_|_$", "");
        return "DIXIT_" + base + "_" + number + (ph.length() > 41 ? ph.substring(0, 41) : ph) + ".pdf";
    }

    private CommercialPdf.Sheet sheet(Stored d) {
        Offer o = mapper.convertValue(d.content.get("offer"), Offer.class);
        Prices p = prices();
        Map<?, ?> tarifs = d.content.get("tarifs") instanceof Map<?, ?> m ? m : Map.of();
        long pro = tarifs.get("pro") instanceof Number n ? n.longValue() : p.pro();
        long premium = tarifs.get("premium") instanceof Number n ? n.longValue() : p.premium();
        Prices shown = new Prices(p.adhesion(), p.inventaire(), pro, premium, p.materiel());
        String formule = o == null || blank(o.formule()) ? null : o.formule();
        long planPrice = o != null && o.prixFormule() != null && o.prixFormule() > 0 ? o.prixFormule() : shown.plan(formule);
        return new CommercialPdf.Sheet(d.kind, d.number, d.issueDate, o == null || o.validite() == null ? 30 : o.validite(),
                d.content.get("refProforma") == null ? null : d.content.get("refProforma").toString(), d.object, d.client, d.lines,
                new Totals(d.subtotal, d.discount, d.subtotal - d.discount, d.vat, d.total), d.vatRate, formule, o == null || o.mois() == null ? 0 : o.mois(),
                planPrice, d.paid, "CANCELLED".equals(d.status), d.issuer, shown);
    }

    /** Aperçu d'un devis ou d'une facture avant enregistrement (numéro provisoire). */
    @Transactional(readOnly = true)
    public byte[] preview(DocumentRequest r) {
        Prices t = prices();
        Client c = resolveClient(r.tenantId(), r.client());
        List<Group> groups = CommercialPdf.lines(r.offer(), t);
        Totals tot = CommercialPdf.totals(groups, r.offer());
        String formule = blank(r.offer().formule()) ? null : r.offer().formule();
        long planPrice = r.offer().prixFormule() != null && r.offer().prixFormule() > 0 ? r.offer().prixFormule() : t.plan(formule);
        LocalDate date = r.issueDate() == null ? today() : r.issueDate();
        Kind k = r.kind() == Kind.INVOICE ? Kind.INVOICE : Kind.QUOTE;
        return sheets.sheet(new CommercialPdf.Sheet(k, k.prefix + "-" + date.getYear() + "-" + "(aperçu)", date,
                r.offer().validite() == null ? 30 : r.offer().validite(), null, blank(r.object()) ? defaultObject(r.offer(), groups) : r.object(), c,
                groups, tot, r.offer().tva(), formule, r.offer().mois() == null ? 0 : r.offer().mois(), planPrice, 0, false, issuer(), t), false);
    }

    @Transactional(readOnly = true)
    public byte[] previewContract(UUID tenantId, ContractAnswers a) {
        return contracts.render(a, null, tenantId == null ? null : tenant(tenantId).code, issuer(), prices());
    }

    // ============================================================================================ bibliothèque

    static final List<CommercialModel.LibraryItem> LIBRARY = List.of(
            new CommercialModel.LibraryItem("contrat-vierge", "Contrat d'abonnement, modèle à remplir à la main",
                    "Contrat et annexes 1 à 7, champs en pointillés", "DIXIT_Contrat_IGS_Pharma_modele.pdf"),
            new CommercialModel.LibraryItem("cgu-cgv", "Conditions générales de vente et d'utilisation",
                    "CGV, CGU et accord de sous-traitance des données personnelles", "IGS_Pharma_CGU_CGV.pdf"),
            new CommercialModel.LibraryItem("offre", "Présentation et offre commerciale",
                    "Fonctions du logiciel, formules, packs et matériel", "IGS_Pharma_Presentation_et_offre.pdf"),
            new CommercialModel.LibraryItem("devis-vierge", "Devis proforma vierge", "À remplir à la main", "DIXIT_Devis_proforma_vierge.pdf"),
            new CommercialModel.LibraryItem("facture-vierge", "Facture vierge", "À remplir à la main", "DIXIT_Facture_vierge.pdf"));

    public CommercialModel.LibraryItem libraryItem(String key) {
        return LIBRARY.stream().filter(l -> l.key().equals(key)).findFirst().orElseThrow(() -> ApiException.notFound("Document"));
    }

    @Transactional(readOnly = true)
    public byte[] library(String key) {
        Issuer em = issuer();
        Prices t = prices();
        return switch (libraryItem(key).key()) {
            case "contrat-vierge" -> contracts.render(null, null, null, em, t);
            case "cgu-cgv" -> resourceBytes("/commercial/library/IGS_Pharma_CGU_CGV.pdf");
            case "offre" -> resourceBytes("/commercial/library/IGS_Pharma_Presentation_et_offre.pdf");
            case "devis-vierge", "facture-vierge" -> sheets.sheet(new CommercialPdf.Sheet("devis-vierge".equals(key) ? Kind.QUOTE : Kind.INVOICE, "", today(),
                    30, null, null, Client.EMPTY, List.of(), new Totals(0, 0, 0, 0, 0), BigDecimal.ZERO, null, 0, 0, 0, false, em, t), true);
            default -> throw ApiException.notFound("Document");
        };
    }

    private static byte[] resourceBytes(String path) {
        try (InputStream in = CommercialService.class.getResourceAsStream(path)) {
            if (in == null) {
                throw ApiException.notFound("Document");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Document illisible");
        }
    }

    // ============================================================================================ e-mails

    @Transactional(readOnly = true)
    public MailDraft draft(List<UUID> documentIds, List<String> library) {
        List<Stored> docs = (documentIds == null ? List.<UUID>of() : documentIds).stream().map(this::load).toList();
        Stored main = docs.isEmpty() ? null : docs.get(0);
        List<Attachment> att = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Stored d : docs) {
            if (seen.add(d.id.toString())) {
                att.add(new Attachment(d.id.toString(), d.kind.label + " " + d.number, true));
            }
        }
        List<String> invoiceNumbers = new ArrayList<>();
        long rest = main == null ? 0 : Math.max(0, main.total - main.paid);
        if (main != null && (main.kind == Kind.REMINDER || main.kind == Kind.FORMAL_NOTICE)) {
            Letter l = mapper.convertValue(main.content, Letter.class);
            for (InvoiceRef i : l.invoices()) {
                invoiceNumbers.add(i.number());
                if (seen.add(i.id().toString())) {
                    att.add(new Attachment(i.id().toString(), "Facture " + i.number(), true));
                }
            }
            rest = l.rest();
        }
        Set<String> lib = new LinkedHashSet<>(library == null ? List.of() : library);
        if (main == null && lib.isEmpty()) {
            lib.addAll(List.of("offre", "cgu-cgv", "contrat-vierge"));
        }
        if (main != null && main.kind == Kind.QUOTE) {
            lib.addAll(List.of("contrat-vierge", "cgu-cgv", "offre"));
        }
        for (CommercialModel.LibraryItem item : LIBRARY) {
            att.add(new Attachment("lib:" + item.key(), item.title(), lib.contains(item.key())));
        }
        String sender = CurrentUser.name();
        CommercialMail.Draft dr = CommercialMail.draft(main == null ? null : main.kind, main == null ? null : main.origin,
                main == null ? null : main.status, main == null ? null : main.number, main == null ? Client.EMPTY : main.client,
                main == null ? 0 : main.total, rest, main == null || main.periodStart == null ? null : YearMonth.from(main.periodStart),
                invoiceNumbers, sender);
        List<String> to = new ArrayList<>();
        if (main != null && !blank(main.client.email())) {
            to.add(main.client.email());
        }
        if (main != null && main.kind == Kind.CONTRACT) {
            ContractAnswers a = mapper.convertValue(main.content.get("answers"), ContractAnswers.class);
            if (a != null && !blank(a.emailFacturation()) && !to.contains(a.emailFacturation())) {
                to.add(a.emailFacturation());
            }
        }
        return new MailDraft(to, dr.subject(), dr.body(), att);
    }

    @Transactional
    public Map<String, Object> send(MailRequest r) {
        List<Stored> docs = new LinkedHashSet<>(r.documentIds() == null ? List.<UUID>of() : r.documentIds()).stream().map(this::load).toList();
        List<String> lib = r.library() == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(r.library()));
        lib.forEach(this::libraryItem);
        if (docs.isEmpty() && lib.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Joignez au moins un document");
        }
        List<Doc> files = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Stored d : docs) {
            Pdf p = pdf(d);
            files.add(Doc.pdf(p.fileName(), p.bytes()));
            names.add(d.kind.label + " n° " + d.number);
        }
        for (String key : lib) {
            CommercialModel.LibraryItem item = libraryItem(key);
            files.add(Doc.pdf(item.file(), library(key)));
            names.add(item.title());
        }
        UUID tenantId = r.tenantId() != null ? r.tenantId() : docs.stream().map(Stored::tenantId).filter(Objects::nonNull).findFirst().orElse(null);
        Issuer em = issuer();
        String senderEmail = jdbc.query("select email from platform_users where id = ?", rs -> rs.next() ? rs.getString(1) : null, CurrentUser.id());
        String replyTo = blank(senderEmail) ? t(em.email()) : senderEmail;
        Kind mainKind = docs.isEmpty() ? null : docs.get(0).kind;
        String html = CommercialMail.html(r.subject().trim(), CommercialMail.kicker(mainKind), r.body(), names, CurrentUser.name(), replyTo, em);
        List<UUID> emailIds = new ArrayList<>();
        List<String> to = r.to().stream().map(String::trim).distinct().toList();
        String refId = docs.isEmpty() ? "library" : docs.get(0).id.toString();
        for (String addr : to) {
            UUID eid = notifications.queue(new Outgoing(null, "COMMERCIAL_" + (mainKind == null ? "LIBRARY" : mainKind.name()), addr, r.subject().trim(), html)
                    .from(CommercialMail.FROM_NAME, replyTo).attach(files).about("COMMERCIAL", refId, CurrentUser.name()));
            if (eid != null) {
                emailIds.add(eid);
            }
        }
        UUID sendId = UUID.randomUUID();
        jdbc.update("""
                        insert into commercial_sends (id, tenant_id, document_ids, library, to_address, subject, email_ids, sent_by)
                        values (?, ?, ?::uuid[], ?::text[], ?, ?, ?::uuid[], ?)""",
                sendId, tenantId, ids(docs.stream().map(Stored::id).toList()), lib.toArray(String[]::new), String.join(", ", to),
                r.subject().trim(), ids(emailIds), CurrentUser.name());
        if (!docs.isEmpty()) {
            jdbc.update("""
                    update commercial_documents set sent_at = now(), status = case when status = 'ISSUED' then 'SENT' else status end
                    where id = any(?::uuid[])""", (Object) ids(docs.stream().map(Stored::id).toList()));
        }
        audit.record(tenantId, "COMMERCIAL_DOCUMENTS_SENT", "CommercialSend", sendId, Map.of("to", String.join(", ", to),
                "documents", String.join(", ", docs.stream().map(Stored::number).toList()), "library", String.join(", ", lib)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sendId", sendId);
        out.put("emails", emailIds.size());
        out.put("attachments", names);
        return out;
    }

    // ============================================================================================ côté pharmacie

    private static final String TENANT_KINDS = "d.kind in ('INVOICE', 'REMINDER', 'FORMAL_NOTICE') and d.status <> 'CANCELLED'";

    /** Factures, relances et mises en demeure de la pharmacie connectée (RLS : sa ligne seulement). */
    @Transactional(readOnly = true)
    public List<TenantDocument> tenantDocuments() {
        UUID tenantId = TenantContext.requireTenantId();
        return jdbc.query("""
                select d.id, d.kind, d.number, d.status, d.issue_date, d.object, d.total, d.paid, d.period_start, d.period_end,
                       (select r.number from commercial_documents r where r.id = d.ref_id) as ref_number
                from commercial_documents d where d.tenant_id = ? and """ + " " + TENANT_KINDS + " order by d.issue_date desc, d.number desc",
                (rs, i) -> new TenantDocument(rs.getObject(1, UUID.class), Kind.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4),
                        day(rs, "issue_date"), rs.getString(6), rs.getLong(7), rs.getLong(8), day(rs, "period_start"), day(rs, "period_end"),
                        rs.getString(11)), tenantId);
    }

    @Transactional(readOnly = true)
    public Pdf tenantPdf(UUID id) {
        UUID tenantId = TenantContext.requireTenantId();
        List<Stored> l = jdbc.query(SELECT + " where d.id = ? and d.tenant_id = ? and " + TENANT_KINDS, storedMapper, id, tenantId);
        if (l.isEmpty()) {
            throw ApiException.notFound("Document");
        }
        return pdf(l.get(0));
    }

    // ============================================================================================ outils

    static String statusLabel(String s) {
        return switch (s) {
            case "ISSUED" -> "établi";
            case "SENT" -> "envoyé";
            case "ACCEPTED" -> "accepté";
            case "PARTIAL" -> "réglé en partie";
            case "PAID" -> "réglé";
            case "CANCELLED" -> "annulé";
            default -> s;
        };
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String json, Class<T> type, T fallback) {
        if (json == null || json.isBlank() || "{}".equals(json.trim())) {
            return fallback;
        }
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            return fallback;
        }
    }

    private Map<String, Object> readMap(String json) {
        try {
            return json == null ? Map.of() : mapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    private List<Group> readLines(String json) {
        try {
            return json == null ? List.of() : mapper.readValue(json, new TypeReference<List<Group>>() {
            });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private static LocalDate day(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    /** Tableau passé en texte (« {a,b} ») et converti par PostgreSQL. */
    private static String ids(List<UUID> l) {
        return "{" + String.join(",", l.stream().map(UUID::toString).toList()) + "}";
    }

    private static Date sqlDate(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }

    private static List<String> arr(java.sql.Array a) throws SQLException {
        return a == null ? List.of() : Arrays.asList((String[]) a.getArray());
    }
}
