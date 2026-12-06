package com.igspharma.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.user.PlatformAuthService;
import com.igspharma.platform.user.PlatformUser;
import com.igspharma.support.IntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Console avec double authentification obligatoire (cas de la production) : un compte qui ne l'a pas encore activée
 * est prévenu à la connexion, ne peut qu'activer sa double authentification, puis accède à tout après renouvellement
 * du jeton, sans se reconnecter.
 */
@TestPropertySource(properties = "igs.security.console-mfa-required=true")
class ConsoleMfaIT extends IntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired MockMvc mvc;
    @Autowired PlatformAuthService platform;

    @Test
    void firstLoginLeadsToMandatoryTotpSetupThenFullAccess() throws Exception {
        // compte dédié : la double authentification activée ici ne doit pas gêner les autres tests
        String email = "mfa-" + System.nanoTime() + "@test.igs";
        TenantContext.run(TenantContext.system(null, null), () -> platform.create(new PlatformAuthService.CreatePlatformUserRequest(
                email, "Test MFA", PlatformUser.PlatformRole.SUPER_ADMIN, "Mfa-Test-2026!")));

        MvcResult login = mvc.perform(post("/api/console/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Mfa-Test-2026!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totpSetupRequired").value(true))
                .andExpect(jsonPath("$.user.totpSetupRequired").value(true))
                .andReturn();
        String token = body(login).get("accessToken").asText();
        Cookie refresh = login.getResponse().getCookie(AuthCookies.CONSOLE_COOKIE);
        assertThat(refresh).isNotNull();

        // tant que la double authentification n'est pas active : tout est refusé sauf l'authentification
        mvc.perform(get("/api/console/v1/dashboard").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/console/v1/auth/ping").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totpSetupRequired").value(true));

        String secret = body(mvc.perform(post("/api/console/v1/auth/totp/setup").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn()).get("secret").asText();
        String code = Totp.generate(secret, Instant.now().getEpochSecond() / 30);
        mvc.perform(post("/api/console/v1/auth/totp/confirm").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totpSetupRequired").value(false));

        // le front renouvelle le jeton : le nouveau porte la double authentification
        MvcResult renewed = mvc.perform(post("/api/console/v1/auth/refresh").cookie(refresh))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totpSetupRequired").value(false))
                .andReturn();
        mvc.perform(get("/api/console/v1/dashboard").header("Authorization", "Bearer " + body(renewed).get("accessToken").asText()))
                .andExpect(status().isOk());
    }

    private static JsonNode body(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }
}
