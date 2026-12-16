package com.igspharma.notification;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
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
    private final MailDispatcher dispatcher;
    private final AppProperties props;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.beans.factory.ObjectProvider<com.igspharma.whatsapp.WhatsAppAttachments> renderers;

    /**
     * E-mail à mettre en file. {@code fromName} : nom affiché de l'expéditeur (« Pharmacie X via IGS Pharma ») ;
     * {@code replyTo} : adresse de la pharmacie ; {@code docs} : pièces jointes ; {@code refType}/{@code refId} et
     * {@code sentBy} : document transmis et auteur, pour l'historique.
     */
    public record Outgoing(UUID tenantId, String type, String to, String subject, String html, String fromName,
                           String replyTo, List<Doc> docs, String refType, String refId, String sentBy) {
        public Outgoing(UUID tenantId, String type, String to, String subject, String html) {
            this(tenantId, type, to, subject, html, null, null, List.of(), null, null, null);
        }

        public Outgoing from(String name, String reply) {
            return new Outgoing(tenantId, type, to, subject, html, name, reply, docs, refType, refId, sentBy);
        }

        public Outgoing attach(List<Doc> files) {
            return new Outgoing(tenantId, type, to, subject, html, fromName, replyTo, files == null ? List.of() : files, refType, refId, sentBy);
        }

        public Outgoing about(String rType, String rId, String by) {
            return new Outgoing(tenantId, type, to, subject, html, fromName, replyTo, docs, rType, rId, by);
        }
    }

    /**
     * Pièce jointe : PDF fourni ({@code data}, vidé de la base après l'envoi) ou document produit au moment de l'envoi
     * dans le contexte de la pharmacie ({@code kind} + {@code ref}, voir {@link com.igspharma.whatsapp.WhatsAppAttachments}).
     */
    public record Doc(String fileName, byte[] data, String kind, String ref) {
        public static Doc pdf(String fileName, byte[] data) {
            return new Doc(fileName, data, null, null);
        }

        public static Doc rendered(String kind, String ref, String fileName) {
            return new Doc(fileName, null, kind, ref);
        }
    }

    @Transactional
    public void queueEmail(UUID tenantId, String messageType, String to, String subject, String bodyHtml) {
        queue(new Outgoing(tenantId, messageType, to, subject, bodyHtml));
    }

    /** Met un e-mail en file (envoi par la tâche planifiée) ; renvoie son identifiant, ou null sans destinataire. */
    @Transactional
    public UUID queue(Outgoing o) {
        if (o.to() == null || o.to().isBlank()) {
            log.debug("Email {} non envoyé : aucun destinataire", o.type());
            return null;
        }
        EmailMessage m = new EmailMessage();
        m.setId(UUID.randomUUID());
        m.setTenantId(o.tenantId());
        m.setMessageType(o.type());
        m.setToAddress(o.to().trim());
        m.setSubject(o.subject().length() > 300 ? o.subject().substring(0, 297) + "..." : o.subject());
        m.setBodyHtml(o.html());
        m.setCreatedAt(Instant.now());
        m.setFromName(cut(o.fromName(), 160));
        m.setReplyTo(cut(o.replyTo(), 160));
        m.setRefType(cut(o.refType(), 40));
        m.setRefId(cut(o.refId(), 80));
        m.setSentBy(cut(o.sentBy(), 160));
        emails.saveAndFlush(m);
        int pos = 0;
        for (Doc d : o.docs() == null ? List.<Doc>of() : o.docs()) {
            jdbc.update("""
                    insert into email_attachments (id, email_id, tenant_id, position, file_name, content_type, data, doc_kind, doc_ref, size_bytes)
                    values (?, ?, ?, ?, ?, 'application/pdf', ?, ?, ?, ?)""",
                    UUID.randomUUID(), m.getId(), o.tenantId(), pos++, cut(d.fileName(), 200), d.data(), d.kind(), cut(d.ref(), 160),
                    d.data() == null ? null : d.data().length);
        }
        return m.getId();
    }

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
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
                List<MailDispatcher.Attachment> files = attachments(m);
                dispatcher.send(m.getToAddress(), m.getSubject(), m.getBodyHtml(),
                        new MailDispatcher.Options(m.getFromName(), m.getReplyTo(), files));
                m.setStatus(EmailMessage.Status.SENT);
                m.setSentAt(Instant.now());
                if (SENSITIVE_TYPES.contains(m.getMessageType())) {
                    // Les identifiants provisoires ne restent pas en base après l'envoi
                    m.setBodyHtml("(contenu supprimé après envoi)");
                }
                if (!files.isEmpty()) {
                    // les PDF ne restent pas en base : le nom et la taille suffisent à l'historique
                    jdbc.update("update email_attachments set data = null where email_id = ? and data is not null", m.getId());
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

    /**
     * Pièces jointes d'un message : PDF stocké, ou document produit maintenant dans le contexte de sa pharmacie
     * (rapport de clôture, bordereau...). Un document qui n'existe plus est simplement omis ; une erreur de
     * production fait échouer l'envoi, retenté au passage suivant.
     */
    private List<MailDispatcher.Attachment> attachments(EmailMessage m) {
        List<java.util.Map<String, Object>> rows = jdbc.queryForList("""
                select file_name, content_type, data, doc_kind, doc_ref from email_attachments
                where email_id = ? order by position""", m.getId());
        List<MailDispatcher.Attachment> out = new java.util.ArrayList<>();
        for (java.util.Map<String, Object> r : rows) {
            String name = (String) r.get("file_name");
            String type = (String) r.get("content_type");
            if (r.get("data") instanceof byte[] data) {
                out.add(new MailDispatcher.Attachment(name, type, data));
                continue;
            }
            String kind = (String) r.get("doc_kind");
            com.igspharma.whatsapp.WhatsAppAttachments renderer = kind == null ? null : renderers.getIfAvailable();
            if (renderer == null || m.getTenantId() == null) {
                continue;
            }
            String code = jdbc.queryForList("select code from tenants where id = ?", String.class, m.getTenantId())
                    .stream().findFirst().orElse(null);
            com.igspharma.whatsapp.WhatsAppAttachments.Attachment a = TenantContext.call(
                    TenantContext.system(m.getTenantId(), code), () -> renderer.render(kind, (String) r.get("doc_ref")));
            if (a != null) {
                out.add(new MailDispatcher.Attachment(a.fileName() != null && !a.fileName().isBlank() ? a.fileName() : name, type, a.pdf()));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ modèles

    public static String accountCreatedEmail(String pharmacyName, String fullName, String pharmacyCode,
                                             String username, String tempPassword, String loginUrl, long validHours) {
        return MailTemplates.card(pharmacyName, "Bienvenue sur IGS Pharma")
                .hello(fullName)
                .para("Un compte a été créé pour vous sur IGS Pharma pour la pharmacie " + pharmacyName + ".")
                .row("Code pharmacie", pharmacyCode)
                .row("Identifiant", username)
                .row("Mot de passe provisoire", tempPassword)
                .note("Important", "Ce mot de passe est valable " + validHours
                        + " heures et devra être changé à la première connexion. Ne le communiquez à personne.")
                .button("Se connecter", loginUrl)
                .html();
    }

    /** Réinitialisation par le titulaire ou l'équipe IGS : nouveau mot de passe provisoire. */
    public static String passwordResetEmail(String pharmacyName, String fullName, String pharmacyCode,
                                            String username, String tempPassword, String loginUrl, long validHours) {
        return MailTemplates.card(pharmacyName, "Réinitialisation de votre mot de passe")
                .hello(fullName)
                .para("Votre mot de passe IGS Pharma a été réinitialisé. Connectez-vous avec ce mot de passe provisoire, "
                        + "puis choisissez-en un nouveau.")
                .row("Code pharmacie", pharmacyCode)
                .row("Identifiant", username)
                .row("Mot de passe provisoire", tempPassword)
                .warn("Vous n'avez rien demandé ?", "Prévenez tout de suite le titulaire de la pharmacie. Ce mot de passe "
                        + "est valable " + validHours + " heures.")
                .button("Se connecter", loginUrl)
                .html();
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
