package com.igspharma;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Supervision des postes (droit {@code supervision:access}, titulaire par défaut) et origine de l'argent des dépenses
 * (V33) : signal des postes, ordres remis une seule fois, caméras ; dépenses prises sur le fond de roulement, Wave ou
 * Orange Money, les versements.
 */
class SupervisionIT extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired PlatformTransactionManager txManager;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private Tenant demo;
    private final Map<String, String> tokens = new HashMap<>();

    record Res(int status, JsonNode body) {
        boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        for (String username : List.of("titulaire", "caissier")) {
            as(() -> new TransactionTemplate(txManager).execute(s -> {
                var u = users.findByUsernameIgnoreCase(username).orElseThrow();
                tokens.put(username, TestTokens.app(jwtService, demo.getId(), demo.getCode(), u.getId(),
                        new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB))));
                return null;
            }));
        }
    }

    private <T> T as(Supplier<T> action) {
        return TenantContext.asTenant(demo.getId(), null, action::get);
    }

    private Res call(String method, String path, String who, Object body) throws Exception {
        MockHttpServletRequestBuilder rq = request(HttpMethod.valueOf(method), path);
        if (who != null) {
            rq.header("Authorization", tokens.get(who));
        }
        rq.header("User-Agent", "Mozilla/5.0 (Windows NT 10.0) Chrome/130.0");
        if (body != null) {
            rq.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MvcResult r = mvc.perform(rq).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Res(r.getResponse().getStatus(), text.isBlank() || !text.trim().matches("^[\\[{\"].*")
                ? json.nullNode() : json.readTree(text));
    }

    @Test
    void stationsCommandsAndCameras() throws Exception {
        String key = "it-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> hb = Map.of("stationKey", key, "name", "Caisse IT", "page", "Point de vente", "version", "test",
                "printer", "Ticket 80 mm", "drawer", "Imprimante", "cash", "Ouverte");

        // tout utilisateur connecté signale son poste ; aucun ordre en attente
        Res first = call("POST", "/api/v1/workstation/heartbeat", "caissier", hb);
        assertThat(first.ok()).as("signal %s", first).isTrue();
        String stationId = first.body().path("stationId").asText();
        assertThat(stationId).isNotBlank();
        assertThat(first.body().path("command").isNull() || first.body().path("command").isMissingNode()).isTrue();

        // la supervision demande le droit : refusée au caissier, ouverte au titulaire
        assertThat(call("GET", "/api/v1/supervision/stations", "caissier", null).status()).isEqualTo(403);
        Res list = call("GET", "/api/v1/supervision/stations", "titulaire", null);
        assertThat(list.ok()).as("postes %s", list).isTrue();
        JsonNode row = null;
        for (JsonNode p : list.body()) {
            if (stationId.equals(p.path("id").asText())) {
                row = p;
            }
        }
        assertThat(row).isNotNull();
        assertThat(row.path("online").asBoolean()).isTrue();
        assertThat(row.path("page").asText()).isEqualTo("Point de vente");
        assertThat(row.path("printer").asText()).isEqualTo("Ticket 80 mm");

        // lien de prise en main : uniquement Chrome Remote Desktop
        assertThat(call("PUT", "/api/v1/supervision/stations/" + stationId, "titulaire",
                Map.of("name", "Caisse 1", "remoteUrl", "https://exemple.com/x")).status()).isEqualTo(400);
        Res upd = call("PUT", "/api/v1/supervision/stations/" + stationId, "titulaire",
                Map.of("name", "Caisse 1", "remoteUrl", "https://remotedesktop.google.com/access/session/abc"));
        assertThat(upd.ok()).as("lien %s", upd).isTrue();

        // message : remis au poste au signal suivant, une seule fois
        assertThat(call("POST", "/api/v1/supervision/stations/" + stationId + "/command", "titulaire",
                Map.of("action", "MESSAGE")).status()).isEqualTo(400);
        Res cmd = call("POST", "/api/v1/supervision/stations/" + stationId + "/command", "titulaire",
                Map.of("action", "MESSAGE", "text", "Merci de ranger la réserve"));
        assertThat(cmd.ok()).as("ordre %s", cmd).isTrue();
        Res next = call("POST", "/api/v1/workstation/heartbeat", "caissier", hb);
        assertThat(next.body().at("/command/action").asText()).isEqualTo("MESSAGE");
        assertThat(next.body().at("/command/text").asText()).isEqualTo("Merci de ranger la réserve");
        assertThat(next.body().path("name").asText()).isEqualTo("Caisse 1");
        Res again = call("POST", "/api/v1/workstation/heartbeat", "caissier", hb);
        assertThat(again.body().path("command").isNull() || again.body().path("command").isMissingNode()).isTrue();

        // les ouvertures et les ordres sont tracés
        assertThat(call("POST", "/api/v1/supervision/log?view=postes", "titulaire", null).ok()).isTrue();
        Integer audited = as(() -> jdbc.queryForObject(
                "select count(*) from audit_log where action in ('WORKSTATION_COMMAND','SUPERVISION_OPENED') and created_at > now() - interval '5 minutes'",
                Integer.class));
        assertThat(audited).isGreaterThanOrEqualTo(2);

        // caméras : kit de 8 en simulation, puis une caméra MJPEG (adresse http obligatoire)
        Res kit = call("POST", "/api/v1/supervision/cameras/kit", "titulaire", Map.of("source", "DEMO"));
        assertThat(kit.ok()).as("kit %s", kit).isTrue();
        assertThat(kit.body().size()).isEqualTo(8);
        assertThat(call("POST", "/api/v1/supervision/cameras", "titulaire",
                Map.of("name", "Entrée", "kind", "MJPEG", "url", "rtsp://192.168.1.10/live")).status()).isEqualTo(400);
        Res cam = call("POST", "/api/v1/supervision/cameras", "titulaire",
                Map.of("name", "Entrée bis", "location", "Porte", "kind", "MJPEG", "url", "http://192.168.1.10/video.mjpg"));
        assertThat(cam.ok()).as("caméra %s", cam).isTrue();
        assertThat(call("GET", "/api/v1/supervision/cameras", "titulaire", null).body().size()).isEqualTo(9);
        assertThat(call("GET", "/api/v1/supervision/cameras", "caissier", null).status()).isEqualTo(403);
        assertThat(call("DELETE", "/api/v1/supervision/cameras/" + cam.body().path("id").asText(), "titulaire", null).ok()).isTrue();

        // poste retiré
        assertThat(call("DELETE", "/api/v1/supervision/stations/" + stationId, "titulaire", null).ok()).isTrue();
    }

    @Test
    void expensesFromWorkingCapitalMobileMoneyAndDeposits() throws Exception {
        Res cats = call("GET", "/api/v1/finance/expense-categories", "titulaire", null);
        assertThat(cats.ok()).isTrue();
        String code = "IT_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Res cat = call("POST", "/api/v1/finance/expense-categories", "titulaire",
                Map.of("code", code, "label", "Transport IT " + code, "kind", "OPERATING"));
        assertThat(cat.ok()).as("catégorie %s", cat).isTrue();
        String catId = cat.body().path("id").asText();
        String today = LocalDate.now().toString();

        Res wave = call("POST", "/api/v1/finance/expenses", "titulaire", Map.of("expenseDate", today, "categoryId", catId,
                "label", "Course taxi livraison", "beneficiary", "Taxi", "amount", 2500, "paymentMethod", "WAVE", "paidFrom", "MOBILE_MONEY"));
        assertThat(wave.ok()).as("dépense Wave %s", wave).isTrue();
        assertThat(wave.body().path("paidFrom").asText()).isEqualTo("MOBILE_MONEY");

        // compte mobile : seulement Wave, Orange Money ou Free Money
        assertThat(call("POST", "/api/v1/finance/expenses", "titulaire", Map.of("expenseDate", today, "categoryId", catId,
                "label", "Mauvais mode", "amount", 1000, "paymentMethod", "CASH", "paidFrom", "MOBILE_MONEY")).status()).isEqualTo(400);

        Res fdr = call("POST", "/api/v1/finance/expenses", "titulaire", Map.of("expenseDate", today, "categoryId", catId,
                "label", "Réparation climatiseur", "amount", 15000, "paymentMethod", "CASH", "paidFrom", "WORKING_CAPITAL"));
        assertThat(fdr.ok()).as("fond de roulement %s", fdr).isTrue();
        Res dep = call("POST", "/api/v1/finance/expenses", "titulaire", Map.of("expenseDate", today, "categoryId", catId,
                "label", "Achat fournitures", "amount", 4000, "paymentMethod", "ORANGE_MONEY", "paidFrom", "DEPOSITS"));
        assertThat(dep.ok()).as("versements %s", dep).isTrue();

        // un caissier sans droit finance ne peut prendre que dans le tiroir
        assertThat(call("POST", "/api/v1/finance/expenses", "caissier", Map.of("expenseDate", today, "categoryId", catId,
                "label", "Hors tiroir", "amount", 1000, "paymentMethod", "CASH", "paidFrom", "WORKING_CAPITAL")).status()).isIn(400, 403);

        // catégorie renommée puis désactivée
        Res ren = call("PUT", "/api/v1/finance/expense-categories/" + catId, "titulaire",
                Map.of("code", code, "label", "Transport et livraisons " + code, "kind", "OPERATING", "active", false));
        assertThat(ren.ok()).as("catégorie modifiée %s", ren).isTrue();
        assertThat(ren.body().path("active").asBoolean()).isFalse();
    }
}
