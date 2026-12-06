package com.igspharma.migration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Sonde locale (base jetable) : reprise réelle appliquée, puis chaque écran de la pharmacie (GET /api/v1/**) appelé avec
 * toutes les permissions, listes par pages de 100 et chaque fiche ouverte. Erreurs dans {@code target/ecrans-apres-reprise.txt}.
 */
@EnabledIfEnvironmentVariable(named = "PILLTRACK_ZIP", matches = ".+")
class PilltrackScreensProbeIT extends IntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired PilltrackMigrationService migration;
    @Autowired TenantRepository tenants;
    @Autowired TenantAdminService tenantAdmin;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    @Test
    void everyScreenAfterARealImport() throws Exception {
        byte[] zip = Files.readAllBytes(Path.of(System.getenv("PILLTRACK_ZIP")));
        Tenant t = tenants.findByCodeIgnoreCase("PH-PT-ECRANS").orElseGet(() -> {
            TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                    new TenantDtos.CreateTenantRequest("PH-PT-ECRANS", new TenantDtos.TenantInfoRequest("Sonde écrans",
                            null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                            null, null, null, null, null, null, null,
                            new TenantDtos.OwnerRequest("titulaire", "Titulaire", "Sonde", null, null))));
            return tenants.findByCodeIgnoreCase("PH-PT-ECRANS").orElseThrow();
        });
        TenantContext.asTenant(t.getId(), t.getCode(), () -> migration.run(zip, new PilltrackMigrationService.Options(true, true, false,
                "WAVE", PilltrackMigrationService.Options.parseUnitFixes(System.getenv("PILLTRACK_UNIT_FIXES")))));
        List<String> perms = jdbc.queryForList("select code from permissions", String.class);
        UUID owner = TenantContext.asTenant(t.getId(), t.getCode(),
                () -> jdbc.queryForObject("select id from users order by created_at limit 1", UUID.class));
        String token = TestTokens.app(jwt, t.getId(), t.getCode(), owner, perms);

        TreeSet<String> paths = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (info.getMethodsCondition().getMethods().contains(RequestMethod.GET)) {
                info.getPatternValues().stream().filter(p -> p.startsWith("/api/v1/")).forEach(paths::add);
            }
        });
        List<String> out = new ArrayList<>();
        int ok = 0;
        for (String p : paths) {
            int vars = p.split("\\{", -1).length - 1;
            if (vars > 1 || (vars == 1 && !p.matches(".*/\\{[^}/]+}$"))) {
                continue;
            }
            List<String> urls = new ArrayList<>();
            if (vars == 1) {
                String parent = p.substring(0, p.lastIndexOf('/'));
                ids(parent, token).forEach(id -> urls.add(parent + "/" + id));
            } else {
                urls.add(p);
                urls.add(p + "?page=0&size=100");
            }
            for (String url : urls) {
                try {
                    MvcResult r = mvc.perform(get(url).header("Authorization", token)).andReturn();
                    int s = r.getResponse().getStatus();
                    String body = r.getResponse().getContentAsString().replaceAll("\\s+", " ");
                    if (s >= 500 || s == 409 || s == 422) {
                        out.add(s + " " + url + " : " + body.substring(0, Math.min(300, body.length())));
                    } else {
                        ok++;
                    }
                } catch (Exception e) {
                    Throwable c = e;
                    while (c.getCause() != null) {
                        c = c.getCause();
                    }
                    out.add("EXC " + url + " : " + c);
                }
            }
        }
        out.add(0, "Appels OK : " + ok + " ; en erreur : " + out.size());
        Files.write(Path.of("target", "ecrans-apres-reprise.txt"), out);
    }

    private List<String> ids(String listPath, String token) {
        List<String> ids = new ArrayList<>();
        try {
            MvcResult r = mvc.perform(get(listPath + "?page=0&size=100").header("Authorization", token)).andReturn();
            if (r.getResponse().getStatus() != 200) {
                return ids;
            }
            JsonNode n = JSON.readTree(r.getResponse().getContentAsString());
            JsonNode arr = n.isArray() ? n : n.has("content") ? n.get("content") : n.has("items") ? n.get("items") : null;
            if (arr != null) {
                arr.forEach(x -> {
                    if (x.has("id") && ids.size() < 100) {
                        ids.add(x.get("id").asText());
                    }
                });
            }
        } catch (Exception e) {
            // liste illisible : signalée par l'appel de la liste elle-même
        }
        return ids;
    }
}
