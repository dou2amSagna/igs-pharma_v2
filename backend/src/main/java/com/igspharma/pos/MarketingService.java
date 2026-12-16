package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.domain.AccountMovement;
import com.igspharma.pos.domain.AccountMovementRepository;
import com.igspharma.pos.domain.Customer;
import com.igspharma.pos.domain.CustomerRepository;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.CustomerKind;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleRepository;
import com.igspharma.whatsapp.WhatsAppService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Relances et vœux WhatsApp : clients débiteurs à relancer (bons à crédit restant dus, échéance, retard, dernières
 * relances), contacts des clients (refus des messages STOP, import), campagnes (vœux de fêtes, annonces, relances
 * groupées) envoyées pas à pas depuis la page (WhatsApp ouvert pour chaque client) ou automatiquement par le WhatsApp
 * Business de la pharmacie. Les textes (modèles et variables remplies pour chaque client) viennent de la page.
 */
@Service
@RequiredArgsConstructor
public class MarketingService {

    public record OpenBon(UUID saleId, String number, Instant date, long amount, long remaining) {
    }

    /** Client débiteur : reste dû, bons ouverts, échéance (plus ancien bon + délai), retard, relances. */
    public record Debtor(UUID customerId, String name, String phone, boolean optOut, long rest, List<OpenBon> bons,
                         Instant since, LocalDate dueDate, long lateDays, Instant lastReminderAt, int reminders,
                         long creditLimit) {
    }

    public record DebtorList(int dueDays, long total, int late, List<Debtor> rows) {
    }

    /** Contact : client enregistré (id) ou client de la boutique en ligne pas encore enregistré (id null, source SHOP). */
    public record Contact(UUID id, String name, String phone, String whatsapp, boolean optOut, Instant lastSaleAt,
                          int sales12m, long debt, String source) {
    }

    public record ContactUpdate(@Size(max = 40) String phone, @Size(max = 40) String whatsapp, Boolean optOut) {
    }

    /** Une ligne par contact : « nom ; téléphone » (ou virgule, tabulation). */
    public record ImportRequest(@NotBlank @Size(max = 200_000) String text, Boolean optOut) {
    }

    public record ImportResult(int created, int existing, int invalid, List<UUID> ids) {
    }

    public record ReminderRequest(@NotNull UUID customerId, @NotBlank @Pattern(regexp = "WHATSAPP|CALL|OTHER") String channel,
                                  @Min(0) Long amount, UUID campaignId) {
    }

    public record Recipient(@NotNull UUID customerId, @NotBlank @Size(max = 3800) String text) {
    }

    /**
     * Campagne : kind REMINDER (relances) ou GREETING (vœux, annonces) ; mode GUIDED (la page ouvre WhatsApp pour chaque
     * client et note l'avancement) ou AUTO (messages mis en file pour le WhatsApp Business de la pharmacie).
     */
    public record CampaignRequest(@NotBlank @Pattern(regexp = "REMINDER|GREETING") String kind,
                                  @NotBlank @Size(max = 120) String title, @NotBlank @Size(max = 4000) String body,
                                  @Size(max = 160) String media, @NotBlank @Pattern(regexp = "GUIDED|AUTO") String mode,
                                  @NotEmpty @Size(max = 3000) List<@Valid Recipient> recipients) {
    }

    public record ProgressRequest(@NotNull UUID customerId, @NotBlank @Pattern(regexp = "SENT|SKIPPED|FAILED") String status) {
    }

    public record Campaign(UUID id, String kind, String title, String body, String media, String mode, int recipients,
                           int sent, int skipped, int failed, Instant createdAt, String createdBy) {
    }

    /** Envoi automatique possible pour chaque type (WhatsApp prêt et type actif dans les réglages). */
    public record Capabilities(boolean whatsappReady, boolean autoReminders, boolean autoGreetings, int dueDays,
                               String pharmacy, String phone, String address) {
    }

    static final String REMINDER_ALERT = "CUSTOMER_REMINDER";
    static final String CAMPAIGN_ALERT = "CUSTOMER_CAMPAIGN";

    private final JdbcTemplate jdbc;
    private final AccountMovementRepository movements;
    private final CustomerRepository customers;
    private final SaleRepository sales;
    private final AccountService accounts;
    private final WhatsAppService whatsapp;
    private final TenantRepository tenants;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public Capabilities capabilities() {
        var t = tenants.findById(TenantContext.requireTenantId()).orElse(null);
        return new Capabilities(whatsapp.active(null), whatsapp.active(REMINDER_ALERT), whatsapp.active(CAMPAIGN_ALERT),
                CustomerCreditService.OVERDUE_DAYS, t == null ? "" : t.getName(), t == null ? "" : nz(t.getPhone()),
                t == null ? "" : nz(t.getAddress()));
    }

    /** Clients qui doivent de l'argent (ventes à crédit, ajustements) : du plus gros reste au plus petit. */
    @Transactional(readOnly = true)
    public DebtorList debtors() {
        Map<UUID, List<AccountMovement>> byCustomer = movements.findByAccountTypeOrderByCreatedAt(AccountType.CUSTOMER)
                .stream().collect(Collectors.groupingBy(AccountMovement::getAccountId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, List<CustomerCreditService.Open>> open = new HashMap<>();
        Set<UUID> saleIds = new HashSet<>();
        byCustomer.forEach((id, ms) -> {
            long balance = ms.stream().mapToLong(AccountService::signed).sum();
            if (balance > 0) {
                List<CustomerCreditService.Open> o = CustomerCreditService.openCharges(ms);
                open.put(id, o);
                o.stream().map(x -> x.charge().getSaleId()).filter(Objects::nonNull).forEach(saleIds::add);
            }
        });
        Map<UUID, String> numbers = saleIds.isEmpty() ? Map.of()
                : sales.findAllById(saleIds).stream().collect(Collectors.toMap(Sale::getId, Sale::getNumber));
        Map<UUID, Object[]> reminders = new HashMap<>();
        jdbc.query("select customer_id, max(created_at), count(*) from customer_reminders group by customer_id",
                rs -> {
                    reminders.put(rs.getObject(1, UUID.class), new Object[]{rs.getTimestamp(2).toInstant(), rs.getInt(3)});
                });
        ZoneId zone = zone();
        LocalDate today = LocalDate.now(zone);
        List<Debtor> rows = new ArrayList<>();
        for (Customer c : customers.findAllById(open.keySet())) {
            List<CustomerCreditService.Open> o = open.get(c.getId());
            long rest = o.stream().mapToLong(CustomerCreditService.Open::remaining).sum();
            if (rest <= 0) {
                continue;
            }
            Instant since = o.get(0).charge().getCreatedAt();
            LocalDate due = since == null ? null : since.atZone(zone).toLocalDate().plusDays(CustomerCreditService.OVERDUE_DAYS);
            long late = due == null || !today.isAfter(due) ? 0 : ChronoUnit.DAYS.between(due, today);
            Object[] r = reminders.get(c.getId());
            rows.add(new Debtor(c.getId(), c.getName(), phoneOf(c), c.isMarketingOptOut(), rest,
                    o.stream().map(x -> new OpenBon(x.charge().getSaleId(),
                            x.charge().getSaleId() == null ? null : numbers.get(x.charge().getSaleId()),
                            x.charge().getCreatedAt(), x.charge().getAmount(), x.remaining())).toList(),
                    since, due, late, r == null ? null : (Instant) r[0], r == null ? 0 : (Integer) r[1], c.getCreditLimit()));
        }
        rows.sort(Comparator.comparingLong(Debtor::rest).reversed().thenComparing(Debtor::name, String.CASE_INSENSITIVE_ORDER));
        return new DebtorList(CustomerCreditService.OVERDUE_DAYS, rows.stream().mapToLong(Debtor::rest).sum(),
                (int) rows.stream().filter(d -> d.lateDays() > 0).count(), rows);
    }

    /** Relance notée (message ouvert sur WhatsApp, appel...). */
    @Transactional
    public void remind(ReminderRequest req) {
        Customer c = accounts.loadCustomer(req.customerId());
        long amount = req.amount() != null ? req.amount() : Math.max(0, accounts.balance(AccountType.CUSTOMER, c.getId()));
        insertReminder(c.getId(), amount, req.channel(), req.campaignId());
    }

    /** Contacts : clients actifs avec un numéro, et clients de la boutique en ligne pas encore enregistrés. */
    @Transactional(readOnly = true)
    public List<Contact> contacts() {
        List<Contact> out = new ArrayList<>(jdbc.query("""
                select c.id, c.name, c.phone, c.whatsapp, c.marketing_opt_out,
                       (select max(s.completed_at) from sales s where s.customer_id = c.id and s.status = 'COMPLETED'),
                       (select count(*) from sales s where s.customer_id = c.id and s.status = 'COMPLETED'
                            and s.completed_at >= now() - interval '12 months'),
                       (select coalesce(sum(case when m.type in ('CHARGE', 'ADJUSTMENT') then m.amount else -m.amount end), 0)
                            from account_movements m where m.account_type = 'CUSTOMER' and m.account_id = c.id)
                from customers c
                where c.active and (coalesce(c.whatsapp, '') <> '' or coalesce(c.phone, '') <> '')
                order by c.name
                """, (rs, i) -> new Contact(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getBoolean(5), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), rs.getInt(7),
                Math.max(0, rs.getLong(8)), "CUSTOMER")));
        Set<String> known = new HashSet<>();
        out.forEach(c -> {
            known.add(last9(c.phone()));
            known.add(last9(c.whatsapp()));
        });
        jdbc.query("""
                select distinct on (right(regexp_replace(phone, '[^0-9]', '', 'g'), 9)) customer_name, phone, created_at
                from shop_orders
                order by right(regexp_replace(phone, '[^0-9]', '', 'g'), 9), created_at desc
                """, rs -> {
            String d = last9(rs.getString(2));
            if (d.length() == 9 && known.add(d)) {
                out.add(new Contact(null, rs.getString(1), rs.getString(2), rs.getString(2), false,
                        rs.getTimestamp(3).toInstant(), 0, 0, "SHOP"));
            }
        });
        return out;
    }

    @Transactional
    public Contact updateContact(UUID id, ContactUpdate req) {
        Customer c = accounts.loadCustomer(id);
        if (req.phone() != null) {
            c.setPhone(blank(req.phone()));
        }
        if (req.whatsapp() != null) {
            c.setWhatsapp(blank(req.whatsapp()));
        }
        if (req.optOut() != null && req.optOut() != c.isMarketingOptOut()) {
            c.setMarketingOptOut(req.optOut());
            c.setOptOutAt(req.optOut() ? Instant.now() : null);
            audit.record(req.optOut() ? "CUSTOMER_OPT_OUT" : "CUSTOMER_OPT_IN", "Customer", id, Map.of("name", c.getName()));
        }
        customers.saveAndFlush(c); // relu ensuite en SQL
        return contacts().stream().filter(x -> id.equals(x.id())).findFirst()
                .orElse(new Contact(c.getId(), c.getName(), c.getPhone(), c.getWhatsapp(), c.isMarketingOptOut(), null, 0, 0, "CUSTOMER"));
    }

    /** Import « nom ; téléphone » : un client par numéro (un numéro déjà connu n'est pas recréé). */
    @Transactional
    public ImportResult importContacts(ImportRequest req) {
        int created = 0;
        int existing = 0;
        int invalid = 0;
        List<UUID> ids = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : req.text().split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\s*[;,\\t]\\s*");
            String name = null;
            String phone = null;
            for (String p : parts) {
                String d = p.replaceAll("\\D", "");
                if (phone == null && d.length() >= 9 && d.length() <= 15 && p.replaceAll("[\\d\\s+().-]", "").isEmpty()) {
                    phone = p.trim();
                } else if (name == null && !p.isBlank()) {
                    name = p.trim();
                }
            }
            String d9 = last9(phone);
            if (d9.length() < 9 || !seen.add(d9)) {
                invalid += d9.length() < 9 ? 1 : 0;
                continue;
            }
            var found = customers.findByPhoneDigits(d9);
            if (found.isPresent()) {
                existing++;
                ids.add(found.get().getId());
                if (Boolean.TRUE.equals(req.optOut()) && !found.get().isMarketingOptOut()) {
                    found.get().setMarketingOptOut(true);
                    found.get().setOptOutAt(Instant.now());
                    customers.save(found.get());
                }
                continue;
            }
            String n = name == null || name.length() < 2 ? "Client " + phone : name;
            AccountService.CustomerResponse c = accounts.saveCustomer(null, new AccountService.CustomerRequest(
                    n.substring(0, Math.min(160, n.length())), null, phone, phone, null, null, CustomerKind.INDIVIDUAL,
                    null, true, "Importé depuis Relances et vœux"), false);
            if (Boolean.TRUE.equals(req.optOut())) {
                Customer cu = accounts.loadCustomer(c.id());
                cu.setMarketingOptOut(true);
                cu.setOptOutAt(Instant.now());
                customers.save(cu);
            }
            created++;
            ids.add(c.id());
        }
        audit.record("CUSTOMER_CONTACTS_IMPORTED", "Customer", null, Map.of("created", created, "existing", existing, "invalid", invalid));
        return new ImportResult(created, existing, invalid, ids);
    }

    @Transactional(readOnly = true)
    public List<Campaign> campaigns() {
        return jdbc.query("""
                select id, kind, title, body, media, mode, recipients, sent, skipped, failed, created_at, created_by
                from message_campaigns order by created_at desc limit 300
                """, (rs, i) -> new Campaign(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getInt(10),
                rs.getTimestamp(11).toInstant(), rs.getString(12)));
    }

    /**
     * Nouvelle campagne. AUTO : chaque message part dans la file WhatsApp de la pharmacie (les clients qui ont dit STOP
     * ne reçoivent pas de vœux ; une relance reste un message de gestion de leur compte). GUIDED : la campagne est
     * ouverte, la page note chaque envoi.
     */
    @Transactional
    public Campaign createCampaign(CampaignRequest req) {
        boolean auto = "AUTO".equals(req.mode());
        boolean reminder = "REMINDER".equals(req.kind());
        String alert = reminder ? REMINDER_ALERT : CAMPAIGN_ALERT;
        if (auto && !whatsapp.active(alert)) {
            throw new ApiException(ErrorCode.CONFLICT, "Envoi automatique indisponible (WhatsApp Business non configuré ou "
                    + "envoi coupé dans les réglages WhatsApp) : utilisez l'envoi guidé.");
        }
        UUID id = UUID.randomUUID();
        String by = TenantContext.actorName();
        jdbc.update("""
                insert into message_campaigns (id, tenant_id, kind, title, body, media, mode, recipients, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), req.kind(), req.title().trim(), req.body(), blank(req.media()),
                req.mode(), req.recipients().size(), by);
        if (auto) {
            int sent = 0;
            int skipped = 0;
            int failed = 0;
            Map<UUID, Customer> byId = customers.findAllById(req.recipients().stream().map(Recipient::customerId).toList())
                    .stream().collect(Collectors.toMap(Customer::getId, c -> c));
            Set<UUID> done = new HashSet<>();
            for (Recipient r : req.recipients()) {
                Customer c = byId.get(r.customerId());
                if (c == null || !done.add(c.getId()) || (!reminder && c.isMarketingOptOut())) {
                    skipped++;
                    continue;
                }
                String to = phoneOf(c);
                if (WhatsAppService.normPhone(to) == null) {
                    skipped++;
                    continue;
                }
                if (whatsapp.queue(alert, to, c.getName(), r.text(), "MessageCampaign", id.toString())) {
                    sent++;
                    if (reminder) {
                        insertReminder(c.getId(), Math.max(0, accounts.balance(AccountType.CUSTOMER, c.getId())), "WHATSAPP_AUTO", id);
                    }
                } else {
                    failed++;
                }
            }
            jdbc.update("update message_campaigns set sent = ?, skipped = ?, failed = ?, updated_at = now() where id = ?",
                    sent, skipped, failed, id);
        }
        audit.record("MESSAGE_CAMPAIGN_CREATED", "MessageCampaign", id, Map.of("kind", req.kind(), "mode", req.mode(),
                "recipients", req.recipients().size(), "title", req.title()));
        return campaign(id);
    }

    /** Envoi guidé : un client de plus envoyé (relance notée), passé ou en échec. */
    @Transactional
    public Campaign progress(UUID campaignId, ProgressRequest req) {
        Campaign c = campaign(campaignId);
        String col = switch (req.status()) {
            case "SENT" -> "sent";
            case "SKIPPED" -> "skipped";
            default -> "failed";
        };
        jdbc.update("update message_campaigns set " + col + " = " + col + " + 1, updated_at = now() where id = ?", campaignId);
        if ("SENT".equals(req.status()) && "REMINDER".equals(c.kind())) {
            Customer cu = accounts.loadCustomer(req.customerId());
            insertReminder(cu.getId(), Math.max(0, accounts.balance(AccountType.CUSTOMER, cu.getId())), "WHATSAPP", campaignId);
        }
        return campaign(campaignId);
    }

    // ------------------------------------------------------------------------------------------------- interne

    private Campaign campaign(UUID id) {
        return campaigns().stream().filter(c -> c.id().equals(id)).findFirst().orElseGet(() -> {
            List<Campaign> l = jdbc.query("""
                    select id, kind, title, body, media, mode, recipients, sent, skipped, failed, created_at, created_by
                    from message_campaigns where id = ?
                    """, (rs, i) -> new Campaign(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getInt(10),
                    rs.getTimestamp(11).toInstant(), rs.getString(12)), id);
            if (l.isEmpty()) {
                throw ApiException.notFound("Campagne");
            }
            return l.get(0);
        });
    }

    private void insertReminder(UUID customerId, long amount, String channel, UUID campaignId) {
        jdbc.update("""
                insert into customer_reminders (id, tenant_id, customer_id, amount, channel, campaign_id, created_by)
                values (?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), customerId, amount, channel, campaignId,
                TenantContext.actorName());
    }

    private static String phoneOf(Customer c) {
        return c.getWhatsapp() != null && !c.getWhatsapp().isBlank() ? c.getWhatsapp() : c.getPhone();
    }

    private static String last9(String phone) {
        String d = phone == null ? "" : phone.replaceAll("\\D", "");
        return d.length() <= 9 ? d : d.substring(d.length() - 9);
    }

    private ZoneId zone() {
        return tenants.findById(TenantContext.requireTenantId()).map(t -> {
            try {
                return ZoneId.of(t.getTimezone());
            } catch (Exception e) {
                return ZoneId.of("Africa/Dakar");
            }
        }).orElse(ZoneId.of("Africa/Dakar"));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
