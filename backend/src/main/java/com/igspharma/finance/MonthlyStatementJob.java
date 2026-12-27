package com.igspharma.finance;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.whatsapp.WaTemplates;
import com.igspharma.whatsapp.WhatsAppAttachments;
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
 * Le 1er de chaque mois au matin : résumé financier du mois écoulé au(x) titulaire(s), sur WhatsApp (modèle
 * igs_resume_financier, PDF de Finances › Résumé financier joint) et en notification dans l'application : chiffre
 * d'affaires, marges, dispensations et trésorerie. Un mois n'est envoyé qu'une fois par pharmacie.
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
        Map<?, ?> evo = (Map<?, ?>) st.get("evolution");
        Map<?, ?> disp = (Map<?, ?>) st.get("dispensations");
        String label = month.getMonth().getDisplayName(TextStyle.FULL, Locale.FRENCH) + " " + month.getYear();
        Object prevPct = evo == null ? null : evo.get("previousPct");
        long count = num(disp.get("count"));
        String dispText = count == 0 ? "aucune" : count + ", dont " + num(disp.get("insurance")) + " IPM et assurances et "
                + num(disp.get("credit")) + " à crédit, panier moyen " + money(disp.get("averageBasket"));
        WaTemplates.Msg msg = WaTemplates.msg(WaTemplates.MONTHLY_STATEMENT, ownerAlerts.pharmacyName(), label,
                money(ca.get("totalTtc")),
                prevPct == null ? "pas de comparaison avec le mois précédent" : signed(prevPct) + " % par rapport au mois précédent",
                money(margins.get("gross")) + " (" + pct(margins.get("grossPct")) + ")",
                money(margins.get("net")) + " (" + pct(margins.get("netPct")) + ")",
                dispText, signedMoney(num(st.get("treasury"))));
        ownerAlerts.alert("MONTHLY_STATEMENT", "Résumé financier · " + label,
                "CA TTC " + money(ca.get("totalTtc")) + (prevPct == null ? "" : " (" + signed(prevPct) + " %)")
                        + " · marge nette " + money(margins.get("net")), "/finance?tab=statement",
                msg, null, "Tenant", tenant.toString(), WhatsAppAttachments.STATEMENT, month.toString());
        return true;
    }

    private static long num(Object v) {
        return v instanceof Number x ? x.longValue() : 0;
    }

    private static String pct(Object v) {
        return (v == null ? "0" : v.toString().replace('.', ',')) + " %";
    }

    private static String signedMoney(long v) {
        return (v > 0 ? "+" : "") + money(v);
    }

    private static String money(Object v) {
        long n = v instanceof Number x ? x.longValue() : 0;
        return String.format(Locale.FRANCE, "%,d", n).replace(' ', ' ').replace(' ', ' ') + " F";
    }

    private static String signed(Object v) {
        String s = v.toString().replace('.', ',');
        return s.startsWith("-") ? s : "+" + s;
    }
}
