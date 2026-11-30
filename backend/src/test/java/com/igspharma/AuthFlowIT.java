package com.igspharma;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.support.IntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Connexion, rotation du jeton de renouvellement, détection de réutilisation, droits et canal mobile. */
class AuthFlowIT extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;

    private MvcResult login(String username, String password, String channel) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantCode":"PH-DEMO","username":"%s","password":"%s","channel":"%s"}
                                """.formatted(username, password, channel)))
                .andReturn();
    }

    private static String token(MvcResult r) throws Exception {
        return new ObjectMapper().readTree(r.getResponse().getContentAsString()).get("accessToken").asText();
    }

    @Test
    void refreshRotatesAndReuseRevokesTheSession() throws Exception {
        MvcResult login = login("titulaire", "demo1234", "WEB");
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        Cookie first = login.getResponse().getCookie("igs_rt");
        assertThat(first).isNotNull();
        assertThat(first.isHttpOnly()).isTrue();

        MvcResult refreshed = mvc.perform(post("/api/v1/auth/refresh").cookie(first))
                .andExpect(status().isOk()).andReturn();
        Cookie second = refreshed.getResponse().getCookie("igs_rt");
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        mvc.perform(post("/api/v1/auth/refresh").cookie(first))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_REUSED"));
        mvc.perform(post("/api/v1/auth/refresh").cookie(second))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordIsRejectedWithoutDetails() throws Exception {
        MvcResult r = login("titulaire", "mauvais", "WEB");
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        JsonNode body = mapper.readTree(r.getResponse().getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
        assertThat(body.has("trace")).isFalse();
        assertThat(body.get("requestId")).isNotNull();
    }

    @Test
    void permissionsAndMobileChannelAreEnforced() throws Exception {
        String titulaire = token(login("titulaire", "demo1234", "WEB"));
        mvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + titulaire)).andExpect(status().isOk());

        String caissier = token(login("caissier", "demo1234", "WEB"));
        mvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + caissier))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Sur mobile, le titulaire n'a que les droits autorisés sur ce canal
        MvcResult mobile = login("titulaire", "demo1234", "MOBILE");
        JsonNode perms = mapper.readTree(mobile.getResponse().getContentAsString()).at("/user/permissions");
        assertThat(perms.toString()).contains("pos:sell", "inventory:count").doesNotContain("users:manage", "finance:read");
        mvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + token(mobile)))
                .andExpect(status().isForbidden());
    }

    @Test
    void anonymousAccessIsRefused() throws Exception {
        mvc.perform(get("/api/v1/catalog/products")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(get("/api/console/v1/dashboard")).andExpect(status().isUnauthorized());
    }

    @Test
    void consoleDashboardAnswersForThePlatformAdmin() throws Exception {
        MvcResult login = mvc.perform(post("/api/console/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"admin@test.igs","password":"Admin@12345"}
                        """)).andExpect(status().isOk()).andReturn();
        mvc.perform(get("/api/console/v1/dashboard").header("Authorization", "Bearer " + token(login)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers").isNumber())
                .andExpect(jsonPath("$.syncConflictsByTenant").exists());
    }

    @Test
    void tenantTokenCannotCallTheConsole() throws Exception {
        String titulaire = token(login("titulaire", "demo1234", "WEB"));
        mvc.perform(get("/api/console/v1/dashboard").header("Authorization", "Bearer " + titulaire))
                .andExpect(status().isUnauthorized());
    }
}
