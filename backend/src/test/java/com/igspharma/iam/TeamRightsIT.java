package com.igspharma.iam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Équipe et droits côté pharmacie : les comptes sont créés par l'équipe IGS ; le titulaire change les profils et
 * accorde ou retire des droits individuels ; un responsable délégué n'accorde que ce qu'il a et ne touche pas au titulaire.
 */
class TeamRightsIT extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;

    private String token(String username) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"tenantCode":"PH-DEMO","username":"%s","password":"demo1234","channel":"WEB"}
                """.formatted(username))).andExpect(status().isOk()).andReturn();
        return mapper.readTree(r.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private JsonNode json(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    private JsonNode user(String bearer, String username) throws Exception {
        JsonNode page = json(mvc.perform(get("/api/v1/users").param("q", username).header("Authorization", bearer))
                .andExpect(status().isOk()).andReturn());
        for (JsonNode u : page.get("content")) {
            if (username.equals(u.get("username").asText())) {
                return u;
            }
        }
        throw new AssertionError("utilisateur introuvable : " + username);
    }

    private List<String> permissionsOf(String username) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"tenantCode":"PH-DEMO","username":"%s","password":"demo1234","channel":"WEB"}
                """.formatted(username))).andExpect(status().isOk()).andReturn();
        List<String> out = new ArrayList<>();
        json(r).at("/user/permissions").forEach(p -> out.add(p.asText()));
        return out;
    }

    private String grant(String bearer, String userId, String code, boolean granted, int expected) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/users/" + userId + "/permission-overrides").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"permissionCode":"%s","granted":%s}
                        """.formatted(code, granted))).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(expected);
        return expected == 200 ? json(r).get("id").asText() : null;
    }

    @Test
    void ownerCreatesAccountsAssignsProfilesAndRights() throws Exception {
        String owner = "Bearer " + token("titulaire");

        // le titulaire crée un compte (mot de passe provisoire rendu), puis le suspend et le réactive
        String cashierRole = user(owner, "caissier").get("roles").get(0).get("id").asText();
        String username = "nouveau" + System.nanoTime() % 100000;
        MvcResult made = mvc.perform(post("/api/v1/users").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"username":"%s","firstName":"Awa","lastName":"Diop","roleIds":["%s"]}
                        """.formatted(username, cashierRole))).andReturn();
        assertThat(made.getResponse().getStatus()).as(made.getResponse().getContentAsString()).isEqualTo(201);
        JsonNode createdUser = json(made);
        assertThat(createdUser.get("temporaryPassword").asText()).isNotBlank();
        String newId = createdUser.at("/user/id").asText();
        assertThat(json(mvc.perform(post("/api/v1/users/" + newId + "/suspend").header("Authorization", owner))
                .andExpect(status().isOk()).andReturn()).get("status").asText()).isEqualTo("SUSPENDED");
        mvc.perform(post("/api/v1/users/" + newId + "/activate").header("Authorization", owner)).andExpect(status().isOk());
        // identifiant déjà pris
        assertThat(mvc.perform(post("/api/v1/users").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"username":"caissier","firstName":"A","lastName":"B","roleIds":["%s"]}
                        """.formatted(cashierRole))).andReturn().getResponse().getStatus()).isEqualTo(409);

        // catalogue des droits, pour l'écran Équipe et droits
        JsonNode catalog = json(mvc.perform(get("/api/v1/permissions").header("Authorization", owner))
                .andExpect(status().isOk()).andReturn());
        assertThat(catalog.toString()).contains("users:manage", "finance:read");

        JsonNode cashier = user(owner, "caissier");
        String cashierId = cashier.get("id").asText();
        JsonNode me = user(owner, "titulaire");
        assertThat(permissionsOf("caissier")).doesNotContain("finance:read");

        // droit accordé en plus du profil : présent à la connexion suivante, puis retiré (retour au profil)
        String ov = grant(owner, cashierId, "finance:read", true, 200);
        try {
            assertThat(permissionsOf("caissier")).contains("finance:read");
            JsonNode list = json(mvc.perform(get("/api/v1/users/" + cashierId + "/permission-overrides")
                    .header("Authorization", owner)).andExpect(status().isOk()).andReturn());
            assertThat(list.toString()).contains("finance:read");
        } finally {
            mvc.perform(delete("/api/v1/users/" + cashierId + "/permission-overrides/" + ov).header("Authorization", owner))
                    .andExpect(status().isNoContent());
        }
        assertThat(permissionsOf("caissier")).doesNotContain("finance:read");

        // ni sur son propre compte, ni sur un titulaire
        grant(owner, me.get("id").asText(), "finance:read", false, 403);
    }

    @Test
    void delegatedManagerCannotEscalateNorTouchTheOwner() throws Exception {
        String owner = "Bearer " + token("titulaire");
        String cashierId = user(owner, "caissier").get("id").asText();
        JsonNode assistant = user(owner, "assistant");
        JsonNode me = user(owner, "titulaire");
        String ownerRoleId = me.get("roles").get(0).get("id").asText();

        // le titulaire délègue la gestion de l'équipe à la caissière
        String delegation = grant(owner, cashierId, "users:manage", true, 200);
        try {
            String manager = "Bearer " + token("caissier");
            // elle n'accorde pas un droit qu'elle n'a pas
            grant(manager, assistant.get("id").asText(), "stock:reset", true, 403);
            // ni ne modifie ses propres droits
            grant(manager, cashierId, "finance:read", true, 403);
            // ni ne crée un compte titulaire
            int createOwner = mvc.perform(post("/api/v1/users").header("Authorization", manager).contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"username":"faux-titulaire","firstName":"A","lastName":"B","roleIds":["%s"]}
                            """.formatted(ownerRoleId))).andReturn().getResponse().getStatus();
            assertThat(createOwner).isEqualTo(403);
            // ni n'attribue le profil titulaire, ni ne suspend le titulaire
            int roles = mvc.perform(put("/api/v1/users/" + assistant.get("id").asText() + "/roles").header("Authorization", manager)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"roleIds\":[\"" + ownerRoleId + "\"]}"))
                    .andReturn().getResponse().getStatus();
            assertThat(roles).isEqualTo(403);
            mvc.perform(post("/api/v1/users/" + me.get("id").asText() + "/suspend").header("Authorization", manager))
                    .andExpect(status().isForbidden());
        } finally {
            mvc.perform(delete("/api/v1/users/" + cashierId + "/permission-overrides/" + delegation).header("Authorization", owner))
                    .andExpect(status().isNoContent());
        }
    }
}
