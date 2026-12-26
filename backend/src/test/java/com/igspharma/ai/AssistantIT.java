package com.igspharma.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Assistant IA : réglage commun (clé chiffrée, jamais renvoyée), outils réservés selon les droits et limités à la
 * pharmacie, boucle d'outils au format Anthropic puis OpenAI, plafond mensuel, pharmacie exclue (réponse de l'aide),
 * lecture d'une photo de BL, relecture d'une commande, base de connaissances. Un faux serveur local tient lieu d'API.
 */
class AssistantIT extends IntegrationTest {

    static final String KEY = "sk-ant-test-0123456789abcdefXYZ9";
    static final Map<String, Boolean> ALL = Map.of("chat", true, "help", true, "reorder", true, "documents", true, "dico", true);

    @Autowired TenantRepository tenants;
    @Autowired PlatformAiConfig config;
    @Autowired AiKnowledgeService knowledge;
    @Autowired AssistantService assistant;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired ObjectMapper mapper;

    private Tenant demo;
    private HttpServer server;
    private final Deque<String> replies = new ArrayDeque<>();
    private final List<Map<String, String>> seen = Collections.synchronizedList(new ArrayList<>());
    private final String today = LocalDate.now(ZoneId.of("Africa/Dakar")).toString();

    @BeforeEach
    void setUp() throws Exception {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(Map.of("path", ex.getRequestURI().getPath(), "body", body,
                    "key", String.valueOf(ex.getRequestHeaders().getFirst("x-api-key")),
                    "auth", String.valueOf(ex.getRequestHeaders().getFirst("authorization")),
                    "version", String.valueOf(ex.getRequestHeaders().getFirst("anthropic-version"))));
            String reply = replies.isEmpty() ? "{\"error\":{\"message\":\"plus de réponse\"}}" : replies.poll();
            // « 429|{...} » : réponse d'erreur avec ce statut
            int status = replies.isEmpty() && reply.startsWith("{\"error\"") ? 500 : 200;
            if (reply.matches("^\\d{3}\\|.*")) {
                status = Integer.parseInt(reply.substring(0, 3));
                reply = reply.substring(4);
            }
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("content-type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        platform(() -> jdbc.update("delete from ai_usage"));
        save(new PlatformAiConfig.SaveRequest(true, "ANTHROPIC", "claude-haiku-5-5", "", base(""), KEY, false, ALL, 0,
                null, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        save(new PlatformAiConfig.SaveRequest(false, "ANTHROPIC", "claude-haiku-5-5", "", "", null, true, ALL, 1000,
                null, null, List.of()));
    }

    private String base(String suffix) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + suffix;
    }

    private <T> T platform(java.util.function.Supplier<T> action) {
        return TenantContext.asPlatform(action);
    }

    private PlatformAiConfig.View save(PlatformAiConfig.SaveRequest req) {
        return platform(() -> config.save(req, "test"));
    }

    private String token(String... perms) {
        return TestTokens.app(jwtService, demo.getId(), demo.getCode(), UUID.randomUUID(), List.of(perms));
    }

    private JsonNode ask(String token, String question, int status) throws Exception {
        String body = mapper.writeValueAsString(Map.of("messages", List.of(Map.of("role", "user", "content", question))));
        String res = mvc.perform(post("/api/v1/assistant/ask").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(status)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(res);
    }

    private static List<String> toolNames(JsonNode req) {
        List<String> out = new ArrayList<>();
        req.path("tools").forEach(t -> out.add(t.has("function") ? t.path("function").path("name").asText() : t.path("name").asText()));
        return out;
    }

    @Test
    void keyIsSealedAndNeverReturned() throws Exception {
        PlatformAiConfig.View v = platform(config::view);
        assertThat(v.keySet()).isTrue();
        assertThat(v.ready()).isTrue();
        assertThat(v.keyHint()).doesNotContain("0123456789abcdef").endsWith("XYZ9");
        assertThat(mapper.writeValueAsString(v)).doesNotContain(KEY);
        String stored = platform(() -> jdbc.queryForObject("select api_key_enc from platform_ai where id = 1", String.class));
        assertThat(stored).isNotBlank().doesNotContain(KEY);
        // pharmacie : l'état seulement, jamais la clé
        String info = mvc.perform(get("/api/v1/assistant/info").header("Authorization", token("finance:read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(info).doesNotContain(KEY).contains("\"ai\":true");
    }

    @Test
    void anthropicToolLoopReadsOnlyAllowedDataAndRecordsUsage() throws Exception {
        replies.add("""
                {"id":"msg_1","type":"message","role":"assistant","content":[{"type":"text","text":"Je regarde."},
                 {"type":"tool_use","id":"toolu_1","name":"ventes","input":{"du":"%s","au":"%s"}}],
                 "stop_reason":"tool_use","usage":{"input_tokens":1200,"output_tokens":40,"cache_read_input_tokens":800}}"""
                .formatted(today, today));
        replies.add("""
                {"content":[{"type":"text","text":"Aujourd'hui, la pharmacie a vendu pour 0 F."}],"stop_reason":"end_turn",
                 "usage":{"input_tokens":1500,"output_tokens":30}}""");
        JsonNode a = ask(token("finance:read", "stock:read"), "Combien j'ai vendu aujourd'hui ?", 200);
        assertThat(a.path("ai").asBoolean()).isTrue();
        assertThat(a.path("answer").asText()).contains("vendu");
        assertThat(seen).hasSize(2);
        JsonNode r1 = mapper.readTree(seen.get(0).get("body"));
        assertThat(seen.get(0).get("path")).isEqualTo("/v1/messages");
        assertThat(seen.get(0).get("key")).isEqualTo(KEY);
        assertThat(seen.get(0).get("version")).isEqualTo(AiGateway.ANTHROPIC_VERSION);
        assertThat(toolNames(r1)).contains("ventes", "peremptions", "recherche_aide").doesNotContain("suggestion_commande");
        assertThat(r1.path("system").path(0).path("cache_control").path("type").asText()).isEqualTo("ephemeral");
        assertThat(r1.path("system").path(1).path("text").asText()).contains(demo.getName()).contains(today);
        assertThat(r1.path("output_config").path("effort").asText()).isEqualTo("low");
        // second tour : bloc de l'assistant renvoyé tel quel, résultat de l'outil calculé par IGS
        JsonNode r2 = mapper.readTree(seen.get(1).get("body"));
        JsonNode msgs = r2.path("messages");
        assertThat(msgs.get(msgs.size() - 2).path("content").toString()).contains("toolu_1").contains("Je regarde.");
        JsonNode result = msgs.get(msgs.size() - 1).path("content").path(0);
        assertThat(result.path("type").asText()).isEqualTo("tool_result");
        assertThat(result.path("tool_use_id").asText()).isEqualTo("toolu_1");
        assertThat(result.path("is_error").asBoolean()).isFalse();
        assertThat(result.path("content").asText()).contains("revenue").contains("FCFA");
        Map<String, Object> u = platform(() -> jdbc.queryForMap(
                "select feature, calls, input_tokens, output_tokens, cached_tokens, ok, topics, user_name from ai_usage where tenant_id = ?",
                demo.getId()));
        assertThat(u.get("feature")).isEqualTo("CHAT");
        assertThat(((Number) u.get("calls")).intValue()).isEqualTo(2);
        assertThat(((Number) u.get("input_tokens")).intValue()).isEqualTo(2700);
        assertThat(((Number) u.get("cached_tokens")).intValue()).isEqualTo(800);
        assertThat(u.get("ok")).isEqualTo(true);
        assertThat((String) u.get("topics")).contains("data");

        // caissier : pas d'outil de chiffre d'affaires, seulement le stock et l'aide
        seen.clear();
        replies.add("{\"content\":[{\"type\":\"text\",\"text\":\"Votre rôle ne donne pas accès au chiffre d'affaires.\"}],\"usage\":{\"input_tokens\":900,\"output_tokens\":20}}");
        ask(token("pos:sell"), "Combien j'ai vendu aujourd'hui ?", 200);
        List<String> cashierTools = toolNames(mapper.readTree(seen.get(0).get("body")));
        assertThat(cashierTools).contains("stock_produit", "recherche_aide").doesNotContain("ventes", "caisses", "dettes_fournisseurs");
    }

    @Test
    void toolRoundsAreCappedThenTextIsForced() throws Exception {
        for (int i = 0; i < AssistantService.MAX_TOOL_ROUNDS; i++) {
            replies.add("{\"content\":[{\"type\":\"tool_use\",\"id\":\"toolu_" + i + "\",\"name\":\"recherche_aide\",\"input\":{\"question\":\"caisse\"}}],"
                    + "\"stop_reason\":\"tool_use\",\"usage\":{\"input_tokens\":100,\"output_tokens\":10}}");
        }
        replies.add("{\"content\":[{\"type\":\"text\",\"text\":\"Menu Sessions de caisse.\"}],\"usage\":{\"input_tokens\":100,\"output_tokens\":10}}");
        JsonNode a = ask(token("pos:sell"), "Où se trouve la clôture de caisse ?", 200);
        assertThat(a.path("answer").asText()).isEqualTo("Menu Sessions de caisse.");
        assertThat(seen).hasSize(AssistantService.MAX_TOOL_ROUNDS + 1);
        JsonNode lastReq = mapper.readTree(seen.get(seen.size() - 1).get("body"));
        assertThat(lastReq.path("tool_choice").path("type").asText()).isEqualTo("none");
        assertThat(toolNames(lastReq)).contains("recherche_aide");
        assertThat(mapper.readTree(seen.get(0).get("body")).has("tool_choice")).isFalse();
        assertThat(a.path("sources").toString()).contains("/shifts");
    }

    @Test
    void quotaExcludedPharmacyAndProviderErrors() throws Exception {
        save(new PlatformAiConfig.SaveRequest(null, null, null, null, null, null, null, null, 1, null, null, null));
        replies.add("{\"content\":[{\"type\":\"text\",\"text\":\"Bonjour.\"}],\"usage\":{\"input_tokens\":100,\"output_tokens\":5}}");
        ask(token("finance:read"), "Où se trouve la clôture de caisse ?", 200);
        // plafond de 1 atteint
        ask(token("finance:read"), "Où se trouve la clôture de caisse ?", 429);
        assertThat(seen).hasSize(1);

        // pharmacie exclue : réponse tirée de l'aide, sans appel à l'API
        save(new PlatformAiConfig.SaveRequest(null, null, null, null, null, null, null, null, 0, null, null, List.of(demo.getCode())));
        JsonNode off = ask(token("finance:read"), "Comment payer la facture de quinzaine d'un fournisseur ?", 200);
        assertThat(off.path("ai").asBoolean()).isFalse();
        assertThat(off.path("answer").asText()).contains("Factures fournisseurs");
        assertThat(off.path("sources").toString()).contains("/purchasing?tab=invoices");
        assertThat(seen).hasSize(1);
        String info = mvc.perform(get("/api/v1/assistant/info").header("Authorization", token("finance:read")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(mapper.readTree(info).path("ai").asBoolean()).isFalse();

        // clé refusée par le fournisseur : message clair, sans la clé, et repli sur l'aide
        save(new PlatformAiConfig.SaveRequest(null, null, null, null, null, null, null, null, null, null, null, List.of()));
        JsonNode err = ask(token("finance:read"), "Où se trouve la clôture de caisse ?", 200);
        assertThat(err.path("ai").asBoolean()).isFalse();
        assertThat(err.path("notice").asText()).contains("indisponible").doesNotContain(KEY);
        Integer failed = platform(() -> jdbc.queryForObject("select count(*) from ai_usage where tenant_id = ? and not ok",
                Integer.class, demo.getId()));
        assertThat(failed).isEqualTo(1);
        // plafond de dépense atteint chez le fournisseur : message en français, repli sur l'aide
        replies.add("429|{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"You have reached your API usage limits\","
                + "\"details\":{\"error_code\":\"enforced_spend_limit_reached\"}}}");
        JsonNode cap = ask(token("finance:read"), "Où se trouve la clôture de caisse ?", 200);
        assertThat(cap.path("ai").asBoolean()).isFalse();
        assertThat(cap.path("notice").asText()).contains("Plafond mensuel de dépense").doesNotContain("minute");
        replies.add("400|{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                + "\"message\":\"You have reached your specified workspace API usage limits.\"}}");
        JsonNode own = ask(token("finance:read"), "Où se trouve la clôture de caisse ?", 200);
        assertThat(own.path("notice").asText()).contains("Limite de dépense fixée");
        failed = platform(() -> jdbc.queryForObject("select count(*) from ai_usage where tenant_id = ? and not ok",
                Integer.class, demo.getId()));
        assertThat(failed).isEqualTo(3);
    }

    @Test
    void openAiCompatibleToolLoop() throws Exception {
        save(new PlatformAiConfig.SaveRequest(null, "OPENAI", "gpt-6-luna", null, base("/v1"), null, null, null, null,
                null, null, null));
        replies.add("""
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function",
                 "function":{"name":"peremptions","arguments":"{\\"jours\\":30}"}}]},"finish_reason":"tool_calls"}],
                 "usage":{"prompt_tokens":900,"completion_tokens":20,"prompt_tokens_details":{"cached_tokens":500}}}""");
        replies.add("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Aucun lot ne périme dans 30 jours.\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1000,\"completion_tokens\":15}}");
        JsonNode a = ask(token("stock:read"), "Quels lots périment dans 30 jours ?", 200);
        assertThat(a.path("answer").asText()).contains("périme");
        assertThat(seen.get(0).get("path")).isEqualTo("/v1/chat/completions");
        assertThat(seen.get(0).get("auth")).isEqualTo("Bearer " + KEY);
        JsonNode r1 = mapper.readTree(seen.get(0).get("body"));
        assertThat(r1.path("messages").path(0).path("role").asText()).isEqualTo("system");
        assertThat(toolNames(r1)).contains("peremptions").doesNotContain("ventes");
        JsonNode r2 = mapper.readTree(seen.get(1).get("body"));
        JsonNode last = r2.path("messages").get(r2.path("messages").size() - 1);
        assertThat(last.path("role").asText()).isEqualTo("tool");
        assertThat(last.path("tool_call_id").asText()).isEqualTo("call_1");
        assertThat(last.path("content").asText()).contains("horizon_jours");
        assertThat(r2.path("messages").get(r2.path("messages").size() - 2).path("tool_calls").toString()).contains("call_1");
    }

    @Test
    void photoOfDeliveryNoteIsReadAndMatched() throws Exception {
        String product = platform(() -> jdbc.queryForObject(
                "select name from products where tenant_id = ? and status = 'ACTIVE' order by name limit 1", String.class, demo.getId()));
        replies.add(mapper.writeValueAsString(Map.of("content", List.of(Map.of("type", "text", "text", mapper.writeValueAsString(Map.of(
                "fournisseur", "LABOREX SENEGAL", "numero", "F-2612-88", "date", "2026-12-20", "total_ht", 5000, "total_ttc", 5000,
                "lignes", List.of(Map.of("code", "", "code_barres", "", "designation", product, "quantite", 5, "gratuites", 1,
                        "prix_achat", 1000, "tva", 0, "prix_public", 1500, "lot", "L77", "peremption", "2028-06-30")))))),
                "stop_reason", "end_turn", "usage", Map.of("input_tokens", 1800, "output_tokens", 200))));
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(img, "png", png);
        String body = mapper.writeValueAsString(Map.of("base64", Base64.getEncoder().encodeToString(png.toByteArray()),
                "fileName", "bl.png"));
        String res = mvc.perform(post("/api/v1/purchasing/deliveries/import/ai").header("Authorization", token("purchase:manage"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode pv = mapper.readTree(res);
        assertThat(pv.path("head").path("invoiceNo").asText()).isEqualTo("F-2612-88");
        assertThat(pv.path("stats").path("source").asText()).isEqualTo("ai");
        assertThat(pv.path("lines")).hasSize(1);
        assertThat(pv.path("lines").path(0).path("qty").asDouble()).isEqualTo(5);
        assertThat(pv.path("lines").path(0).path("free").asDouble()).isEqualTo(1);
        assertThat(pv.path("lines").path(0).path("expiry").asText()).isEqualTo("2028-06-30");
        assertThat(pv.path("lines").path(0).path("productId").isNull()).isFalse();
        JsonNode sent = mapper.readTree(seen.get(0).get("body"));
        assertThat(sent.path("messages").path(0).path("content").path(0).path("type").asText()).isEqualTo("image");
        assertThat(sent.path("output_config").path("format").path("type").asText()).isEqualTo("json_schema");
        // sans le droit des achats : refusé
        mvc.perform(post("/api/v1/purchasing/deliveries/import/ai").header("Authorization", token("stock:read"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        // fichier qui n'est ni une photo ni un PDF
        mvc.perform(post("/api/v1/purchasing/deliveries/import/ai").header("Authorization", token("purchase:manage"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"base64\":\"" + Base64.getEncoder().encodeToString("bonjour".getBytes())
                        + "\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void orderReviewKeepsOnlyKnownLines() throws Exception {
        UUID p = UUID.randomUUID();
        replies.add(mapper.writeValueAsString(Map.of("content", List.of(Map.of("type", "text", "text", mapper.writeValueAsString(Map.of(
                "summary", "Commande raisonnable.", "adjustments", List.of(Map.of("productId", p.toString(), "qty", 6, "reason", "vente lente"),
                        Map.of("productId", UUID.randomUUID().toString(), "qty", 3, "reason", "inventée")))))),
                "usage", Map.of("input_tokens", 700, "output_tokens", 60))));
        String body = mapper.writeValueAsString(Map.of("params", Map.of("coverDays", 15), "lines", List.of(Map.of(
                "productId", p.toString(), "name", "DOLIPRANE 1000MG CPR B/8", "stock", 2, "avgDaily", 0.2, "daysLeft", 10,
                "qty", 10, "unitCost", 1000, "priority", "Normal", "reason", "Stock 2"))));
        String res = mvc.perform(post("/api/v1/assistant/order-review").header("Authorization", token("purchase:manage"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode r = mapper.readTree(res);
        assertThat(r.path("summary").asText()).isEqualTo("Commande raisonnable.");
        assertThat(r.path("adjustments")).hasSize(1);
        assertThat(r.path("adjustments").path(0).path("qty").asInt()).isEqualTo(6);
        mvc.perform(post("/api/v1/assistant/order-review").header("Authorization", token("stock:read"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test
    void routingAndKnowledgeBase() {
        PlatformAiConfig.Conf c = platform(config::current);
        assertThat(assistant.route("Comment payer la facture de quinzaine ?", List.of(), c)).contains(AssistantTools.Topic.HELP);
        assertThat(assistant.route("Combien j'ai vendu hier ?", List.of(), c)).contains(AssistantTools.Topic.DATA);
        assertThat(assistant.route("Que dois-je commander cette semaine ?", List.of(), c)).contains(AssistantTools.Topic.REORDER);
        assertThat(assistant.route("Quelles sont les contre-indications de l'ibuprofène ?", List.of(), c)).contains(AssistantTools.Topic.DICO);
        // contexte coupé dans la console : retiré
        save(new PlatformAiConfig.SaveRequest(null, null, null, null, null, null, null,
                Map.of("chat", false, "help", true, "reorder", true, "documents", true, "dico", true), null, null, null, null));
        assertThat(assistant.route("Combien j'ai vendu hier ?", List.of(), platform(config::current))).doesNotContain(AssistantTools.Topic.DATA);

        assertThat(platform(() -> knowledge.count("HELP"))).isGreaterThan(40);
        assertThat(platform(() -> knowledge.search("HELP", "payer en une fois la facture de quinzaine du fournisseur", 3)))
                .extracting(AiKnowledgeService.Hit::slug).contains("help:geste-reglement-groupe");
        String longText = String.join("\n\n", Collections.nCopies(6,
                "La méningite est une inflammation des méninges. " + "Signes : fièvre, raideur de la nuque, maux de tête. ".repeat(8)));
        List<AiKnowledgeService.Entry> parts = platform(() -> knowledge.save(new AiKnowledgeService.SaveRequest("DICO", null,
                "Cours : la méningite", "/dico/cours", longText, "meningite fievre nuque", "dico", true), "test"));
        assertThat(parts.size()).isGreaterThan(1);
        assertThat(parts.get(1).title()).contains("(2/");
        assertThat(platform(() -> knowledge.search("DICO", "raideur de la nuque et fièvre", 3))).isNotEmpty();
        platform(() -> {
            knowledge.delete(parts.get(0).slug());
            return null;
        });
        assertThat(platform(() -> knowledge.count("DICO"))).isZero();
        assertThat(AiKnowledgeService.normalize("Péremption À l'œil")).isEqualTo("peremption a l œil");
        assertThat(new BigDecimal("0.10")).isEqualByComparingTo(c.priceInput());
    }
}
