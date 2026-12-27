package com.igspharma.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.config.AppProperties;
import com.igspharma.documents.PdfService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Console › WhatsApp : branchement du numéro d'IGS par l'inscription intégrée de Meta (Embedded Signup), puis création
 * des modèles IGS dans le compte WhatsApp Business (WABA) du numéro.
 * <ol>
 *   <li>la console ouvre la fenêtre Meta (SDK JavaScript de Facebook) : choix du portefeuille, du compte et du numéro,
 *       avec ou sans coexistence avec l'application WhatsApp Business (QR code à scanner dans l'application) ;</li>
 *   <li>Meta renvoie un code valable quelques minutes, échangé ici contre un jeton d'accès du compte, avec la clé
 *       secrète de l'application (jamais envoyée au navigateur) ;</li>
 *   <li>l'application est abonnée au compte, le numéro devient le numéro d'envoi d'IGS ;</li>
 *   <li>les modèles du catalogue {@link WaTemplates} sont soumis à Meta dans ce compte : ils appartiennent au compte
 *       WhatsApp Business, pas au numéro, et sont à recréer à chaque nouveau compte.</li>
 * </ol>
 * Un numéro en coexistence est déjà enregistré par Meta : pas de code PIN. Un nouveau numéro s'enregistre ensuite avec
 * le code PIN de la console.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WhatsAppSignupService {

    /** Texte du bouton des modèles Authentification (le reste du texte est imposé par Meta). */
    static final String COPY_CODE = "Copier le code";

    private final PlatformWhatsAppConfig platform;
    private final WhatsAppService whatsapp;
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final PdfService pdf;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /**
     * Retour de la fenêtre Meta.
     *
     * @param code        code de l'inscription (réponse de FB.login), à usage unique
     * @param coexistence le numéro reste utilisable dans l'application WhatsApp Business
     */
    public record SignupRequest(@NotBlank @Size(max = 2000) String code, @Size(max = 30) String wabaId,
                                @Size(max = 30) String phoneNumberId, @Size(max = 30) String businessId,
                                Boolean coexistence) {
    }

    public record Step(String step, boolean ok, String detail) {
    }

    /** @param needsPin nouveau numéro (hors coexistence) : à enregistrer sur l'API avec un code PIN */
    public record SignupResult(boolean ok, String message, String number, String name, boolean needsPin,
                               List<Step> steps, PlatformWhatsAppConfig.View settings) {
    }

    /** @param status statut renvoyé par Meta (PENDING, APPROVED…), EXISTS (déjà dans le compte) ou ERROR */
    public record TemplateResult(String name, String status, String detail) {
    }

    public record CreateResult(int created, int existing, int failed, List<TemplateResult> templates,
                               PlatformWhatsAppConfig.View settings) {
    }

    // ------------------------------------------------------------------ inscription intégrée

    public SignupResult signup(SignupRequest req, String by) {
        PlatformWhatsAppConfig.App app = platform.app();
        if (app.appId() == null || app.secret() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Renseignez et enregistrez l'identifiant de l'application Meta et sa clé secrète avant de connecter un numéro");
        }
        String waba = digits(req.wabaId(), "Meta n'a pas transmis le compte WhatsApp Business : relancez la connexion");
        String phone = digits(req.phoneNumberId(),
                "Meta n'a pas transmis de numéro (compte créé sans numéro) : relancez la connexion et choisissez un numéro");
        String business = req.businessId() == null || !req.businessId().trim().matches("\\d{6,20}") ? null : req.businessId().trim();
        boolean coexistence = Boolean.TRUE.equals(req.coexistence());
        List<Step> steps = new ArrayList<>();

        // 1. code -> jeton d'accès du compte (la clé secrète reste sur le serveur)
        String token;
        try {
            String form = "client_id=" + enc(app.appId()) + "&client_secret=" + enc(app.secret()) + "&code=" + enc(req.code().trim());
            HttpRequest r = HttpRequest.newBuilder(URI.create(base(app.version()) + "/oauth/access_token"))
                    .timeout(Duration.ofSeconds(25))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8)).build();
            token = whatsapp.parse(http.send(r, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))).path("access_token").asText("");
        } catch (WhatsAppService.GraphException ge) {
            throw new ApiException(ErrorCode.CONFLICT, "Meta refuse le code de l'inscription : " + ge.getMessage()
                    + (ge.code == null ? "" : " (code " + ge.code + ")")
                    + ". Le code ne sert qu'une fois et quelques minutes : relancez la connexion. Vérifiez aussi la clé secrète.");
        } catch (Exception ex) {
            throw new ApiException(ErrorCode.CONFLICT, "Échange du code avec Meta impossible : " + ex.getMessage());
        }
        if (token.isBlank()) {
            throw new ApiException(ErrorCode.CONFLICT, "Meta n'a pas renvoyé de jeton d'accès : relancez la connexion");
        }
        steps.add(new Step("Jeton d'accès du compte obtenu", true, null));
        WhatsAppService.Effective e = new WhatsAppService.Effective(token, phone, app.version(), false, null, "fr", true,
                "platform", null);

        // 2. abonnement de l'application au compte (notifications de Meta), sans bloquer le branchement
        try {
            whatsapp.graphObject(e, "/" + waba + "/subscribed_apps", "POST", "{}");
            steps.add(new Step("Application IGS abonnée au compte WhatsApp Business", true, null));
        } catch (Exception ex) {
            steps.add(new Step("Abonnement de l'application au compte", false, ex.getMessage()));
        }

        // 3. le numéro est-il lisible avec ce jeton ?
        String number = null;
        String name = null;
        try {
            JsonNode info = whatsapp.graphObject(e, "/" + phone + "?fields=display_phone_number,verified_name,quality_rating", "GET", null);
            number = info.path("display_phone_number").asText(null);
            name = info.path("verified_name").asText(null);
            steps.add(new Step("Numéro lu chez Meta", true, (name == null ? "" : name + " ") + (number == null ? "" : number)));
        } catch (Exception ex) {
            steps.add(new Step("Lecture du numéro", false, ex.getMessage()));
        }

        // 4. numéro d'envoi d'IGS
        Map<String, Object> onboarding = new LinkedHashMap<>();
        onboarding.put("at", Instant.now().toString());
        onboarding.put("number", number);
        onboarding.put("name", name);
        onboarding.put("steps", steps);
        platform.connect(waba, phone, business, token, coexistence, onboarding, by);
        steps.add(new Step("Numéro enregistré comme numéro d'envoi d'IGS", true, null));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("wabaId", waba);
        details.put("phoneId", phone);
        details.put("coexistence", coexistence);
        audit.record("PLATFORM_WHATSAPP_SIGNUP", "Platform", null, details);

        String label = (name == null ? "" : name + " ") + (number == null ? phone : number);
        String message = coexistence
                ? "Numéro " + label.trim() + " branché en coexistence : il reste utilisable dans l'application WhatsApp Business. "
                + "Créez maintenant les modèles IGS dans ce compte (bouton « Créer les modèles chez Meta »)."
                : "Numéro " + label.trim() + " branché. Enregistrez-le sur l'API avec un code PIN à 6 chiffres, "
                + "puis créez les modèles IGS dans ce compte (bouton « Créer les modèles chez Meta »).";
        return new SignupResult(true, message, number, name, !coexistence, steps, platform.view());
    }

    // ------------------------------------------------------------------ modèles

    /**
     * Soumet à Meta les modèles du catalogue IGS absents du compte WhatsApp Business qui envoie. Un modèle déjà présent
     * (même nom, même langue) n'est pas touché. Les statuts sont relus ensuite : un modèle part dès que Meta l'approuve.
     */
    public CreateResult createTemplates(String by) {
        PlatformWhatsAppConfig.Conf c = platform.current();
        if (c == null) {
            throw new ApiException(ErrorCode.CONFLICT, "Aucun compte IGS : connectez un numéro ou saisissez l'identifiant du numéro et le jeton.");
        }
        if (c.wabaId() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Saisissez l'identifiant du compte WhatsApp Business (WABA)");
        }
        whatsapp.syncPlatformTemplates();
        Map<String, String> present = platform.current().templateStatus();
        WhatsAppService.Effective e = new WhatsAppService.Effective(c.token(), c.phoneId(), c.version(), false, null, c.lang(),
                true, "platform", null);
        String appId = platform.app().appId();
        List<TemplateResult> out = new ArrayList<>();
        int created = 0;
        int existing = 0;
        int failed = 0;
        String handle = null;
        String handleError = null;
        for (WaTemplates.Def d : WaTemplates.all()) {
            if (present != null && present.containsKey(d.name())) {
                existing++;
                out.add(new TemplateResult(d.name(), "EXISTS", "déjà dans le compte (" + present.get(d.name()) + ")"));
                continue;
            }
            if (d.header() == WaTemplates.Header.DOCUMENT && handle == null && handleError == null) {
                try {
                    handle = uploadExample(c, appId);
                } catch (Exception ex) {
                    handleError = ex.getMessage();
                }
            }
            if (d.header() == WaTemplates.Header.DOCUMENT && handle == null) {
                failed++;
                out.add(new TemplateResult(d.name(), "ERROR", "exemple de PDF refusé par Meta : " + handleError));
                continue;
            }
            try {
                JsonNode r = whatsapp.graphObject(e, "/" + c.wabaId() + "/message_templates", "POST",
                        mapper.writeValueAsString(payload(d, c.lang(), handle)));
                created++;
                out.add(new TemplateResult(d.name(), r.path("status").asText("PENDING"),
                        "soumis à Meta, catégorie " + r.path("category").asText(d.category().name())));
            } catch (WhatsAppService.GraphException ge) {
                failed++;
                out.add(new TemplateResult(d.name(), "ERROR", ge.getMessage() + (ge.code == null ? "" : " (code " + ge.code + ")")));
            } catch (Exception ex) {
                failed++;
                out.add(new TemplateResult(d.name(), "ERROR", ex.getMessage()));
            }
        }
        if (created + existing > 0) {
            platform.templatesSubmitted();
        }
        try {
            whatsapp.syncPlatformTemplates();
        } catch (ApiException ex) {
            log.warn("Relecture des modèles après création impossible : {}", ex.getMessage());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("created", created);
        details.put("existing", existing);
        details.put("failed", failed);
        audit.record("PLATFORM_WHATSAPP_TEMPLATES_CREATED", "Platform", null, details);
        return new CreateResult(created, existing, failed, out, platform.view());
    }

    /** Corps de la création d'un modèle (API message_templates du compte WhatsApp Business). */
    static Map<String, Object> payload(WaTemplates.Def d, String lang, String documentHandle) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", d.name());
        m.put("language", lang);
        m.put("category", d.category().name());
        List<Object> components = new ArrayList<>();
        if (d.category() == WaTemplates.Category.AUTHENTICATION) {
            // texte imposé par Meta (« … est votre code de vérification »), avec la recommandation de sécurité
            components.add(Map.of("type", "BODY", "add_security_recommendation", true));
            components.add(Map.of("type", "BUTTONS", "buttons",
                    List.of(Map.of("type", "OTP", "otp_type", "COPY_CODE", "text", COPY_CODE))));
        } else {
            if (d.header() == WaTemplates.Header.DOCUMENT) {
                components.add(Map.of("type", "HEADER", "format", "DOCUMENT",
                        "example", Map.of("header_handle", List.of(documentHandle))));
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("type", "BODY");
            body.put("text", d.body());
            if (d.params() > 0) {
                body.put("example", Map.of("body_text", List.of(d.examples())));
            }
            components.add(body);
        }
        m.put("components", components);
        return m;
    }

    /**
     * Exemple de PDF demandé par Meta pour un modèle à en-tête « document » : envoi par l'API d'envoi en plusieurs
     * fois (Resumable Upload) de l'application, qui rend un identifiant de fichier pour la création du modèle.
     */
    private String uploadExample(PlatformWhatsAppConfig.Conf c, String appId) throws Exception {
        if (appId == null) {
            throw new IllegalStateException("renseignez l'identifiant de l'application Meta");
        }
        byte[] file = pdf.renderHtml("""
                <html><head><style>body { font-family: Helvetica, Arial, sans-serif; margin: 30mm 20mm; }</style></head>
                <body><h1>IGS Pharma</h1><p>Exemple de document joint aux messages IGS Pharma : rapport de clôture de caisse,
                résumé financier, reçu, facture, bulletin de paie ou contrat.</p></body></html>""", "exemple-whatsapp");
        HttpRequest open = HttpRequest.newBuilder(URI.create(base(c.version()) + "/" + appId + "/uploads?file_name=exemple-igs-pharma.pdf"
                        + "&file_length=" + file.length + "&file_type=application%2Fpdf"))
                .timeout(Duration.ofSeconds(25))
                .header("Authorization", "Bearer " + c.token())
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        String session = whatsapp.parse(http.send(open, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))).path("id").asText("");
        if (!session.startsWith("upload:")) {
            throw new IllegalStateException("session d'envoi non ouverte");
        }
        HttpRequest send = HttpRequest.newBuilder(URI.create(base(c.version()) + "/" + session))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "OAuth " + c.token())
                .header("file_offset", "0")
                .header("Content-Type", "application/pdf")
                .POST(HttpRequest.BodyPublishers.ofByteArray(file)).build();
        String h = whatsapp.parse(http.send(send, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))).path("h").asText("");
        if (h.isBlank()) {
            throw new IllegalStateException("aucun identifiant de fichier renvoyé");
        }
        return h;
    }

    private String base(String version) {
        return props.whatsapp().graphBase() + "/" + (version == null ? WhatsAppService.DEFAULT_VERSION : version);
    }

    private static String digits(String v, String error) {
        if (v == null || !v.trim().matches("\\d{6,20}")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, error);
        }
        return v.trim();
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }
}
