package com.igspharma.console;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.config.AppProperties;
import com.igspharma.notification.NotificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.mail.MailProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Messagerie de la plateforme : réglages SMTP en vigueur (sans secret), test de connexion, e-mail de test, file d'envoi
 * (états, erreurs) et relance des messages en échec. Les identifiants SMTP se règlent dans les variables d'environnement
 * (MAIL_HOST, MAIL_PORT, MAIL_USERNAME, MAIL_PASSWORD, MAIL_SMTP_AUTH, MAIL_STARTTLS, MAIL_FROM).
 */
@Tag(name = "Console - Messagerie", description = "Réglages SMTP, tests et file des e-mails")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/mail")
@RequiredArgsConstructor
public class ConsoleMailController {

    public record MailStatus(boolean enabled, String from, String host, int port, String username, boolean auth,
                             boolean startTls, boolean sandbox, Map<String, Long> counts, List<Message> messages,
                             String transport, String hint) {
    }

    public record Message(UUID id, String tenantCode, String type, String to, String subject, String status, int attempts,
                          String lastError, Instant createdAt, Instant sentAt) {
    }

    public record TestResult(boolean ok, String message) {
    }

    public record TestMailRequest(@NotBlank @Email String to) {
    }

    private final AppProperties props;
    private final MailProperties mail;
    private final JavaMailSender sender;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final com.igspharma.notification.MailDispatcher dispatcher;

    @Operation(summary = "Réglages SMTP (sans mot de passe) et 50 derniers e-mails")
    @GetMapping
    public MailStatus status() {
        Map<String, String> p = mail.getProperties();
        String host = mail.getHost() == null ? "" : mail.getHost();
        return TenantContext.asPlatform(() -> {
            Map<String, Long> counts = new LinkedHashMap<>();
            jdbc.query("select status, count(*) from email_outbox group by status", rs -> {
                counts.put(rs.getString(1), rs.getLong(2));
            });
            List<Message> messages = jdbc.query("""
                    select m.id, t.code, m.message_type, m.to_address, m.subject, m.status, m.attempts, m.last_error, m.created_at, m.sent_at
                    from email_outbox m left join tenants t on t.id = m.tenant_id order by m.created_at desc limit 50""",
                    (rs, i) -> new Message(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getString(5), rs.getString(6), rs.getInt(7), rs.getString(8), ts(rs.getTimestamp(9)),
                            ts(rs.getTimestamp(10))));
            return new MailStatus(props.mail().enabled(), props.mail().from(), host, mail.getPort() == null ? 0 : mail.getPort(),
                    mask(mail.getUsername()), "true".equalsIgnoreCase(p.get("mail.smtp.auth")),
                    "true".equalsIgnoreCase(p.get("mail.smtp.starttls.enable")),
                    !dispatcher.usesBrevoApi() && (host.isBlank() || host.equals("localhost") || host.contains("mailpit")), counts, messages,
                    dispatcher.describe(), hint(messages));
        });
    }

    @Operation(summary = "Teste la connexion au serveur SMTP (sans envoyer de message)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/test-connection")
    public TestResult testConnection() {
        if (dispatcher.usesBrevoApi()) {
            return new TestResult(true, "Envoi par l'API Brevo (HTTPS, port 443) : pas de connexion SMTP à tester. "
                    + "Utilisez « Envoyer un e-mail de test » pour vérifier la clé et l'expéditeur.");
        }
        if (!(sender instanceof JavaMailSenderImpl impl)) {
            return new TestResult(false, "Envoi d'e-mails non configuré.");
        }
        try {
            impl.testConnection();
            return new TestResult(true, "Connexion réussie à " + impl.getHost() + ":" + impl.getPort() + ".");
        } catch (Exception e) {
            return new TestResult(false, describe(e));
        }
    }

    @Operation(summary = "Envoie tout de suite un e-mail de test (hors file d'attente)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/test")
    public TestResult sendTest(@Valid @RequestBody TestMailRequest req) {
        try {
            dispatcher.send(req.to().trim(), "IGS Pharma - E-mail de test", NotificationService.layout("E-mail de test",
                    "<p>Ce message confirme que l'envoi d'e-mails d'IGS Pharma fonctionne (" + dispatcher.describe() + ").</p>"));
            audit.record("MAIL_TEST_SENT", "Mail", null, Map.of("to", req.to().trim()));
            return new TestResult(true, "E-mail envoyé à " + req.to().trim() + ". Vérifiez aussi le dossier des courriers indésirables.");
        } catch (Exception e) {
            return new TestResult(false, describe(e));
        }
    }

    @Operation(summary = "Relance un e-mail en échec (remis dans la file d'envoi)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{id}/retry")
    public TestResult retry(@PathVariable UUID id) {
        int n = TenantContext.asPlatform(() -> jdbc.update(
                "update email_outbox set status = 'PENDING', attempts = 0, last_error = null where id = ? and status = 'FAILED'", id));
        return new TestResult(n > 0, n > 0 ? "E-mail remis dans la file : envoi sous une minute." : "Seul un e-mail en échec peut être relancé.");
    }

    /** Piste de correction d'après les dernières erreurs (port filtré, expéditeur refusé, identifiants). */
    private String hint(List<Message> messages) {
        String err = messages.stream().filter(m -> m.lastError() != null).map(Message::lastError).findFirst().orElse("");
        String e = err.toLowerCase(java.util.Locale.ROOT);
        if (e.isEmpty()) {
            return "";
        }
        if (e.contains("timed out") || e.contains("timeout") || e.contains("connect")) {
            return "Le serveur n'arrive pas à joindre le SMTP : port probablement filtré par l'hébergeur. Essayez le port 2525 "
                    + "ou 465 (SSL), ou passez par l'API Brevo (BREVO_API_KEY, port 443).";
        }
        if (e.contains("auth") || e.contains("535") || e.contains("credentials")) {
            return "Identifiants SMTP refusés : MAIL_USERNAME est l'identifiant SMTP Brevo (…@smtp-brevo.com) et MAIL_PASSWORD la clé SMTP (pas le mot de passe du compte).";
        }
        if (e.contains("sender") || e.contains("from") || e.contains("553") || e.contains("550")) {
            return "Expéditeur refusé : MAIL_FROM doit être une adresse validée dans Brevo (Expéditeurs et domaines), ex. IGS Pharma <no-reply@igs-pharma.tech>.";
        }
        return "";
    }

    private static String describe(Exception e) {
        Throwable t = e;
        StringBuilder sb = new StringBuilder();
        while (t != null && sb.length() < 600) {
            if (t.getMessage() != null && !sb.toString().contains(t.getMessage())) {
                sb.append(sb.isEmpty() ? "" : " ← ").append(t.getMessage());
            }
            t = t.getCause();
        }
        return sb.isEmpty() ? e.getClass().getSimpleName() : sb.toString();
    }

    private static String mask(String user) {
        if (user == null || user.isBlank()) {
            return "";
        }
        int at = user.indexOf('@');
        String head = user.substring(0, Math.min(3, at > 0 ? at : user.length()));
        return head + "***" + (at > 0 ? user.substring(at) : "");
    }

    private static Instant ts(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
