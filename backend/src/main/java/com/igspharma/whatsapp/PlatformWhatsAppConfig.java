package com.igspharma.whatsapp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.SecretBox;
import com.igspharma.config.AppProperties;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compte WhatsApp Business général d'IGS Pharma (console). Ordre de priorité des envois d'une pharmacie :
 * <ol>
 *   <li>son propre compte Meta (Administration › WhatsApp), s'il est complet ;</li>
 *   <li>le compte IGS réglé dans la console (table {@code platform_whatsapp}) ;</li>
 *   <li>à défaut de réglage console, le compte des variables d'environnement {@code WHATSAPP_*}.</li>
 * </ol>
 * Le compte IGS coupé dans la console n'est plus proposé (même s'il reste des variables d'environnement).
 */
@Component
@RequiredArgsConstructor
public class PlatformWhatsAppConfig {

    static final String PURPOSE = "whatsapp-platform-token";
    /** Chiffrement de la clé secrète de l'application Meta (échange du code de l'inscription intégrée). */
    static final String SECRET_PURPOSE = "whatsapp-platform-app-secret";

    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final AuditService audit;

    /**
     * Paramètres d'envoi du compte IGS (null : aucun compte IGS disponible).
     *
     * @param templatesEnabled les modèles IGS sont approuvés dans ce compte
     * @param templateStatus   statut de chaque modèle relu chez Meta (APPROVED, PENDING, REJECTED…), ou null
     */
    public record Conf(String token, String phoneId, String version, boolean templatesEnabled, String documentTemplate,
                       String lang, String source, String wabaId, Map<String, String> templateStatus) {
    }

    /** Réglages affichés dans la console (sans le jeton). */
    public record View(boolean enabled, boolean configured, String source, String phoneNumberId, String apiVersion,
                       boolean tokenSet, String tokenHint, boolean templatesEnabled, String documentTemplate,
                       String templateLang, boolean envAvailable, Map<String, Object> lastTest, Instant updatedAt,
                       String updatedBy, String wabaId, Instant templateCheckedAt,
                       List<WhatsAppService.TemplateView> templates, String appId, String signupConfigId,
                       boolean appSecretSet, String businessId, boolean coexistence, Instant onboardedAt,
                       String onboardedBy, Map<String, Object> onboarding) {
    }

    /**
     * @param appId          identifiant de l'application Meta d'IGS (inscription intégrée)
     * @param signupConfigId configuration « WhatsApp Embedded Signup » de Facebook Login for Business
     * @param appSecret      clé secrète de l'application (chiffrée, jamais réaffichée ; vide = inchangée)
     */
    public record SaveRequest(Boolean enabled, @Size(max = 30) String phoneNumberId, @Size(max = 10) String apiVersion,
                              @Size(max = 2000) String token, Boolean clearToken, Boolean templatesEnabled,
                              @Size(max = 120) String documentTemplate, @Size(max = 10) String templateLang,
                              @Size(max = 30) String wabaId, @Size(max = 30) String appId,
                              @Size(max = 30) String signupConfigId, @Size(max = 200) String appSecret,
                              Boolean clearAppSecret) {

        public SaveRequest(Boolean enabled, String phoneNumberId, String apiVersion, String token, Boolean clearToken,
                           Boolean templatesEnabled, String documentTemplate, String templateLang, String wabaId) {
            this(enabled, phoneNumberId, apiVersion, token, clearToken, templatesEnabled, documentTemplate, templateLang,
                    wabaId, null, null, null, null);
        }
    }

    /** Application Meta d'IGS, pour l'inscription intégrée (null pour un champ non renseigné). */
    public record App(String appId, String configId, String secret, String version) {
    }

    private Map<String, Object> row() {
        List<Map<String, Object>> rows = jdbc.queryForList("select * from platform_whatsapp where id = 1");
        return rows.isEmpty() ? null : rows.get(0);
    }

    private boolean envAvailable() {
        AppProperties.WhatsApp w = props.whatsapp();
        return w.token() != null && !w.token().isBlank() && w.phoneId() != null && !w.phoneId().isBlank();
    }

    private Conf env() {
        AppProperties.WhatsApp w = props.whatsapp();
        return new Conf(w.token(), w.phoneId(), w.apiVersion() == null ? WhatsAppService.DEFAULT_VERSION : w.apiVersion(),
                w.templates(), blank(w.template()), w.templateLang() == null ? "fr" : w.templateLang(), "env", blank(w.wabaId()),
                statusOf(row(), "status"));
    }

    /** Compte IGS en vigueur, ou null. */
    public Conf current() {
        Map<String, Object> r = row();
        if (r != null) {
            if (!Boolean.TRUE.equals(r.get("enabled"))) {
                return null;
            }
            String token = SecretBox.open(props.jwt().secret(), PURPOSE, (String) r.get("access_token_enc"));
            String phone = (String) r.get("phone_number_id");
            if (token != null && !token.isBlank() && phone != null && !phone.isBlank()) {
                return new Conf(token, phone, r.get("api_version") == null ? WhatsAppService.DEFAULT_VERSION : (String) r.get("api_version"),
                        Boolean.TRUE.equals(r.get("templates_enabled")), blank((String) r.get("document_template")),
                        r.get("template_lang") == null ? "fr" : (String) r.get("template_lang"), "console",
                        blank((String) r.get("waba_id")), statusOf(r, "status"));
            }
        }
        return envAvailable() ? env() : null;
    }

    @Transactional(readOnly = true)
    public View view() {
        Map<String, Object> r = row();
        Conf c = current();
        String token = r == null ? null : SecretBox.open(props.jwt().secret(), PURPOSE, (String) r.get("access_token_enc"));
        Map<String, Object> lastTest = null;
        if (r != null && r.get("last_test") != null) {
            try {
                lastTest = mapper.readValue(r.get("last_test").toString(), Map.class);
            } catch (Exception e) {
                lastTest = null;
            }
        }
        return new View(r == null || Boolean.TRUE.equals(r.get("enabled")), c != null, c == null ? "" : c.source(),
                r == null ? null : (String) r.get("phone_number_id"), r == null ? WhatsAppService.DEFAULT_VERSION : (String) r.get("api_version"),
                token != null && !token.isBlank(), token == null || token.length() < 4 ? "" : "…" + token.substring(token.length() - 4),
                r == null ? props.whatsapp().templates() : Boolean.TRUE.equals(r.get("templates_enabled")),
                r == null ? null : (String) r.get("document_template"),
                r == null ? "fr" : (String) r.get("template_lang"), envAvailable(), lastTest,
                r == null || r.get("updated_at") == null ? null : ((Timestamp) r.get("updated_at")).toInstant(),
                r == null ? null : (String) r.get("updated_by"), r == null ? blank(props.whatsapp().wabaId()) : (String) r.get("waba_id"),
                r == null || r.get("template_checked_at") == null ? null : ((Timestamp) r.get("template_checked_at")).toInstant(),
                WhatsAppService.templateViews(statusOf(r, "status"), statusOf(r, "category"), statusOf(r, "issue")),
                r == null ? null : (String) r.get("app_id"), r == null ? null : (String) r.get("signup_config_id"),
                r != null && r.get("app_secret_enc") != null, r == null ? null : (String) r.get("business_id"),
                r != null && Boolean.TRUE.equals(r.get("coexistence")),
                r == null || r.get("onboarded_at") == null ? null : ((Timestamp) r.get("onboarded_at")).toInstant(),
                r == null ? null : (String) r.get("onboarded_by"), json(r, "onboarding"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(Map<String, Object> r, String column) {
        if (r == null || r.get(column) == null) {
            return null;
        }
        try {
            return mapper.readValue(r.get(column).toString(), Map.class);
        } catch (Exception e) {
            return null;
        }
    }

    /** Application Meta réglée dans la console, clé secrète déchiffrée. */
    @Transactional(readOnly = true)
    public App app() {
        Map<String, Object> r = row();
        if (r == null) {
            return new App(null, null, null, WhatsAppService.DEFAULT_VERSION);
        }
        return new App(blank((String) r.get("app_id")), blank((String) r.get("signup_config_id")),
                blank(SecretBox.open(props.jwt().secret(), SECRET_PURPOSE, (String) r.get("app_secret_enc"))),
                r.get("api_version") == null ? WhatsAppService.DEFAULT_VERSION : (String) r.get("api_version"));
    }

    /**
     * Numéro branché par l'inscription intégrée : il devient le numéro d'envoi d'IGS, avec le jeton obtenu pour son
     * compte WhatsApp Business. Les modèles IGS n'existent pas encore dans ce compte : ils sont décochés et leurs
     * statuts effacés, les messages partent en message libre jusqu'à leur création et leur approbation.
     */
    @Transactional
    public void connect(String wabaId, String phoneId, String businessId, String token, boolean coexistence,
                        Map<String, Object> onboarding, String by) {
        jdbc.update("insert into platform_whatsapp (id) values (1) on conflict (id) do nothing");
        try {
            jdbc.update("""
                            update platform_whatsapp set enabled = true, waba_id = ?, phone_number_id = ?, business_id = ?,
                                   access_token_enc = ?, coexistence = ?, templates_enabled = false, template_status = null,
                                   template_checked_at = null, onboarded_at = now(), onboarded_by = ?, onboarding = ?::jsonb,
                                   updated_at = now(), updated_by = ?
                            where id = 1""",
                    wabaId, phoneId, businessId, SecretBox.seal(props.jwt().secret(), PURPOSE, token), coexistence, by,
                    mapper.writeValueAsString(onboarding), by);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Modèles IGS soumis à Meta dans le compte qui envoie : ils servent dès que Meta les approuve. */
    @Transactional
    public void templatesSubmitted() {
        jdbc.update("update platform_whatsapp set templates_enabled = true where id = 1");
    }

    /**
     * Statut des modèles relu chez Meta : nom -> champ demandé (status ou category), ou null s'il n'a jamais été relu.
     * Sans relecture, un modèle est envoyé dès que « modèles approuvés » est coché.
     */
    @SuppressWarnings("unchecked")
    private Map<String, String> statusOf(Map<String, Object> r, String field) {
        if (r == null || r.get("template_status") == null) {
            return null;
        }
        try {
            Map<String, Map<String, String>> all = mapper.readValue(r.get("template_status").toString(), Map.class);
            Map<String, String> out = new LinkedHashMap<>();
            all.forEach((name, v) -> out.put(name, v.get(field)));
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** Enregistre le statut des modèles relu chez Meta (nom -> {status, category, issue éventuel}). */
    @Transactional
    public void recordTemplates(Map<String, Map<String, String>> status) {
        jdbc.update("insert into platform_whatsapp (id) values (1) on conflict (id) do nothing");
        try {
            jdbc.update("update platform_whatsapp set template_status = ?::jsonb, template_checked_at = now() where id = 1",
                    mapper.writeValueAsString(status));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public View save(SaveRequest req, String by) {
        jdbc.update("insert into platform_whatsapp (id) values (1) on conflict (id) do nothing");
        if (req.enabled() != null) {
            jdbc.update("update platform_whatsapp set enabled = ? where id = 1", req.enabled());
        }
        if (req.phoneNumberId() != null) {
            String p = req.phoneNumberId().trim();
            if (!p.isEmpty() && !p.matches("\\d{6,20}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Identifiant du numéro WhatsApp : chiffres uniquement (Meta › WhatsApp › Configuration de l'API)");
            }
            jdbc.update("update platform_whatsapp set phone_number_id = ? where id = 1", p.isEmpty() ? null : p);
        }
        if (req.apiVersion() != null && !req.apiVersion().isBlank()) {
            if (!req.apiVersion().trim().matches("v\\d{1,2}\\.\\d")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Version de l'API au format v25.0");
            }
            jdbc.update("update platform_whatsapp set api_version = ? where id = 1", req.apiVersion().trim());
        }
        if (Boolean.TRUE.equals(req.clearToken())) {
            jdbc.update("update platform_whatsapp set access_token_enc = null where id = 1");
        } else if (req.token() != null && !req.token().isBlank()) {
            if (req.token().trim().length() < 20) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Jeton trop court : copiez le jeton d'accès permanent complet");
            }
            jdbc.update("update platform_whatsapp set access_token_enc = ? where id = 1",
                    SecretBox.seal(props.jwt().secret(), PURPOSE, req.token().trim()));
        }
        if (req.templatesEnabled() != null) {
            jdbc.update("update platform_whatsapp set templates_enabled = ? where id = 1", req.templatesEnabled());
        }
        if (req.wabaId() != null) {
            String w = req.wabaId().trim();
            if (!w.isEmpty() && !w.matches("\\d{6,20}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Identifiant du compte WhatsApp Business : chiffres uniquement (Meta › WhatsApp › Configuration de l'API)");
            }
            jdbc.update("update platform_whatsapp set waba_id = ?, template_status = null, template_checked_at = null where id = 1",
                    w.isEmpty() ? null : w);
        }
        if (req.documentTemplate() != null) {
            jdbc.update("update platform_whatsapp set document_template = ? where id = 1", blank(req.documentTemplate()));
        }
        if (req.appId() != null) {
            String a = req.appId().trim();
            if (!a.isEmpty() && !a.matches("\\d{6,20}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Identifiant de l'application Meta : chiffres uniquement (developers.facebook.com › Mes apps)");
            }
            jdbc.update("update platform_whatsapp set app_id = ? where id = 1", a.isEmpty() ? null : a);
        }
        if (req.signupConfigId() != null) {
            String a = req.signupConfigId().trim();
            if (!a.isEmpty() && !a.matches("\\d{6,20}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Identifiant de configuration : chiffres uniquement (Facebook Login for Business › Configurations)");
            }
            jdbc.update("update platform_whatsapp set signup_config_id = ? where id = 1", a.isEmpty() ? null : a);
        }
        if (Boolean.TRUE.equals(req.clearAppSecret())) {
            jdbc.update("update platform_whatsapp set app_secret_enc = null where id = 1");
        } else if (req.appSecret() != null && !req.appSecret().isBlank()) {
            if (!req.appSecret().trim().matches("[0-9a-fA-F]{32}")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Clé secrète de l'application : 32 caractères (Paramètres de l'app › Général › Clé secrète)");
            }
            jdbc.update("update platform_whatsapp set app_secret_enc = ? where id = 1",
                    SecretBox.seal(props.jwt().secret(), SECRET_PURPOSE, req.appSecret().trim()));
        }
        if (req.templateLang() != null && !req.templateLang().isBlank()) {
            if (!req.templateLang().trim().matches("[a-z]{2}(_[A-Z]{2})?")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Langue des modèles au format fr ou fr_FR");
            }
            jdbc.update("update platform_whatsapp set template_lang = ? where id = 1", req.templateLang().trim());
        }
        jdbc.update("update platform_whatsapp set updated_at = now(), updated_by = ? where id = 1", by);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("enabled", req.enabled());
        details.put("token", req.token() != null && !req.token().isBlank() ? "remplacé" : Boolean.TRUE.equals(req.clearToken()) ? "retiré" : "inchangé");
        details.put("appSecret", req.appSecret() != null && !req.appSecret().isBlank() ? "remplacée"
                : Boolean.TRUE.equals(req.clearAppSecret()) ? "retirée" : "inchangée");
        audit.record("PLATFORM_WHATSAPP_SETTINGS", "Platform", null, details);
        return view();
    }

    @Transactional
    public void recordTest(boolean ok, String detail) {
        jdbc.update("insert into platform_whatsapp (id) values (1) on conflict (id) do nothing");
        Map<String, Object> lt = new LinkedHashMap<>();
        lt.put("at", Instant.now().toString());
        lt.put("ok", ok);
        lt.put("detail", detail);
        try {
            jdbc.update("update platform_whatsapp set last_test = ?::jsonb where id = 1", mapper.writeValueAsString(lt));
        } catch (Exception e) {
            // journal de l'essai facultatif
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Compte d'envoi actuellement en vigueur pour l'écran de la pharmacie (console ou variables d'environnement). */
    String describe(Conf c) {
        return c == null ? "" : c.source().equals("console") ? "Compte IGS Pharma (console)" : "Compte IGS Pharma (serveur)";
    }

    /** Exécution transverse (lecture de la file de toutes les pharmacies). */
    <T> T platform(java.util.function.Supplier<T> action) {
        return TenantContext.asPlatform(action);
    }
}
