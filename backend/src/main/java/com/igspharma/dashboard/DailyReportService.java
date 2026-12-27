package com.igspharma.dashboard;

import com.igspharma.notification.OwnerAlertService;
import com.igspharma.whatsapp.WaTemplates;
import com.igspharma.whatsapp.WhatsAppService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Rapport de fin de journée au(x) titulaire(s) : un seul message WhatsApp (modèle igs_rapport_fin_journee) et une
 * notification dans l'application, à l'heure réglée dans Paramètres › WhatsApp (22:00 par défaut). Il réunit ce qui
 * ne part plus seul sur WhatsApp : chiffre d'affaires par équipe, avoirs, ventes à crédit, clients IPM et assurances,
 * remises et prix modifiés en caisse, écarts de caisse et de stock, anomalies critiques, ventes de produits suivis,
 * BL enregistrés, nouveaux produits dormants et nouvelles péremptions proches.
 * <p>
 * Heure avant 06:00 : rapport de la veille, journée complète ; sinon journée en cours jusqu'à l'heure du rapport.
 * Une journée sans vente, sans caisse et sans BL n'en donne pas.
 */
@Service
@RequiredArgsConstructor
public class DailyReportService {

    /** Heure avant laquelle le rapport porte sur la veille entière. */
    static final LocalTime FULL_PREVIOUS_DAY_BEFORE = LocalTime.of(6, 0);

    /** Actions du journal comptées comme anomalies critiques : libellé au singulier, au pluriel. */
    private static final Map<String, String[]> ANOMALIES = anomalies();

    private static Map<String, String[]> anomalies() {
        Map<String, String[]> m = new LinkedHashMap<>();
        m.put("SALE_VOIDED", new String[]{"vente annulée", "ventes annulées"});
        m.put("SALE_CORRECTED", new String[]{"vente corrigée après clôture", "ventes corrigées après clôture"});
        m.put("CASH_DRAWER_OPENED", new String[]{"tiroir ouvert sans vente", "tiroirs ouverts sans vente"});
        m.put("SALE_OUT_OF_STOCK", new String[]{"vente hors stock", "ventes hors stock"});
        m.put("SALE_RX_NO_PRESCRIBER", new String[]{"produit sur liste sans prescripteur", "produits sur liste sans prescripteur"});
        m.put("CASH_SESSION_FORCE_CLOSED", new String[]{"caisse fermée d'office", "caisses fermées d'office"});
        m.put("DELIVERY_LINE_CORRECTED", new String[]{"BL corrigé après enregistrement", "BL corrigés après enregistrement"});
        m.put("CUSTOMER_PAYMENT_DELETED", new String[]{"versement client supprimé", "versements clients supprimés"});
        m.put("CUSTOMER_PAYMENT_UPDATED", new String[]{"versement client modifié", "versements clients modifiés"});
        m.put("CUSTOMER_BALANCE_ADJUSTED", new String[]{"solde client ajusté", "soldes clients ajustés"});
        return m;
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final JdbcTemplate jdbc;
    private final OwnerAlertService ownerAlerts;
    private final WhatsAppService whatsapp;

    /** Période couverte par un rapport. */
    public record Window(LocalDate date, Instant from, Instant to, String label) {
    }

    /** Contenu du rapport : les 17 variables du modèle, et s'il y a eu de l'activité. */
    public record Report(Window window, boolean activity, WaTemplates.Msg message, String text) {
    }

    /**
     * Envoie le rapport de la pharmacie courante s'il est dû (heure passée, pas encore envoyé pour cette date).
     *
     * @return true si un rapport est parti
     */
    @Transactional
    public boolean sendIfDue(UUID tenant, Instant now) {
        whatsapp.ensureSettingsRow(tenant);
        Map<String, Object> row = jdbc.queryForMap(
                "select s.daily_report_time, s.daily_report_sent_on, t.timezone from whatsapp_settings s "
                        + "join tenants t on t.id = s.tenant_id where s.tenant_id = ?", tenant);
        ZoneId zone = zone((String) row.get("timezone"));
        LocalTime at = LocalTime.parse(row.get("daily_report_time") == null ? "22:00" : row.get("daily_report_time").toString());
        ZonedDateTime local = now.atZone(zone);
        if (local.toLocalTime().isBefore(at)) {
            return false;
        }
        Window w = window(local.toLocalDate(), at, zone);
        Object sentOn = row.get("daily_report_sent_on");
        if (sentOn != null && ((Date) sentOn).toLocalDate().equals(w.date())) {
            return false;
        }
        // réservé avant l'envoi : un seul rapport par date, même si deux serveurs tournent
        int claimed = jdbc.update("update whatsapp_settings set daily_report_sent_on = ? where tenant_id = ? "
                + "and daily_report_sent_on is distinct from ?", Date.valueOf(w.date()), tenant, Date.valueOf(w.date()));
        if (claimed == 0) {
            return false;
        }
        Report r = build(w);
        if (!r.activity()) {
            return false;
        }
        ownerAlerts.alert("DAILY_REPORT", "Rapport de fin de journée · " + DAY.format(w.date()), r.text(), "/dashboard",
                r.message(), null, "Tenant", tenant.toString(), null, null);
        return true;
    }

    /** Période du rapport du jour {@code today} réglé à {@code at}. */
    static Window window(LocalDate today, LocalTime at, ZoneId zone) {
        if (at.isBefore(FULL_PREVIOUS_DAY_BEFORE)) {
            LocalDate d = today.minusDays(1);
            return new Window(d, d.atStartOfDay(zone).toInstant(), today.atStartOfDay(zone).toInstant(), DAY.format(d));
        }
        return new Window(today, today.atStartOfDay(zone).toInstant(), today.atTime(at).atZone(zone).toInstant(),
                DAY.format(today) + " (jusqu'à " + at + ")");
    }

    /** Calcule le rapport sur la période (pharmacie courante). */
    @Transactional(readOnly = true)
    public Report build(Window w) {
        Timestamp a = Timestamp.from(w.from());
        Timestamp b = Timestamp.from(w.to());

        // chiffre d'affaires : ventes encaissées moins avoirs du jour (comme le tableau de bord), par équipe
        List<Map<String, Object>> teams = jdbc.queryForList("""
                select team, count(*) as n, coalesce(sum(total), 0) as amount from sales
                where status = 'COMPLETED' and kind in ('SALE', 'VISA') and completed_at >= ? and completed_at < ?
                group by team order by min(completed_at)
                """, a, b);
        long refunds = jdbc.queryForObject("select coalesce(sum(total), 0) from credit_notes where created_at >= ? and created_at < ?",
                Long.class, a, b);
        long gross = 0;
        long sales = 0;
        List<String> byTeam = new ArrayList<>();
        for (Map<String, Object> t : teams) {
            long amount = ((Number) t.get("amount")).longValue();
            gross += amount;
            sales += ((Number) t.get("n")).longValue();
            byTeam.add(teamLabel((String) t.get("team")) + " " + money(amount));
        }
        String split = byTeam.isEmpty() ? "aucune vente" : String.join(", ", byTeam);

        // avoirs (retours) faits sur la période
        long refundCount = jdbc.queryForObject("select count(*) from credit_notes where created_at >= ? and created_at < ?",
                Long.class, a, b);
        String refundText = refundCount == 0 ? "aucun" : refundCount + " avoir" + plural(refundCount) + ", -" + money(refunds);

        // ventes à crédit (part réglée « crédit client ») et clients concernés
        List<Map<String, Object>> credit = jdbc.queryForList("""
                select coalesce(max(s.customer_name), 'client') as name, sum(p.amount) as amount
                from sales s join sale_payments p on p.sale_id = s.id and p.method = 'CREDIT'
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                group by s.id order by min(s.completed_at)
                """, a, b);
        long creditTotal = credit.stream().mapToLong(x -> ((Number) x.get("amount")).longValue()).sum();
        String creditText = credit.isEmpty() ? "aucune" : credit.size() + " vente" + plural(credit.size()) + ", "
                + money(creditTotal) + " (" + list(credit.stream().map(x -> (String) x.get("name")).distinct().toList(), 70) + ")";

        // clients IPM et assurances : ventes avec tiers payant, part prise en charge, par organisme
        List<Map<String, Object>> payers = jdbc.queryForList("""
                select coalesce(nullif(p.short_name, ''), p.name) as payer, count(*) as n,
                       count(distinct coalesce(s.member_id, s.customer_id, s.id)) as clients, coalesce(sum(s.payer_amount), 0) as amount
                from sales s join third_party_payers p on p.id = s.payer_id
                where s.status = 'COMPLETED' and s.kind in ('SALE', 'VISA') and s.completed_at >= ? and s.completed_at < ?
                group by 1 order by 2 desc, 1
                """, a, b);
        long payerClients = payers.stream().mapToLong(x -> ((Number) x.get("clients")).longValue()).sum();
        long payerAmount = payers.stream().mapToLong(x -> ((Number) x.get("amount")).longValue()).sum();
        String payerText = payers.isEmpty() ? "aucun" : payerClients + " client" + plural(payerClients) + ", " + money(payerAmount)
                + " pris en charge (" + list(payers.stream().map(x -> x.get("payer") + " " + x.get("n")).toList(), 80) + ")";

        // remises accordées en caisse
        Map<String, Object> disc = jdbc.queryForMap("""
                select count(*) as n, coalesce(sum(discount_total), 0) as amount from sales
                where status = 'COMPLETED' and kind in ('SALE', 'VISA') and discount_total > 0 and completed_at >= ? and completed_at < ?
                """, a, b);
        long discounts = ((Number) disc.get("n")).longValue();
        String discountText = discounts == 0 ? "aucune" : discounts + " vente" + plural(discounts) + ", "
                + money(((Number) disc.get("amount")).longValue());

        // prix modifiés en caisse (journal SALE_PRICE_OVERRIDE : une entrée par vente, ses lignes et le prix catalogue)
        Map<String, Object> rep = jdbc.queryForMap("""
                select count(distinct a.id) as sales, count(l.value) as lines,
                       coalesce(round(sum(((l.value ->> 'price')::numeric - (l.value ->> 'catalogPrice')::numeric)
                                          * coalesce((l.value ->> 'quantity')::numeric, 1))), 0) as diff
                from audit_log a cross join lateral jsonb_array_elements(coalesce(a.details -> 'lines', '[]'::jsonb)) l
                where a.action = 'SALE_PRICE_OVERRIDE' and a.created_at >= ? and a.created_at < ?
                """, a, b);
        long repriced = ((Number) rep.get("sales")).longValue();
        long repricedLines = ((Number) rep.get("lines")).longValue();
        String repriceText = repriced == 0 ? "aucun" : repriced + " vente" + plural(repriced) + ", " + repricedLines + " ligne"
                + plural(repricedLines) + ", " + signed(((Number) rep.get("diff")).longValue()) + " sur le prix catalogue";

        // caisses clôturées sur la période et leurs écarts ; caisses encore ouvertes à l'heure du rapport
        Map<String, Object> cash = jdbc.queryForMap("""
                select count(*) as closed, count(*) filter (where coalesce(cash_difference, 0) <> 0) as gaps,
                       coalesce(sum(cash_difference), 0) as total
                from cash_sessions where status <> 'OPEN' and closed_at >= ? and closed_at < ?
                """, a, b);
        long open = jdbc.queryForObject("select count(*) from cash_sessions where status = 'OPEN' and opened_at < ?", Long.class, b);
        long opened = jdbc.queryForObject("select count(*) from cash_sessions where opened_at >= ? and opened_at < ?", Long.class, a, b);
        long closed = ((Number) cash.get("closed")).longValue();
        long cashGaps = ((Number) cash.get("gaps")).longValue();
        String cashText = (cashGaps == 0 ? "aucun" : cashGaps + " caisse" + plural(cashGaps) + " sur " + closed + ", total "
                + signed(((Number) cash.get("total")).longValue()))
                + (cashGaps == 0 && closed > 0 ? " (" + closed + " caisse" + plural(closed) + " clôturée" + plural(closed) + ")" : "")
                + (open > 0 ? ", " + open + " caisse" + plural(open) + " encore ouverte" + plural(open) : "");

        // contrôles de stock faits sur la période : articles en écart et valeur
        Map<String, Object> stock = jdbc.queryForMap("""
                select count(distinct c.id) as controls, count(l.id) filter (where l.diff <> 0) as lines,
                       coalesce(sum(l.gap_value) filter (where l.diff <> 0), 0) as value
                from stock_controls c left join stock_control_lines l on l.control_id = c.id
                where c.created_at >= ? and c.created_at < ?
                """, a, b);
        long controls = ((Number) stock.get("controls")).longValue();
        long stockLines = ((Number) stock.get("lines")).longValue();
        String stockText = controls == 0 ? "aucun contrôle" : stockLines == 0
                ? "aucun (" + controls + " contrôle" + plural(controls) + ")"
                : stockLines + " article" + plural(stockLines) + ", " + signed(((Number) stock.get("value")).longValue())
                + " (" + controls + " contrôle" + plural(controls) + ")";

        // anomalies critiques : opérations sensibles du journal
        Map<String, Long> counts = new LinkedHashMap<>();
        String actions = "'" + String.join("', '", ANOMALIES.keySet()) + "'";
        jdbc.query("select action, count(*) from audit_log where action in (" + actions + ") and created_at >= ? and created_at < ? group by action",
                rs -> {
                    counts.put(rs.getString(1), rs.getLong(2));
                }, a, b);
        List<String> anomalies = new ArrayList<>();
        ANOMALIES.forEach((action, label) -> {
            long n = counts.getOrDefault(action, 0L);
            if (n > 0) {
                anomalies.add(n + " " + (n > 1 ? label[1] : label[0]));
            }
        });
        String anomalyText = anomalies.isEmpty() ? "aucune" : list(anomalies, 130);

        // ventes de produits suivis (journal SALE_WATCHED_PRODUCT écrit par la caisse)
        List<String> watched = jdbc.queryForList("""
                select details ->> 'products' from audit_log
                where action = 'SALE_WATCHED_PRODUCT' and created_at >= ? and created_at < ? order by created_at
                """, String.class, a, b);
        String watchedText = watched.isEmpty() ? "aucune" : watched.size() + " vente" + plural(watched.size())
                + " (" + list(watched.stream().filter(x -> x != null && !x.isBlank())
                .flatMap(x -> java.util.Arrays.stream(x.split(", "))).toList(), 90) + ")";

        // BL validés sur la période
        Map<String, Object> bl = jdbc.queryForMap("""
                select count(*) as n, coalesce(sum(total_ttc), 0) as amount from deliveries
                where status = 'VALIDATED' and deleted_at is null and validated_at >= ? and validated_at < ?
                """, a, b);
        long bls = ((Number) bl.get("n")).longValue();
        String blText = bls == 0 ? "aucun" : bls + " BL, " + money(((Number) bl.get("amount")).longValue()) + " TTC";

        // nouveaux produits dormants signalés sur la période (tâche du matin)
        long dormant = jdbc.queryForObject("""
                select count(*) from product_alert_log where kind = 'DORMANT' and sent_at >= ? and sent_at < ?
                """, Long.class, a, b);

        // péremption proche : lot en stock entré ce jour-là dans la période d'alerte, ou reçu ce jour avec une date courte
        int warn = jdbc.queryForList("select expiry_warning_days from tenants where id = ?", Integer.class,
                com.igspharma.common.tenant.TenantContext.requireTenantId()).stream().filter(x -> x != null).findFirst().orElse(90);
        long expiring = jdbc.queryForObject("""
                select count(distinct b.product_id) from batches b join products p on p.id = b.product_id
                where p.merged_into_id is null and (b.sealed_boxes > 0 or b.loose_units > 0) and b.expiry_date > ?
                  and (b.expiry_date - ? = ? or (b.created_at >= ? and b.created_at < ? and b.expiry_date <= ?::date + ?))
                """, Long.class, Date.valueOf(w.date()), warn, Date.valueOf(w.date()), a, b, Date.valueOf(w.date()), warn);

        WaTemplates.Msg msg = WaTemplates.msg(WaTemplates.DAILY_REPORT, ownerAlerts.pharmacyName(), w.label(),
                money(gross - refunds), sales, split, refundText, creditText, payerText, discountText, repriceText,
                cashText, stockText, anomalyText, watchedText, blText,
                dormant == 0 ? "aucun" : dormant + " produit" + plural(dormant),
                expiring == 0 ? "aucune" : expiring + " produit" + plural(expiring) + " (moins de " + warn + " jours)");
        boolean activity = sales > 0 || opened > 0 || closed > 0 || bls > 0 || refunds > 0;
        return new Report(w, activity, msg, msg.def().render(msg.params()));
    }

    private static ZoneId zone(String tz) {
        try {
            return ZoneId.of(tz == null ? "Africa/Dakar" : tz);
        } catch (Exception e) {
            return ZoneId.of("Africa/Dakar");
        }
    }

    static String teamLabel(String team) {
        if (team == null) {
            return "sans équipe";
        }
        return switch (team) {
            case "MATIN" -> "matin";
            case "SOIR" -> "soir";
            case "GARDE" -> "garde";
            case "JOURNEE" -> "journée";
            default -> team.toLowerCase(java.util.Locale.FRENCH);
        };
    }

    private static String money(long v) {
        return OwnerAlertService.money(v);
    }

    private static String signed(long v) {
        return (v > 0 ? "+" : "") + money(v);
    }

    private static String plural(long n) {
        return n > 1 ? "s" : "";
    }

    /** Éléments séparés par des virgules, coupés à un élément entier : « a, b et 3 autres ». */
    static String list(List<String> items, int max) {
        StringBuilder b = new StringBuilder();
        int shown = 0;
        for (String s : items) {
            if (shown > 0 && b.length() + s.length() + 2 > max) {
                break;
            }
            b.append(shown++ == 0 ? "" : ", ").append(s);
        }
        int rest = items.size() - shown;
        return rest == 0 ? b.toString() : b + " et " + rest + " autre" + plural(rest);
    }
}
