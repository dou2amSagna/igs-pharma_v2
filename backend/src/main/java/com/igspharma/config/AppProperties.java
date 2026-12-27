package com.igspharma.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/**
 * Paramètres applicatifs (préfixe {@code igs}).
 */
@Validated
@ConfigurationProperties(prefix = "igs")
public record AppProperties(
        String publicUrl,
        String consoleUrl,
        Jwt jwt,
        Security security,
        Storage storage,
        Mail mail,
        Platform platform,
        Demo demo,
        WhatsApp whatsapp,
        Calls calls) {

    @ConstructorBinding
    public AppProperties {
    }

    public AppProperties(String publicUrl, String consoleUrl, Jwt jwt, Security security, Storage storage, Mail mail,
                         Platform platform, Demo demo) {
        this(publicUrl, consoleUrl, jwt, security, storage, mail, platform, demo, null, null);
    }

    public record Jwt(@NotBlank String secret, String issuer, Duration accessTokenTtl, Duration refreshTokenTtl,
                      Duration consoleRefreshTokenTtl) {
    }

    public record Security(int maxFailedAttempts, Duration lockDuration, Duration tempPasswordTtl,
                           Duration idleTimeout, boolean cookieSecure, boolean consoleMfaRequired,
                           List<String> corsAllowedOrigins) {
    }

    public record Storage(String type, String fsPath, String s3Endpoint, String s3Region, String s3Bucket,
                          String s3AccessKey, String s3SecretKey) {
    }

    /**
     * @param transport   {@code smtp} (défaut), {@code brevo-api} (API HTTP de Brevo, port 443 : marche même si le
     *                    VPS bloque les ports SMTP) ; vide = API Brevo si une clé est fournie, sinon SMTP
     * @param brevoApiKey clé d'API Brevo (BREVO_API_KEY), jamais renvoyée par l'API
     * @param replyTo     adresse de réponse facultative
     */
    public record Mail(boolean enabled, String from, String transport, String brevoApiKey, String replyTo) {
        @ConstructorBinding
        public Mail {
        }

        public Mail(boolean enabled, String from) {
            this(enabled, from, null, null, null);
        }

        public boolean brevoApi() {
            if (transport != null && !transport.isBlank()) {
                return "brevo-api".equalsIgnoreCase(transport.trim()) || "brevo".equalsIgnoreCase(transport.trim());
            }
            return brevoApiKey != null && !brevoApiKey.isBlank();
        }
    }

    /**
     * Valeurs par défaut de WhatsApp Business (Cloud API Meta) ; chaque pharmacie peut saisir les siennes.
     *
     * @param template  modèle de document approuvé pour les envois manuels de PDF (igs_document)
     * @param templates les modèles IGS (WaTemplates) sont approuvés dans le compte Meta de ces variables
     * @param wabaId    compte WhatsApp Business (WABA), pour relire le statut des modèles chez Meta
     * @param graphUrl  adresse de l'API Graph (https://graph.facebook.com) ; remplacée dans les tests par un faux
     *                  serveur local pour qu'aucun message ne parte vers Meta
     */
    public record WhatsApp(String token, String phoneId, String apiVersion, String template, String templateLang,
                           boolean templates, String wabaId, String graphUrl) {

        public String graphBase() {
            String u = graphUrl == null || graphUrl.isBlank() ? "https://graph.facebook.com" : graphUrl.trim();
            return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
        }
    }

    /** Serveurs STUN/TURN des appels audio et vidéo (WebRTC) de la messagerie. */
    public record Calls(String stunUrls, String turnUrls, String turnUsername, String turnCredential) {
    }

    public WhatsApp whatsapp() {
        return whatsapp == null ? new WhatsApp(null, null, null, null, null, false, null, null) : whatsapp;
    }

    public Calls calls() {
        return calls == null ? new Calls(null, null, null, null) : calls;
    }

    public record Platform(String bootstrapAdminEmail, String bootstrapAdminPassword) {
    }

    public record Demo(boolean enabled, String password) {
    }
}
