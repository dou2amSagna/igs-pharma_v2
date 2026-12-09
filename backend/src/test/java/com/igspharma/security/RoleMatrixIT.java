package com.igspharma.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Profils métier : règles du cahier des charges sur les modèles de profils, puis matrice réelle
 * profil × endpoint de lecture avec les jetons obtenus par connexion des utilisateurs de démonstration.
 */
class RoleMatrixIT extends IntegrationTest {

    /** Droits réservés au titulaire (gérant / propriétaire). */
    static final Set<String> OWNER_ONLY = Set.of("sale:visa", "stock:reset", "users:manage", "settings:write",
            "device:manage", "import:run", "price:write", "stock:adjust", "cash:validate", "purchase:delete");

    static final Map<String, Set<String>> FORBIDDEN = Map.of(
            "CAISSIER", Set.of("finance:read", "finance:write", "payroll:read", "payroll:manage", "hr:manage",
                    "purchase:manage", "catalog:write", "inventory:validate", "audit:read", "pos:void", "export:run"),
            "STAGIAIRE", Set.of("pos:sell", "pos:discount", "pos:void", "cash:session", "credit:manage",
                    "finance:read", "finance:write", "payroll:read", "rx:validate"),
            "COMPTABLE", Set.of("pos:sell", "catalog:write", "purchase:manage", "hr:manage", "payroll:manage"),
            "RH", Set.of("pos:sell", "cash:session", "finance:read", "finance:write", "catalog:write", "audit:read"),
            "ASSISTANT", Set.of("finance:read", "finance:write", "payroll:read", "payroll:manage", "hr:manage"));

    static final Map<String, String> DEMO_USERS = Map.of("titulaire", "TITULAIRE", "assistant", "ASSISTANT",
            "caissier", "CAISSIER", "comptable", "COMPTABLE", "rh", "RH", "stagiaire", "STAGIAIRE");

    private static final Pattern PERM = Pattern.compile("'PERM_([a-z_]+:[a-z_]+)'");

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    private Set<String> template(String code) {
        return new HashSet<>(jdbc.queryForList(
                "select permission_code from role_template_permissions where template_code = ?", String.class, code));
    }

    @Test
    void roleTemplatesFollowTheSpecification() {
        Set<String> all = new HashSet<>(jdbc.queryForList("select code from permissions", String.class));
        assertThat(template("TITULAIRE")).as("Le titulaire a tous les droits").isEqualTo(all);
        assertThat(template("PERSONNEL")).as("Entretien / vigile : espace personnel seul").containsExactly("attendance:self");

        List<String> others = jdbc.queryForList("select code from role_templates where code <> 'TITULAIRE'", String.class);
        Map<String, Set<String>> violations = new TreeMap<>();
        for (String code : others) {
            Set<String> perms = template(code);
            assertThat(perms).as(code + " pointe").contains("attendance:self");
            Set<String> bad = new TreeSet<>(perms);
            bad.retainAll(OWNER_ONLY);
            bad.addAll(perms.stream().filter(FORBIDDEN.getOrDefault(code, Set.of())::contains).toList());
            if (!bad.isEmpty()) {
                violations.put(code, bad);
            }
        }
        assertThat(violations).as("Droits interdits à ces profils").isEmpty();
        assertThat(others).containsAll(FORBIDDEN.keySet());
    }

    private JsonNode login(String username) throws Exception {
        var r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"tenantCode":"PH-DEMO","username":"%s","password":"demo1234","channel":"WEB"}
                """.formatted(username))).andReturn().getResponse();
        assertThat(r.getStatus()).as("connexion " + username).isEqualTo(200);
        return mapper.readTree(r.getContentAsString());
    }

    @Test
    void everyProfileGetsExactlyTheReadEndpointsItsPermissionsAllow() throws Exception {
        Map<String, String> guarded = new TreeMap<>(); // "GET /path" -> expression
        Map<String, String> queries = new TreeMap<>(); // paramètres obligatoires renseignés
        for (Map.Entry<RequestMappingInfo, HandlerMethod> e : mapping.getHandlerMethods().entrySet()) {
            Set<RequestMethod> methods = e.getKey().getMethodsCondition().getMethods();
            if (!methods.isEmpty() && !methods.contains(RequestMethod.GET)) {
                continue;
            }
            HandlerMethod h = e.getValue();
            PreAuthorize pa = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), PreAuthorize.class);
            if (pa == null) {
                pa = AnnotatedElementUtils.findMergedAnnotation(h.getBeanType(), PreAuthorize.class);
            }
            for (String path : e.getKey().getPatternValues()) {
                if (pa != null && path.startsWith("/api/v1/") && !path.contains("{")) {
                    guarded.put(path, pa.value());
                    queries.put(path, requiredParams(h));
                }
            }
        }
        assertThat(guarded).hasSizeGreaterThan(30);

        Map<String, Set<String>> wrong = new TreeMap<>();
        for (Map.Entry<String, String> u : DEMO_USERS.entrySet()) {
            JsonNode session = login(u.getKey());
            String token = "Bearer " + session.get("accessToken").asText();
            Set<String> perms = toSet(session.path("user").path("permissions"));
            assertThat(perms).as("droits de " + u.getKey()).isNotEmpty().isSubsetOf(template(u.getValue()));
            for (Map.Entry<String, String> ep : guarded.entrySet()) {
                Matcher m = PERM.matcher(ep.getValue());
                Set<String> cited = new HashSet<>();
                while (m.find()) {
                    cited.add(m.group(1));
                }
                boolean expected = cited.stream().anyMatch(perms::contains);
                var response = mvc.perform(get(ep.getKey() + queries.get(ep.getKey())).header("Authorization", token))
                        .andReturn().getResponse();
                int status = response.getStatus();
                // Refus de droit (code FORBIDDEN), distinct d'un refus métier en 403 (code propre)
                boolean denied = status == 403 && response.getContentAsString().contains("\"code\":\"FORBIDDEN\"");
                if (expected == denied) {
                    wrong.computeIfAbsent(u.getKey(), k -> new TreeSet<>())
                            .add(ep.getKey() + " -> " + status + (expected ? " (attendu : autorisé)" : " (attendu : 403)"));
                }
            }
        }
        assertThat(wrong).as("Écarts entre les droits du profil et la réponse de l'API").isEmpty();
    }

    @Test
    void mobileChannelIsRestricted() throws Exception {
        var r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"tenantCode":"PH-DEMO","username":"titulaire","password":"demo1234","channel":"MOBILE"}
                """)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        Set<String> mobile = toSet(mapper.readTree(r.getContentAsString()).path("user").path("permissions"));
        assertThat(mobile).isNotEmpty().doesNotContain("finance:write", "users:manage", "settings:write", "stock:reset");
    }

    /** Valeurs plausibles pour les @RequestParam obligatoires, pour atteindre le contrôle des droits. */
    private static String requiredParams(HandlerMethod h) {
        StringBuilder q = new StringBuilder();
        for (MethodParameter p : h.getMethodParameters()) {
            p.initParameterNameDiscovery(new org.springframework.core.DefaultParameterNameDiscoverer());
            RequestParam rp = p.getParameterAnnotation(RequestParam.class);
            if (rp == null || !rp.required() || !ValueConstants.DEFAULT_NONE.equals(rp.defaultValue())) {
                continue;
            }
            String name = !rp.name().isEmpty() ? rp.name() : !rp.value().isEmpty() ? rp.value() : p.getParameterName();
            Class<?> type = p.getParameterType();
            String value;
            if (type == LocalDate.class) {
                value = LocalDate.now().toString();
            } else if (type == Instant.class) {
                value = Instant.now().toString();
            } else if (type == UUID.class) {
                value = UUID.randomUUID().toString();
            } else if (type.isEnum()) {
                value = ((Enum<?>) type.getEnumConstants()[0]).name();
            } else if (Number.class.isAssignableFrom(type) || type.isPrimitive()) {
                value = "1";
            } else {
                value = "x";
            }
            q.append(q.isEmpty() ? "?" : "&").append(name).append("=").append(value);
        }
        return q.toString();
    }

    private static Set<String> toSet(JsonNode array) {
        Set<String> out = new TreeSet<>();
        array.forEach(n -> out.add(n.asText()));
        return out.stream().collect(Collectors.toCollection(TreeSet::new));
    }
}
