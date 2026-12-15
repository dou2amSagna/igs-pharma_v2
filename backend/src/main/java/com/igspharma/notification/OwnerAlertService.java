package com.igspharma.notification;

import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.whatsapp.WhatsAppService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Alertes au(x) titulaire(s) : notification dans l'application et, si WhatsApp Business est configuré, message
 * WhatsApp envoyé automatiquement en arrière-plan (file d'envoi) — sans ouvrir WhatsApp sur le poste.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OwnerAlertService {

    private final NotificationService notifications;
    private final UserRepository users;
    private final WhatsAppService whatsapp;
    private final com.igspharma.platform.tenant.TenantRepository tenants;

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
     * @param inAppTitle titre de la notification (null : pas de notification dans l'application)
     * @param whatsappText texte du message WhatsApp (null : pas de WhatsApp)
     * @param skipUserId titulaire qui a fait l'opération lui-même (pas d'alerte à lui-même), ou null
     * @return nombre de messages WhatsApp mis en file
     */
    public int alert(String type, String inAppTitle, String inAppBody, String link, String whatsappText, UUID skipUserId,
                     String refType, String refId) {
        return alert(type, inAppTitle, inAppBody, link, whatsappText, skipUserId, refType, refId, null, null);
    }

    /** Comme ci-dessus, avec un PDF joint au message WhatsApp ({@code whatsappText} en est la légende). */
    public int alert(String type, String inAppTitle, String inAppBody, String link, String whatsappText, UUID skipUserId,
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
            if (whatsappText != null && n != null && numbers.add(n)) {
                try {
                    if (whatsapp.queue(type, n, (u.getFirstName() + " " + u.getLastName()).trim(), whatsappText, refType, refId, docKind, docRef)) {
                        queued++;
                    }
                } catch (RuntimeException e) {
                    log.warn("Alerte WhatsApp {} non mise en file : {}", type, e.getMessage());
                }
            }
        }
        if (whatsappText != null) {
            for (String n : whatsapp.extraNumbers()) {
                if (numbers.add(n) && whatsapp.queue(type, n, null, whatsappText, refType, refId, docKind, docRef)) {
                    queued++;
                }
            }
        }
        return queued;
    }

    private static String trim(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max - 3) + "..." : s;
    }
}
