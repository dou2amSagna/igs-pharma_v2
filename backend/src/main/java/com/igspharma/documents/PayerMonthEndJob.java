package com.igspharma.documents;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.PayerBillingService;
import com.igspharma.notification.OwnerAlertService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Fin de mois des tiers payants (IPM, assurances, mutuelles), du 1er au 3 du mois au matin (le 2 et le 3 rattrapent un
 * serveur arrêté le 1er). Pour chaque organisme qui a des ventes du mois écoulé à sa charge, pas encore sur un bordereau :
 * <ul>
 *   <li>« envoi automatique » coché sur sa fiche : bordereau du mois établi, puis envoyé par e-mail à l'adresse de la
 *   fiche avec le récapitulatif détaillé par patient et les factures des patients ;</li>
 *   <li>sinon : rien n'est créé ni envoyé, le titulaire est seulement prévenu du montant à facturer.</li>
 * </ul>
 * Un mois n'est traité qu'une fois par organisme (third_party_payers.auto_last_month). Le titulaire reçoit une
 * notification qui résume ce qui a été fait. Rien ne part sur WhatsApp : l'envoi à l'organisme par WhatsApp se fait à
 * la main depuis Tiers payant (PDF joint).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PayerMonthEndJob {

    private final JdbcTemplate jdbc;
    private final PayerBillingService billing;
    private final DocumentMailService mail;
    private final OwnerAlertService ownerAlerts;
    private final PlatformTransactionManager txManager;

    /** Ce qui a été fait pour un organisme. */
    public record Outcome(UUID payerId, String payer, long sales, long amount, String claim, String sentTo, String note) {
    }

    @Scheduled(cron = "${igs.finance.payer-month-end-cron:0 30 8 1-3 * *}", zone = "Africa/Dakar")
    public void run() {
        YearMonth month = YearMonth.now(ZoneId.of("Africa/Dakar")).minusMonths(1);
        List<Map<String, Object>> tenants = TenantContext.call(TenantContext.system(null, null),
                () -> jdbc.queryForList("select id, code from tenants where status in ('ACTIVE', 'TRIAL')"));
        for (Map<String, Object> t : tenants) {
            UUID id = (UUID) t.get("id");
            try {
                TenantContext.run(TenantContext.system(id, (String) t.get("code")), () -> runFor(id, month));
            } catch (Exception e) {
                log.warn("Fin de mois des tiers payants {} non traitée pour {} : {}", month, t.get("code"), e.getMessage());
            }
        }
    }

    /** Traite le mois d'une pharmacie (dans son contexte) ; rend ce qui a été fait, organisme par organisme. */
    public List<Outcome> runFor(UUID tenant, YearMonth month) {
        String zoneId = jdbc.queryForObject("select coalesce(timezone, 'Africa/Dakar') from tenants where id = ?", String.class, tenant);
        ZoneId zone = ZoneId.of(zoneId == null ? "Africa/Dakar" : zoneId);
        Timestamp from = Timestamp.from(month.atDay(1).atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant());
        List<Map<String, Object>> due = jdbc.queryForList("""
                select p.id, p.name, p.email, p.auto_monthly, count(s.id) as n, sum(s.payer_amount) as amount
                from third_party_payers p
                         join sales s on s.payer_id = p.id and s.tenant_id = p.tenant_id
                where p.tenant_id = ? and p.active and s.status = 'COMPLETED' and s.payer_amount > 0
                  and s.completed_at >= ? and s.completed_at < ?
                  and not exists (select 1 from payer_invoice_lines l where l.sale_id = s.id)
                  and p.auto_last_month is distinct from ?
                group by p.id, p.name, p.email, p.auto_monthly
                order by p.name""", tenant, from, to, month.toString());
        List<Outcome> done = new ArrayList<>();
        for (Map<String, Object> row : due) {
            UUID payerId = (UUID) row.get("id");
            String name = (String) row.get("name");
            long n = ((Number) row.get("n")).longValue();
            long amount = ((Number) row.get("amount")).longValue();
            try {
                Outcome o = inTx(() -> process(payerId, name, (String) row.get("email"), Boolean.TRUE.equals(row.get("auto_monthly")),
                        n, amount, month));
                if (o != null) {
                    done.add(o);
                }
            } catch (Exception e) {
                log.warn("Fin de mois {} : {} non traité : {}", month, name, e.getMessage());
                // le mois est quand même marqué : le titulaire est prévenu et finit à la main (Tiers payant › Bordereaux)
                inTx(() -> jdbc.update("update third_party_payers set auto_last_month = ? where id = ?", month.toString(), payerId));
                done.add(new Outcome(payerId, name, n, amount, null, null, "envoi automatique impossible (" + e.getMessage() + ")"));
            }
        }
        if (!done.isEmpty()) {
            notifyOwners(tenant, month, done);
        }
        return done;
    }

    private Outcome process(UUID payerId, String name, String email, boolean auto, long n, long amount, YearMonth month) {
        int claimed = jdbc.update("update third_party_payers set auto_last_month = ? where id = ? and auto_last_month is distinct from ?",
                month.toString(), payerId, month.toString());
        if (claimed == 0) {
            return null;
        }
        if (!auto) {
            return new Outcome(payerId, name, n, amount, null, null, "à facturer");
        }
        FinanceDtos.PayerInvoiceResponse inv = billing.create(new FinanceDtos.PayerInvoiceRequest(payerId, month.atDay(1),
                month.atEndOfMonth(), "Bordereau de fin de mois établi automatiquement"));
        if (email == null || email.isBlank()) {
            return new Outcome(payerId, name, n, inv.total(), inv.number(), null, "bordereau établi, e-mail de l'organisme à renseigner pour l'envoyer");
        }
        DocumentMailService.MailResult r = mail.sendMonthEnd(payerId, inv.id(), month);
        return new Outcome(payerId, name, n, inv.total(), inv.number(), r.to(), "envoyé");
    }

    private void notifyOwners(UUID tenant, YearMonth month, List<Outcome> done) {
        String label = month.getMonth().getDisplayName(TextStyle.FULL, Locale.FRENCH) + " " + month.getYear();
        long total = done.stream().mapToLong(Outcome::amount).sum();
        StringBuilder body = new StringBuilder();
        for (Outcome o : done) {
            body.append(o.payer()).append(" : ").append(o.sales()).append(o.sales() > 1 ? " ventes, " : " vente, ")
                    .append(money(o.amount()));
            if (o.claim() != null) {
                body.append(", bordereau ").append(o.claim());
            }
            body.append(o.sentTo() != null ? " envoyé à " + o.sentTo() : " — " + o.note()).append(". ");
        }
        boolean anyToBill = done.stream().anyMatch(o -> o.claim() == null);
        if (anyToBill) {
            body.append("Créez les bordereaux restants dans Tiers payant › Bordereaux, ou cochez « Envoi automatique » sur la fiche de l'organisme.");
        }
        ownerAlerts.alert("PAYER_MONTH_END", "Tiers payant · " + label + " : " + money(total) + " à facturer",
                body.toString().trim(), "/insurance?tab=claims", (String) null, null, "Tenant", tenant.toString());
    }

    private <T> T inTx(java.util.function.Supplier<T> work) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(s -> work.get());
    }

    private static String money(long v) {
        return String.format(Locale.FRANCE, "%,d", v).replace('\u202F', ' ').replace('\u00A0', ' ') + " F";
    }
}
