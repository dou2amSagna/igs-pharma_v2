package com.igspharma.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.SecretBox;
import com.igspharma.config.AppProperties;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * WhatsApp Business (Cloud API Meta) : envoi automatique, en arrière-plan, sans ouvrir WhatsApp sur le poste.
 * <ul>
 *   <li>configuration par pharmacie (identifiant du numéro, jeton chiffré, modèles approuvés) ou, à défaut, numéro
 *       d'alertes de la plateforme IGS (variables WA_*) ;</li>
 *   <li>file d'envoi {@code whatsapp_outbox} traitée toutes les 15 s, avec nouvelles tentatives ;</li>
 *   <li>hors de la fenêtre de 24 h (le destinataire n'a pas écrit au numéro depuis 24 h), Meta n'accepte qu'un modèle
 *       approuvé : le modèle d'alerte (corps « {{1}} ») est alors utilisé.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WhatsAppService {

    static final String PURPOSE = "whatsapp-token";
    /** Chiffrement des variables en file (le mot de passe provisoire d'un compte en fait partie). */
    static final String PARAMS_PURPOSE = "whatsapp-params";
    static final int MAX_ATTEMPTS = 5;
    /** Codes Meta « hors fenêtre de 24 h » / ré-engagement requis. */
    static final Set<Integer> OUTSIDE_WINDOW = Set.of(131047, 131026, 470);

    static final String DEFAULT_VERSION = "v25.0";

    /**
     * Seuls envois automatiques (choix du 27/12/2026) : au titulaire l'ouverture et la clôture des caisses, le
     * rapport de fin de journée et le résumé financier du mois (le 1er) ; au personnel ses accès, son planning et ses messages RH ; aux clients enregistrés leur
     * reçu ou leur facture. Tout le reste (commandes et avoirs disponibles, relances, vœux, alertes de caisse…) se fait à
     * la main depuis les écrans, par le bouton WhatsApp qui prépare le message.
     */
    public static final Map<String, String> ALERTS = alerts();

    private static Map<String, String> alerts() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("CASH_SESSION_OPENED", "Ouverture d'une caisse");
        m.put("CASH_SESSION_CLOSED", "Clôture d'une caisse (rapport en PDF)");
        m.put("DAILY_REPORT", "Rapport de fin de journée");
        m.put("MONTHLY_STATEMENT", "Résumé financier du mois (le 1er, PDF joint)");
        // équipe : utilisateurs et salariés dont le WhatsApp (sinon le téléphone) est renseigné
        m.put("ACCOUNT_ACCESS", "Accès au compte (création, nouveau mot de passe)");
        m.put("PLANNING", "Planning publié et réponses aux demandes de changement");
        m.put("HR_MESSAGE", "Messages RH (congés, avances, épargne, bulletins, salaires, contrats)");
        // clients enregistrés dont le WhatsApp (sinon le mobile) est renseigné
        m.put("SALE_RECEIPT", "Reçu ou facture après une vente");
        return m;
    }

    /** Destinataires de chaque envoi automatique : OWNER (titulaires), STAFF (équipe), CUSTOMER (clients). */
    public static final Map<String, String> AUDIENCE = Map.of("CASH_SESSION_OPENED", "OWNER", "CASH_SESSION_CLOSED", "OWNER",
            "DAILY_REPORT", "OWNER", "MONTHLY_STATEMENT", "OWNER", "ACCOUNT_ACCESS", "STAFF", "PLANNING", "STAFF", "HR_MESSAGE", "STAFF",
            "SALE_RECEIPT", "CUSTOMER");

    /** Modèle du catalogue IGS affiché dans les réglages ; {@code metaStatus} : statut relu chez Meta (console). */
    public record TemplateView(String name, String alert, String title, String header, String body, List<String> examples,
                               String metaStatus, String metaCategory, String category, String metaIssue) {
    }

    /** Statut d'un modèle approuvé chez Meta dont la structure ne correspond pas au catalogue IGS (il n'est pas utilisé). */
    public static final String MISMATCH = "MISMATCH";
    private static final java.util.regex.Pattern META_VAR = java.util.regex.Pattern.compile("\\{\\{(\\d+)}}");

    /**
     * Écart entre un modèle relu chez Meta et le catalogue IGS (en-tête document attendu ou en trop, nombre de
     * variables du corps), qui ferait refuser chaque envoi ; null s'il est conforme ou si Meta n'a pas rendu sa structure.
     * Le modèle Authentification (texte imposé par Meta) n'est pas comparé.
     */
    static String structureIssue(WaTemplates.Def d, JsonNode components) {
        if (d == null || components == null || !components.isArray() || components.isEmpty()
                || d.category() == WaTemplates.Category.AUTHENTICATION) {
            return null;
        }
        String header = null;
        String body = null;
        for (JsonNode c : components) {
            String type = c.path("type").asText("");
            if ("HEADER".equalsIgnoreCase(type)) {
                header = c.path("format").asText("TEXT").toUpperCase(java.util.Locale.ROOT);
            } else if ("BODY".equalsIgnoreCase(type)) {
                body = c.path("text").asText("");
            }
        }
        List<String> issues = new ArrayList<>();
        if (d.header() == WaTemplates.Header.DOCUMENT && !"DOCUMENT".equals(header)) {
            issues.add(header == null ? "en-tête « document » (PDF) manquant" : "en-tête " + header.toLowerCase(java.util.Locale.ROOT) + " au lieu de « document » (PDF)");
        } else if (d.header() == WaTemplates.Header.NONE && header != null && !"TEXT".equals(header)) {
            issues.add("en-tête " + header.toLowerCase(java.util.Locale.ROOT) + " en trop");
        }
        if (body != null) {
            java.util.Set<String> vars = new java.util.TreeSet<>();
            java.util.regex.Matcher m = META_VAR.matcher(body);
            while (m.find()) {
                vars.add(m.group(1));
            }
            if (vars.size() != d.params()) {
                issues.add(vars.size() + " variable(s) dans le texte chez Meta, " + d.params() + " attendue(s)");
            }
        }
        return issues.isEmpty() ? null : String.join(" ; ", issues) + " : à recréer à l'identique";
    }

    public record Settings(boolean configured, boolean enabled, String source, String phoneNumberId, String apiVersion,
                           boolean tokenSet, String tokenHint, boolean templatesEnabled, String documentTemplate,
                           String templateLang, String extraNumbers, Map<String, Boolean> alerts,
                           Map<String, String> alertLabels, Map<String, Object> lastTest, boolean platformAvailable,
                           Instant updatedAt, String updatedBy, Map<String, String> alertAudience, String platformLabel,
                           String dailyReportTime, String customerDocument, List<TemplateView> templates) {
    }

    public record SettingsRequest(Boolean enabled, @Size(max = 30) String phoneNumberId, @Size(max = 10) String apiVersion,
                                  @Size(max = 2000) String token, Boolean clearToken, Boolean templatesEnabled,
                                  @Size(max = 120) String documentTemplate, @Size(max = 10) String templateLang,
                                  @Size(max = 500) String extraNumbers, Map<String, Boolean> alerts,
                                  @Size(max = 5) String dailyReportTime, @Size(max = 10) String customerDocument) {
    }

    public record TestRequest(@Size(max = 30) String to) {
    }

    public record TestResult(boolean ok, String message, String number, String name, String quality, String messageId) {
    }

    public record OutboxRow(UUID id, String alertType, String to, String toName, String body, String status, String via,
                            int attempts, String lastError, Instant createdAt, Instant sentAt) {
    }

    public record SendResult(boolean ok, String status, String messageId, String via, String error) {
    }

    /** Paramètres effectifs (pharmacie, sinon plateforme). */
    /**
     * @param templates      les modèles IGS sont approuvés dans ce compte Meta (sinon messages libres)
     * @param templateStatus statut de chaque modèle relu chez Meta (compte IGS), ou null s'il n'a pas été relu
     */
    record Effective(String token, String phoneId, String version, boolean templates, String documentTemplate,
                     String lang, boolean enabled, String source, Map<String, String> templateStatus) {
        boolean ready() {
            return enabled && token != null && !token.isBlank() && phoneId != null && !phoneId.isBlank();
        }

        /**
         * Le modèle part s'il est réglé : approuvé chez Meta quand les statuts y ont été relus (absent, en attente ou
         * refusé : message libre), sinon à la confiance de la case « modèles approuvés ».
         */
        boolean useTemplate(String name) {
            if (!templates || name == null) {
                return false;
            }
            if (templateStatus == null || templateStatus.isEmpty()) {
                return true;
            }
            return "APPROVED".equals(templateStatus.get(name));
        }
    }

    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final PlatformWhatsAppConfig platform;
    /** PDF joints aux messages de la file (reçu, rapport de clôture, résumé financier), produits au moment de l'envoi. */
    private final ObjectProvider<WhatsAppAttachments> attachments;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    // ------------------------------------------------------------------ numéros

    /** 77 123 45 67 -> 221771234567 (Sénégal par défaut) ; null si invalide. */
    public static String normPhone(String raw) {
        if (raw == null) {
            return null;
        }
        String d = raw.replaceAll("\\D", "");
        if (d.startsWith("00")) {
            d = d.substring(2);
        }
        if (d.length() == 9) {
            d = "221" + d;
        }
        return d.length() >= 11 && d.length() <= 15 ? d : null;
    }

    // ------------------------------------------------------------------ réglages

    private Map<String, Object> row() {
        List<Map<String, Object>> rows = jdbc.queryForList("select * from whatsapp_settings where tenant_id = ?",
                TenantContext.requireTenantId());
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Crée la ligne de réglages de la pharmacie si elle n'existe pas, sans couper les envois : sans ligne, les
     * alertes partent dès que le numéro de la plateforme est configuré ; la ligne créée garde ce comportement, même
     * si le compte IGS n'est pas encore réglé (la ligne reste active et suit le compte dès qu'il l'est).
     */
    public void ensureSettingsRow(UUID tenant) {
        jdbc.update("insert into whatsapp_settings (tenant_id, enabled) values (?, ?) on conflict (tenant_id) do nothing",
                tenant, true);
    }

    private boolean platformAvailable() {
        return platform.current() != null;
    }

    Effective effective(Map<String, Object> r) {
        PlatformWhatsAppConfig.Conf w = platform.current();
        String ownToken = r == null ? null : SecretBox.open(props.jwt().secret(), PURPOSE, (String) r.get("access_token_enc"));
        String ownPhone = r == null ? null : (String) r.get("phone_number_id");
        boolean own = ownToken != null && !ownToken.isBlank() && ownPhone != null && !ownPhone.isBlank();
        // sans réglage enregistré, les alertes partent dès que le numéro de la plateforme est configuré
        boolean enabled = r == null ? w != null : Boolean.TRUE.equals(r.get("enabled"));
        String lang = r != null && r.get("template_lang") != null && own ? (String) r.get("template_lang")
                : w != null ? w.lang() : "fr";
        if (own) {
            return new Effective(ownToken, ownPhone, r.get("api_version") == null ? DEFAULT_VERSION : (String) r.get("api_version"),
                    Boolean.TRUE.equals(r.get("templates_enabled")), blankToNull((String) r.get("document_template")), lang,
                    enabled, "pharmacy", null);
        }
        if (w != null) {
            // compte IGS : ses modèles approuvés (ceux de la pharmacie appartiennent à son propre compte Meta)
            return new Effective(w.token(), w.phoneId(), w.version(), w.templatesEnabled(), w.documentTemplate(), lang, enabled,
                    "platform", w.templateStatus());
        }
        return new Effective(null, null, DEFAULT_VERSION, false, null, lang, false, "", null);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Transactional(readOnly = true)
    public Settings settings() {
        Map<String, Object> r = row();
        Effective e = effective(r);
        String token = r == null ? null : SecretBox.open(props.jwt().secret(), PURPOSE, (String) r.get("access_token_enc"));
        Map<String, Boolean> alerts = alertFlags(r);
        Map<String, Object> lastTest = null;
        if (r != null && r.get("last_test") != null) {
            lastTest = readJson(r.get("last_test").toString());
        }
        return new Settings(e.ready(), e.enabled(), e.source(), r == null ? null : (String) r.get("phone_number_id"),
                r == null ? DEFAULT_VERSION : (String) r.get("api_version"), token != null && !token.isBlank(),
                token == null || token.length() < 4 ? "" : "…" + token.substring(token.length() - 4),
                r != null && Boolean.TRUE.equals(r.get("templates_enabled")), r == null ? null : (String) r.get("document_template"),
                e.lang(), r == null ? null : (String) r.get("extra_numbers"), alerts, ALERTS, lastTest, platformAvailable(),
                r == null || r.get("updated_at") == null ? null : ((Timestamp) r.get("updated_at")).toInstant(),
                r == null ? null : (String) r.get("updated_by"), AUDIENCE, platform.describe(platform.current()),
                dailyReportTime(r), customerDocument(r), templateViews(e.templateStatus(), null));
    }

    /** Catalogue des modèles IGS, avec le statut relu chez Meta quand il est connu. */
    static List<TemplateView> templateViews(Map<String, String> status, Map<String, String> category) {
        return templateViews(status, category, null);
    }

    /** Comme ci-dessus, avec l'écart de structure relevé chez Meta ({@link #structureIssue}). */
    static List<TemplateView> templateViews(Map<String, String> status, Map<String, String> category, Map<String, String> issue) {
        List<TemplateView> out = new ArrayList<>();
        for (WaTemplates.Def d : WaTemplates.all()) {
            out.add(new TemplateView(d.name(), d.alert(), d.title(), d.header().name(), d.body(), d.examples(),
                    status == null ? null : status.get(d.name()), category == null ? null : category.get(d.name()),
                    d.category().name(), issue == null ? null : issue.get(d.name())));
        }
        return out;
    }

    /** Heure du rapport de fin de journée (HH:mm, 22:00 par défaut). */
    static String dailyReportTime(Map<String, Object> r) {
        Object v = r == null ? null : r.get("daily_report_time");
        return v == null ? "22:00" : v.toString();
    }

    /** Pièce jointe au client après une vente : RECEIPT (reçu, par défaut) ou INVOICE (facture). */
    static String customerDocument(Map<String, Object> r) {
        Object v = r == null ? null : r.get("customer_document");
        return v == null ? "RECEIPT" : v.toString();
    }

    /** Pièce jointe envoyée au client enregistré après une vente, réglage de la pharmacie courante. */
    @Transactional(readOnly = true)
    public String customerDocument() {
        return customerDocument(row());
    }

    Map<String, Boolean> alertFlags(Map<String, Object> r) {
        Map<String, Object> saved = r == null || r.get("alerts") == null ? Map.of() : readJson(r.get("alerts").toString());
        Map<String, Boolean> out = new LinkedHashMap<>();
        ALERTS.keySet().forEach(k -> out.put(k, !Boolean.FALSE.equals(saved.get(k))));
        return out;
    }

    @Transactional
    public Settings save(SettingsRequest req) {
        UUID tenant = TenantContext.requireTenantId();
        jdbc.update("insert into whatsapp_settings (tenant_id, enabled) values (?, ?) on conflict (tenant_id) do nothing",
                tenant, true);
        if (req.enabled() != null) {
            jdbc.update("update whatsapp_settings set enabled = ? where tenant_id = ?", req.enabled(), tenant);
        }
        if (req.phoneNumberId() != null) {
            String p = req.phoneNumberId().trim();
            if (!p.isEmpty() && !p.matches("\\d{6,20}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Identifiant du numéro WhatsApp : chiffres uniquement (Meta › WhatsApp › Configuration de l'API)");
            }
            jdbc.update("update whatsapp_settings set phone_number_id = ? where tenant_id = ?", p.isEmpty() ? null : p, tenant);
        }
        if (req.apiVersion() != null && !req.apiVersion().isBlank()) {
            if (!req.apiVersion().trim().matches("v\\d{1,2}\\.\\d")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Version de l'API au format v25.0");
            }
            jdbc.update("update whatsapp_settings set api_version = ? where tenant_id = ?", req.apiVersion().trim(), tenant);
        }
        if (Boolean.TRUE.equals(req.clearToken())) {
            jdbc.update("update whatsapp_settings set access_token_enc = null where tenant_id = ?", tenant);
        } else if (req.token() != null && !req.token().isBlank()) {
            if (req.token().trim().length() < 20) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Jeton trop court : copiez le jeton d'accès permanent complet");
            }
            jdbc.update("update whatsapp_settings set access_token_enc = ? where tenant_id = ?",
                    SecretBox.seal(props.jwt().secret(), PURPOSE, req.token().trim()), tenant);
        }
        if (req.templatesEnabled() != null) {
            jdbc.update("update whatsapp_settings set templates_enabled = ? where tenant_id = ?", req.templatesEnabled(), tenant);
        }
        if (req.dailyReportTime() != null && !req.dailyReportTime().isBlank()) {
            String t = req.dailyReportTime().trim();
            if (!t.matches("([01]\\d|2[0-3]):[0-5]\\d")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Heure du rapport de fin de journée au format 22:00");
            }
            jdbc.update("update whatsapp_settings set daily_report_time = ? where tenant_id = ?", t, tenant);
        }
        if (req.customerDocument() != null && !req.customerDocument().isBlank()) {
            String d = req.customerDocument().trim().toUpperCase(java.util.Locale.ROOT);
            if (!d.equals("RECEIPT") && !d.equals("INVOICE")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Document au client : RECEIPT (reçu) ou INVOICE (facture)");
            }
            jdbc.update("update whatsapp_settings set customer_document = ? where tenant_id = ?", d, tenant);
        }
        if (req.documentTemplate() != null) {
            jdbc.update("update whatsapp_settings set document_template = ? where tenant_id = ?", blankToNull(req.documentTemplate()), tenant);
        }
        if (req.templateLang() != null && !req.templateLang().isBlank()) {
            jdbc.update("update whatsapp_settings set template_lang = ? where tenant_id = ?", req.templateLang().trim(), tenant);
        }
        if (req.extraNumbers() != null) {
            List<String> nums = new ArrayList<>();
            for (String n : req.extraNumbers().split("[,;\\s]+")) {
                if (n.isBlank()) {
                    continue;
                }
                String p = normPhone(n);
                if (p == null) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Numéro invalide : " + n);
                }
                nums.add(p);
            }
            jdbc.update("update whatsapp_settings set extra_numbers = ? where tenant_id = ?", nums.isEmpty() ? null : String.join(",", nums), tenant);
        }
        if (req.alerts() != null) {
            Map<String, Boolean> a = new LinkedHashMap<>();
            ALERTS.keySet().forEach(k -> a.put(k, !Boolean.FALSE.equals(req.alerts().get(k))));
            jdbc.update("update whatsapp_settings set alerts = ?::jsonb where tenant_id = ?", json(a), tenant);
        }
        jdbc.update("update whatsapp_settings set updated_at = now(), updated_by = ? where tenant_id = ?",
                TenantContext.actorName(), tenant);
        audit.record("WHATSAPP_SETTINGS", "Tenant", tenant, Map.of("token", req.token() != null && !req.token().isBlank()
                ? "remplacé" : Boolean.TRUE.equals(req.clearToken()) ? "retiré" : "inchangé"));
        return settings();
    }

    @Transactional
    public TestResult test(TestRequest req) {
        Effective e = effective(row());
        if (e.token() == null || e.phoneId() == null) {
            return new TestResult(false, "WhatsApp Business n'est pas configuré : saisissez l'identifiant du numéro et le jeton.", null, null, null, null);
        }
        TestResult result;
        try {
            JsonNode info = graph(e, "?fields=display_phone_number,verified_name,quality_rating", "GET", null);
            String to = req == null ? null : normPhone(req.to());
            String messageId = null;
            String msg = "Numéro WhatsApp Business joignable : " + info.path("verified_name").asText("") + " "
                    + info.path("display_phone_number").asText("");
            if (to != null) {
                SendResult s = testMessage(e, to, "✅ Test IGS Pharma : les messages WhatsApp de la pharmacie sont bien configurés.");
                if (!s.ok()) {
                    throw new IllegalStateException(s.error());
                }
                messageId = s.messageId();
                msg += " · message d'essai envoyé au " + to + testSuffix(s);
            }
            result = new TestResult(true, msg, info.path("display_phone_number").asText(null),
                    info.path("verified_name").asText(null), info.path("quality_rating").asText(null), messageId);
        } catch (Exception ex) {
            String err = ex.getMessage();
            result = new TestResult(false, "Échec du test : " + explainSendError(err,
                    err != null && err.contains("131037") ? nameStatus(e) : null), null, null, null, null);
        }
        UUID tenant = TenantContext.requireTenantId();
        jdbc.update("insert into whatsapp_settings (tenant_id, enabled) values (?, ?) on conflict (tenant_id) do nothing",
                tenant, true);
        Map<String, Object> lt = new LinkedHashMap<>();
        lt.put("at", Instant.now().toString());
        lt.put("ok", result.ok());
        lt.put("detail", result.message());
        jdbc.update("update whatsapp_settings set last_test = ?::jsonb where tenant_id = ?", json(lt), tenant);
        return result;
    }

    @Transactional(readOnly = true)
    public List<OutboxRow> outbox() {
        return jdbc.query("""
                select id, alert_type, to_number, to_name, body, status, via, attempts, last_error, created_at, sent_at
                from whatsapp_outbox order by created_at desc limit 200
                """, (rs, i) -> new OutboxRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getInt(8), rs.getString(9),
                rs.getTimestamp(10).toInstant(), rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant()));
    }

    @Transactional
    public boolean retry(UUID id) {
        if (jdbc.queryForList("select id from whatsapp_outbox where id = ?", UUID.class, id).isEmpty()) {
            throw ApiException.notFound("Message WhatsApp");
        }
        return jdbc.update("update whatsapp_outbox set status = 'PENDING', attempts = 0, last_error = null where id = ? and status = 'FAILED'", id) > 0;
    }

    /** Statut léger pour les écrans (la caisse cache le bouton wa.me quand l'envoi est automatique). */
    @Transactional(readOnly = true)
    public Map<String, Object> status() {
        Map<String, Object> r = row();
        Effective e = effective(r);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("automatic", e.ready());
        m.put("source", e.source());
        m.put("alerts", alertFlags(r));
        m.put("recipients", recipients());
        return m;
    }

    /** Numéros distincts prévenus par les alertes : titulaires actifs (WhatsApp, sinon téléphone) et numéros ajoutés. */
    int recipients() {
        java.util.Set<String> nums = new java.util.LinkedHashSet<>();
        jdbc.queryForList("""
                select coalesce(nullif(trim(u.whatsapp), ''), nullif(trim(u.phone), '')) from users u
                join user_roles ur on ur.user_id = u.id join roles ro on ro.id = ur.role_id
                where ro.code = 'TITULAIRE' and u.status = 'ACTIVE'
                """, String.class).forEach(p -> {
            String n = normPhone(p);
            if (n != null) {
                nums.add(n);
            }
        });
        nums.addAll(extraNumbers());
        return nums.size();
    }

    // ------------------------------------------------------------------ file d'envoi

    /**
     * Message automatique d'un modèle IGS ({@link WaTemplates}) mis en file, dans la transaction de l'appelant.
     * Retourne false si rien n'est mis en file : numéro invalide, WhatsApp non configuré, envoi coupé par la pharmacie,
     * ou type qui n'est pas un envoi automatique (il se fait à la main depuis l'écran).
     */
    public boolean queue(String alertType, String toNumber, String toName, WaTemplates.Msg msg, String refType, String refId) {
        return queue(alertType, toNumber, toName, msg, refType, refId, null, null);
    }

    /** Comme ci-dessus, avec un PDF joint (voir {@link WhatsAppAttachments}), en en-tête du modèle. */
    public boolean queue(String alertType, String toNumber, String toName, WaTemplates.Msg msg, String refType, String refId,
                         String docKind, String docRef) {
        String to = normPhone(toNumber);
        if (to == null || msg == null || msg.def() == null) {
            return false;
        }
        Map<String, Object> r = row();
        Effective e = effective(r);
        if (!e.ready() || alertType == null || !ALERTS.containsKey(alertType) || !alertFlags(r).getOrDefault(alertType, true)) {
            return false;
        }
        String body = msg.def().renderMasked(msg.params());
        jdbc.update("""
                insert into whatsapp_outbox (id, tenant_id, alert_type, to_number, to_name, body, ref_type, ref_id, account,
                                             doc_kind, doc_ref, template, template_params)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), alertType, to,
                toName == null ? null : toName.substring(0, Math.min(160, toName.length())),
                body.length() > 3900 ? body.substring(0, 3897) + "..." : body, refType, refId, e.source(), docKind, docRef,
                msg.template(), SecretBox.seal(props.jwt().secret(), PARAMS_PURPOSE, json(msg.params())));
        return true;
    }

    /**
     * Ancien appel en texte libre : seul un type d'envoi automatique est accepté, et il part sans modèle (fenêtre de
     * 24 h). Les envois automatiques passent désormais par {@link #queue(String, String, String, WaTemplates.Msg, String, String)}.
     */
    public boolean queue(String alertType, String toNumber, String toName, String body, String refType, String refId) {
        String to = normPhone(toNumber);
        if (to == null || body == null || body.isBlank()) {
            return false;
        }
        Map<String, Object> r = row();
        Effective e = effective(r);
        if (!e.ready() || alertType == null || !ALERTS.containsKey(alertType) || !alertFlags(r).getOrDefault(alertType, true)) {
            return false;
        }
        jdbc.update("""
                insert into whatsapp_outbox (id, tenant_id, alert_type, to_number, to_name, body, ref_type, ref_id, account)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), alertType, to,
                toName == null ? null : toName.substring(0, Math.min(160, toName.length())),
                body.length() > 3900 ? body.substring(0, 3897) + "..." : body, refType, refId, e.source());
        return true;
    }

    /**
     * L'envoi automatique de ce type est-il possible (WhatsApp prêt, type automatique et non coupé par la pharmacie) ?
     * Sans type : WhatsApp Business est-il prêt ?
     */
    @Transactional(readOnly = true)
    public boolean active(String alertType) {
        Map<String, Object> r = row();
        if (!effective(r).ready()) {
            return false;
        }
        return alertType == null || (ALERTS.containsKey(alertType) && alertFlags(r).getOrDefault(alertType, true));
    }

    // ------------------------------------------------------------------ console : compte IGS

    public record PlatformMessage(UUID id, String tenantCode, String alertType, String to, String toName, String status,
                                  String via, String account, int attempts, String lastError, Instant createdAt, Instant sentAt) {
    }

    public record PlatformOverview(PlatformWhatsAppConfig.View settings, Map<String, Long> counts, long tenantsOwnAccount,
                                   long tenantsOnPlatform, long tenantsDisabled, List<PlatformMessage> messages,
                                   Map<String, String> alertLabels) {
    }

    /** Console : réglages du compte IGS, état de la file de toutes les pharmacies et 100 derniers messages. */
    public PlatformOverview platformOverview() {
        PlatformWhatsAppConfig.View v = platform.view();
        return TenantContext.asPlatform(() -> {
            Map<String, Long> counts = new LinkedHashMap<>();
            jdbc.query("select status, count(*) from whatsapp_outbox where created_at > now() - interval '30 days' group by status",
                    rs -> {
                        counts.put(rs.getString(1), rs.getLong(2));
                    });
            long own = 0;
            long onPlatform = 0;
            long disabled = 0;
            for (Map<String, Object> r : jdbc.queryForList("select * from whatsapp_settings")) {
                Effective e = effective(r);
                if (!e.ready()) {
                    disabled++;
                } else if ("pharmacy".equals(e.source())) {
                    own++;
                } else {
                    onPlatform++;
                }
            }
            List<PlatformMessage> msgs = jdbc.query("""
                    select o.id, t.code, o.alert_type, o.to_number, o.to_name, o.status, o.via, o.account, o.attempts,
                           o.last_error, o.created_at, o.sent_at
                    from whatsapp_outbox o left join tenants t on t.id = o.tenant_id order by o.created_at desc limit 100
                    """, (rs, i) -> new PlatformMessage(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                    mask(rs.getString(4)), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9),
                    rs.getString(10), rs.getTimestamp(11).toInstant(),
                    rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant()));
            return new PlatformOverview(v, counts, own, onPlatform, disabled, msgs, ALERTS);
        });
    }

    /** Console : essai du compte IGS (joignable, et message d'essai si un numéro est donné). */
    public TestResult testPlatform(String rawTo) {
        PlatformWhatsAppConfig.Conf c = platform.current();
        if (c == null) {
            return new TestResult(false, "Aucun compte IGS : saisissez l'identifiant du numéro et le jeton, ou réactivez le compte.", null, null, null, null);
        }
        Effective e = new Effective(c.token(), c.phoneId(), c.version(), c.templatesEnabled(), c.documentTemplate(), c.lang(), true,
                "platform", c.templateStatus());
        TestResult result;
        String[] name = {null};
        try {
            JsonNode info = graph(e, "?fields=display_phone_number,verified_name,quality_rating", "GET", null);
            String to = normPhone(rawTo);
            String messageId = null;
            name[0] = nameStatus(e);
            String msg = "Numéro WhatsApp Business d'IGS joignable : " + info.path("verified_name").asText("") + " "
                    + info.path("display_phone_number").asText("") + " (qualité " + info.path("quality_rating").asText("?") + ")"
                    + (name[0] == null ? "" : " · nom affiché : " + name[0]);
            if (to != null) {
                SendResult sr = testMessage(e, to, "✅ Test IGS Pharma : le compte WhatsApp Business général d'IGS est bien configuré.");
                if (!sr.ok()) {
                    throw new IllegalStateException(sr.error());
                }
                messageId = sr.messageId();
                msg += " · message d'essai envoyé au " + to + testSuffix(sr);
            }
            result = new TestResult(true, msg, info.path("display_phone_number").asText(null),
                    info.path("verified_name").asText(null), info.path("quality_rating").asText(null), messageId);
        } catch (Exception ex) {
            result = new TestResult(false, "Échec du test : " + explainSendError(ex.getMessage(), name[0]), null, null, null, null);
        }
        platform.recordTest(result.ok(), result.message());
        return result;
    }

    /**
     * Statut du nom affiché du numéro chez Meta (champs name_status et new_name_status), en clair ; null s'il est
     * illisible. Un numéro « 555 » fourni par Meta n'envoie rien tant que son nom affiché n'est pas approuvé (131037).
     */
    private String nameStatus(Effective e) {
        try {
            JsonNode n = graph(e, "?fields=name_status,new_name_status,new_display_name", "GET", null);
            String cur = nameStatusFr(n.path("name_status").asText(null));
            String pending = n.path("new_name_status").asText(null);
            if (pending != null && !pending.isBlank() && !"NONE".equals(pending)) {
                cur += ", changement « " + n.path("new_display_name").asText("") + " » " + nameStatusFr(pending);
            }
            return cur;
        } catch (Exception ex) {
            return null;
        }
    }

    static String nameStatusFr(String st) {
        if (st == null || st.isBlank()) {
            return "statut inconnu";
        }
        return switch (st) {
            case "APPROVED" -> "approuvé";
            case "AVAILABLE_WITHOUT_REVIEW" -> "utilisable sans examen";
            case "PENDING_REVIEW" -> "en cours d'examen chez Meta";
            case "DECLINED" -> "refusé par Meta";
            case "EXPIRED" -> "expiré (à soumettre de nouveau)";
            case "NONE" -> "pas encore soumis à Meta";
            default -> st;
        };
    }

    /** Erreur d'envoi de Meta traduite en marche à suivre quand on la connaît (131037 : nom affiché non approuvé). */
    static String explainSendError(String error, String nameStatus) {
        if (error == null || !error.contains("131037")) {
            return error;
        }
        return "Meta bloque l'envoi tant que le nom affiché de ce numéro n'est pas approuvé (erreur 131037"
                + (nameStatus == null ? "" : ", nom affiché : " + nameStatus) + "). Dans WhatsApp Manager › Numéros de "
                + "téléphone › ce numéro › Profil, soumettez le nom affiché (ou corrigez-le s'il a été refusé). Une fois le "
                + "nom approuvé, cliquez « Enregistrer le numéro sur l'API (code PIN) » ici dans les 14 jours, puis refaites "
                + "le test. La vérification de l'entreprise dans le Business Manager aide à faire accepter le nom.";
    }

    /**
     * Console : relit chez Meta le statut des modèles IGS du compte WhatsApp Business (WABA) d'IGS. Un modèle connu
     * comme refusé ou en attente part alors en message libre, au lieu d'un envoi refusé par Meta.
     */
    public PlatformWhatsAppConfig.View syncPlatformTemplates() {
        PlatformWhatsAppConfig.Conf c = platform.current();
        if (c == null) {
            throw new ApiException(ErrorCode.CONFLICT, "Aucun compte IGS : saisissez l'identifiant du numéro et le jeton.");
        }
        if (c.wabaId() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Saisissez l'identifiant du compte WhatsApp Business (WABA)");
        }
        Effective e = new Effective(c.token(), c.phoneId(), c.version(), c.templatesEnabled(), c.documentTemplate(), c.lang(), true,
                "platform", null);
        Map<String, Map<String, String>> status = new LinkedHashMap<>();
        try {
            String fields = "name,status,category,language,components";
            String next = "/" + c.wabaId() + "/message_templates?fields=" + fields + "&limit=200";
            for (int page = 0; next != null && page < 10; page++) {
                JsonNode out = graphObject(e, next, "GET", null);
                for (JsonNode t : out.path("data")) {
                    String lang = t.path("language").asText("");
                    if (lang.equalsIgnoreCase(c.lang()) || lang.toLowerCase(java.util.Locale.ROOT).startsWith(c.lang().toLowerCase(java.util.Locale.ROOT) + "_")) {
                        String name = t.path("name").asText();
                        String st = t.path("status").asText("");
                        // approuvé mais d'une autre structure que le catalogue : chaque envoi serait refusé (paramètres)
                        String issue = structureIssue(WaTemplates.get(name), t.path("components"));
                        Map<String, String> v = new LinkedHashMap<>();
                        v.put("status", issue != null && "APPROVED".equals(st) ? MISMATCH : st);
                        v.put("category", t.path("category").asText(""));
                        if (issue != null) {
                            v.put("issue", issue);
                        }
                        status.put(name, v);
                    }
                }
                String after = out.path("paging").path("cursors").path("after").asText(null);
                next = out.path("paging").path("next").isMissingNode() || after == null ? null
                        : "/" + c.wabaId() + "/message_templates?fields=" + fields + "&limit=200&after=" + after;
            }
        } catch (GraphException ge) {
            throw new ApiException(ErrorCode.CONFLICT, "Lecture des modèles refusée par Meta : " + ge.getMessage()
                    + (ge.code == null ? "" : " (code " + ge.code + ")") + ". Le jeton doit avoir whatsapp_business_management.");
        } catch (Exception ex) {
            throw new ApiException(ErrorCode.CONFLICT, "Lecture des modèles impossible : " + ex.getMessage());
        }
        platform.recordTemplates(status);
        audit.record("PLATFORM_WHATSAPP_TEMPLATES", "Platform", null, Map.of("templates", status.size()));
        return platform.view();
    }

    /**
     * Console : enregistre le numéro d'IGS sur l'API Cloud (après son ajout dans WhatsApp Manager), avec le code PIN
     * à 6 chiffres de la validation en deux étapes. Inutile pour un numéro ajouté en coexistence avec l'application
     * WhatsApp Business, que l'inscription intégrée de Meta enregistre.
     */
    public TestResult registerPlatformNumber(String pin) {
        PlatformWhatsAppConfig.Conf c = platform.current();
        if (c == null) {
            throw new ApiException(ErrorCode.CONFLICT, "Aucun compte IGS : saisissez l'identifiant du numéro et le jeton.");
        }
        if (pin == null || !pin.matches("\\d{6}")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Code PIN de 6 chiffres");
        }
        Effective e = new Effective(c.token(), c.phoneId(), c.version(), false, null, c.lang(), true, "platform", null);
        TestResult result;
        try {
            graph(e, "/register", "POST", json(Map.of("messaging_product", "whatsapp", "pin", pin)));
            result = new TestResult(true, "Numéro enregistré sur l'API WhatsApp Cloud.", null, null, null, null);
            audit.record("PLATFORM_WHATSAPP_REGISTERED", "Platform", null, Map.of("phoneId", c.phoneId()));
        } catch (GraphException ge) {
            result = new TestResult(false, "Enregistrement refusé par Meta : " + ge.getMessage() + (ge.code == null ? "" : " (code " + ge.code + ")"),
                    null, null, null, null);
        } catch (Exception ex) {
            result = new TestResult(false, "Enregistrement impossible : " + ex.getMessage(), null, null, null, null);
        }
        platform.recordTest(result.ok(), result.message());
        return result;
    }

    /** Console : relance d'un message en échec, quelle que soit la pharmacie. */
    public boolean retryAny(UUID id) {
        return TenantContext.asPlatform(() -> jdbc.update(
                "update whatsapp_outbox set status = 'PENDING', attempts = 0, last_error = null where id = ? and status = 'FAILED'", id) > 0);
    }

    /** 221771234567 -> 2217712•••67 (la console n'a pas besoin des numéros complets). */
    static String mask(String n) {
        return n == null || n.length() < 8 ? n : n.substring(0, n.length() - 5) + "•••" + n.substring(n.length() - 2);
    }

    /** Numéros supplémentaires prévenus (réglage de la pharmacie). */
    public List<String> extraNumbers() {
        Map<String, Object> r = row();
        String s = r == null ? null : (String) r.get("extra_numbers");
        if (s == null || s.isBlank()) {
            return List.of();
        }
        return List.of(s.split(","));
    }

    /** Toutes les 15 s : envoi des messages en attente de toutes les pharmacies. */
    @Scheduled(fixedDelayString = "PT15S", initialDelayString = "PT20S")
    public void sendPending() {
        TenantContext.run(TenantContext.system(null, null), () -> {
            List<Map<String, Object>> batch = jdbc.queryForList("""
                    select o.id, o.tenant_id, t.code as tenant_code, o.to_number, o.body, o.attempts, o.doc_kind, o.doc_ref,
                           o.template, o.template_params
                    from whatsapp_outbox o join tenants t on t.id = o.tenant_id
                    where o.status = 'PENDING' and o.attempts < ? order by o.created_at limit 30
                    """, MAX_ATTEMPTS);
            Map<UUID, Effective> conf = new LinkedHashMap<>();
            for (Map<String, Object> m : batch) {
                UUID tenant = (UUID) m.get("tenant_id");
                Effective e = conf.computeIfAbsent(tenant, t -> {
                    List<Map<String, Object>> rows = jdbc.queryForList("select * from whatsapp_settings where tenant_id = ?", t);
                    return effective(rows.isEmpty() ? null : rows.get(0));
                });
                UUID id = (UUID) m.get("id");
                if (!e.ready()) {
                    jdbc.update("update whatsapp_outbox set status = 'SKIPPED', last_error = ? where id = ?",
                            "WhatsApp Business désactivé ou non configuré", id);
                    continue;
                }
                WhatsAppAttachments.Attachment doc = attachment(tenant, (String) m.get("tenant_code"),
                        (String) m.get("doc_kind"), (String) m.get("doc_ref"));
                WaTemplates.Msg msg = message((String) m.get("template"), (String) m.get("template_params"));
                String to = (String) m.get("to_number");
                SendResult s;
                if (msg != null) {
                    s = deliverTemplate(e, to, msg, doc);
                } else {
                    s = doc == null ? deliver(e, to, (String) m.get("body")) : deliverDocument(e, to, (String) m.get("body"), doc);
                }
                if (s.ok()) {
                    // variables effacées une fois le message parti (mot de passe provisoire)
                    jdbc.update("update whatsapp_outbox set status = 'SENT', via = ?, message_id = ?, sent_at = now(), attempts = attempts + 1, "
                                    + "template_params = null where id = ?",
                            s.via(), s.messageId(), id);
                } else {
                    int attempts = ((Number) m.get("attempts")).intValue() + 1;
                    boolean definitive = attempts >= MAX_ATTEMPTS || s.status().equals("window");
                    jdbc.update("update whatsapp_outbox set attempts = ?, last_error = ?, status = ? where id = ?",
                            definitive ? MAX_ATTEMPTS : attempts, s.error() == null ? null : s.error().substring(0, Math.min(1000, s.error().length())),
                            definitive ? "FAILED" : "PENDING", id);
                    log.warn("Échec d'envoi WhatsApp {} : {}", id, s.error());
                }
            }
        });
    }

    static final String WINDOW_HINT = "Le destinataire n'a pas écrit au numéro WhatsApp depuis 24 h : Meta n'accepte alors qu'un "
            + "modèle approuvé. Créez les modèles IGS dans le compte Meta puis cochez « Modèles IGS approuvés » (console › WhatsApp "
            + "pour le compte IGS, Paramètres › WhatsApp pour celui de la pharmacie), ou demandez au destinataire d'écrire « OK » au numéro.";

    /** Message libre : accepté seulement dans les 24 h qui suivent un message du destinataire au numéro. */
    SendResult deliver(Effective e, String to, String body) {
        try {
            JsonNode out;
            try {
                out = graph(e, "/messages", "POST", textBody(to, body));
            } catch (GraphException ge) {
                if (OUTSIDE_WINDOW.contains(ge.code)) {
                    return new SendResult(false, "window", null, "text", WINDOW_HINT);
                }
                throw ge;
            }
            String id = out.path("messages").path(0).path("id").asText(null);
            return new SendResult(true, "sent", id, "text", null);
        } catch (GraphException ge) {
            return new SendResult(false, "error", null, null, ge.getMessage() + (ge.code == null ? "" : " (code " + ge.code + ")"));
        } catch (Exception ex) {
            return new SendResult(false, "error", null, null, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    /**
     * Message d'un modèle IGS : le modèle approuvé s'il est réglé pour ce compte (accepté à toute heure), avec le PDF
     * en en-tête pour un modèle à document ; sinon le même texte en message libre (fenêtre de 24 h).
     */
    SendResult deliverTemplate(Effective e, String to, WaTemplates.Msg msg, WhatsAppAttachments.Attachment doc) {
        WaTemplates.Def d = msg.def();
        String text = d.render(msg.params());
        boolean needsDoc = d.header() == WaTemplates.Header.DOCUMENT;
        if (!e.useTemplate(d.name()) || (needsDoc && doc == null)) {
            SendResult r = doc == null ? deliver(e, to, text) : deliverDocument(e, to, text, doc);
            if (!r.ok() && "window".equals(r.status()) && e.templates()) {
                String st = e.templateStatus() == null ? null : e.templateStatus().get(d.name());
                String why = needsDoc && doc == null ? " sans son PDF" : st == null ? " absent du compte Meta qui envoie"
                        : " pas encore approuvé par Meta (statut " + st + ")";
                return new SendResult(false, "window", null, r.via(), "Modèle " + d.name() + why + " : " + WINDOW_HINT);
            }
            return r;
        }
        try {
            String mediaId = null;
            String name = null;
            if (needsDoc) {
                name = (doc.fileName() == null || doc.fileName().isBlank() ? "document.pdf" : doc.fileName()).replaceAll("[^\\w.\\- ]", "_");
                mediaId = uploadPdf(e, doc.pdf(), name);
            }
            JsonNode out = graph(e, "/messages", "POST", templateMessageBody(e, to, msg, mediaId, name));
            String id = out.path("messages").path(0).path("id").asText(null);
            return new SendResult(true, "sent", id, needsDoc ? "doc-template" : "template", null);
        } catch (GraphException ge) {
            String hint = ge.code != null && ge.code == 132001 ? " : le modèle " + d.name() + " n'existe pas (ou pas en français) "
                    + "dans le compte Meta qui envoie" : "";
            return new SendResult(false, "error", null, null, ge.getMessage() + (ge.code == null ? "" : " (code " + ge.code + ")") + hint);
        } catch (Exception ex) {
            return new SendResult(false, "error", null, null, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    /** Corps de l'appel Graph d'un modèle IGS : en-tête document éventuel, puis les variables du corps dans l'ordre. */
    private String templateMessageBody(Effective e, String to, WaTemplates.Msg msg, String mediaId, String fileName) {
        List<Map<String, Object>> components = new ArrayList<>();
        if (mediaId != null) {
            components.add(Map.of("type", "header", "parameters", List.of(Map.of("type", "document",
                    "document", Map.of("id", mediaId, "filename", fileName)))));
        }
        List<Map<String, Object>> params = new ArrayList<>();
        for (String p : msg.params()) {
            params.add(Map.of("type", "text", "text", WaTemplates.param(p, 1000)));
        }
        components.add(Map.of("type", "body", "parameters", params));
        if (msg.def().category() == WaTemplates.Category.AUTHENTICATION) {
            // bouton « Copier le code » d'un modèle Authentification : il reprend le code
            components.add(Map.of("type", "button", "sub_type", "url", "index", "0",
                    "parameters", List.of(Map.of("type", "text", "text", msg.params().get(0)))));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messaging_product", "whatsapp");
        m.put("to", to);
        m.put("type", "template");
        m.put("template", Map.of("name", msg.template(), "language", Map.of("code", e.lang()), "components", components));
        return json(m);
    }

    /** Modèle et variables d'un message en file (null : message libre, ou variables déjà effacées). */
    @SuppressWarnings("unchecked")
    private WaTemplates.Msg message(String template, String sealedParams) {
        if (template == null || WaTemplates.get(template) == null || sealedParams == null) {
            return null;
        }
        try {
            String raw = SecretBox.open(props.jwt().secret(), PARAMS_PURPOSE, sealedParams);
            List<String> params = raw == null ? null : mapper.readValue(raw, List.class);
            return params == null ? null : new WaTemplates.Msg(template, List.copyOf(params));
        } catch (Exception ex) {
            log.warn("Variables du message WhatsApp illisibles ({}) : {}", template, ex.getMessage());
            return null;
        }
    }

    /** PDF du message, produit dans le contexte de sa pharmacie ; null s'il n'y en a pas ou s'il est introuvable. */
    private WhatsAppAttachments.Attachment attachment(UUID tenant, String tenantCode, String kind, String ref) {
        WhatsAppAttachments provider = kind == null ? null : attachments.getIfAvailable();
        if (provider == null) {
            return null;
        }
        try {
            return TenantContext.call(TenantContext.system(tenant, tenantCode), () -> provider.render(kind, ref));
        } catch (Exception ex) {
            // le message part quand même, en texte : mieux vaut l'alerte sans pièce jointe que pas d'alerte du tout
            log.warn("PDF {} {} non produit pour WhatsApp : {}", kind, ref, ex.getMessage());
            return null;
        }
    }

    /**
     * Envoi d'un message avec PDF joint, le texte en légende. Modèle de document approuvé s'il est réglé (accepté à
     * toute heure), sinon document libre (fenêtre de 24 h) ; hors fenêtre et sans modèle de document, l'alerte part
     * comme un message ordinaire (modèle d'alerte), sans pièce jointe.
     */
    SendResult deliverDocument(Effective e, String to, String caption, WhatsAppAttachments.Attachment doc) {
        String name = (doc.fileName() == null || doc.fileName().isBlank() ? "document.pdf" : doc.fileName()).replaceAll("[^\\w.\\- ]", "_");
        String cap = caption == null ? "" : caption.substring(0, Math.min(1000, caption.length()));
        try {
            String mediaId = uploadPdf(e, doc.pdf(), name);
            JsonNode out;
            String via;
            if (e.documentTemplate() != null) {
                out = graph(e, "/messages", "POST", documentTemplateBody(e, to, mediaId, name, cap));
                via = "doc-template";
            } else {
                try {
                    out = graph(e, "/messages", "POST", documentBody(to, mediaId, name, cap));
                    via = "document";
                } catch (GraphException ge) {
                    if (OUTSIDE_WINDOW.contains(ge.code)) {
                        return deliver(e, to, cap);
                    }
                    throw ge;
                }
            }
            String id = out.path("messages").path(0).path("id").asText(null);
            return new SendResult(true, "sent", id, via, null);
        } catch (GraphException ge) {
            return new SendResult(false, "error", null, null, ge.getMessage() + (ge.code == null ? "" : " (code " + ge.code + ")"));
        } catch (Exception ex) {
            return new SendResult(false, "error", null, null, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    private String documentBody(String to, String mediaId, String name, String caption) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messaging_product", "whatsapp");
        m.put("recipient_type", "individual");
        m.put("to", to);
        m.put("type", "document");
        m.put("document", Map.of("id", mediaId, "filename", name, "caption", caption));
        return json(m);
    }

    /** Modèle approuvé à en-tête DOCUMENT et corps « {{1}} » (la légende). */
    private String documentTemplateBody(Effective e, String to, String mediaId, String name, String caption) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messaging_product", "whatsapp");
        m.put("to", to);
        m.put("type", "template");
        m.put("template", Map.of("name", e.documentTemplate(), "language", Map.of("code", e.lang()),
                "components", List.of(
                        Map.of("type", "header", "parameters", List.of(Map.of("type", "document",
                                "document", Map.of("id", mediaId, "filename", name)))),
                        Map.of("type", "body", "parameters", List.of(Map.of("type", "text",
                                "text", templateParam(caption.isBlank() ? name : caption)))))));
        return json(m);
    }

    private String textBody(String to, String body) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messaging_product", "whatsapp");
        m.put("recipient_type", "individual");
        m.put("to", to);
        m.put("type", "text");
        m.put("text", Map.of("preview_url", false, "body", body));
        return json(m);
    }

    /** Paramètre de modèle : ni retour à la ligne, ni tabulation, ni plus de 4 espaces de suite (règle Meta). */
    static String templateParam(String body) {
        String s = body.replace("\r", "").replaceAll("\\n+", " · ").replace("\t", " ").replaceAll(" {4,}", "   ").trim();
        return s.length() > 1000 ? s.substring(0, 997) + "..." : s;
    }

    /**
     * Message d'essai : d'abord le modèle « hello_world » (anglais) que Meta crée dans chaque compte WhatsApp Business,
     * reçu à toute heure. Un message libre n'arrive que si le destinataire a écrit au numéro dans les 24 h : Meta
     * l'accepte quand même, puis l'abandonne sans le dire à l'appel (erreur 131047, signalée au seul webhook). Le texte
     * libre ne sert donc qu'en secours, quand le modèle est absent ou refusé, et le résultat le dit.
     */
    private SendResult testMessage(Effective e, String to, String text) {
        String refused;
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("messaging_product", "whatsapp");
            m.put("to", to);
            m.put("type", "template");
            m.put("template", Map.of("name", "hello_world", "language", Map.of("code", "en_US")));
            JsonNode out = graph(e, "/messages", "POST", json(m));
            return new SendResult(true, "sent", out.path("messages").path(0).path("id").asText(null), "template", null);
        } catch (GraphException ge) {
            refused = ge.getMessage() + (ge.code == null ? "" : " (code " + ge.code + ")");
        } catch (Exception ex) {
            refused = ex.getMessage();
        }
        SendResult s = deliver(e, to, text);
        return s.ok() ? new SendResult(true, s.status(), s.messageId(), "text", refused) : s;
    }

    /** Suite du message de test selon la façon dont l'essai est parti (modèle hello_world, ou message libre). */
    private static String testSuffix(SendResult s) {
        if ("template".equals(s.via())) {
            return " (modèle hello_world de Meta, en anglais : il arrive à toute heure)";
        }
        return " en message libre, car le modèle hello_world a été refusé" + (s.error() == null ? "" : " : " + s.error())
                + ". Un message libre n'arrive que si ce numéro a écrit au numéro WhatsApp d'IGS dans les dernières 24 h";
    }

    /** Envoi d'un PDF (facture, proforma, ticket) à un client, fichier joint. */
    @Transactional
    public SendResult sendDocument(String rawTo, byte[] pdf, String fileName, String caption, String ref) {
        Effective e = effective(row());
        if (!e.ready()) {
            throw new ApiException(ErrorCode.CONFLICT, "WhatsApp Business n'est pas configuré pour la pharmacie");
        }
        String to = normPhone(rawTo);
        if (to == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Numéro WhatsApp invalide");
        }
        String name = (fileName == null || fileName.isBlank() ? "document.pdf" : fileName).replaceAll("[^\\w.\\- ]", "_");
        try {
            String mediaId = uploadPdf(e, pdf, name);
            String cap = caption == null ? "" : caption.substring(0, Math.min(1000, caption.length()));
            JsonNode out;
            String via = "document";
            try {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("messaging_product", "whatsapp");
                m.put("recipient_type", "individual");
                m.put("to", to);
                m.put("type", "document");
                m.put("document", Map.of("id", mediaId, "filename", name, "caption", cap));
                out = graph(e, "/messages", "POST", json(m));
            } catch (GraphException ge) {
                if (!OUTSIDE_WINDOW.contains(ge.code) || e.documentTemplate() == null) {
                    if (OUTSIDE_WINDOW.contains(ge.code)) {
                        throw new ApiException(ErrorCode.CONFLICT, "Le client n'a pas écrit à la pharmacie depuis 24 h : "
                                + "réglez un modèle de document approuvé par Meta (Paramètres › WhatsApp Business)");
                    }
                    throw ge;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("messaging_product", "whatsapp");
                m.put("to", to);
                m.put("type", "template");
                m.put("template", Map.of("name", e.documentTemplate(), "language", Map.of("code", e.lang()),
                        "components", List.of(
                                Map.of("type", "header", "parameters", List.of(Map.of("type", "document",
                                        "document", Map.of("id", mediaId, "filename", name)))),
                                Map.of("type", "body", "parameters", List.of(Map.of("type", "text",
                                        "text", templateParam(cap.isBlank() ? name : cap)))))));
                out = graph(e, "/messages", "POST", json(m));
                via = "template";
            }
            String id = out.path("messages").path(0).path("id").asText(null);
            jdbc.update("""
                    insert into whatsapp_outbox (id, tenant_id, alert_type, to_number, body, status, via, attempts, message_id,
                                                 ref_type, ref_id, sent_at)
                    values (?, ?, 'DOCUMENT', ?, ?, 'SENT', ?, 1, ?, 'Document', ?, now())
                    """, UUID.randomUUID(), TenantContext.requireTenantId(), to, "📄 " + name + (cap.isBlank() ? "" : " · " + cap),
                    via, id, ref);
            audit.record("WHATSAPP_DOCUMENT_SENT", "Document", null, Map.of("to", to, "file", name, "via", via));
            return new SendResult(true, "sent", id, via, null);
        } catch (ApiException ae) {
            throw ae;
        } catch (Exception ex) {
            throw new ApiException(ErrorCode.CONFLICT, "Envoi WhatsApp impossible : " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ API Graph

    static final class GraphException extends RuntimeException {
        final Integer code;

        GraphException(String message, Integer code) {
            super(message);
            this.code = code;
        }
    }

    private JsonNode graph(Effective e, String path, String method, String jsonBody) throws Exception {
        return graphObject(e, "/" + e.phoneId() + path, method, jsonBody);
    }

    /** Appel Graph sur un objet quelconque (numéro, compte WhatsApp Business…). */
    JsonNode graphObject(Effective e, String objectPath, String method, String jsonBody) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(props.whatsapp().graphBase() + "/" + e.version() + objectPath))
                .timeout(Duration.ofSeconds(25))
                .header("Authorization", "Bearer " + e.token());
        if ("POST".equals(method)) {
            b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        } else {
            b.GET();
        }
        return parse(http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)));
    }

    JsonNode parse(HttpResponse<String> res) throws Exception {
        JsonNode j = res.body() == null || res.body().isBlank() ? mapper.createObjectNode() : mapper.readTree(res.body());
        if (res.statusCode() >= 300) {
            JsonNode err = j.path("error");
            String msg = err.path("error_user_msg").asText(err.path("message").asText("Graph HTTP " + res.statusCode()));
            Integer code = err.has("code") ? err.path("code").asInt() : null;
            throw new GraphException(msg, code);
        }
        return j;
    }

    private String uploadPdf(Effective e, byte[] pdf, String name) throws Exception {
        String boundary = "----igs" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String crlf = "\r\n";
        out.write(("--" + boundary + crlf + "Content-Disposition: form-data; name=\"messaging_product\"" + crlf + crlf + "whatsapp" + crlf).getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + crlf + "Content-Disposition: form-data; name=\"type\"" + crlf + crlf + "application/pdf" + crlf).getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + crlf + "Content-Disposition: form-data; name=\"file\"; filename=\"" + name + "\"" + crlf
                + "Content-Type: application/pdf" + crlf + crlf).getBytes(StandardCharsets.UTF_8));
        out.write(pdf);
        out.write((crlf + "--" + boundary + "--" + crlf).getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder(URI.create(props.whatsapp().graphBase() + "/" + e.version() + "/" + e.phoneId() + "/media"))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + e.token())
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build();
        return parse(http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))).path("id").asText();
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJson(String s) {
        try {
            return mapper.readValue(s, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }
}
