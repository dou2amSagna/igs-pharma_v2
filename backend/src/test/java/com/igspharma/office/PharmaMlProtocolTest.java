package com.igspharma.office;

import com.igspharma.office.PharmaMlProtocol.Item;
import com.igspharma.office.PharmaMlProtocol.Message;
import com.igspharma.office.PharmaMlProtocol.Reply;
import com.igspharma.office.PharmaMlProtocol.Settings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pharma ML (CSRP 1.0) : messages, signature Content-PharmaML reconnue sur la valeur attendue par le serveur, lecture des
 * réponses (dont la réponse réelle du serveur SODIPHARM à un identifiant officine fictif), et parcours complet contre un
 * faux serveur de répartiteur : test de connexion, puis commande et réponse ligne à ligne.
 */
class PharmaMlProtocolTest {

    private static final String KEY = "Cle-De-Test-42";
    private static final Settings SODI = new Settings("1.0", "0142400", "12", "03", "Pharmacie Él & Fils");

    /** Réponse réelle du serveur SODIPHARM (16/12/2026) à une sonde d'un officine inexistante (identifiant 0000000). */
    private static final String REAL_BAD_SIGNATURE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <CSRP_ENVELOPPE xmlns="urn:x-csrp:fr.csrp.protocole:enveloppe" Nature_Action="REP_EMISSION" Version_Protocole="1.0.0.0" Id_Logiciel="GPNC2" Version_Logiciel="1.0.0.1" Usage="T">
              <ENTETE>
                <EMETTEUR Nature="RE" Code="12" Id="03" Adresse="" />
                <RECEPTEUR Nature="OF" Code="00" Id="0000000" Adresse="TEST" />
                <REF_MESSAGE>Err:0:mxq3oq6t:2</REF_MESSAGE>
                <EN_REPONSE_A>IGSTEST1797423739895</EN_REPONSE_A>
                <DATE>2026-12-16T12:22:20</DATE>
              </ENTETE>
              <CORPS><MESSAGE_REPARTITEUR xmlns="urn:x-csrp:fr.csrp.protocole:message"><ENTETE><EMETTEUR Code_Societe="12" Id_Societe="03" /><DESTINATAIRE Id_Client="0000000" /></ENTETE><CORPS><ERREUR Statut="11" Detail="Elément de contrôle (Content-PharmaML) invalide : valeur calculée=&quot;VYa7Qyan7VZfTuLLsJiY4g==&quot;, valeur reçue=&quot;vmTzo4M8Bh8hheUm9cml" /></CORPS></MESSAGE_REPARTITEUR></CORPS>
            </CSRP_ENVELOPPE>
            """;

    private HttpServer server;
    private final List<String> received = Collections.synchronizedList(new ArrayList<>());
    private String base;

    @BeforeEach
    void startFakeServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/PharmaML/", ex -> {
            byte[] out;
            if ("GET".equals(ex.getRequestMethod())) {
                out = "ReadyForPharmaML : TEST".getBytes(StandardCharsets.UTF_8);
            } else {
                byte[] body = ex.getRequestBody().readAllBytes();
                String xml = new String(body, StandardCharsets.UTF_8);
                received.add(xml);
                // le faux répartiteur signe avec la clé devant le message (formule à reconnaître)
                String expected = PharmaMlProtocol.b64(PharmaMlProtocol.md5(KEY.getBytes(StandardCharsets.UTF_8), body));
                String got = ex.getRequestHeaders().getFirst("Content-PharmaML");
                String corps;
                if (!expected.equals(got)) {
                    corps = "<ERREUR Statut=\"11\" Detail=\"Elément de contrôle (Content-PharmaML) invalide : valeur calculée=&quot;" + expected
                            + "&quot;, valeur reçue=&quot;" + got + "&quot;\" />";
                } else if (!xml.contains("<COMMANDE")) {
                    corps = "<ERREUR Statut=\"2\" Detail=\"Message sans contenu\" />";
                } else {
                    corps = "<REPONSE_COMMANDE><LIGNE_N Num_Ligne=\"1\" Code_Produit=\"3593058\" Quantite=\"3\" Quantite_Livree=\"3\" Prix_Cession=\"1 250\" />"
                            + "<LIGNE_N Num_Ligne=\"2\" Code_Produit=\"3400935167156\" Quantite=\"5\" Quantite_Manquante=\"2\">"
                            + "<MOTIF>Rupture fabricant</MOTIF></LIGNE_N></REPONSE_COMMANDE>";
                }
                out = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><CSRP_ENVELOPPE xmlns=\"urn:x-csrp:fr.csrp.protocole:enveloppe\" "
                        + "Nature_Action=\"REP_EMISSION\" Version_Protocole=\"1.0.0.0\" Id_Logiciel=\"FAUX\" Version_Logiciel=\"1\" Usage=\"T\">"
                        + "<ENTETE /><CORPS><MESSAGE_REPARTITEUR xmlns=\"urn:x-csrp:fr.csrp.protocole:message\"><ENTETE /><CORPS>" + corps
                        + "</CORPS></MESSAGE_REPARTITEUR></CORPS></CSRP_ENVELOPPE>").getBytes(StandardCharsets.UTF_8);
            }
            ex.getResponseHeaders().add("Content-Type", "text/xml; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/PharmaML/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static PharmaMlClient client() {
        return new PharmaMlClient(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(), URI::create);
    }

    @Test
    void csrpOrderMessage() {
        Message m = PharmaMlProtocol.build(SODI, "PML-20261216-0001", List.of(new Item("3593058", "ACICLOVIR", 3),
                new Item("3400935167156", "ACTISOUFRE", 5)), false, "IGS0123456789AB", LocalDateTime.of(2026, 12, 16, 9, 5, 0));
        String x = m.xml();
        assertThat(x).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?><CSRP_ENVELOPPE xmlns=\"urn:x-csrp:fr.csrp.protocole:enveloppe\" "
                + "Nature_Action=\"REQ_EMISSION\" Version_Protocole=\"1.0.0.0\"");
        assertThat(x).contains("Usage=\"P\"", "<EMETTEUR Nature=\"OF\" Code=\"00\" Id=\"0142400\" Adresse=\"Pharmacie El &amp; Fils\" />",
                "<RECEPTEUR Nature=\"RE\" Code=\"12\" Id=\"03\" Adresse=\"\" />", "<REF_MESSAGE>IGS0123456789AB</REF_MESSAGE><DATE>2026-12-16T09:05:00</DATE>",
                "<MESSAGE_OFFICINE xmlns=\"urn:x-csrp:fr.csrp.protocole:message\"><ENTETE><EMETTEUR Nature_Partenaire=\"OF\" Id_Client=\"0142400\" />"
                        + "<DESTINATAIRE Nature_Partenaire=\"RE\" Code_Societe=\"12\" Id_Societe=\"03\" /></ENTETE>",
                "<COMMANDE Ref_Cde_Client=\"PML-20261216-0001\"><NORMALE>"
                        + "<LIGNE_N Num_Ligne=\"1\" Type_Codification=\"CIP39\" Code_Produit=\"3593058\" Quantite=\"3\" />"
                        + "<LIGNE_N Num_Ligne=\"2\" Type_Codification=\"EAN13\" Code_Produit=\"3400935167156\" Quantite=\"5\" /></NORMALE></COMMANDE>");
        assertThat(m.inner()).startsWith("<MESSAGE_OFFICINE").endsWith("</MESSAGE_OFFICINE>");
        // sonde : usage « T », rien n'est commandé
        Message probe = PharmaMlProtocol.build(SODI, "", List.of(), true, "IGS1", LocalDateTime.of(2026, 12, 16, 9, 5));
        assertThat(probe.xml()).contains("Usage=\"T\"", "<CORPS></CORPS>").doesNotContain("COMMANDE");
        // 3.0 : enveloppe SRP et lignes LIGNE_CDE
        Message v3 = PharmaMlProtocol.build(new Settings("3.0", "425", "5", "25", "Ph"), "R1", List.of(new Item("0072216", "t1", 1)), false, "I1",
                LocalDateTime.of(2026, 1, 1, 0, 0));
        assertThat(v3.xml()).contains("<SRP_ENVELOPPE xmlns=\"urn:x-srp:fr.srp.protocole:enveloppe-v30\"", "Id_Officine=\"425\"",
                "<LIGNE_CDE Num_Ligne=\"1\" Type_Codification=\"CIP/ACL7\" Code_Produit=\"0072216\" Designation=\"t1\" Quantite=\"1\"");
        assertThat(PharmaMlProtocol.usableCode("3593058")).isEqualTo("3593058");
        assertThat(PharmaMlProtocol.usableCode("3400 9351 67156")).isEqualTo("3400935167156");
        assertThat(PharmaMlProtocol.usableCode("ABC12")).isNull();
    }

    @Test
    void everyCandidateSignatureIsRecognised() {
        Message m = PharmaMlProtocol.build(SODI, "", List.of(), true, "IGS1", LocalDateTime.of(2026, 12, 16, 9, 5));
        for (String key : List.of(KEY, "0a1b2c3d4e5f60718293a4b5c6d7e8f9", "c2VjcmV0LWtleQ==")) {
            for (String f : PharmaMlProtocol.formulas(true)) {
                String v = PharmaMlProtocol.sign(f, m, key);
                if (v == null) {
                    continue; // formule sans objet pour cette clé (clé non hexadécimale…)
                }
                String found = PharmaMlProtocol.detect(v, m, key);
                assertThat(found).as(f + " / " + key).isNotNull();
                assertThat(PharmaMlProtocol.sign(found, m, key)).isEqualTo(v);
            }
        }
        assertThat(PharmaMlProtocol.detect("AAAAAAAAAAAAAAAAAAAAAA==", m, KEY)).isNull();
        assertThat(PharmaMlProtocol.label("key+body:all:utf8")).isEqualTo("MD5(clé + message)");
    }

    @Test
    void readsRealSodipharmReplyAndRefusesExternalEntities() {
        Reply r = PharmaMlProtocol.read(REAL_BAD_SIGNATURE.strip().getBytes(StandardCharsets.UTF_8));
        assertThat(r.pharmaMl()).isTrue();
        assertThat(r.statut()).isEqualTo("11");
        assertThat(r.expected()).isEqualTo("VYa7Qyan7VZfTuLLsJiY4g==");
        assertThat(r.refused()).isTrue();
        // erreur d'enveloppe
        Reply env = PharmaMlProtocol.read(("<CSRP_ENVELOPPE xmlns=\"urn:x-csrp:fr.csrp.protocole:enveloppe\"><CORPS><ERREUR Description_libre=\"Enveloppe invalide\"/>"
                + "</CORPS></CSRP_ENVELOPPE>").getBytes(StandardCharsets.UTF_8));
        assertThat(env.statut()).isEqualTo("?");
        assertThat(env.detail()).isEqualTo("Enveloppe invalide");
        // DTD et entité externe : document refusé, rien n'est lu
        Reply xxe = PharmaMlProtocol.read(("<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<CSRP_ENVELOPPE><CORPS>&x;</CORPS></CSRP_ENVELOPPE>").getBytes(StandardCharsets.UTF_8));
        assertThat(xxe.pharmaMl()).isFalse();
        assertThat(xxe.detail()).doesNotContain("root:");
        // page HTML (mauvaise URL)
        assertThat(PharmaMlProtocol.read("<html><body>Not found</body></html>".getBytes(StandardCharsets.UTF_8)).pharmaMl()).isFalse();
    }

    @Test
    void connectionTestRecognisesTheSignatureThenOrderGetsLineByLineAnswer() {
        PharmaMlClient c = client();
        // sans clé : refus de signature expliqué, aucune formule retenue
        PharmaMlClient.Outcome noKey = c.test(SODI, new PharmaMlClient.Access(null, null, "", null), List.of(base));
        assertThat(noKey.ok()).isFalse();
        assertThat(noKey.info()).contains("serveur prêt", "enregistrez la clé secrète");
        assertThat(noKey.sig()).isNull();

        // avec la clé : 1er essai MD5(message + clé) refusé, formule reconnue sur la valeur attendue, confirmée au 2e essai
        received.clear();
        PharmaMlClient.Outcome ok = c.test(SODI, new PharmaMlClient.Access(null, null, KEY, null), List.of(base, base));
        assertThat(ok.ok()).as(ok.info()).isTrue();
        assertThat(ok.sig()).isEqualTo("key+body:all:utf8");
        assertThat(ok.info()).contains("signature acceptée (MD5(clé + message))");
        assertThat(received).hasSize(2).allMatch(x -> !x.contains("<COMMANDE"));
        assertThat(ok.req()).contains("Usage=\"T\"");

        // commande avec la formule connue : une seule requête, réponse ligne à ligne
        received.clear();
        List<Item> items = List.of(new Item("3593058", "ACICLOVIR", 3), new Item("3400935167156", "ACTISOUFRE", 5), new Item("3364062", "ADVIL", 1));
        PharmaMlClient.Outcome order = c.order(SODI, new PharmaMlClient.Access(null, null, KEY, ok.sig()), List.of(base), "PML-1", items);
        assertThat(order.ok()).as(order.info()).isTrue();
        assertThat(received).hasSize(1);
        assertThat(order.lines()).hasSize(3);
        assertThat(order.lines().get(0)).isEqualTo(new PharmaMlService.LineAnswer("ok", 3, 3, 1250, ""));
        assertThat(order.lines().get(1).st()).isEqualTo("part");
        assertThat(order.lines().get(1).served()).isEqualTo(3);
        assertThat(order.lines().get(1).note()).isEqualTo("Rupture fabricant");
        assertThat(order.lines().get(2).st()).isEqualTo("attente");

        // formule inconnue : reconnue d'abord par des messages de test, puis la commande part une fois
        received.clear();
        PharmaMlClient.Outcome fresh = c.order(SODI, new PharmaMlClient.Access(null, null, KEY, null), List.of(base), "PML-2", items);
        assertThat(fresh.ok()).isTrue();
        assertThat(fresh.sig()).isEqualTo("key+body:all:utf8");
        assertThat(received.stream().filter(x -> x.contains("<COMMANDE")).count()).isEqualTo(1);

        // mauvaise clé : la commande ne part pas
        received.clear();
        PharmaMlClient.Outcome bad = c.order(SODI, new PharmaMlClient.Access(null, null, "autre-cle", null), List.of(base), "PML-3", items);
        assertThat(bad.ok()).isFalse();
        assertThat(bad.sent()).isFalse();
        assertThat(bad.info()).startsWith("Commande non envoyée");
        assertThat(received).noneMatch(x -> x.contains("<COMMANDE"));
    }

    @Test
    void backupUrlOnlyWhenTheMainOneRefusesTheConnection() throws IOException {
        int closed;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = s.getLocalPort();
        }
        String down = "http://127.0.0.1:" + closed + "/PharmaML/";
        PharmaMlClient.Outcome o = client().order(SODI, new PharmaMlClient.Access(null, null, KEY, "key+body:all:utf8"), List.of(down, base), "PML-4",
                List.of(new Item("3593058", "ACICLOVIR", 3)));
        assertThat(o.ok()).as(o.info()).isTrue();
        assertThat(received).hasSize(1);
        PharmaMlClient.Outcome test = client().test(SODI, new PharmaMlClient.Access(null, null, KEY, "key+body:all:utf8"), List.of(down, base));
        assertThat(test.ok()).isTrue();
        assertThat(test.info()).contains("injoignable", "serveur prêt");
    }
}
