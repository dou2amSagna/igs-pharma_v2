package com.igspharma.dico;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * IGS Dico réglé par la console : formule de la pharmacie (Pro d'office), formule propre d'un utilisateur,
 * suspension de l'utilisateur puis de la pharmacie (motif affiché), échéance passée = Gratuit, niveau d'un contenu
 * changé puis rendu, droits de la console (commercial oui, support non), trace dans l'audit avec la pharmacie.
 */
class DicoAccessIT extends IntegrationTest {

    @Autowired TenantAdminService tenantAdmin;
    @Autowired TenantRepository tenants;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;

    private String console(String role) {
        return "Bearer " + jwt.issue(JwtService.AUD_CONSOLE, UUID.randomUUID(),
                Map.of(Claims.PLATFORM_ROLE, role, "mfa", true, Claims.NAME, "Console " + role)).value();
    }

    private JsonNode call(String method, String url, String token, String body, int expected) throws Exception {
        var req = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), url)
                .header("Authorization", token).contentType("application/json");
        if (body != null) {
            req.content(body);
        }
        MockHttpServletResponse res = mvc.perform(req).andReturn().getResponse();
        assertThat(res.getStatus()).as(method + " " + url + " : " + res.getContentAsString()).isEqualTo(expected);
        String s = res.getContentAsString();
        return s.isBlank() ? null : json.readTree(s);
    }

    @Test
    void consoleControlsPharmacyUserAndContentAccess() throws Exception {
        Tenant tenant = TenantContext.call(TenantContext.system(null, null), () -> {
            tenantAdmin.create(new TenantDtos.CreateTenantRequest("PH-DICO-0001", new TenantDtos.TenantInfoRequest(
                    "Pharmacie Dico", null, null, null, null, null, null, null, "Dakar", null, null, null, null, null,
                    null, null), null, null, null, null, null, null, null,
                    new TenantDtos.OwnerRequest("titulaire", "Awa", "Dico", null, null)));
            return tenants.findByCodeIgnoreCase("PH-DICO-0001").orElseThrow();
        });
        UUID tid = tenant.getId();
        UUID traineeId = UUID.randomUUID();
        UUID helperId = UUID.randomUUID();
        TenantContext.call(TenantContext.system(tid, tenant.getCode()), () -> {
            jdbc.update("insert into users (id, tenant_id, username, first_name, last_name, password_hash) values (?, ?, 'assistant.dico', 'Moussa', 'Dico', 'x')",
                    helperId, tid);
            jdbc.update("insert into users (id, tenant_id, username, first_name, last_name, password_hash) values (?, ?, 'stagiaire.dico', 'Fatou', 'Dico', 'x')",
                    traineeId, tid);
            return null;
        });
        String trainee = TestTokens.app(jwt, tid, tenant.getCode(), traineeId, List.of());
        String helper = TestTokens.app(jwt, tid, tenant.getCode(), helperId, List.of());
        String admin = console("SUPER_ADMIN");
        String base = "/api/console/v1/dico";

        // sans réglage : formule Pro d'office, aucun contenu changé
        JsonNode a = call("GET", "/api/v1/dico/access", trainee, null, 200);
        assertThat(a.get("enabled").asBoolean()).isTrue();
        assertThat(a.get("plan").asText()).isEqualTo("PRO");
        assertThat(a.get("level").asInt()).isEqualTo(2);
        assertThat(a.get("contentAccess").size()).isZero();

        // formule de la pharmacie : Premium (le commercial peut la régler, pas le support)
        call("PUT", base + "/tenants/" + tid, console("SUPPORT"), "{\"plan\":\"PREMIUM\",\"suspended\":false}", 403);
        JsonNode row = call("PUT", base + "/tenants/" + tid, console("SALES"), "{\"plan\":\"PREMIUM\",\"suspended\":false}", 200);
        assertThat(row.get("plan").asText()).isEqualTo("PREMIUM");
        assertThat(row.get("configured").asBoolean()).isTrue();
        assertThat(call("GET", "/api/v1/dico/access", trainee, null, 200).get("level").asInt()).isEqualTo(1);

        // formule propre d'un utilisateur : Pro pour l'assistant, la pharmacie reste en Premium
        JsonNode u = call("PUT", base + "/tenants/" + tid + "/users/" + helperId, admin, "{\"plan\":\"PRO\",\"suspended\":false}", 200);
        assertThat(u.get("effectivePlan").asText()).isEqualTo("PRO");
        assertThat(call("GET", "/api/v1/dico/access", helper, null, 200).get("plan").asText()).isEqualTo("PRO");
        assertThat(call("GET", "/api/v1/dico/access", trainee, null, 200).get("plan").asText()).isEqualTo("PREMIUM");

        // utilisateur suspendu
        call("PUT", base + "/tenants/" + tid + "/users/" + traineeId, admin, "{\"plan\":null,\"suspended\":true}", 200);
        a = call("GET", "/api/v1/dico/access", trainee, null, 200);
        assertThat(a.get("enabled").asBoolean()).isFalse();
        assertThat(a.get("reason").asText()).isEqualTo("USER_SUSPENDED");
        JsonNode users = call("GET", base + "/tenants/" + tid + "/users", admin, null, 200);
        assertThat(users.findValues("username").stream().map(JsonNode::asText)).contains("assistant.dico", "stagiaire.dico", "titulaire");
        // un utilisateur d'une autre pharmacie n'est pas réglable ici
        call("PUT", base + "/tenants/" + tid + "/users/" + UUID.randomUUID(), admin, "{\"plan\":\"PRO\",\"suspended\":false}", 404);

        // pharmacie suspendue : motif affiché, même pour l'utilisateur en Pro
        call("PUT", base + "/tenants/" + tid, admin, "{\"plan\":\"PRO\",\"suspended\":true,\"reason\":\"Retard de paiement\"}", 200);
        a = call("GET", "/api/v1/dico/access", helper, null, 200);
        assertThat(a.get("enabled").asBoolean()).isFalse();
        assertThat(a.get("reason").asText()).isEqualTo("PHARMACY_SUSPENDED");
        assertThat(a.get("message").asText()).contains("Retard de paiement");

        // échéance passée : contenus gratuits seulement
        String yesterday = LocalDate.now().minusDays(1).toString();
        call("PUT", base + "/tenants/" + tid, admin, "{\"plan\":\"PRO\",\"suspended\":false,\"expiresOn\":\"" + yesterday + "\"}", 200);
        a = call("GET", "/api/v1/dico/access", helper, null, 200);
        assertThat(a.get("enabled").asBoolean()).isTrue();
        assertThat(a.get("plan").asText()).isEqualTo("FREE");
        assertThat(a.get("expired").asBoolean()).isTrue();
        assertThat(a.get("message").asText()).contains("a pris fin");

        // niveau d'un contenu changé puis rendu (le support ne peut pas, l'administrateur oui)
        call("PUT", base + "/contents/C12", console("SUPPORT"), "{\"access\":\"PRO\"}", 403);
        call("PUT", base + "/contents/C12", admin, "{\"access\":\"PRO\",\"title\":\"Les antibiotiques\",\"kind\":\"cours\"}", 200);
        call("PUT", base + "/contents/bad%20id", admin, "{\"access\":\"PRO\"}", 400);
        assertThat(call("GET", "/api/v1/dico/access", helper, null, 200).get("contentAccess").get("C12").asText()).isEqualTo("PRO");
        JsonNode overview = call("GET", base, admin, null, 200);
        assertThat(overview.get("contents").findValues("contentId").stream().map(JsonNode::asText)).contains("C12");
        assertThat(overview.get("tenants").findValues("code").stream().map(JsonNode::asText)).contains("PH-DICO-0001");
        call("DELETE", base + "/contents/C12", admin, null, 204);
        assertThat(call("GET", "/api/v1/dico/access", helper, null, 200).get("contentAccess").has("C12")).isFalse();

        // trace dans l'audit, rattachée à la pharmacie (colonne Pharmacie du journal de la console)
        JsonNode audit = call("GET", "/api/console/v1/audit?tenantId=" + tid + "&action=DICO_PHARMACY_ACCESS_UPDATED", admin, null, 200);
        assertThat(audit.get("content").size()).isGreaterThanOrEqualTo(3);
        assertThat(audit.get("content").get(0).get("tenantId").asText()).isEqualTo(tid.toString());
        assertThat(audit.get("content").get(0).get("createdAt").asText()).isNotBlank();
    }

    @Test
    void ruleOrder() {
        LocalDate today = LocalDate.of(2026, 12, 24);
        assertThat(DicoAccessService.effective(null, false, null, null, false, today).plan()).isEqualTo(DicoAccessService.Plan.PRO);
        assertThat(DicoAccessService.effective(DicoAccessService.Plan.FREE, false, null, DicoAccessService.Plan.PRO, false, today).plan())
                .isEqualTo(DicoAccessService.Plan.PRO);
        assertThat(DicoAccessService.effective(DicoAccessService.Plan.PRO, false, today, null, false, today).plan())
                .as("échéance le jour même : encore valable").isEqualTo(DicoAccessService.Plan.PRO);
        assertThat(DicoAccessService.effective(DicoAccessService.Plan.PRO, false, today.minusDays(1), DicoAccessService.Plan.PRO, false, today).plan())
                .isEqualTo(DicoAccessService.Plan.FREE);
        assertThat(DicoAccessService.effective(DicoAccessService.Plan.PRO, true, null, DicoAccessService.Plan.PRO, false, today).reason())
                .isEqualTo("PHARMACY_SUSPENDED");
        assertThat(DicoAccessService.effective(DicoAccessService.Plan.PRO, false, null, null, true, today).enabled()).isFalse();
    }
}
