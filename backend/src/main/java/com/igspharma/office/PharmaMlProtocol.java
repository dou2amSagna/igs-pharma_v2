package com.igspharma.office;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Messages Pharma ML des répartiteurs (protocole CSRP) :
 * <ul>
 *   <li>1.0 : enveloppe {@code CSRP_ENVELOPPE} (urn:x-csrp:fr.csrp.protocole:enveloppe), message {@code MESSAGE_OFFICINE},
 *   commande {@code COMMANDE / NORMALE / LIGNE_N}. C'est le protocole du serveur SODIPHARM (http://sodiml.sodipharm.sn/PharmaML/,
 *   « ReadyForPharmaML » au GET, éditeur GPNC2) ;</li>
 *   <li>3.0 : enveloppe {@code SRP_ENVELOPPE} (urn:x-srp:fr.srp.protocole:enveloppe-v30), commande {@code COMMANDE / LIGNE_CDE},
 *   en-tête HTTP {@code Version-PharmaML: 3.0}.</li>
 * </ul>
 * Le corps HTTP est signé par l'en-tête {@code Content-PharmaML} : un MD5 (16 octets, base64) calculé avec la clé secrète
 * remise par le répartiteur à l'officine. La spécification étant sous accord de confidentialité, la formule se reconnaît sur la
 * « valeur calculée » que le serveur renvoie quand la signature est fausse (erreur de statut 11), parmi des formules candidates ;
 * la formule reconnue est gardée pour les envois suivants. Aucun secret n'est transmis : seule l'empreinte part.
 */
final class PharmaMlProtocol {

    static final String SOFTWARE = "IGSPHARMA";
    static final String SOFTWARE_VERSION = "2.0.0.0";
    /** Erreur de statut 11 : élément de contrôle (Content-PharmaML) invalide. */
    static final String BAD_SIGNATURE = "11";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Pattern EXPECTED = Pattern.compile("calcul\\S*\\s*=\\s*\"?([A-Za-z0-9+/]{22}==)");
    private static final List<String> FORMULAS = formulas();

    private PharmaMlProtocol() {
    }

    /** Paramètres d'un répartiteur, tels qu'il les fournit (identifiant officine, code et identifiant répartiteur). */
    record Settings(String version, String idOff, String code, String idRep, String office) {
        boolean v3() {
            return "3.0".equals(version);
        }
    }

    /** Ligne de commande : code tel que le répartiteur le connaît (CIP à 7 chiffres ou EAN13). */
    record Item(String code, String name, int qty) {
    }

    /** Message prêt à partir. */
    record Message(String xml, String ref) {
        byte[] bytes() {
            return xml.getBytes(StandardCharsets.UTF_8);
        }

        /** Message officine seul (sans l'enveloppe) : certaines formules de signature ne portent que sur lui. */
        String inner() {
            int a = xml.indexOf("<MESSAGE_OFFICINE");
            int b = xml.lastIndexOf("</MESSAGE_OFFICINE>");
            return a < 0 || b < a ? xml : xml.substring(a, b + "</MESSAGE_OFFICINE>".length());
        }
    }

    /**
     * Réponse lue : erreur éventuelle (statut, détail, valeur de signature attendue par le serveur) et lignes de la réponse
     * (attributs et sous-éléments de chaque élément portant un {@code Num_Ligne}).
     */
    record Reply(boolean pharmaMl, String statut, String detail, String expected, List<Map<String, String>> lines) {
        /** Erreur du répartiteur (message refusé) ou réponse qui n'est pas du Pharma ML. */
        boolean refused() {
            return statut != null || !pharmaMl;
        }
    }

    /** Message vers le répartiteur : commande (lignes) ou sonde de connexion (corps vide, usage « T », rien n'est commandé). */
    static Message build(Settings s, String orderRef, List<Item> items, boolean probe, String messageRef, LocalDateTime at) {
        String date = DATE.format(at);
        boolean v3 = s.v3();
        String env = v3 ? "SRP_ENVELOPPE" : "CSRP_ENVELOPPE";
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        x.append('<').append(env).append(" xmlns=\"").append(v3 ? "urn:x-srp:fr.srp.protocole:enveloppe-v30" : "urn:x-csrp:fr.csrp.protocole:enveloppe")
                .append("\" Nature_Action=\"REQ_EMISSION\" Version_Protocole=\"").append(v3 ? "3.0.0.0" : "1.0.0.0")
                .append("\" Id_Logiciel=\"").append(SOFTWARE).append("\" Version_Logiciel=\"").append(SOFTWARE_VERSION)
                .append("\" Usage=\"").append(probe ? "T" : "P").append("\">");
        x.append("<ENTETE><EMETTEUR Nature=\"OF\" Code=\"00\" ").append(v3 ? "Id_Officine" : "Id").append("=\"").append(esc(s.idOff()))
                .append("\" Adresse=\"").append(esc(ascii(s.office(), 60))).append("\" />")
                .append("<RECEPTEUR Nature=\"RE\" Code=\"").append(esc(s.code())).append("\" ").append(v3 ? "Id_Repartiteur" : "Id")
                .append("=\"").append(esc(s.idRep())).append("\" Adresse=\"\" />")
                .append("<REF_MESSAGE>").append(esc(messageRef)).append("</REF_MESSAGE><DATE>").append(date).append("</DATE></ENTETE>");
        x.append("<CORPS><MESSAGE_OFFICINE xmlns=\"").append(v3 ? "urn:x-srp:fr.srp.protocole:message-v30" : "urn:x-csrp:fr.csrp.protocole:message")
                .append("\"><ENTETE><EMETTEUR Nature_Partenaire=\"OF\" Id_Client=\"").append(esc(s.idOff())).append("\" />")
                .append("<DESTINATAIRE Nature_Partenaire=\"RE\" Code_Societe=\"").append(esc(s.code())).append("\" ")
                .append(v3 ? "Id_Repartiteur" : "Id_Societe").append("=\"").append(esc(s.idRep())).append("\" />");
        if (v3) {
            x.append("<DATE>").append(date).append("</DATE>");
        }
        x.append("</ENTETE><CORPS>");
        if (!probe) {
            x.append("<COMMANDE Ref_Cde_Client=\"").append(esc(orderRef)).append("\">");
            x.append(v3 ? "" : "<NORMALE>");
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                x.append(v3 ? "<LIGNE_CDE" : "<LIGNE_N").append(" Num_Ligne=\"").append(i + 1).append("\" Type_Codification=\"")
                        .append(codeType(s, it.code())).append("\" Code_Produit=\"").append(esc(it.code())).append('"');
                if (v3) {
                    x.append(" Designation=\"").append(esc(ascii(it.name(), 50))).append('"');
                }
                x.append(" Quantite=\"").append(it.qty()).append('"');
                x.append(v3 ? " Partielle=\"true\" Reliquat=\"false\" />" : " />");
            }
            x.append(v3 ? "" : "</NORMALE>").append("</COMMANDE>");
        }
        x.append("</CORPS></MESSAGE_OFFICINE></CORPS></").append(env).append('>');
        return new Message(x.toString(), messageRef);
    }

    /** Type de code : CIP à 7 chiffres (CIP39 en 1.0, CIP/ACL7 en 3.0), sinon EAN13. */
    static String codeType(Settings s, String code) {
        boolean cip7 = code != null && code.length() == 7;
        return s.v3() ? (cip7 ? "CIP/ACL7" : "EAN13") : (cip7 ? "CIP39" : "EAN13");
    }

    /** Code utilisable par le répartiteur : 7 chiffres (CIP) ou 13 chiffres (EAN13 / CIP13), sinon null. */
    static String usableCode(String code) {
        String c = code == null ? "" : code.replaceAll("[\\s-]", "");
        return c.matches("\\d{7}|\\d{13}") ? c : null;
    }

    /* ---------------------------------------------------------------- signature Content-PharmaML */

    /** Formules candidates : « combinaison:partie:forme de la clé » (partie = corps HTTP entier ou message officine seul). */
    private static List<String> formulas() {
        List<String> out = new ArrayList<>();
        for (String part : List.of("all", "msg")) {
            for (String comb : List.of("body+key", "key+body", "hmac", "key+body+key")) {
                for (String form : List.of("utf8", "upper", "lower", "hex", "b64")) {
                    out.add(comb + ":" + part + ":" + form);
                }
            }
            out.add("body:" + part + ":-");
        }
        return List.copyOf(out);
    }

    static List<String> formulas(boolean withKey) {
        return withKey ? FORMULAS : FORMULAS.stream().filter(f -> f.startsWith("body:")).toList();
    }

    /** Valeur de l'en-tête Content-PharmaML pour une formule (null si la formule ne s'applique pas à cette clé). */
    static String sign(String formula, Message m, String key) {
        String[] f = formula == null ? new String[0] : formula.split(":");
        if (f.length != 3) {
            return null;
        }
        byte[] data = "msg".equals(f[1]) ? m.inner().getBytes(StandardCharsets.UTF_8) : m.bytes();
        if ("body".equals(f[0])) {
            return b64(md5(data));
        }
        byte[] k = keyBytes(f[2], key == null ? "" : key.trim());
        if (k == null || k.length == 0) {
            return null;
        }
        return switch (f[0]) {
            case "body+key" -> b64(md5(data, k));
            case "key+body" -> b64(md5(k, data));
            case "key+body+key" -> b64(md5(k, data, k));
            case "hmac" -> b64(hmacMd5(k, data));
            default -> null;
        };
    }

    /** Formule qui donne la valeur attendue par le serveur pour ce message et cette clé (null si aucune). */
    static String detect(String expected, Message m, String key) {
        if (expected == null) {
            return null;
        }
        for (String f : formulas(key != null && !key.isBlank())) {
            if (expected.equals(sign(f, m, key))) {
                return f;
            }
        }
        return null;
    }

    /** Libellé lisible d'une formule (journal, écran Répartiteurs). */
    static String label(String formula) {
        if (formula == null) {
            return null;
        }
        String[] f = formula.split(":");
        if (f.length != 3) {
            return formula;
        }
        String part = "msg".equals(f[1]) ? "message officine" : "message";
        String key = switch (f[2]) {
            case "upper" -> "clé en majuscules";
            case "lower" -> "clé en minuscules";
            case "hex" -> "clé hexadécimale";
            case "b64" -> "clé base64";
            default -> "clé";
        };
        return switch (f[0]) {
            case "body" -> "MD5(" + part + ")";
            case "body+key" -> "MD5(" + part + " + " + key + ")";
            case "key+body" -> "MD5(" + key + " + " + part + ")";
            case "key+body+key" -> "MD5(" + key + " + " + part + " + " + key + ")";
            case "hmac" -> "HMAC-MD5(" + key + ", " + part + ")";
            default -> formula;
        };
    }

    private static byte[] keyBytes(String form, String key) {
        try {
            return switch (form) {
                case "utf8" -> key.getBytes(StandardCharsets.UTF_8);
                case "upper" -> key.equals(key.toUpperCase(Locale.ROOT)) ? null : key.toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
                case "lower" -> key.equals(key.toLowerCase(Locale.ROOT)) ? null : key.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
                case "hex" -> key.matches("([0-9a-fA-F]{2})+") ? HexFormat.of().parseHex(key) : null;
                case "b64" -> key.length() % 4 == 0 && key.matches("[A-Za-z0-9+/]+={0,2}") ? Base64.getDecoder().decode(key) : null;
                default -> null;
            };
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static byte[] md5(byte[]... parts) {
        try {
            MessageDigest d = MessageDigest.getInstance("MD5");
            for (byte[] p : parts) {
                d.update(p);
            }
            return d.digest();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmacMd5(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacMD5");
            mac.init(new SecretKeySpec(key, "HmacMD5"));
            return mac.doFinal(data);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String b64(byte[] b) {
        return Base64.getEncoder().encodeToString(b);
    }

    /* ---------------------------------------------------------------- lecture des réponses */

    /** Texte de la réponse, dans l'encodage déclaré par son en-tête XML (UTF-8 par défaut). */
    static String text(byte[] body) {
        String head = new String(body, 0, Math.min(body.length, 200), StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("encoding=[\"']([A-Za-z0-9._-]+)[\"']").matcher(head);
        Charset cs = StandardCharsets.UTF_8;
        if (m.find()) {
            try {
                cs = Charset.forName(m.group(1));
            } catch (IllegalArgumentException e) {
                cs = StandardCharsets.UTF_8;
            }
        }
        return new String(body, cs);
    }

    /** Lecture sûre (sans DTD ni entité externe) et tolérante d'une réponse de répartiteur. */
    static Reply read(byte[] body) {
        Document doc = parse(body);
        if (doc == null) {
            String t = text(body).trim();
            return new Reply(false, null, t.isEmpty() ? "Réponse vide" : "Réponse non XML : " + cut(t, 160), null, List.of());
        }
        Element root = doc.getDocumentElement();
        boolean pml = name(root).endsWith("ENVELOPPE");
        // message du répartiteur parfois transmis en texte échappé dans le CORPS de l'enveloppe
        Element msg = first(root, "MESSAGE_REPARTITEUR");
        if (msg == null) {
            Element corps = first(root, "CORPS");
            String inner = corps == null ? "" : corps.getTextContent().trim();
            if (inner.startsWith("<")) {
                Document d2 = parse(inner.getBytes(StandardCharsets.UTF_8));
                if (d2 != null) {
                    msg = d2.getDocumentElement();
                }
            }
        }
        Element scope = msg == null ? root : msg;
        String statut = null;
        String detail = null;
        // première erreur du message (une erreur propre à une ligne est reprise dans la note de la ligne)
        Element err = all(scope, "ERREUR").stream().filter(e -> lineOf(e) == null).findFirst().orElse(null);
        if (err != null) {
            statut = blank(err.getAttribute("Statut")) ? "?" : err.getAttribute("Statut");
            String d = !blank(err.getAttribute("Detail")) ? err.getAttribute("Detail")
                    : !blank(err.getAttribute("Description_libre")) ? err.getAttribute("Description_libre") : err.getTextContent().trim();
            detail = blank(d) ? null : d;
        }
        String expected = null;
        if (detail != null) {
            Matcher m = EXPECTED.matcher(detail);
            if (m.find()) {
                expected = m.group(1);
            }
        }
        List<Map<String, String>> lines = new ArrayList<>();
        for (Element e : all(scope, "*")) {
            if (blank(e.getAttribute("Num_Ligne"))) {
                continue;
            }
            Map<String, String> a = new LinkedHashMap<>();
            a.put("_element", name(e));
            NamedNodeMap at = e.getAttributes();
            for (int i = 0; i < at.getLength(); i++) {
                a.put(at.item(i).getNodeName(), at.item(i).getNodeValue());
            }
            NodeList kids = e.getChildNodes();
            for (int i = 0; i < kids.getLength(); i++) {
                if (kids.item(i) instanceof Element k) {
                    String v = !blank(k.getAttribute("Detail")) ? k.getAttribute("Detail") : k.getTextContent().trim();
                    if (!blank(k.getAttribute("Statut"))) {
                        a.putIfAbsent(name(k) + "_Statut", k.getAttribute("Statut"));
                    }
                    a.putIfAbsent(name(k), v);
                }
            }
            lines.add(a);
        }
        return new Reply(pml, statut, detail, expected, lines);
    }

    /** Réponse d'une ligne : quantité servie (ou demandée moins manquante), prix, motif. */
    static PharmaMlService.LineAnswer answer(Map<String, String> a, int requested) {
        Integer served = null;
        Integer missing = null;
        Integer plain = null;
        long prix = 0;
        String note = null;
        for (Map.Entry<String, String> e : a.entrySet()) {
            String k = fold(e.getKey());
            String v = e.getValue() == null ? "" : e.getValue().trim();
            if (k.startsWith("_") || v.isEmpty()) {
                continue;
            }
            if (k.matches("(quantite|qte)_?(livree?|servie?|accordee?|facturee?|expediee?|disponible|dispo|preparee?).*")) {
                served = served == null ? (int) number(v) : served;
            } else if (k.matches("(quantite|qte)_?(manquante?|rupture|reliquat|non_?servie?|ug_?manq).*")) {
                missing = missing == null ? (int) number(v) : missing;
            } else if (k.equals("quantite") || k.equals("qte")) {
                plain = (int) number(v);
            } else if (k.startsWith("prix") || k.equals("pu") || k.startsWith("montant_unit")) {
                prix = prix == 0 ? Math.round(number(v)) : prix;
            } else if (k.matches("(motif|libelle|commentaire|message|detail|cause|raison|erreur|etat|statut|code_?retour|lib_?.*).*")) {
                note = note == null ? v : note + " · " + v;
            }
        }
        int q = served != null ? served : missing != null ? Math.max(0, requested - missing) : plain != null ? plain : -1;
        if (q < 0) {
            return new PharmaMlService.LineAnswer("attente", 0, null, prix, note == null ? "Commande reçue : quantités servies sur le BL" : note);
        }
        String st = note != null && fold(note).matches(".*(inconnu|unknown|non_?reference|introuvable).*") ? "inconnu"
                : q >= requested ? "ok" : q > 0 ? "part" : "rupt";
        return new PharmaMlService.LineAnswer(st, q, q, prix, note == null ? "" : note);
    }

    private static Document parse(byte[] body) {
        if (body == null || body.length == 0) {
            return null;
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            f.setNamespaceAware(true);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            return b.parse(new InputSource(new ByteArrayInputStream(body)));
        } catch (Exception e) {
            return null;
        }
    }

    private static String name(Node n) {
        return n.getLocalName() != null ? n.getLocalName() : n.getNodeName();
    }

    private static Element first(Element root, String local) {
        List<Element> l = all(root, local);
        return l.isEmpty() ? null : l.get(0);
    }

    private static List<Element> all(Element root, String local) {
        List<Element> out = new ArrayList<>();
        if ("*".equals(local) || name(root).equals(local)) {
            out.add(root);
        }
        NodeList l = root.getElementsByTagNameNS("*", local);
        for (int i = 0; i < l.getLength(); i++) {
            if (l.item(i) instanceof Element e && e != root) {
                out.add(e);
            }
        }
        return out;
    }

    private static Element lineOf(Element e) {
        for (Node p = e.getParentNode(); p instanceof Element pe; p = pe.getParentNode()) {
            if (!blank(pe.getAttribute("Num_Ligne"))) {
                return pe;
            }
        }
        return null;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private static double number(String v) {
        try {
            return Double.parseDouble(v.replaceAll("[\\s\\u00a0\\u202f]", "").replace(',', '.'));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String cut(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) + "…" : s;
    }

    /** Texte sans accents ni caractères de contrôle (adresse, désignation) : l'empreinte ne dépend pas de l'encodage. */
    static String ascii(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("[^\\x20-\\x7E]", " ").trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    static String esc(String t) {
        if (t == null) {
            return "";
        }
        return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }
}
