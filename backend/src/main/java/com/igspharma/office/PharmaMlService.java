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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

/**
 * Pharma ML : transmission électronique des commandes aux répartiteurs (Laborex, Ubipharm, Duopharm, Sodipharm…).
 * Le mode Simulation est géré par le navigateur ; ce service ne sert qu'au mode Réel et à la garde des secrets.
 * <ul>
 *   <li>mot de passe et clé de cryptage de chaque répartiteur : chiffrés (AES-GCM) sur le serveur, jamais renvoyés ;</li>
 *   <li>envoi : message XML structuré comme un échange Pharma ML (en-tête officine / répartiteur, lignes produit),
 *   identifiant et mot de passe en authentification HTTP Basic, signature HMAC-MD5 du message avec la clé
 *   (en-tête X-PharmaML-Signature). Le format exact, l'enveloppe et la signature se valident avec chaque répartiteur
 *   avant la mise en service ;</li>
 *   <li>adresse du répartiteur : https uniquement, jamais une adresse interne (réseau du serveur).</li>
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

    public record SendResponse(boolean ok, String req, String res, List<LineAnswer> lines) {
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

    /** Pour chaque répartiteur : mot de passe et clé enregistrés ? (jamais leur valeur). */
    @Transactional(readOnly = true)
    public Map<String, Map<String, Boolean>> config() {
        JsonNode s = documents.data("pharmaml_secrets");
        Map<String, Map<String, Boolean>> out = new LinkedHashMap<>();
        s.fieldNames().forEachRemaining(n -> out.put(n, Map.of("hasPwd", s.path(n).hasNonNull("pwd"), "hasKey", s.path(n).hasNonNull("key"))));
        return out;
    }

    @Transactional
    public Map<String, Map<String, Boolean>> saveSecrets(java.util.UUID supplierId, SecretInput in) {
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
            cur.put("key", SecretBox.seal(secret, PURPOSE, in.key()));
        }
        all.set(sup, cur);
        documents.saveInternal("pharmaml_secrets", all);
        audit.record("PHARMAML_ACCESS_CHANGED", "Supplier", supplierId, Map.of("supplier", supplierName(supplierId)));
        return config();
    }

    /** Envoi au serveur du répartiteur : hors transaction (aucune connexion à la base gardée pendant l'attente). */
    public SendResponse send(SendRequest req) {
        String sup = requireSupplier(req.sup());
        Map<String, String> known = codes(req.sup());
        List<Line> lines = (req.lines() == null ? List.<Line>of() : req.lines()).stream()
                .map(l -> (l.code() == null || l.code().isBlank()) && l.productId() != null && known.containsKey(l.productId().toString())
                        ? new Line(l.productId(), l.ean(), known.get(l.productId().toString()), l.name(), l.qty()) : l).toList();
        JsonNode saved = documents.data("pharmaml").path("cfg").path(sup);
        Map<String, String> c = new LinkedHashMap<>();
        for (String k : List.of("mode", "code", "idRep", "idOff", "url", "url2", "login", "version")) {
            Object live = req.cfg() == null ? null : req.cfg().get(k);
            String v = live != null ? String.valueOf(live) : saved.hasNonNull(k) ? saved.get(k).asText() : null;
            if (v != null) {
                c.put(k, v.length() > 300 ? v.substring(0, 300) : v);
            }
        }
        if (c.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Répartiteur non paramétré (onglet Répartiteurs)");
        }
        if (!"reel".equals(c.get("mode"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ce répartiteur est en mode Simulation");
        }
        JsonNode sec = documents.data("pharmaml_secrets").path(sup);
        String secret = props.jwt().secret();
        String pwd = sec.hasNonNull("pwd") ? SecretBox.open(secret, PURPOSE, sec.get("pwd").asText()) : "";
        String key = sec.hasNonNull("key") ? SecretBox.open(secret, PURPOSE, sec.get("key").asText()) : "";
        String office = jdbc.queryForObject("select name from tenants where id = ?", String.class, TenantContext.requireTenantId());
        String ref = req.ref() == null ? "" : req.ref();
        String body = xml(c, office == null ? "Pharmacie" : office, req.kind(), ref, lines);
        List<String> urls = new ArrayList<>();
        for (String k : List.of("url", "url2")) {
            if (c.get(k) != null && !c.get(k).isBlank()) {
                urls.add(c.get(k).trim());
            }
        }
        if (urls.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "URL du serveur du répartiteur non renseignée");
        }
        ApiException last = null;
        for (String u : urls) {
            try {
                URI uri = checkUrl(u);
                HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30))
                        .header("Content-Type", "application/xml; charset=utf-8").header("Accept", "application/xml, text/xml")
                        .header("User-Agent", "IGS-Pharma/2").header("X-PharmaML-Officine", c.getOrDefault("idOff", ""))
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
                if (c.get("login") != null && !c.get("login").isBlank()) {
                    b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString((c.get("login") + ":" + pwd)
                            .getBytes(StandardCharsets.UTF_8)));
                }
                if (!key.isEmpty()) {
                    b.header("X-PharmaML-Signature", hmacMd5(key, body));
                }
                HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
                String text = res.body() == null ? "" : res.body().length() > 200_000 ? res.body().substring(0, 200_000) : res.body();
                if (res.statusCode() == 401 || res.statusCode() == 403) {
                    throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Accès refusé par le répartiteur : vérifiez identifiant, mot de passe et clé");
                }
                if (res.statusCode() / 100 != 2) {
                    throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Le répartiteur a répondu " + res.statusCode());
                }
                List<LineAnswer> out = parse(text, req.kind(), lines.size());
                audit.record("PHARMAML_SENT", "Supplier", req.sup(), Map.of("supplier", supplierName(req.sup()), "kind", req.kind(),
                        "reference", ref, "lines", lines.size(), "at", Instant.now().toString()));
                return new SendResponse(true, body, text, out);
            } catch (ApiException e) {
                last = e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                last = new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Envoi interrompu");
            } catch (java.net.http.HttpTimeoutException e) {
                last = new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Le répartiteur ne répond pas (délai dépassé)");
            } catch (Exception e) {
                last = new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Serveur du répartiteur injoignable : vérifiez l'URL et la connexion Internet du serveur");
            }
        }
        throw last;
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

    /** Adresse du répartiteur : https (http seulement si autorisé), jamais une adresse interne du serveur. */
    URI checkUrl(String u) {
        URI uri;
        try {
            uri = URI.create(u);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "URL du répartiteur invalide");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!"https".equals(scheme) && !("http".equals(scheme) && allowHttp)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "L'URL du répartiteur doit commencer par https://");
        }
        if (uri.getHost() == null || uri.getUserInfo() != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "URL du répartiteur invalide");
        }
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

    static String xml(Map<String, String> c, String office, String kind, String ref, List<Line> lines) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<PHARMAML version=\"")
                .append(esc(c.getOrDefault("version", "2.1"))).append("\" type=\"")
                .append(Map.of("dispo", "INTERROGATION_DISPONIBILITE", "commande", "COMMANDE", "test", "TEST").get(kind)).append("\">\n")
                .append("  <ENTETE>\n    <ID_OFFICINE>").append(esc(c.get("idOff"))).append("</ID_OFFICINE>\n    <ID_REPARTITEUR>")
                .append(esc(c.get("idRep"))).append("</ID_REPARTITEUR>\n    <CODE_REPARTITEUR>").append(esc(c.get("code")))
                .append("</CODE_REPARTITEUR>\n    <OFFICINE>").append(esc(office)).append("</OFFICINE>\n");
        if (!ref.isBlank()) {
            s.append("    <REF_COMMANDE>").append(esc(ref)).append("</REF_COMMANDE>\n");
        }
        s.append("    <DATE>").append(Instant.now()).append("</DATE>\n    <LOGICIEL>IGS Pharma</LOGICIEL>\n  </ENTETE>\n  <LIGNES>\n");
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            s.append("    <LIGNE NUM=\"").append(i + 1).append("\">\n      <CODE_PRODUIT TYPE=\"EAN13\">").append(esc(l.ean()))
                    .append("</CODE_PRODUIT>\n      <CODE_REPARTITEUR>").append(esc(l.code())).append("</CODE_REPARTITEUR>\n      <LIBELLE>")
                    .append(esc(l.name())).append("</LIBELLE>\n      <QUANTITE>").append(Math.max(0, l.qty())).append("</QUANTITE>\n    </LIGNE>\n");
        }
        return s.append("  </LIGNES>\n</PHARMAML>").toString();
    }

    /** Lecture tolérante de la réponse : une balise LIGNE par produit, dans l'ordre envoyé. */
    static List<LineAnswer> parse(String body, String kind, int n) {
        String head = tag(body, "ENTETE", "HEADER");
        String statut = tag(head.isEmpty() ? body : head, "STATUT", "STATUS", "CODE_RETOUR");
        if (statut.toUpperCase().matches(".*(ERR|KO|REFUS).*")) {
            String why = tag(body, "MESSAGE", "LIBELLE_ERREUR", "ERREUR", "MOTIF");
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Le répartiteur a refusé le message : " + (why.isEmpty() ? statut : why));
        }
        List<LineAnswer> out = new ArrayList<>();
        Matcher m = java.util.regex.Pattern.compile("<LIGNE\\b[^>]*>([\\s\\S]*?)</LIGNE>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(body);
        while (m.find()) {
            String x = m.group(1);
            String etat = tag(x, "ETAT", "STATUT", "DISPONIBILITE").toUpperCase();
            int q = (int) number(tag(x, "QUANTITE_SERVIE", "QUANTITE_LIVREE", "QUANTITE_DISPONIBLE", "QTE_SERVIE", "QTE_DISPO", "QUANTITE"));
            String st = etat.matches(".*(INCONNU|UNKNOWN).*") ? "inconnu" : etat.contains("PART") ? "part"
                    : etat.matches(".*(RUPT|MANQ|INDISPO|KO).*") ? "rupt" : "ok";
            out.add(new LineAnswer(st, q, "commande".equals(kind) ? q : null, Math.round(number(tag(x, "PRIX", "PRIX_CESSION", "PU"))),
                    tag(x, "MOTIF", "LIBELLE_ERREUR", "COMMENTAIRE", "MESSAGE")));
        }
        if (out.isEmpty() && !"test".equals(kind) && n > 0) {
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Réponse du répartiteur sans lignes : format à valider avec lui");
        }
        return out;
    }

    private static String tag(String s, String... names) {
        for (String t : names) {
            Matcher m = java.util.regex.Pattern.compile("<" + t + "(?:\\s[^>]*)?>([\\s\\S]*?)</" + t + ">", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s);
            if (m.find()) {
                return m.group(1).trim();
            }
        }
        return "";
    }

    private static double number(String v) {
        try {
            return v.isBlank() ? 0 : Double.parseDouble(v.replace(',', '.').trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String esc(String t) {
        if (t == null) {
            return "";
        }
        return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String hmacMd5(String key, String body) {
        try {
            Mac mac = Mac.getInstance("HmacMD5");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacMD5"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Signature Pharma ML impossible");
        }
    }
}
