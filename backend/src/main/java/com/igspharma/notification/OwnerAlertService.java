package com.igspharma.notification;

import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.whatsapp.WaTemplates;
import com.igspharma.whatsapp.WhatsAppService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Alertes au(x) titulaire(s) : notification dans l'application et, pour les seuls envois automatiques retenus
 * (ouverture et clôture de caisse, rapport de fin de journée : {@link WhatsAppService#ALERTS}), message WhatsApp d'un
 * modèle approuvé envoyé en arrière-plan. Les autres alertes restent dans l'application (et le rapport du soir).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OwnerAlertService {

    private final NotificationService notifications;
    private final UserRepository users;
    private final WhatsAppService whatsapp;
    private final com.igspharma.platform.tenant.TenantRepository tenants;
    private final com.igspharma.config.AppProperties props;

    /** Nom de la pharmacie courante (en tête des messages WhatsApp). */
    public String pharmacyName() {
        return tenants.findById(com.igspharma.common.tenant.TenantContext.requireTenantId())
                .map(com.igspharma.platform.tenant.Tenant::getName).orElse("Pharmacie");
    }

    /** Heure locale de la pharmacie (HH:mm). */
    public String time(java.time.Instant at) {
        java.time.ZoneId zone = tenants.findById(com.igspharma.common.tenant.TenantContext.requireTenantId())
                .map(t -> { try { return java.time.ZoneId.of(t.getTimezone()); } catch (Exception e) { return java.time.ZoneId.of("Africa/Dakar"); } })
                .orElse(java.time.ZoneId.of("Africa/Dakar"));
        return java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm").format(at.atZone(zone));
    }

    /** Date et heure locales de la pharmacie (16/12/2026 à 08:05), pour les e-mails. */
    public String dateTime(java.time.Instant at) {
        if (at == null) {
            return null;
        }
        java.time.ZoneId zone = tenants.findById(com.igspharma.common.tenant.TenantContext.requireTenantId())
                .map(t -> { try { return java.time.ZoneId.of(t.getTimezone()); } catch (Exception e) { return java.time.ZoneId.of("Africa/Dakar"); } })
                .orElse(java.time.ZoneId.of("Africa/Dakar"));
        return java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm").format(at.atZone(zone));
    }

    /** 12500 -> « 12 500 F ». */
    public static String money(long v) {
        return String.format(java.util.Locale.FRANCE, "%,d", v).replaceAll("[\u202f\u00a0]", " ") + " F";
    }

    /** Titulaires actifs de la pharmacie courante. */
    public List<User> owners() {
        return users.findAll().stream()
                .filter(u -> u.getStatus() == User.Status.ACTIVE)
                .filter(u -> u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode())))
                .toList();
    }

    /**
     * Alerte dans l'application seule (WhatsApp manuel, depuis l'écran concerné). {@code whatsappText} n'est plus envoyé :
     * il sert de texte à la notification quand {@code inAppTitle} est absent, pour que rien ne se perde.
     *
     * @param inAppTitle titre de la notification (null : titre tiré du type, texte = {@code whatsappText})
     * @param skipUserId titulaire qui a fait l'opération lui-même (pas d'alerte à lui-même), ou null
     * @return 0 (aucun message WhatsApp)
     */
    public int alert(String type, String inAppTitle, String inAppBody, String link, String whatsappText, UUID skipUserId,
                     String refType, String refId) {
        String title = inAppTitle;
        String body = inAppBody;
        if (title == null && whatsappText != null) {
            title = TITLES.getOrDefault(type, "Alerte de la pharmacie");
            body = whatsappText;
        }
        if (title == null) {
            return 0;
        }
        for (User u : owners()) {
            if (!u.getId().equals(skipUserId)) {
                notifications.notifyUser(u.getId(), type, title, trim(body, 1000), link);
            }
        }
        return 0;
    }

    /** Titre de la notification des alertes qui n'en donnaient pas (elles partaient seulement sur WhatsApp). */
    private static final java.util.Map<String, String> TITLES = java.util.Map.of(
            "SALE_CANCELLED", "Vente annulée",
            "CASH_SESSION_OPENED", "Caisse ouverte",
            "CASH_SESSION_CLOSED", "Caisse clôturée");

    /**
     * Envoi automatique au(x) titulaire(s) et aux numéros supplémentaires : message d'un modèle IGS, PDF joint
     * éventuel, et notification dans l'application si {@code inAppTitle} est donné.
     *
     * @return nombre de messages WhatsApp mis en file
     */
    public int alert(String type, String inAppTitle, String inAppBody, String link, WaTemplates.Msg msg, UUID skipUserId,
                     String refType, String refId, String docKind, String docRef) {
        int queued = 0;
        Set<String> numbers = new LinkedHashSet<>();
        for (User u : owners()) {
            if (u.getId().equals(skipUserId)) {
                continue;
            }
            if (inAppTitle != null) {
                notifications.notifyUser(u.getId(), type, inAppTitle, trim(inAppBody, 1000), link);
            }
            String n = WhatsAppService.normPhone(u.getWhatsapp() != null && !u.getWhatsapp().isBlank() ? u.getWhatsapp() : u.getPhone());
            if (msg != null && n != null && numbers.add(n)) {
                try {
                    if (whatsapp.queue(type, n, (u.getFirstName() + " " + u.getLastName()).trim(), msg, refType, refId, docKind, docRef)) {
                        queued++;
                    }
                } catch (RuntimeException e) {
                    log.warn("Alerte WhatsApp {} non mise en file : {}", type, e.getMessage());
                }
            }
        }
        if (msg != null) {
            for (String n : whatsapp.extraNumbers()) {
                if (numbers.add(n) && whatsapp.queue(type, n, null, msg, refType, refId, docKind, docRef)) {
                    queued++;
                }
            }
        }
        return queued;
    }

    /**
     * Adresses e-mail des titulaires actifs (celle de leur compte) ; à défaut, celle de la pharmacie. Les e-mails
     * partent aussi quand le titulaire a fait l'opération lui-même : ils servent d'archive à la pharmacie.
     */
    public Set<String> ownerEmails() {
        Set<String> out = new LinkedHashSet<>();
        for (User u : owners()) {
            if (u.getEmail() != null && !u.getEmail().isBlank()) {
                out.add(u.getEmail().trim().toLowerCase(java.util.Locale.ROOT));
            }
        }
        if (out.isEmpty()) {
            tenants.findById(com.igspharma.common.tenant.TenantContext.requireTenantId())
                    .map(com.igspharma.platform.tenant.Tenant::getEmail)
                    .filter(e -> e != null && !e.isBlank())
                    .ifPresent(e -> out.add(e.trim().toLowerCase(java.util.Locale.ROOT)));
        }
        return out;
    }

    /**
     * E-mail au(x) titulaire(s), en file d'envoi : {@code html} du gabarit {@link MailTemplates}, pièces jointes
     * éventuelles (le rapport de clôture est produit au moment de l'envoi). Renvoie le nombre d'e-mails mis en file.
     */
    public int email(String type, String subject, String html, List<NotificationService.Doc> docs, String refType, String refId) {
        java.util.UUID tenantId = com.igspharma.common.tenant.TenantContext.requireTenantId();
        int n = 0;
        for (String to : ownerEmails()) {
            try {
                notifications.queue(new NotificationService.Outgoing(tenantId, type, to, subject, html)
                        .from(pharmacyName() + " via IGS Pharma", null).attach(docs).about(refType, refId, null));
                n++;
            } catch (RuntimeException e) {
                log.warn("E-mail {} au titulaire non mis en file : {}", type, e.getMessage());
            }
        }
        return n;
    }

    /** Lien absolu vers une page de l'application (bouton des e-mails), ou null sans adresse publique configurée. */
    public String link(String path) {
        String base = props.publicUrl();
        return base == null || base.isBlank() ? null : base.replaceAll("/$", "") + path;
    }

    private static String trim(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max - 3) + "..." : s;
    }
}
