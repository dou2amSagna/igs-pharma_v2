package com.igspharma.security;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Isolation entre pharmacies vue de l'API : le titulaire d'une pharmacie B, avec tous les droits,
 * appelle chaque endpoint avec les identifiants des données de la pharmacie de démonstration A.
 * <ul>
 *   <li>lecture : aucune réponse ne contient de donnée de A ;</li>
 *   <li>écriture : aucune donnée de A n'est modifiée (empreinte de toutes les tables avant / après).</li>
 * </ul>
 * Les endpoints sont découverts automatiquement : un nouvel endpoint est couvert sans écrire de test.
 * La classe s'exécute en dernier : les scénarios caisse, achats et finance ont alors rempli toutes
 * les tables de la pharmacie A (ventes, sessions, commandes, factures…).
 */
@Order(Integer.MAX_VALUE)
class CrossTenantApiIT extends IntegrationTest {

    /** Endpoints qui ne doivent pas être rejoués avec des identifiants arbitraires (effets globaux). */
    static final Set<String> SKIPPED_WRITES = Set.of(
            "POST /api/v1/auth/logout", "POST /api/v1/auth/logout-all", "POST /api/v1/auth/refresh",
            "POST /api/v1/auth/login", "POST /api/v1/devices/enroll");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TenantRepository tenants;
    @Autowired
    TenantAdminService tenantAdmin;
    @Autowired
    JwtService jwtService;

    private Tenant demo;
    private String intruder;
    private Map<String, String> demoIds;

    record Endpoint(HttpMethod method, String path) {
        String key() {
            return method.name() + " " + path;
        }
    }

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        Tenant other = tenants.findByCodeIgnoreCase("PH-XT-0001").orElseGet(() -> {
            TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                    new TenantDtos.CreateTenantRequest("PH-XT-0001", new TenantDtos.TenantInfoRequest("Pharmacie Intruse",
                            null, null, null, null, null, null, null, "Thiès", null, null, null, null, null, null, null),
                            null, null, null, null, null, null, null,
                            new TenantDtos.OwnerRequest("titulaire", "In", "Trus", null, null))));
            return tenants.findByCodeIgnoreCase("PH-XT-0001").orElseThrow();
        });
        UUID ownerId = TenantContext.asTenant(other.getId(), null, () -> jdbc.queryForObject(
                "select id from users where lower(username) = 'titulaire'", UUID.class));
        List<String> allPerms = jdbc.queryForList("select code from permissions", String.class);
        intruder = TestTokens.app(jwtService, other.getId(), other.getCode(), ownerId, allPerms);
        demoIds = collectDemoIds();
        assertThat(demoIds).as("Identifiants de la pharmacie de démonstration").hasSizeGreaterThanOrEqualTo(10);
    }

    /** Un identifiant (le plus récent) par table de pharmacie ayant une colonne id uuid. */
    private Map<String, String> collectDemoIds() {
        List<String> tables = jdbc.queryForList("""
                select c.table_name from information_schema.columns c
                where c.table_schema = 'public' and c.column_name = 'id' and c.data_type = 'uuid'
                  and exists (select 1 from information_schema.columns k where k.table_schema = 'public'
                              and k.table_name = c.table_name and k.column_name = 'tenant_id')
                  and c.table_name not in ('refresh_tokens', 'device_enrollments', 'email_outbox', 'email_attachments')
                order by 1
                """, String.class);
        Map<String, String> ids = new LinkedHashMap<>();
        TenantContext.asTenant(demo.getId(), null, () -> {
            for (String t : tables) {
                jdbc.queryForList("select id::text from " + t + " where tenant_id = ? limit 1", String.class, demo.getId())
                        .forEach(id -> ids.put(t, id));
            }
            return null;
        });
        return ids;
    }

    private List<Endpoint> endpoints(boolean reads) {
        List<Endpoint> list = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, ?> e : mapping.getHandlerMethods().entrySet()) {
            Set<RequestMethod> methods = e.getKey().getMethodsCondition().getMethods();
            for (String path : e.getKey().getPatternValues()) {
                if (!path.startsWith("/api/v1/") || path.startsWith("/api/v1/public/")) {
                    continue;
                }
                for (RequestMethod m : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                    if ((m == RequestMethod.GET) == reads) {
                        list.add(new Endpoint(HttpMethod.valueOf(m.name()), path));
                    }
                }
            }
        }
        return list;
    }

    private MockHttpServletResponse call(Endpoint ep, String id) throws Exception {
        String url = ep.path().replaceAll("\\{[^}]+}", id);
        var req = MockMvcRequestBuilders.request(ep.method(), url).header("Authorization", intruder);
        if (ep.method() != HttpMethod.GET && ep.method() != HttpMethod.DELETE) {
            req.contentType("application/json").content("{}");
        }
        return mvc.perform(req).andReturn().getResponse();
    }

    private String leak(MockHttpServletResponse r) throws Exception {
        if (r.getStatus() >= 400) {
            return null;
        }
        String body = r.getContentAsString();
        if (body.contains(demo.getCode()) || body.contains(demo.getName())) {
            return "nom/code de la pharmacie A";
        }
        for (Map.Entry<String, String> e : demoIds.entrySet()) {
            if (body.contains(e.getValue())) {
                return "identifiant " + e.getKey() + " de A";
            }
        }
        return null;
    }

    @Test
    void readsNeverExposeAnotherPharmacysData() throws Exception {
        Set<String> leaks = new TreeSet<>();
        int calls = 0;
        for (Endpoint ep : endpoints(true)) {
            List<String> ids = ep.path().contains("{") ? List.copyOf(demoIds.values()) : List.of("-");
            for (String id : ids) {
                calls++;
                String leak = leak(call(ep, id));
                if (leak != null) {
                    leaks.add(ep.key() + " avec " + id + " : " + leak);
                }
            }
        }
        assertThat(calls).isGreaterThan(500);
        assertThat(leaks).as("Fuites de données entre pharmacies").isEmpty();
    }

    @Test
    void writesNeverAlterAnotherPharmacysData() throws Exception {
        Map<String, String> before = fingerprint();
        Set<String> accepted = new TreeSet<>();
        for (Endpoint ep : endpoints(false)) {
            if (SKIPPED_WRITES.contains(ep.key()) || !ep.path().contains("{")) {
                continue;
            }
            for (String id : demoIds.values()) {
                MockHttpServletResponse r = call(ep, id);
                if (r.getStatus() < 400) {
                    accepted.add(ep.key() + " avec " + id + " -> " + r.getStatus());
                }
            }
        }
        Map<String, String> after = fingerprint();
        Set<String> changed = new TreeSet<>();
        before.forEach((t, h) -> {
            if (!h.equals(after.get(t))) {
                changed.add(t);
            }
        });
        assertThat(changed).as("Tables de la pharmacie A modifiées par la pharmacie B").isEmpty();
        assertThat(accepted).as("Écritures acceptées sur des identifiants d'une autre pharmacie").isEmpty();
    }

    @Test
    void sameCallsWorkForTheOwner() throws Exception {
        // Témoin : les identifiants collectés sont bien utilisables par leur propre pharmacie
        UUID ownerId = TenantContext.asTenant(demo.getId(), null, () -> jdbc.queryForObject(
                "select id from users where lower(username) = 'titulaire'", UUID.class));
        String owner = TestTokens.app(jwtService, demo.getId(), demo.getCode(), ownerId,
                jdbc.queryForList("select code from permissions", String.class));
        int ok = mvc.perform(MockMvcRequestBuilders.get("/api/v1/catalog/products/" + demoIds.get("products"))
                .header("Authorization", owner)).andReturn().getResponse().getStatus();
        int ko = mvc.perform(MockMvcRequestBuilders.get("/api/v1/catalog/products/" + demoIds.get("products"))
                .header("Authorization", intruder)).andReturn().getResponse().getStatus();
        assertThat(ok).isEqualTo(200);
        assertThat(ko).isEqualTo(404);
    }

    /** Empreinte de chaque table de la pharmacie A (contenu complet). */
    private Map<String, String> fingerprint() {
        List<String> tables = jdbc.queryForList("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'public' and c.relkind = 'r' and c.relrowsecurity
                order by 1
                """, String.class);
        Map<String, String> out = new LinkedHashMap<>();
        TenantContext.asTenant(demo.getId(), null, () -> {
            for (String t : tables) {
                out.put(t, jdbc.queryForObject("select coalesce(md5(string_agg(x::text, '|' order by x::text)), '-') from "
                        + t + " x where x.tenant_id = ?", String.class, demo.getId()));
            }
            return null;
        });
        return out;
    }
}
