package com.igspharma.notification;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Messages : notifications dans l'application et emails (file d'envoi + tâche planifiée).
 * Les modèles de textes sont simples en phase 0 ; ils seront administrables par type et par
 * langue dans la console.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final int MAX_ATTEMPTS = 5;
    private static final java.util.Set<String> SENSITIVE_TYPES = java.util.Set.of("USER_CREATED", "TENANT_CREATED",
            "PASSWORD_RESET");

    private final EmailMessageRepository emails;
    private final NotificationRepository notifications;
    private final JavaMailSender mailSender;
    private final AppProperties props;

    @Transactional
    public void queueEmail(UUID tenantId, String messageType, String to, String subject, String bodyHtml) {
        if (to == null || to.isBlank()) {
            log.debug("Email {} non envoyé : aucun destinataire", messageType);
            return;
        }
        EmailMessage m = new EmailMessage();
        m.setId(UUID.randomUUID());
        m.setTenantId(tenantId);
        m.setMessageType(messageType);
        m.setToAddress(to.trim());
        m.setSubject(subject);
        m.setBodyHtml(bodyHtml);
        m.setCreatedAt(Instant.now());
        emails.save(m);
    }

    @Transactional
    public void notifyUser(UUID userId, String messageType, String title, String body, String link) {
        Notification n = new Notification();
        n.setId(UUID.randomUUID());
        n.setTenantId(TenantContext.requireTenantId());
        n.setUserId(userId);
        n.setMessageType(messageType);
        n.setTitle(title);
        n.setBody(body);
        n.setLink(link);
        n.setCreatedAt(Instant.now());
        notifications.save(n);
    }

    /** Envoi des emails en attente (toutes les 20 s). */
    @Scheduled(fixedDelayString = "PT20S", initialDelayString = "PT10S")
    public void sendPending() {
        if (!props.mail().enabled()) {
            return;
        }
        List<EmailMessage> batch = emails.findByStatusAndAttemptsLessThanOrderByCreatedAt(
                EmailMessage.Status.PENDING, MAX_ATTEMPTS, PageRequest.of(0, 50));
        for (EmailMessage m : batch) {
            try {
                var mime = mailSender.createMimeMessage();
                var helper = new MimeMessageHelper(mime, "UTF-8");
                helper.setFrom(props.mail().from());
                helper.setTo(m.getToAddress());
                helper.setSubject(m.getSubject());
                helper.setText(m.getBodyHtml(), true);
                mailSender.send(mime);
                m.setStatus(EmailMessage.Status.SENT);
                m.setSentAt(Instant.now());
                if (SENSITIVE_TYPES.contains(m.getMessageType())) {
                    // Les identifiants provisoires ne restent pas en base après l'envoi
                    m.setBodyHtml("(contenu supprimé après envoi)");
                }
            } catch (Exception e) {
                m.setAttempts(m.getAttempts() + 1);
                m.setLastError(e.getMessage() == null ? e.getClass().getSimpleName()
                        : e.getMessage().substring(0, Math.min(1000, e.getMessage().length())));
                if (m.getAttempts() >= MAX_ATTEMPTS) {
                    m.setStatus(EmailMessage.Status.FAILED);
                }
                log.warn("Échec d'envoi de l'email {} ({}) : {}", m.getId(), m.getMessageType(), m.getLastError());
            }
            emails.save(m);
        }
    }

    // ------------------------------------------------------------------ modèles

    public static String accountCreatedEmail(String pharmacyName, String fullName, String pharmacyCode,
                                             String username, String tempPassword, String loginUrl, long validHours) {
        return layout("Bienvenue sur IGS Pharma", """
                <p>Bonjour %s,</p>
                <p>Un compte a été créé pour vous sur IGS Pharma pour la pharmacie <b>%s</b>.</p>
                <table style="border-collapse:collapse">
                  <tr><td style="padding:4px 12px 4px 0">Code pharmacie</td><td><b>%s</b></td></tr>
                  <tr><td style="padding:4px 12px 4px 0">Identifiant</td><td><b>%s</b></td></tr>
                  <tr><td style="padding:4px 12px 4px 0">Mot de passe provisoire</td><td><b>%s</b></td></tr>
                </table>
                <p>Ce mot de passe est valable <b>%d heures</b> et devra être changé à la première connexion.</p>
                <p><a href="%s">Se connecter</a></p>
                """.formatted(esc(fullName), esc(pharmacyName), esc(pharmacyCode), esc(username), esc(tempPassword),
                validHours, esc(loginUrl)));
    }

    public static String layout(String title, String content) {
        return """
                <div style="font-family:Arial,sans-serif;max-width:560px;margin:auto;border:1px solid #e5e7eb;border-radius:10px;overflow:hidden">
                  <div style="background:#1B475D;color:#fff;padding:16px 20px;font-size:18px;font-weight:bold">%s</div>
                  <div style="padding:16px 20px;color:#1f2937;font-size:14px;line-height:1.5">%s</div>
                  <div style="padding:10px 20px;color:#6b7280;font-size:12px;border-top:1px solid #e5e7eb">IGS Pharma · Message automatique, merci de ne pas répondre.</div>
                </div>
                """.formatted(esc(title), content);
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }
}
