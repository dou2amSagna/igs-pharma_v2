package com.igspharma.office;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.office.PharmaMlProtocol.Item;
import com.igspharma.office.PharmaMlProtocol.Message;
import com.igspharma.office.PharmaMlProtocol.Reply;
import com.igspharma.office.PharmaMlProtocol.Settings;
import com.igspharma.office.PharmaMlService.LineAnswer;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Échanges réels avec le serveur Pharma ML d'un répartiteur, sans base de données (testable sur un faux serveur) :
 * <ol>
 *   <li>test de connexion : GET de chaque URL (« ReadyForPharmaML »), puis message de test au corps vide (usage « T ») :
 *   rien n'est commandé. Signature refusée (statut 11) : la formule est reconnue sur la valeur que le serveur attendait,
 *   puis confirmée par un second message de test ;</li>
 *   <li>commande : formule inconnue, elle est d'abord reconnue par un message de test ; puis la commande part une seule fois.
 *   L'URL de secours ne sert que si la connexion à la principale échoue (jamais après un envoi resté sans réponse : la
 *   commande a pu arriver).</li>
 * </ol>
 */
final class PharmaMlClient {

    /** Accès de l'officine : identifiant et mot de passe HTTP (rares), clé secrète, formule de signature reconnue. */
    record Access(String login, String pwd, String key, String sig) {
        boolean hasKey() {
            return key != null && !key.isBlank();
        }
    }

    /**
     * Résultat d'un échange : message envoyé et réponse (journal), lignes de réponse, formule de signature valable après
     * l'échange (null si inconnue ou refusée) et compte rendu lisible.
     */
    record Outcome(boolean ok, String info, String req, String res, List<LineAnswer> lines, String sig, boolean sent) {
    }

    private record Http(int status, byte[] body, String text) {
    }

    private record Probe(boolean accepted, String sig, String why, Message msg, Http http) {
    }

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_BODY = 200_000;

    private final HttpClient http;
    private final Function<String, URI> check;

    PharmaMlClient(HttpClient http, Function<String, URI> check) {
        this.http = http;
        this.check = check;
    }

    /** Test de connexion : serveur prêt, puis signature acceptée (ou reconnue avec la clé enregistrée). */
    Outcome test(Settings s, Access a, List<String> urls) {
        List<String> notes = new ArrayList<>();
        URI ready = null;
        for (String u : distinct(urls)) {
            URI uri;
            try {
                uri = check.apply(u);
            } catch (ApiException e) {
                if (e.code() != ErrorCode.REMOTE_UNAVAILABLE) {
                    throw e;
                }
                notes.add(e.getMessage());
                continue;
            }
            try {
                Http r = exchange(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).header("User-Agent", "IGS-Pharma/2").GET().build());
                String t = r.text().trim();
                notes.add(host(uri) + " : " + (t.contains("ReadyForPharmaML") ? "serveur prêt (" + PharmaMlProtocol.cut(t.replaceAll("\\s+", " "), 60) + ")"
                        : "HTTP " + r.status()));
                ready = ready == null ? uri : ready;
            } catch (IOException e) {
                notes.add(host(uri) + " : injoignable (" + why(e) + ")");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new Outcome(false, "Test interrompu", "", "", List.of(), a.sig(), false);
            }
        }
        if (ready == null) {
            return new Outcome(false, String.join(" · ", notes), "", "", List.of(), a.sig(), false);
        }
        try {
            Probe p = probe(s, a, ready);
            String res = p.http() == null ? "" : p.http().text();
            notes.add(p.accepted() ? "signature acceptée (" + PharmaMlProtocol.label(p.sig()) + ")" : p.why());
            return new Outcome(p.accepted(), String.join(" · ", notes), p.msg().xml(), res, List.of(), p.sig(), false);
        } catch (IOException e) {
            notes.add("message de test sans réponse (" + why(e) + ")");
            return new Outcome(false, String.join(" · ", notes), "", "", List.of(), a.sig(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(false, "Test interrompu", "", "", List.of(), a.sig(), false);
        }
    }

    /** Commande : envoyée une fois ; réponse lue ligne à ligne (Num_Ligne). */
    Outcome order(Settings s, Access a, List<String> urls, String ref, List<Item> items) {
        List<String> list = distinct(urls);
        String sig = a.sig();
        String req = "";
        for (int i = 0; i < list.size(); i++) {
            boolean last = i == list.size() - 1;
            URI uri;
            try {
                uri = check.apply(list.get(i));
            } catch (ApiException e) {
                if (e.code() != ErrorCode.REMOTE_UNAVAILABLE || last) {
                    throw e;
                }
                continue;
            }
            try {
                if (sig == null) {
                    Probe p = probe(s, a, uri);
                    if (!p.accepted()) {
                        return new Outcome(false, "Commande non envoyée : " + p.why(), p.msg().xml(), p.http() == null ? "" : p.http().text(),
                                List.of(), null, false);
                    }
                    sig = p.sig();
                }
                Message m = PharmaMlProtocol.build(s, ref, items, false, messageRef(), LocalDateTime.now(DAKAR));
                req = m.xml();
                Http r = post(s, a, uri, m, sig, Duration.ofSeconds(60));
                return read(r, m, items, sig);
            } catch (ConnectException | HttpConnectTimeoutException e) {
                if (last) {
                    return new Outcome(false, "Serveur du répartiteur injoignable (" + why(e) + ") : commande non envoyée", req, "", List.of(), sig, false);
                }
            } catch (HttpTimeoutException e) {
                return new Outcome(false, "Le répartiteur n'a pas répondu à temps : la commande a pu arriver, vérifiez sur son extranet avant de la renvoyer",
                        req, "", List.of(), sig, true);
            } catch (IOException e) {
                return new Outcome(false, "Échange interrompu (" + why(e) + ") : la commande a pu arriver, vérifiez sur l'extranet du répartiteur avant de la renvoyer",
                        req, "", List.of(), sig, true);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new Outcome(false, "Envoi interrompu", req, "", List.of(), sig, true);
            }
        }
        return new Outcome(false, "URL du serveur du répartiteur non renseignée", "", "", List.of(), sig, false);
    }

    private Outcome read(Http r, Message m, List<Item> items, String sig) {
        Reply rep = PharmaMlProtocol.read(r.body());
        if (r.status() / 100 != 2 && !rep.pharmaMl()) {
            return new Outcome(false, "Le répartiteur a répondu HTTP " + r.status() + " : commande non prise en compte", m.xml(), r.text(), List.of(), sig, true);
        }
        if (PharmaMlProtocol.BAD_SIGNATURE.equals(rep.statut())) {
            return new Outcome(false, "Signature refusée par le répartiteur : commande non prise en compte. Relancez « Tester la connexion »",
                    m.xml(), r.text(), List.of(), null, true);
        }
        if (rep.refused()) {
            return new Outcome(false, "Commande refusée par le répartiteur" + statut(rep), m.xml(), r.text(), List.of(), sig, true);
        }
        List<LineAnswer> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            String num = String.valueOf(i + 1);
            Map<String, String> line = rep.lines().stream().filter(l -> num.equals(l.get("Num_Ligne"))).findFirst().orElse(null);
            out.add(line == null ? new LineAnswer("attente", 0, null, 0, "Commande reçue : quantités servies sur le BL")
                    : PharmaMlProtocol.answer(line, items.get(i).qty()));
        }
        boolean detailed = out.stream().anyMatch(l -> !"attente".equals(l.st()));
        return new Outcome(true, detailed ? "Commande transmise, réponse ligne à ligne reçue" : "Commande transmise et acceptée (quantités servies sur le BL)",
                m.xml(), r.text(), out, sig, true);
    }

    /** Message de test (rien n'est commandé) : signature acceptée, sinon formule reconnue puis confirmée. */
    private Probe probe(Settings s, Access a, URI uri) throws IOException, InterruptedException {
        String first = a.sig() != null ? a.sig() : a.hasKey() ? "body+key:all:utf8" : "body:all:-";
        Message m = PharmaMlProtocol.build(s, "", List.of(), true, messageRef(), LocalDateTime.now(DAKAR));
        Http r = post(s, a, uri, m, first, Duration.ofSeconds(30));
        Reply rep = PharmaMlProtocol.read(r.body());
        if (!rep.pharmaMl()) {
            return new Probe(false, a.sig(), "réponse inattendue (HTTP " + r.status() + ") : vérifiez l'URL Pharma ML", m, r);
        }
        if (!PharmaMlProtocol.BAD_SIGNATURE.equals(rep.statut())) {
            String why = rep.statut() == null ? "" : "réponse du répartiteur" + statut(rep);
            return new Probe(true, first, why, m, r);
        }
        if (!a.hasKey()) {
            return new Probe(false, null, "signature refusée : enregistrez la clé secrète fournie par le répartiteur", m, r);
        }
        String found = PharmaMlProtocol.detect(rep.expected(), m, a.key());
        if (found == null) {
            return new Probe(false, null, "signature refusée avec la clé enregistrée : vérifiez la clé secrète et l'identifiant officine "
                    + "(sinon, la formule de signature est à demander au répartiteur)", m, r);
        }
        Message m2 = PharmaMlProtocol.build(s, "", List.of(), true, messageRef(), LocalDateTime.now(DAKAR));
        Http r2 = post(s, a, uri, m2, found, Duration.ofSeconds(30));
        Reply rep2 = PharmaMlProtocol.read(r2.body());
        if (PharmaMlProtocol.BAD_SIGNATURE.equals(rep2.statut())) {
            return new Probe(false, null, "signature reconnue (" + PharmaMlProtocol.label(found) + ") mais refusée au second essai", m2, r2);
        }
        return new Probe(true, found, rep2.statut() == null ? "" : "réponse du répartiteur" + statut(rep2), m2, r2);
    }

    private Http post(Settings s, Access a, URI uri, Message m, String sig, Duration timeout) throws IOException, InterruptedException {
        String header = PharmaMlProtocol.sign(sig, m, a.key());
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Content-Type", "text/xml; charset=utf-8").header("Accept", "text/xml, application/xml, */*")
                .header("User-Agent", "IGS-Pharma/2")
                .header("Content-PharmaML", header == null ? PharmaMlProtocol.b64(PharmaMlProtocol.md5(m.bytes())) : header)
                .POST(HttpRequest.BodyPublishers.ofByteArray(m.bytes()));
        if (s.v3()) {
            b.header("Version-PharmaML", "3.0");
        }
        if (a.login() != null && !a.login().isBlank()) {
            b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString((a.login() + ":" + (a.pwd() == null ? "" : a.pwd()))
                    .getBytes(StandardCharsets.UTF_8)));
        }
        return exchange(b.build());
    }

    private Http exchange(HttpRequest req) throws IOException, InterruptedException {
        HttpResponse<byte[]> r = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        byte[] body = r.body() == null ? new byte[0] : r.body();
        if (body.length > MAX_BODY) {
            body = java.util.Arrays.copyOf(body, MAX_BODY);
        }
        return new Http(r.statusCode(), body, PharmaMlProtocol.text(body));
    }

    private static String statut(Reply rep) {
        return (rep.statut() == null || "?".equals(rep.statut()) ? "" : " (statut " + rep.statut() + ")")
                + (rep.detail() == null ? "" : " : " + PharmaMlProtocol.cut(rep.detail(), 300));
    }

    private static List<String> distinct(List<String> urls) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String u : urls) {
            if (u != null && !u.isBlank()) {
                out.add(u.trim());
            }
        }
        if (out.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "URL du serveur du répartiteur non renseignée");
        }
        return new ArrayList<>(out);
    }

    private static String host(URI u) {
        return u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
    }

    private static String why(Exception e) {
        if (e instanceof HttpConnectTimeoutException) {
            return "délai de connexion dépassé";
        }
        if (e instanceof HttpTimeoutException) {
            return "délai de réponse dépassé";
        }
        if (e instanceof ConnectException) {
            return "connexion refusée";
        }
        return e.getClass().getSimpleName();
    }

    static String messageRef() {
        byte[] b = new byte[6];
        RANDOM.nextBytes(b);
        return "IGS" + HexFormat.of().withUpperCase().formatHex(b);
    }
}
