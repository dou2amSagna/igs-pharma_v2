package com.igspharma.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.config.AppProperties;
import jakarta.mail.internet.InternetAddress;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Envoi effectif d'un e-mail : SMTP (JavaMail) ou API HTTP de Brevo.
 * <p>
 * L'API Brevo passe par le port 443 : elle fonctionne même quand l'hébergeur du serveur filtre les ports SMTP
 * (25, 465, 587), cause fréquente de mails « jamais partis » sur un VPS. Elle est choisie avec
 * {@code MAIL_TRANSPORT=brevo-api} ou, par défaut, dès qu'une clé {@code BREVO_API_KEY} est fournie.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MailDispatcher {

    private static final String BREVO_URL = "https://api.brevo.com/v3/smtp/email";

    private final JavaMailSender mailSender;
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** Moyen d'envoi en vigueur, pour la console : « API Brevo » ou « SMTP hôte:port ». */
    public String describe() {
        if (props.mail().brevoApi()) {
            return "API Brevo (HTTPS)";
        }
        if (mailSender instanceof JavaMailSenderImpl impl) {
            return "SMTP " + impl.getHost() + ":" + impl.getPort();
        }
        return "SMTP";
    }

    public boolean usesBrevoApi() {
        return props.mail().brevoApi();
    }

    public void send(String to, String subject, String html) throws Exception {
        if (props.mail().brevoApi()) {
            sendBrevo(to, subject, html);
            return;
        }
        var mime = mailSender.createMimeMessage();
        var helper = new MimeMessageHelper(mime, "UTF-8");
        helper.setFrom(props.mail().from());
        helper.setTo(to);
        String replyTo = props.mail().replyTo();
        if (replyTo != null && !replyTo.isBlank()) {
            helper.setReplyTo(replyTo.trim());
        }
        helper.setSubject(subject);
        helper.setText(html, true);
        mailSender.send(mime);
    }

    private void sendBrevo(String to, String subject, String html) throws Exception {
        String key = props.mail().brevoApiKey();
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Clé BREVO_API_KEY absente : renseignez-la ou repassez MAIL_TRANSPORT=smtp");
        }
        InternetAddress from = new InternetAddress(props.mail().from(), true);
        Map<String, Object> sender = new LinkedHashMap<>();
        sender.put("email", from.getAddress());
        if (from.getPersonal() != null) {
            sender.put("name", from.getPersonal());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", sender);
        body.put("to", List.of(Map.of("email", to)));
        body.put("subject", subject);
        body.put("htmlContent", html);
        String replyTo = props.mail().replyTo();
        if (replyTo != null && !replyTo.isBlank()) {
            body.put("replyTo", Map.of("email", replyTo.trim()));
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(BREVO_URL))
                .timeout(Duration.ofSeconds(25))
                .header("api-key", key.trim())
                .header("accept", "application/json")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() >= 300) {
            String detail = res.body() == null ? "" : res.body();
            if (detail.length() > 400) {
                detail = detail.substring(0, 400);
            }
            if (res.statusCode() == 401) {
                throw new IllegalStateException("Brevo refuse la clé d'API (401) : vérifiez BREVO_API_KEY. " + detail);
            }
            if (detail.contains("sender") || detail.contains("Sender")) {
                throw new IllegalStateException("Brevo refuse l'expéditeur " + from.getAddress()
                        + " : validez cette adresse ou son domaine dans Brevo (Expéditeurs et domaines). " + detail);
            }
            throw new IllegalStateException("Brevo HTTP " + res.statusCode() + " : " + detail);
        }
        log.debug("E-mail envoyé par l'API Brevo à {}", to);
    }

    /**
     * Port 465 = SMTP sur SSL direct : sans {@code mail.smtp.ssl.enable}, la connexion attendait une réponse en clair qui
     * ne venait jamais. Activé automatiquement sur ce port (sauf réglage explicite).
     */
    @Configuration
    static class SmtpSslOnPort465 {
        @Bean
        static BeanPostProcessor smtpsOn465() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof JavaMailSenderImpl impl && impl.getPort() == 465) {
                        Properties p = impl.getJavaMailProperties();
                        if (!"true".equalsIgnoreCase(p.getProperty("mail.smtp.ssl.enable"))) {
                            p.setProperty("mail.smtp.ssl.enable", "true");
                            p.setProperty("mail.smtp.starttls.enable", "false");
                        }
                    }
                    return bean;
                }
            };
        }
    }
}
