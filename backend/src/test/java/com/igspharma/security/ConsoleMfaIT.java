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

    /**
     * Codes par défaut : ouvrent la console à tout compte (enrôlé ou non), la session les garde au renouvellement ;
     * changer d'appareil redemande le mot de passe et laisse l'ancien valable jusqu'au premier code du nouveau.
     */
    @Test
    void defaultCodesReEnrollmentAndReset() throws Exception {
        String admin = account(PlatformUser.PlatformRole.SUPER_ADMIN);
        String member = account(PlatformUser.PlatformRole.SUPPORT);
        String adminToken = login(admin, null, 200).get("accessToken").asText();
        String secret = enroll(adminToken, null);
        adminToken = login(admin, totp(secret), 200).get("accessToken").asText();
        JsonNode codes = send("/platform-users/default-codes/view", adminToken, "{}", 200).get("codes");
        assertThat(codes).hasSize(4);
        for (JsonNode c : codes) {
            assertThat(c.asText()).matches("\\d{6}");
        }

        // membre jamais enrôlé, sans téléphone : le code par défaut suffit, y compris après renouvellement du jeton
        MvcResult first = mvc.perform(post("/api/console/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(credentials(member, null))).andExpect(status().isOk()).andReturn();
        String limited = body(first).get("accessToken").asText();
        send("/auth/totp/default-code", limited, "{\"code\":\"abc\"}", 400);
        send("/auth/totp/default-code", limited, "{\"code\":\"" + codes.get(3).asText() + "\"}", 200);
        MvcResult renewed = mvc.perform(post("/api/console/v1/auth/refresh").cookie(first.getResponse().getCookie(AuthCookies.CONSOLE_COOKIE)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totpSetupRequired").value(false)).andReturn();
        String open = body(renewed).get("accessToken").asText();
        mvc.perform(get("/api/console/v1/dashboard").header("Authorization", "Bearer " + open)).andExpect(status().isOk());
        mvc.perform(get("/api/console/v1/auth/ping").header("Authorization", "Bearer " + open))
                .andExpect(jsonPath("$.totpSetupRequired").value(false)).andExpect(jsonPath("$.totpEnabled").value(false));
        send("/platform-users/default-codes/view", open, "{}", 403);
        assertThat(login(member, codes.get(0).asText(), 200).get("defaultCode").asBoolean()).isTrue();

        // compte enrôlé sans son téléphone : code par défaut, puis nouvel appareil (mot de passe redemandé)
        JsonNode lost = login(admin, codes.get(1).asText(), 200);
        String lostToken = lost.get("accessToken").asText();
        send("/auth/totp/setup", lostToken, "{}", 400);
        send("/auth/totp/setup", lostToken, "{\"password\":\"faux\"}", 400);
        String pending = send("/auth/totp/setup", lostToken, "{\"password\":\"Mfa-Test-2026!\"}", 200).get("secret").asText();
        login(admin, totp(secret), 200); // l'ancien appareil marche encore
        send("/auth/totp/confirm", lostToken, "{\"code\":\"" + totp(pending) + "\"}", 200);
        login(admin, totp(secret), 401);
        adminToken = login(admin, totp(pending), 200).get("accessToken").asText();

        // renouvellement des codes et remise à zéro d'un membre
        String old = codes.get(2).asText();
        JsonNode fresh = send("/platform-users/default-codes/renew", adminToken, "{}", 200).get("codes");
        if (!fresh.toString().contains(old)) {
            login(admin, old, 401);
        }
        enroll(login(member, null, 200).get("accessToken").asText(), null);
        login(member, null, 401);
        String memberId = null;
        for (JsonNode u : body(mvc.perform(get("/api/console/v1/platform-users").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andReturn())) {
            memberId = u.get("email").asText().equals(member) ? u.get("id").asText() : memberId;
        }
        send("/platform-users/" + memberId + "/totp/reset", adminToken, "{}", 200);
        assertThat(login(member, null, 200).get("totpSetupRequired").asBoolean()).isTrue();
    }

    private String account(PlatformUser.PlatformRole role) {
        String email = "mfa-" + System.nanoTime() + "@test.igs";
        TenantContext.run(TenantContext.system(null, null), () -> platform.create(new PlatformAuthService.CreatePlatformUserRequest(
                email, "Test MFA", role, "Mfa-Test-2026!")));
        return email;
    }

    private static String credentials(String email, String code) {
        return "{\"email\":\"" + email + "\",\"password\":\"Mfa-Test-2026!\"" + (code == null ? "" : ",\"totpCode\":\"" + code + "\"") + "}";
    }

    private JsonNode login(String email, String code, int expected) throws Exception {
        return body(mvc.perform(post("/api/console/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials(email, code)))
                .andExpect(status().is(expected)).andReturn());
    }

    private JsonNode send(String path, String token, String json, int expected) throws Exception {
        return body(mvc.perform(post("/api/console/v1" + path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().is(expected)).andReturn());
    }

    private String enroll(String token, String password) throws Exception {
        String secret = send("/auth/totp/setup", token, password == null ? "{}" : "{\"password\":\"" + password + "\"}", 200).get("secret").asText();
        send("/auth/totp/confirm", token, "{\"code\":\"" + totp(secret) + "\"}", 200);
        return secret;
    }

    private static String totp(String secret) {
        return Totp.generate(secret, Instant.now().getEpochSecond() / 30);
    }

    private static JsonNode body(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }
}
