package com.igspharma.finance;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.whatsapp.WhatsAppService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Le 1er de chaque mois au matin : résumé financier du mois écoulé envoyé au(x) titulaire(s) (notification dans
 * l'application et WhatsApp, alerte « MONTHLY_STATEMENT » désactivable dans Administration › WhatsApp). Le PDF complet
 * reste dans Finances › Résumé financier. Un mois n'est envoyé qu'une fois par pharmacie.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MonthlyStatementJob {

    private final JdbcTemplate jdbc;
    private final FinancialStatementService statements;
    private final OwnerAlertService ownerAlerts;
    private final WhatsAppService whatsapp;
    private final PlatformTransactionManager txManager;

    @Scheduled(cron = "${igs.finance.statement-cron:0 0 8 1 * *}", zone = "Africa/Dakar")
    public void sendMonthly() {
        YearMonth month = YearMonth.now(ZoneId.of("Africa/Dakar")).minusMonths(1);
        List<Map<String, Object>> tenants = TenantContext.call(TenantContext.system(null, null),
                () -> jdbc.queryForList("select id, code from tenants where status in ('ACTIVE', 'TRIAL')"));
        for (Map<String, Object> t : tenants) {
            UUID id = (UUID) t.get("id");
            try {
                TenantContext.run(TenantContext.system(id, (String) t.get("code")),
                        () -> new TransactionTemplate(txManager).executeWithoutResult(s -> sendFor(id, month)));
            } catch (Exception e) {
                log.warn("Résumé financier {} non envoyé pour {} : {}", month, t.get("code"), e.getMessage());
            }
        }
    }

    /** Envoie le résumé du mois s'il n'est pas déjà parti (rend false sinon). */
    public boolean sendFor(UUID tenant, YearMonth month) {
        whatsapp.ensureSettingsRow(tenant);
        int claimed = jdbc.update("update whatsapp_settings set last_statement_month = ? where tenant_id = ? "
                + "and last_statement_month is distinct from ?", month.toString(), tenant, month.toString());
        if (claimed == 0) {
            return false;
        }
        Map<String, Object> st = statements.statement(month, null);
        Map<?, ?> ca = (Map<?, ?>) st.get("ca");
        Map<?, ?> margins = (Map<?, ?>) st.get("margins");
        Map<?, ?> disp = (Map<?, ?>) st.get("dispensations");
        Map<?, ?> evo = (Map<?, ?>) st.get("evolution");
        Map<?, ?> rec = (Map<?, ?>) st.get("receptions");
        String label = month.getMonth().getDisplayName(TextStyle.FULL, Locale.FRENCH) + " " + month.getYear();
        Object prevPct = evo == null ? null : evo.get("previousPct");
        String text = "📊 " + ownerAlerts.pharmacyName() + "\nRésumé financier · " + label
                + "\nCA TTC : " + money(ca.get("totalTtc")) + (prevPct == null ? "" : " (" + signed(prevPct) + " % sur le mois précédent)")
                + "\nMarge nette : " + money(margins.get("net")) + " (" + pct(margins.get("netPct")) + " du CA HT)"
                + "\nDispensations : " + disp.get("count") + " · panier moyen " + money(disp.get("averageBasket"))
                + "\nAchats (BL) : " + money(rec == null ? 0 : rec.get("ttc"))
                + "\nTrésorerie : " + money(st.get("treasury"))
                + "\nLe détail et le PDF : Finances › Résumé financier.";
        ownerAlerts.alert("MONTHLY_STATEMENT", "Résumé financier · " + label,
                "CA TTC " + money(ca.get("totalTtc")) + " · marge nette " + money(margins.get("net")), "/finance?tab=statement",
                text, null, "Tenant", tenant.toString());
        return true;
    }

    private static String money(Object v) {
        long n = v instanceof Number x ? x.longValue() : 0;
        return String.format(Locale.FRANCE, "%,d", n).replace(' ', ' ').replace(' ', ' ') + " F";
    }

    private static String pct(Object v) {
        return (v == null ? "0" : v.toString().replace('.', ',')) + " %";
    }

    private static String signed(Object v) {
        String s = v.toString().replace('.', ',');
        return s.startsWith("-") ? s : "+" + s;
    }
}
