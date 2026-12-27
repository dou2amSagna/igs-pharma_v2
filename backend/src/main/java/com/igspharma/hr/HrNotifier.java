package com.igspharma.hr;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.config.AppProperties;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.HrSettings;
import com.igspharma.notification.NotificationService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Notifications du personnel : mail automatique (file d'envoi, gabarit RH soigné), notification dans l'application
 * quand le salarié a un compte, message WhatsApp automatique d'un modèle IGS (planning, congés, avances, épargne,
 * bulletins, salaires, contrats) et lien WhatsApp prêt à envoyer (wa.me + message rédigé) pour le bouton « Informer via
 * WhatsApp ». Chaque canal suit les réglages de la pharmacie et les préférences du salarié.
 */
@Service
@RequiredArgsConstructor
public class HrNotifier {

    /**
     * Message destiné à un salarié. {@code intro} : première phrase ; {@code table} : lignes (cellules) affichées en
     * tableau (planning, montants…) ; {@code note} : message du responsable mis en avant ; {@code text} : version texte
     * complète (WhatsApp, notification) ; {@code link} : page de l'application (bouton du mail).
     */
    public record Message(String type, String subject, String intro, List<String> headers, List<List<String>> table,
                          String note, String text, String link, String cta, String waTemplate, List<String> waParams) {

        public Message(String type, String subject, String intro, List<String> headers, List<List<String>> table,
                       String note, String text, String link, String cta) {
            this(type, subject, intro, headers, table, note, text, link, cta, null, null);
        }

        /** Message simple (sans tableau). */
        public Message(String type, String subject, String text, String link) {
            this(type, subject, text, List.of(), List.of(), null, text, link, "Ouvrir IGS Pharma");
        }

        /**
         * Envoi WhatsApp automatique par le modèle IGS {@code template} ({@link com.igspharma.whatsapp.WaTemplates}).
         * {@link #FIRST_NAME} et {@link #PHARMACY} sont remplacés par le prénom du salarié et le nom de la pharmacie.
         * Sans modèle, le message n'a que le bouton « Informer via WhatsApp » (envoi à la main).
         */
        public Message wa(String template, Object... values) {
            List<String> v = new ArrayList<>();
            for (Object o : values) {
                v.add(o == null ? null : o.toString());
            }
            return new Message(type, subject, intro, headers, table, note, text, link, cta, template, v);
        }
    }

    /** Variable remplacée par le prénom du salarié. */
    public static final String FIRST_NAME = "{prenom}";
    /** Variable remplacée par le nom de la pharmacie. */
    public static final String PHARMACY = "{pharmacie}";

    /** Résultat par salarié : mail mis en file, lien WhatsApp à ouvrir (null si pas de téléphone ou refus). */
    /** @param whatsappSent message mis en file d'envoi automatique (WhatsApp Business de la pharmacie ou d'IGS) */
    public record Delivery(UUID employeeId, String name, boolean emailQueued, boolean inApp, String phone, String whatsappUrl,
                           boolean whatsappSent) {
    }

    private final NotificationService notifications;
    private final TenantRepository tenants;
    private final HrSettingsService settings;
    private final AppProperties props;
    private final JdbcTemplate jdbc;
    private final com.igspharma.whatsapp.WhatsAppService whatsapp;

    public Delivery notify(Employee e, Message m) {
        HrSettings s = settings.current();
        String pharmacy = tenants.findById(TenantContext.requireTenantId()).map(Tenant::getName).orElse("La pharmacie");
        boolean mail = false;
        String email = staffEmail(e);
        if (s.isNotifyEmail() && e.isNotifyEmail() && email != null) {
            notifications.queueEmail(TenantContext.requireTenantId(), m.type(), email, m.subject() + " — " + pharmacy,
                    html(pharmacy, e.getFirstName(), m));
            mail = true;
        }
        boolean inApp = false;
        if (e.getUserId() != null) {
            notifications.notifyUser(e.getUserId(), m.type(), m.subject(), m.text(), m.link());
            inApp = true;
        }
        String url = null;
        String phone = staffWhatsapp(e);
        boolean waSent = false;
        if (s.isNotifyWhatsapp() && e.isNotifyWhatsapp() && phone != null) {
            url = waUrl(phone, e.getFirstName(), m.text(), pharmacy);
            // envoi automatique par le modèle IGS du message (WhatsApp Business de la pharmacie, sinon d'IGS) ;
            // le lien wa.me reste pour renvoyer à la main
            if (m.waTemplate() != null) {
                try {
                    Object[] values = m.waParams().stream()
                            .map(v -> FIRST_NAME.equals(v) ? e.getFirstName() : PHARMACY.equals(v) ? pharmacy : v).toArray();
                    waSent = whatsapp.queue(m.type().startsWith("PLANNING") ? "PLANNING" : "HR_MESSAGE", phone, e.fullName(),
                            com.igspharma.whatsapp.WaTemplates.msg(m.waTemplate(), values), "Employee", e.getId().toString());
                } catch (RuntimeException ex) {
                    waSent = false;
                }
            }
        }
        return new Delivery(e.getId(), e.fullName(), mail, inApp, phone, url, waSent);
    }

    /** Lien WhatsApp seul (rien n'est envoyé) : bouton « Informer via WhatsApp » sur une décision déjà notifiée. */
    public Delivery preview(Employee e, Message m) {
        HrSettings s = settings.current();
        String pharmacy = tenants.findById(TenantContext.requireTenantId()).map(Tenant::getName).orElse("La pharmacie");
        String phone = staffWhatsapp(e);
        String url = s.isNotifyWhatsapp() && e.isNotifyWhatsapp() && phone != null ? waUrl(phone, e.getFirstName(), m.text(), pharmacy) : null;
        return new Delivery(e.getId(), e.fullName(), false, false, phone, url, false);
    }

    /** WhatsApp du compte utilisateur lié au salarié s'il est renseigné, sinon le téléphone de sa fiche. */
    private String staffWhatsapp(Employee e) {
        if (e.getUserId() != null) {
            List<String> w = jdbc.queryForList("select coalesce(nullif(trim(whatsapp), ''), nullif(trim(phone), '')) from users where id = ?",
                    String.class, e.getUserId());
            String n = w.isEmpty() ? null : whatsappNumber(w.get(0));
            if (n != null) {
                return n;
            }
        }
        return whatsappNumber(e.getPhone());
    }

    /**
     * E-mail seul au salarié (accusé de réception d'une demande…) : pas de WhatsApp ni de notification, pour ne pas
     * doubler un message qu'il vient d'envoyer lui-même. Renvoie vrai si l'e-mail est mis en file.
     */
    public boolean emailOnly(Employee e, Message m) {
        HrSettings s = settings.current();
        String email = staffEmail(e);
        if (!s.isNotifyEmail() || !e.isNotifyEmail() || email == null) {
            return false;
        }
        String pharmacy = tenants.findById(TenantContext.requireTenantId()).map(Tenant::getName).orElse("La pharmacie");
        notifications.queueEmail(TenantContext.requireTenantId(), m.type(), email, m.subject() + " — " + pharmacy,
                html(pharmacy, e.getFirstName(), m));
        return true;
    }

    /** E-mail de la fiche du salarié, sinon celui de son compte utilisateur. */
    private String staffEmail(Employee e) {
        if (e.getEmail() != null && !e.getEmail().isBlank()) {
            return e.getEmail().trim();
        }
        if (e.getUserId() != null) {
            List<String> w = jdbc.queryForList("select nullif(trim(email), '') from users where id = ?", String.class, e.getUserId());
            return w.isEmpty() ? null : w.get(0);
        }
        return null;
    }

    /**
     * Responsables RH (demande de congé, d'avance…) : notification dans l'application et e-mail à chacun (droits
     * hr:manage / payroll:manage, titulaire compris), avec le bouton vers la page à traiter.
     */
    public void notifyManagers(String type, String title, String body, String link) {
        List<java.util.Map<String, Object>> rows = jdbc.queryForList("""
                SELECT DISTINCT u.id, u.first_name, nullif(trim(u.email), '') AS email FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                LEFT JOIN role_permissions rp ON rp.role_id = ur.role_id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.status = 'ACTIVE' AND (rp.permission_code IN ('hr:manage', 'payroll:manage') OR r.code = 'TITULAIRE')""");
        String pharmacy = tenants.findById(TenantContext.requireTenantId()).map(Tenant::getName).orElse("La pharmacie");
        java.util.Set<String> mailed = new java.util.HashSet<>();
        for (java.util.Map<String, Object> r : rows) {
            UUID id = (UUID) r.get("id");
            notifications.notifyUser(id, type, title, body, link);
            String email = (String) r.get("email");
            if (email != null && mailed.add(email.toLowerCase(java.util.Locale.ROOT))) {
                Message m = new Message(type, title, body, List.of(), List.of(), null, body, link, "Traiter la demande");
                notifications.queueEmail(TenantContext.requireTenantId(), type, email, title + " — " + pharmacy,
                        html(pharmacy, (String) r.get("first_name"), m));
            }
        }
    }

    private static String waUrl(String phone, String firstName, String text, String pharmacy) {
        String t = "Bonjour " + firstName + ",\n" + text + "\n— " + pharmacy;
        return "https://wa.me/" + phone + "?text=" + URLEncoder.encode(t, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public List<Delivery> notifyAll(List<Employee> employees, java.util.function.Function<Employee, Message> message) {
        List<Delivery> out = new ArrayList<>();
        for (Employee e : employees) {
            Message m = message.apply(e);
            if (m != null) {
                out.add(notify(e, m));
            }
        }
        return out;
    }

    /** Gabarit des mails RH : en-tête de la pharmacie, introduction, tableau, message du responsable, bouton. */
    String html(String pharmacy, String firstName, Message m) {
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"background:#f3f6f8;padding:24px 12px;font-family:Arial,Helvetica,sans-serif\">")
                .append("<div style=\"max-width:600px;margin:auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e3e8ec\">")
                .append("<div style=\"background:#1B475D;padding:18px 24px\">")
                .append("<div style=\"color:#8EBD9D;font-size:11px;font-weight:bold;letter-spacing:1px;text-transform:uppercase\">")
                .append(esc(pharmacy)).append("</div>")
                .append("<div style=\"color:#ffffff;font-size:20px;font-weight:bold;margin-top:4px\">").append(esc(m.subject())).append("</div></div>")
                .append("<div style=\"padding:22px 24px;color:#1f2937;font-size:14px;line-height:1.6\">")
                .append("<p style=\"margin:0 0 12px\">Bonjour ").append(esc(firstName)).append(",</p>")
                .append("<p style=\"margin:0 0 16px\">").append(esc(m.intro()).replace("\n", "<br>")).append("</p>");
        if (m.table() != null && !m.table().isEmpty()) {
            b.append("<table role=\"presentation\" style=\"width:100%;border-collapse:collapse;font-size:14px;margin:0 0 16px\">");
            if (m.headers() != null && !m.headers().isEmpty()) {
                b.append("<tr>");
                for (String h : m.headers()) {
                    b.append("<th style=\"text-align:left;padding:8px 10px;background:#eef4f1;color:#1B475D;font-size:12px;text-transform:uppercase;letter-spacing:.5px\">")
                            .append(esc(h)).append("</th>");
                }
                b.append("</tr>");
            }
            for (List<String> row : m.table()) {
                b.append("<tr>");
                for (int i = 0; i < row.size(); i++) {
                    String cell = row.get(i) == null ? "" : row.get(i);
                    String style = "padding:9px 10px;border-bottom:1px solid #edf0f2" + (i == 0 ? ";font-weight:bold" : "");
                    if (i == 0 && !cell.isEmpty()) {
                        cell = Character.toUpperCase(cell.charAt(0)) + cell.substring(1);
                    }
                    if ("garde".equalsIgnoreCase(cell)) {
                        b.append("<td style=\"").append(style).append("\"><span style=\"background:#FAD564;color:#5b4500;border-radius:10px;padding:2px 9px;font-size:12px;font-weight:bold\">Garde</span></td>");
                    } else {
                        b.append("<td style=\"").append(style).append("\">").append(esc(cell)).append("</td>");
                    }
                }
                b.append("</tr>");
            }
            b.append("</table>");
        }
        if (m.note() != null && !m.note().isBlank()) {
            b.append("<div style=\"border-left:4px solid #8EBD9D;background:#f5faf7;padding:10px 14px;margin:0 0 16px;border-radius:0 8px 8px 0\">")
                    .append("<div style=\"font-size:11px;color:#3E8A86;font-weight:bold;text-transform:uppercase;margin-bottom:2px\">Message du responsable</div>")
                    .append(esc(m.note()).replace("\n", "<br>")).append("</div>");
        }
        String base = props.publicUrl() == null ? "" : props.publicUrl().replaceAll("/$", "");
        if (!base.isBlank() && m.link() != null) {
            b.append("<p style=\"margin:8px 0 4px\"><a href=\"").append(esc(base + m.link()))
                    .append("\" style=\"display:inline-block;background:#1B475D;color:#ffffff;text-decoration:none;font-weight:bold;padding:11px 20px;border-radius:8px\">")
                    .append(esc(m.cta() == null ? "Ouvrir IGS Pharma" : m.cta())).append("</a></p>");
        }
        b.append("</div><div style=\"padding:12px 24px;background:#fafbfc;color:#8a94a0;font-size:11.5px;border-top:1px solid #edf0f2\">")
                .append(esc(pharmacy)).append(" · envoyé par IGS Pharma · message automatique, merci de ne pas y répondre.")
                .append("</div></div></div>");
        return b.toString();
    }

    /** Numéro WhatsApp international : 9 chiffres sénégalais (7x xxx xx xx) -> 221 + numéro. */
    static String whatsappNumber(String phone) {
        if (phone == null) {
            return null;
        }
        String d = phone.replaceAll("[^0-9]", "");
        if (d.startsWith("00")) {
            d = d.substring(2);
        }
        if (d.length() == 9 && d.startsWith("7")) {
            d = "221" + d;
        }
        return d.length() >= 10 ? d : null;
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }
}
