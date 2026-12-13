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

    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final AuditService audit;

    /** Paramètres d'envoi du compte IGS (null : aucun compte IGS disponible). */
    public record Conf(String token, String phoneId, String version, String alertTemplate, String documentTemplate,
                       String lang, String source) {
    }

    /** Réglages affichés dans la console (sans le jeton). */
    public record View(boolean enabled, boolean configured, String source, String phoneNumberId, String apiVersion,
                       boolean tokenSet, String tokenHint, String alertTemplate, String documentTemplate,
                       String templateLang, boolean envAvailable, Map<String, Object> lastTest, Instant updatedAt,
                       String updatedBy) {
    }

    public record SaveRequest(Boolean enabled, @Size(max = 30) String phoneNumberId, @Size(max = 10) String apiVersion,
                              @Size(max = 2000) String token, Boolean clearToken, @Size(max = 120) String alertTemplate,
                              @Size(max = 120) String documentTemplate, @Size(max = 10) String templateLang) {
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
        return new Conf(w.token(), w.phoneId(), w.apiVersion() == null ? "v21.0" : w.apiVersion(), blank(w.alertTemplate()),
                blank(w.template()), w.templateLang() == null ? "fr" : w.templateLang(), "env");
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
                return new Conf(token, phone, r.get("api_version") == null ? "v21.0" : (String) r.get("api_version"),
                        blank((String) r.get("alert_template")), blank((String) r.get("document_template")),
                        r.get("template_lang") == null ? "fr" : (String) r.get("template_lang"), "console");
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
                r == null ? null : (String) r.get("phone_number_id"), r == null ? "v21.0" : (String) r.get("api_version"),
                token != null && !token.isBlank(), token == null || token.length() < 4 ? "" : "…" + token.substring(token.length() - 4),
                r == null ? null : (String) r.get("alert_template"), r == null ? null : (String) r.get("document_template"),
                r == null ? "fr" : (String) r.get("template_lang"), envAvailable(), lastTest,
                r == null || r.get("updated_at") == null ? null : ((Timestamp) r.get("updated_at")).toInstant(),
                r == null ? null : (String) r.get("updated_by"));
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
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Version de l'API au format v21.0");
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
        if (req.alertTemplate() != null) {
            jdbc.update("update platform_whatsapp set alert_template = ? where id = 1", blank(req.alertTemplate()));
        }
        if (req.documentTemplate() != null) {
            jdbc.update("update platform_whatsapp set document_template = ? where id = 1", blank(req.documentTemplate()));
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
