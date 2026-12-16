package com.igspharma.office;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.SecretBox;
import com.igspharma.config.AppProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pharma ML : transmission électronique des commandes aux répartiteurs (Sodipharm, Ubipharm, Duopharm, Laborex…).
 * Le mode Simulation est géré par le navigateur ; ce service ne sert qu'au mode Réel et à la garde des secrets.
 * <ul>
 *   <li>mot de passe et clé secrète de chaque répartiteur : chiffrés (AES-GCM) sur le serveur, jamais renvoyés ;</li>
 *   <li>messages au protocole des répartiteurs ({@link PharmaMlProtocol} : CSRP 1.0, ou SRP 3.0), signés par l'en-tête
 *   Content-PharmaML ; la formule de signature, reconnue au test de connexion, est gardée avec les secrets ;</li>
 *   <li>adresse du répartiteur : https, ou http si le répartiteur n'offre que http (case du répartiteur), jamais une adresse
 *   interne (réseau du serveur). Seule l'empreinte de la clé circule, jamais la clé.</li>
 * </ul>
 */
@Service
public class PharmaMlService {

    private static final String PURPOSE = "pharmaml";

    public record SecretInput(@Size(max = 500) String pwd, @Size(max = 500) String key, Boolean clear) {
    }

    /** Ligne envoyée : code du produit chez le répartiteur repris de la fiche (codes appris des BL) s'il manque. */
    public record Line(java.util.UUID productId, @Size(max = 20) String ean, @Size(max = 40) String code, @Size(max = 120) String name,
                       @Min(0) int qty) {
    }

    public record SendRequest(@jakarta.validation.constraints.NotNull java.util.UUID sup, @NotBlank @Pattern(regexp = "dispo|commande|test") String kind,
                              @Size(max = 60) String ref, @Size(max = 500) List<@Valid Line> lines, Map<String, Object> cfg) {
    }

    public record LineAnswer(String st, int q, Integer served, long prix, String note) {
    }

    /** Compte rendu d'un échange réel : message envoyé, réponse reçue, lignes, et résumé lisible (info). */
    public record SendResponse(boolean ok, String req, String res, List<LineAnswer> lines, String info) {
    }

    private final OfficeDocumentService documents;
    private final AuditService audit;
    private final AppProperties props;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final boolean allowHttp;
    private final boolean allowPrivate;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public PharmaMlService(OfficeDocumentService documents, AuditService audit, AppProperties props, JdbcTemplate jdbc,
                           ObjectMapper mapper, @Value("${igs.pharmaml.allow-http:false}") boolean allowHttp,
                           @Value("${igs.pharmaml.allow-private:false}") boolean allowPrivate) {
        this.documents = documents;
        this.audit = audit;
        this.props = props;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.allowHttp = allowHttp;
        this.allowPrivate = allowPrivate;
    }

    /** Pour chaque répartiteur : mot de passe et clé enregistrés ? (jamais leur valeur) ; formule de signature reconnue. */
    @Transactional(readOnly = true)
    public Map<String, Map<String, Object>> config() {
        JsonNode s = documents.data("pharmaml_secrets");
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        s.fieldNames().forEachRemaining(n -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("hasPwd", s.path(n).hasNonNull("pwd"));
            m.put("hasKey", s.path(n).hasNonNull("key"));
            m.put("sig", s.path(n).hasNonNull("sig") ? PharmaMlProtocol.label(s.path(n).get("sig").asText()) : null);
            out.put(n, m);
        });
        return out;
    }

    @Transactional
    public Map<String, Map<String, Object>> saveSecrets(java.util.UUID supplierId, SecretInput in) {
        String sup = requireSupplier(supplierId);
        ObjectNode all = documents.data("pharmaml_secrets").deepCopy();
        ObjectNode cur = all.has(sup) && all.get(sup).isObject() ? (ObjectNode) all.get(sup) : mapper.createObjectNode();
        String secret = props.jwt().secret();
        if (Boolean.TRUE.equals(in.clear())) {
            cur.remove("pwd");
            cur.remove("key");
        }
        if (in.pwd() != null && !in.pwd().isEmpty()) {
            cur.put("pwd", SecretBox.seal(secret, PURPOSE, in.pwd()));
        }
        if (in.key() != null && !in.key().isEmpty()) {
            cur.put("key", SecretBox.seal(secret, PURPOSE, in.key().trim()));
        }
        if (Boolean.TRUE.equals(in.clear()) || in.key() != null && !in.key().isEmpty()) {
            cur.remove("sig"); // nouvelle clé : formule de signature à reconnaître au prochain test
        }
        all.set(sup, cur);
        documents.saveInternal("pharmaml_secrets", all);
        audit.record("PHARMAML_ACCESS_CHANGED", "Supplier", supplierId, Map.of("supplier", supplierName(supplierId)));
        return config();
    }

    /**
     * Échange réel avec le serveur du répartiteur, hors transaction (aucune connexion à la base gardée pendant l'attente) :
     * test de connexion (rien n'est commandé) ou commande. Les refus du répartiteur reviennent dans la réponse (ok = false,
     * info), avec le message envoyé et la réponse pour le journal ; seuls les paramètres invalides lèvent une erreur.
     */
    public SendResponse send(SendRequest req) {
        String sup = requireSupplier(req.sup());
        JsonNode saved = documents.data("pharmaml").path("cfg").path(sup);
        Map<String, String> c = new LinkedHashMap<>();
        for (String k : List.of("mode", "code", "idRep", "idOff", "url", "url2", "login", "version", "http")) {
            Object live = req.cfg() == null ? null : req.cfg().get(k);
            String v = live != null ? String.valueOf(live) : saved.hasNonNull(k) ? saved.get(k).asText() : null;
            if (v != null) {
                c.put(k, v.length() > 300 ? v.substring(0, 300).trim() : v.trim());
            }
        }
        if (c.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Répartiteur non paramétré (onglet Répartiteurs)");
        }
        if (!"reel".equals(c.get("mode"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ce répartiteur est en mode Simulation");
        }
        if ("dispo".equals(req.kind())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Interrogation de disponibilité non proposée par ce serveur Pharma ML : "
                    + "transmettez la commande, la réponse donne les quantités servies");
        }
        boolean httpHere = "true".equals(c.get("http"));
        List<String> urls = new ArrayList<>();
        for (String k : List.of("url", "url2")) {
            if (c.get(k) != null && !c.get(k).isBlank()) {
                urls.add(c.get(k));
            }
        }
        if (urls.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "URL du serveur du répartiteur non renseignée");
        }
        for (String u : urls) {
            try {
                checkUrl(u, httpHere); // schéma et adresse interne refusés d'emblée ; adresse introuvable : vue à l'échange
            } catch (ApiException e) {
                if (e.code() != ErrorCode.REMOTE_UNAVAILABLE) {
                    throw e;
                }
            }
        }
        if (blank(c.get("idOff")) || blank(c.get("code")) || blank(c.get("idRep"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Identifiant officine, code répartiteur et identifiant répartiteur à renseigner "
                    + "(fournis par le répartiteur)");
        }
        JsonNode sec = documents.data("pharmaml_secrets").path(sup);
        String secret = props.jwt().secret();
        PharmaMlClient.Access access = new PharmaMlClient.Access(c.get("login"),
                sec.hasNonNull("pwd") ? SecretBox.open(secret, PURPOSE, sec.get("pwd").asText()) : "",
                sec.hasNonNull("key") ? SecretBox.open(secret, PURPOSE, sec.get("key").asText()) : "",
                sec.hasNonNull("sig") ? sec.get("sig").asText() : null);
        String office = jdbc.queryForObject("select name from tenants where id = ?", String.class, TenantContext.requireTenantId());
        String version = "3.0".equals(c.get("version")) ? "3.0" : "1.0";
        PharmaMlProtocol.Settings settings = new PharmaMlProtocol.Settings(version, c.get("idOff"), c.get("code"), c.get("idRep"),
                office == null ? "Pharmacie" : office);
        PharmaMlClient client = new PharmaMlClient(http, u -> checkUrl(u, httpHere));
        String ref = req.ref() == null ? "" : req.ref();
        PharmaMlClient.Outcome o;
        int n = 0;
        if ("test".equals(req.kind())) {
            o = client.test(settings, access, urls);
        } else {
            List<PharmaMlProtocol.Item> items = items(req.sup(), req.lines());
            n = items.size();
            if (ref.isBlank()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Référence de commande manquante");
            }
            o = client.order(settings, access, urls, ref, items);
        }
        if (!java.util.Objects.equals(o.sig(), access.sig())) {
            saveSignature(sup, o.sig());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("supplier", supplierName(req.sup()));
        details.put("kind", req.kind());
        details.put("reference", ref);
        details.put("lines", n);
        details.put("ok", o.ok());
        details.put("info", PharmaMlProtocol.cut(o.info(), 300));
        details.put("at", Instant.now().toString());
        audit.record("test".equals(req.kind()) ? "PHARMAML_TESTED" : "PHARMAML_SENT", "Supplier", req.sup(), details);
        return new SendResponse(o.ok(), o.req(), o.res(), o.lines(), o.info());
    }

    /** Lignes de commande : code connu du répartiteur (fiche, BL appris, référentiel), sinon code-barres EAN13. */
    private List<PharmaMlProtocol.Item> items(java.util.UUID supplierId, List<Line> lines) {
        Map<String, String> known = codes(supplierId);
        List<PharmaMlProtocol.Item> out = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (Line l : lines == null ? List.<Line>of() : lines) {
            String name = l.name() == null ? "Produit" : l.name();
            if (l.qty() < 1) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Quantité à commander manquante : " + name);
            }
            String code = PharmaMlProtocol.usableCode(l.code());
            if (code == null && l.productId() != null) {
                code = PharmaMlProtocol.usableCode(known.get(l.productId().toString()));
            }
            if (code == null) {
                code = PharmaMlProtocol.usableCode(l.ean());
            }
            if (code == null) {
                missing.add(name);
            } else {
                out.add(new PharmaMlProtocol.Item(code, name, l.qty()));
            }
        }
        if (!missing.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Sans code connu de ce répartiteur (CIP à 7 chiffres ou EAN13), commande non envoyée : "
                    + String.join(", ", missing.subList(0, Math.min(8, missing.size()))) + (missing.size() > 8 ? "…" : ""));
        }
        if (out.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune ligne à commander");
        }
        return out;
    }

    /** Formule de signature reconnue (ou refusée) : gardée avec les secrets du répartiteur, sans en être un. */
    private void saveSignature(String sup, String sig) {
        ObjectNode all = documents.data("pharmaml_secrets").deepCopy();
        ObjectNode cur = all.has(sup) && all.get(sup).isObject() ? (ObjectNode) all.get(sup) : mapper.createObjectNode();
        if (sig == null) {
            cur.remove("sig");
        } else {
            cur.put("sig", sig);
        }
        all.set(sup, cur);
        documents.saveInternal("pharmaml_secrets", all);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** Codes des articles chez un répartiteur (appris des BL validés ou saisis sur la fiche) : product_id -> code. */
    @Transactional(readOnly = true)
    public Map<String, String> codes(java.util.UUID supplierId) {
        requireSupplier(supplierId);
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("select product_id, code from product_supplier_codes where supplier_id = ?",
                rs -> {
                    out.put(rs.getString(1), rs.getString(2));
                }, supplierId);
        return out;
    }

    /** Répartiteur = fournisseur de la pharmacie (isolation par pharmacie) : clé des paramètres et des secrets. */
    private String requireSupplier(java.util.UUID id) {
        Integer n = id == null ? 0 : jdbc.queryForObject("select count(*) from suppliers where id = ?", Integer.class, id);
        if (n == null || n == 0) {
            throw ApiException.notFound("Fournisseur");
        }
        return id.toString();
    }

    private String supplierName(java.util.UUID id) {
        return jdbc.queryForList("select name from suppliers where id = ?", String.class, id).stream().findFirst().orElse("");
    }

    /** Schéma de l'adresse : https, ou http si le répartiteur n'offre que http (ou si le serveur IGS l'autorise partout). */
    void checkScheme(String u, boolean httpHere) {
        URI uri;
        try {
            uri = URI.create(u.trim());
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "URL du répartiteur invalide");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!"https".equals(scheme) && !("http".equals(scheme) && (allowHttp || httpHere))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "http".equals(scheme)
                    ? "Adresse en http : cochez « Serveur en http » si le répartiteur ne propose pas https"
                    : "L'URL du répartiteur doit commencer par https://");
        }
        if (uri.getHost() == null || uri.getUserInfo() != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "URL du répartiteur invalide");
        }
    }

    /** Adresse du répartiteur : schéma admis, jamais une adresse interne du serveur. */
    URI checkUrl(String u, boolean httpHere) {
        checkScheme(u, httpHere);
        URI uri = URI.create(u.trim());
        if (!allowPrivate) {
            try {
                for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                    if (internal(a)) {
                        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Adresse interne refusée pour un répartiteur");
                    }
                }
            } catch (java.net.UnknownHostException e) {
                throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Adresse du répartiteur introuvable (" + uri.getHost() + ")");
            }
        }
        return uri;
    }

    static boolean internal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet6Address) {
            return (b[0] & 0xfe) == 0xfc; // adresses uniques locales fc00::/7
        }
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        return first == 0 || first == 100 && second >= 64 && second <= 127 || first == 169 && second == 254;
    }
}
