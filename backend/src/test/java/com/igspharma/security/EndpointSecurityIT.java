package com.igspharma.security;

import com.igspharma.hr.web.MyHrController;
import com.igspharma.iam.auth.AuthController;
import com.igspharma.media.MediaController;
import com.igspharma.notification.NotificationController;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.util.SimpleMethodInvocation;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Matrice de sécurité de tous les endpoints, découverte automatiquement : un nouvel endpoint est
 * couvert sans écrire de test.
 * <ul>
 *   <li>sans jeton : 401 partout sauf la liste publique ;</li>
 *   <li>tout endpoint pharmacie exige un droit {@code @PreAuthorize} (hors espace personnel) ;</li>
 *   <li>chaque droit cité existe dans le référentiel, un utilisateur sans droit est refusé, chaque
 *       droit cité suffit seul.</li>
 * </ul>
 */
class EndpointSecurityIT extends IntegrationTest {

    /** Endpoints accessibles sans authentification (voir SecurityConfig). */
    static final Set<String> PUBLIC = Set.of(
            "POST /api/v1/auth/login", "POST /api/v1/auth/refresh", "POST /api/v1/auth/logout",
            "POST /api/v1/devices/enroll",
            "POST /api/console/v1/auth/login", "POST /api/console/v1/auth/refresh", "POST /api/console/v1/auth/logout");
    static final String PUBLIC_PREFIX = "/api/v1/public/";

    /** Espace personnel : tout utilisateur connecté, données filtrées sur lui-même ou par RLS. */
    static final Set<Class<?>> SELF_SERVICE = Set.of(AuthController.class, NotificationController.class,
            MediaController.class, MyHrController.class, com.igspharma.chat.ChatController.class,
            com.igspharma.office.BusinessCardController.class, com.igspharma.office.MyDeskController.class,
            com.igspharma.supervision.WorkstationController.class,
            // assistant IA : ouvert à tout utilisateur connecté, chaque outil de données vérifie le droit qu'il exige
            com.igspharma.ai.AssistantController.class);

    /** Données communes à tout utilisateur connecté de la pharmacie (listes, identité visuelle, coupures). */
    static final Set<String> COMMON_READS = Set.of("GET /api/v1/catalog/reference-values", "GET /api/v1/settings/branding",
            "GET /api/v1/duties", "GET /api/v1/duties/upcoming",
            "GET /api/v1/settings/cash-denominations", "GET /api/v1/settings/pharmacy",
            // outils de l'officine : position et documents partagés (signature et Pharma ML contrôlés par le service)
            "GET /api/v1/office/documents/{kind}", "GET /api/v1/geo/route", "GET /api/v1/geo/search", "GET /api/v1/geo/reverse",
            // IGS Dico : chaque utilisateur lit son propre accès (réglé par la console)
            "GET /api/v1/dico/access");

    private static final Pattern AUTHORITY = Pattern.compile("'((?:PERM|PLATFORM)_[A-Za-z_:]+)'");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    private final DefaultMethodSecurityExpressionHandler expressions = new DefaultMethodSecurityExpressionHandler();

    record Endpoint(HttpMethod method, String path, HandlerMethod handler) {
        String key() {
            return method.name() + " " + path;
        }

        boolean isPublic() {
            return PUBLIC.contains(key()) || path.startsWith(PUBLIC_PREFIX);
        }

        boolean isConsole() {
            return path.startsWith("/api/console/");
        }
    }

    private List<Endpoint> endpoints;

    @BeforeEach
    void discover() {
        endpoints = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> e : mapping.getHandlerMethods().entrySet()) {
            Set<RequestMethod> methods = e.getKey().getMethodsCondition().getMethods();
            for (String path : e.getKey().getPatternValues()) {
                if (!path.startsWith("/api/")) {
                    continue;
                }
                for (RequestMethod m : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                    endpoints.add(new Endpoint(HttpMethod.valueOf(m.name()), path, e.getValue()));
                }
            }
        }
        assertThat(endpoints).as("Découverte des endpoints").hasSizeGreaterThan(100);
    }

    private static String concrete(String pattern) {
        return pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
    }

    private static PreAuthorize preAuthorize(HandlerMethod h) {
        PreAuthorize onMethod = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), PreAuthorize.class);
        return onMethod != null ? onMethod : AnnotatedElementUtils.findMergedAnnotation(h.getBeanType(), PreAuthorize.class);
    }

    @Test
    void everyNonPublicEndpointRejectsAnonymousCalls() throws Exception {
        Set<String> leaks = new TreeSet<>();
        for (Endpoint ep : endpoints) {
            if (ep.isPublic()) {
                continue;
            }
            int status = mvc.perform(MockMvcRequestBuilders.request(ep.method(), concrete(ep.path()))
                    .contentType("application/json").content("{}")).andReturn().getResponse().getStatus();
            if (status != 401) {
                leaks.add(ep.key() + " -> " + status);
            }
        }
        assertThat(leaks).as("Endpoints accessibles sans jeton").isEmpty();
    }

    @Test
    void forgedOrForeignAudienceTokensAreRejected() throws Exception {
        String console = "Bearer " + jwt(JwtService.AUD_CONSOLE);
        String app = "Bearer " + jwt(JwtService.AUD_APP);
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/catalog/products").header("Authorization", console))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
        mvc.perform(MockMvcRequestBuilders.get("/api/console/v1/tenants").header("Authorization", app))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/catalog/products").header("Authorization", app + "x"))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
    }

    @Autowired
    JwtService jwtService;

    private String jwt(String audience) {
        return jwtService.issue(audience, UUID.randomUUID(), Map.of(Claims.TENANT_ID, UUID.randomUUID().toString(),
                Claims.TENANT_CODE, "PH-X", Claims.PERMISSIONS, List.of("catalog:read"))).value();
    }

    @Test
    void everyPharmacyEndpointRequiresAnExplicitPermission() {
        Set<String> missing = new TreeSet<>();
        for (Endpoint ep : endpoints) {
            if (ep.isPublic() || ep.isConsole() || SELF_SERVICE.contains(ep.handler().getBeanType())
                    || COMMON_READS.contains(ep.key())) {
                continue;
            }
            if (preAuthorize(ep.handler()) == null) {
                missing.add(ep.key() + " (" + ep.handler().getBeanType().getSimpleName() + "."
                        + ep.handler().getMethod().getName() + ")");
            }
        }
        assertThat(missing).as("Endpoints pharmacie sans @PreAuthorize").isEmpty();
        assertThat(endpoints.stream().map(Endpoint::key).toList()).as("Liste COMMON_READS obsolète").containsAll(COMMON_READS);
    }

    @Test
    void permissionMatrixIsConsistent() {
        Set<String> known = new HashSet<>(jdbc.queryForList("select 'PERM_' || code from permissions", String.class));
        for (var role : com.igspharma.platform.user.PlatformUser.PlatformRole.values()) {
            known.add("PLATFORM_" + role.name());
        }
        Set<String> unknown = new TreeSet<>();
        Set<String> openToAll = new TreeSet<>();
        Set<String> notSufficient = new TreeSet<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Endpoint ep : endpoints) {
            PreAuthorize pa = preAuthorize(ep.handler());
            if (pa == null || !seen.add(ep.key())) {
                continue;
            }
            Set<String> cited = new TreeSet<>();
            Matcher m = AUTHORITY.matcher(pa.value());
            while (m.find()) {
                cited.add(m.group(1));
            }
            if (cited.isEmpty()) {
                unknown.add(ep.key() + " : expression non analysable " + pa.value());
                continue;
            }
            cited.stream().filter(a -> !known.contains(a)).forEach(a -> unknown.add(ep.key() + " : " + a));
            String base = ep.isConsole() ? "PLATFORM" : "TENANT_USER";
            if (allows(ep.handler(), pa.value(), base)) {
                openToAll.add(ep.key());
            }
            for (String a : cited) {
                if (!allows(ep.handler(), pa.value(), base, a)) {
                    notSufficient.add(ep.key() + " : " + a);
                }
            }
        }
        assertThat(unknown).as("Droits inconnus du référentiel (faute de frappe ?)").isEmpty();
        assertThat(openToAll).as("Endpoints accordés sans aucun droit").isEmpty();
        assertThat(notSufficient).as("Droit cité mais insuffisant seul").isEmpty();
    }

    private boolean allows(HandlerMethod h, String expression, String... authorities) {
        Authentication auth = new TestingAuthenticationToken("u", "p", authorities);
        Method method = h.getMethod();
        EvaluationContext ctx = expressions.createEvaluationContext(() -> auth,
                new SimpleMethodInvocation(new Object(), method, new Object[method.getParameterCount()]));
        Boolean ok = expressions.getExpressionParser().parseExpression(expression).getValue(ctx, Boolean.class);
        return Boolean.TRUE.equals(ok);
    }
}
