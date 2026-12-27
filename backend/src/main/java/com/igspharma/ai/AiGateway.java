package com.igspharma.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.igspharma.ai.AiTypes.Image;
import com.igspharma.ai.AiTypes.Message;
import com.igspharma.ai.AiTypes.Part;
import com.igspharma.ai.AiTypes.Pdf;
import com.igspharma.ai.AiTypes.Request;
import com.igspharma.ai.AiTypes.Response;
import com.igspharma.ai.AiTypes.Text;
import com.igspharma.ai.AiTypes.Tool;
import com.igspharma.ai.AiTypes.ToolCall;
import com.igspharma.ai.AiTypes.ToolResult;
import com.igspharma.ai.AiTypes.Usage;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Appel du fournisseur d'IA réglé dans la console : API Messages d'Anthropic, ou API Chat Completions d'OpenAI (OpenAI,
 * DeepSeek, services compatibles). La clé n'apparaît jamais dans les erreurs ni dans les journaux.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiGateway {

    /** Version de l'API Messages d'Anthropic. */
    static final String ANTHROPIC_VERSION = "2026-10-21";
    /** Modèles Claude qui acceptent le réglage d'effort (output_config.effort). */
    private static final Pattern EFFORT_MODELS = Pattern.compile(
            "claude-(haiku|sonnet|opus|fable|mythos)-5.*|claude-(opus|sonnet)-4-[6-9].*|claude-opus-4-5.*");

    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    public Response send(PlatformAiConfig.Conf conf, Request req) {
        if (!conf.ready()) {
            throw new ApiException(ErrorCode.CONFLICT, "Assistant IA non configuré : clé et modèle à régler dans la console IGS");
        }
        return conf.provider().anthropic() ? anthropic(conf, req) : openAi(conf, req);
    }

    // ------------------------------------------------------------------ Anthropic

    private Response anthropic(PlatformAiConfig.Conf conf, Request req) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", req.model());
        body.put("max_tokens", req.maxTokens());
        ArrayNode system = body.putArray("system");
        // consigne commune : mise en cache chez Anthropic (lue à 10 % du prix au tour suivant)
        ObjectNode fixed = system.addObject().put("type", "text").put("text", req.system());
        fixed.putObject("cache_control").put("type", "ephemeral");
        if (req.context() != null && !req.context().isBlank()) {
            system.addObject().put("type", "text").put("text", req.context());
        }
        ArrayNode messages = body.putArray("messages");
        for (Message m : req.messages()) {
            ObjectNode msg = messages.addObject().put("role", m.role());
            if ("assistant".equals(m.role()) && m.raw() != null) {
                msg.set("content", m.raw());
                continue;
            }
            ArrayNode content = msg.putArray("content");
            for (Part p : m.parts()) {
                switch (p) {
                    case Text t -> content.addObject().put("type", "text").put("text", t.text());
                    case Image i -> {
                        ObjectNode b = content.addObject().put("type", "image");
                        b.putObject("source").put("type", "base64").put("media_type", i.mediaType()).put("data", i.base64());
                    }
                    case Pdf d -> {
                        ObjectNode b = content.addObject().put("type", "document");
                        b.putObject("source").put("type", "base64").put("media_type", "application/pdf").put("data", d.base64());
                    }
                    case ToolResult r -> content.addObject().put("type", "tool_result").put("tool_use_id", r.callId())
                            .put("content", r.content()).put("is_error", r.error());
                    case ToolCall c -> {
                        ObjectNode b = content.addObject().put("type", "tool_use").put("id", c.id()).put("name", c.name());
                        b.set("input", c.input());
                    }
                }
            }
        }
        if (req.tools() != null && !req.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (Tool t : req.tools()) {
                ObjectNode o = tools.addObject().put("name", t.name()).put("description", t.description());
                o.set("input_schema", t.schema());
            }
            ((ObjectNode) tools.get(tools.size() - 1)).putObject("cache_control").put("type", "ephemeral");
            if (req.noToolCall()) {
                body.putObject("tool_choice").put("type", "none");
            }
        }
        if (EFFORT_MODELS.matcher(req.model()).matches() || req.jsonSchema() != null) {
            ObjectNode oc = body.putObject("output_config");
            if (EFFORT_MODELS.matcher(req.model()).matches()) {
                oc.put("effort", "low");
            }
            if (req.jsonSchema() != null) {
                oc.putObject("format").put("type", "json_schema").set("schema", req.jsonSchema());
            }
        }
        HttpRequest.Builder hr = HttpRequest.newBuilder(URI.create(conf.baseUrl() + "/v1/messages"))
                .header("x-api-key", conf.apiKey()).header("anthropic-version", ANTHROPIC_VERSION)
                .header("content-type", "application/json");
        JsonNode r = call(conf, hr, body);
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode b : r.path("content")) {
            String type = b.path("type").asText();
            if ("text".equals(type)) {
                text.append(b.path("text").asText());
            } else if ("tool_use".equals(type)) {
                calls.add(new ToolCall(b.path("id").asText(), b.path("name").asText(),
                        b.path("input").isObject() ? (ObjectNode) b.path("input") : mapper.createObjectNode()));
            }
        }
        JsonNode u = r.path("usage");
        Usage usage = new Usage(u.path("input_tokens").asInt() + u.path("cache_creation_input_tokens").asInt(),
                u.path("output_tokens").asInt(), u.path("cache_read_input_tokens").asInt());
        return new Response(text.toString(), calls, r.path("content"), usage, r.path("stop_reason").asText());
    }

    // ------------------------------------------------------------------ OpenAI et compatibles

    private Response openAi(PlatformAiConfig.Conf conf, Request req) {
        AiProvider p = conf.provider();
        ObjectNode body = mapper.createObjectNode();
        body.put("model", req.model());
        body.put(p == AiProvider.OPENAI ? "max_completion_tokens" : "max_tokens", req.maxTokens());
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content",
                req.context() == null || req.context().isBlank() ? req.system() : req.system() + "\n\n" + req.context());
        for (Message m : req.messages()) {
            if ("assistant".equals(m.role())) {
                ObjectNode msg = messages.addObject().put("role", "assistant");
                String t = m.parts().stream().filter(x -> x instanceof Text).map(x -> ((Text) x).text()).reduce("", String::concat);
                List<ToolCall> calls = m.parts().stream().filter(x -> x instanceof ToolCall).map(x -> (ToolCall) x).toList();
                if (t.isEmpty() && !calls.isEmpty()) {
                    msg.putNull("content");
                } else {
                    msg.put("content", t);
                }
                if (!calls.isEmpty()) {
                    ArrayNode tc = msg.putArray("tool_calls");
                    for (ToolCall c : calls) {
                        tc.addObject().put("id", c.id()).put("type", "function").putObject("function")
                                .put("name", c.name()).put("arguments", c.input().toString());
                    }
                }
                continue;
            }
            List<Part> content = new ArrayList<>();
            for (Part x : m.parts()) {
                if (x instanceof ToolResult r) {
                    messages.addObject().put("role", "tool").put("tool_call_id", r.callId())
                            .put("content", r.error() ? "ERREUR : " + r.content() : r.content());
                } else {
                    content.add(x);
                }
            }
            if (content.isEmpty()) {
                continue;
            }
            ObjectNode msg = messages.addObject().put("role", "user");
            if (content.stream().allMatch(x -> x instanceof Text || x instanceof Pdf && !p.pdf())) {
                StringBuilder sb = new StringBuilder();
                for (Part x : content) {
                    sb.append(sb.isEmpty() ? "" : "\n\n").append(x instanceof Text t ? t.text()
                            : "Texte du PDF :\n" + ((Pdf) x).text());
                }
                msg.put("content", sb.toString());
                continue;
            }
            ArrayNode arr = msg.putArray("content");
            for (Part x : content) {
                switch (x) {
                    case Text t -> arr.addObject().put("type", "text").put("text", t.text());
                    case Image i -> {
                        if (!p.images()) {
                            throw new ApiException(ErrorCode.VALIDATION_FAILED, p.label() + " ne lit pas les photos : envoyez un PDF, "
                                    + "ou choisissez Anthropic ou OpenAI dans la console");
                        }
                        arr.addObject().put("type", "image_url").putObject("image_url")
                                .put("url", "data:" + i.mediaType() + ";base64," + i.base64());
                    }
                    case Pdf d -> {
                        if (p.pdf()) {
                            arr.addObject().put("type", "file").putObject("file").put("filename", "document.pdf")
                                    .put("file_data", "data:application/pdf;base64," + d.base64());
                        } else {
                            arr.addObject().put("type", "text").put("text", "Texte du PDF :\n" + d.text());
                        }
                    }
                    default -> {
                    }
                }
            }
        }
        if (req.tools() != null && !req.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (Tool t : req.tools()) {
                ObjectNode f = tools.addObject().put("type", "function").putObject("function");
                f.put("name", t.name()).put("description", t.description());
                f.set("parameters", t.schema());
            }
            if (req.noToolCall()) {
                body.put("tool_choice", "none");
            }
        }
        if (req.jsonSchema() != null) {
            if (p == AiProvider.OPENAI) {
                ObjectNode f = body.putObject("response_format").put("type", "json_schema").putObject("json_schema");
                f.put("name", "reponse").put("strict", true).set("schema", req.jsonSchema());
            } else {
                body.putObject("response_format").put("type", "json_object");
            }
        }
        HttpRequest.Builder hr = HttpRequest.newBuilder(URI.create(conf.baseUrl() + "/chat/completions"))
                .header("authorization", "Bearer " + conf.apiKey()).header("content-type", "application/json");
        JsonNode r = call(conf, hr, body);
        JsonNode msg = r.path("choices").path(0).path("message");
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode c : msg.path("tool_calls")) {
            ObjectNode input;
            try {
                JsonNode a = mapper.readTree(c.path("function").path("arguments").asText("{}"));
                input = a.isObject() ? (ObjectNode) a : mapper.createObjectNode();
            } catch (Exception e) {
                input = mapper.createObjectNode();
            }
            calls.add(new ToolCall(c.path("id").asText(), c.path("function").path("name").asText(), input));
        }
        JsonNode u = r.path("usage");
        int cached = u.path("prompt_tokens_details").path("cached_tokens").asInt(u.path("prompt_cache_hit_tokens").asInt());
        Usage usage = new Usage(Math.max(0, u.path("prompt_tokens").asInt() - cached), u.path("completion_tokens").asInt(), cached);
        return new Response(msg.path("content").asText(""), calls, null, usage,
                r.path("choices").path(0).path("finish_reason").asText());
    }

    // ------------------------------------------------------------------ transport

    private JsonNode call(PlatformAiConfig.Conf conf, HttpRequest.Builder hr, ObjectNode body) {
        String label = conf.provider().label();
        try {
            HttpResponse<String> res = http.send(hr.timeout(Duration.ofSeconds(90))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),
                    HttpResponse.BodyHandlers.ofString());
            int s = res.statusCode();
            if (s >= 200 && s < 300) {
                return mapper.readTree(res.body());
            }
            String detail = providerMessage(res.body());
            log.warn("Assistant IA : {} a répondu {} ({})", label, s, detail);
            String lower = detail.toLowerCase(java.util.Locale.ROOT);
            // plafond de dépense : celui du palier (429 enforced_spend_limit_reached) ou celui fixé par IGS (400)
            boolean tierCap = s == 429 && (res.body().contains("enforced_spend_limit_reached") || lower.contains("usage threshold"));
            boolean ownCap = s == 400 && lower.contains("reached your specified");
            String msg = tierCap ? "Plafond mensuel de dépense du palier atteint chez " + label
                    + " : l'IA reprend le 1er du mois, ou demandez un palier supérieur dans la console du fournisseur"
                    : ownCap ? "Limite de dépense fixée chez " + label + " atteinte : relevez-la dans la console du fournisseur"
                    + " ou attendez le mois prochain"
                    : switch (s) {
                case 401, 403 -> "Clé d'API refusée par " + label + " : vérifiez-la dans la console IGS";
                case 404 -> "Modèle ou adresse introuvable chez " + label + " : vérifiez le nom du modèle dans la console";
                case 413 -> "Document trop lourd pour " + label + " : envoyez moins de pages";
                case 429 -> label + " limite les requêtes : réessayez dans une minute";
                case 402 -> "Crédit épuisé chez " + label + " : rechargez le compte de l'API";
                default -> s >= 500 ? label + " est indisponible pour le moment : réessayez plus tard"
                        : "Requête refusée par " + label + (detail.isEmpty() ? "" : " : " + detail);
            };
            throw new ApiException(s == 429 ? ErrorCode.TOO_MANY_REQUESTS : ErrorCode.REMOTE_UNAVAILABLE, msg);
        } catch (ApiException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, label + " n'a pas répondu à temps : réessayez");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Appel de l'IA interrompu");
        } catch (Exception e) {
            log.warn("Assistant IA : {} injoignable ({})", label, e.toString());
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, label + " injoignable : vérifiez l'adresse de l'API et la connexion du serveur");
        }
    }

    /** Message d'erreur du fournisseur, court et sans donnée sensible. */
    private String providerMessage(String body) {
        try {
            JsonNode n = mapper.readTree(body);
            String m = n.path("error").path("message").asText(n.path("message").asText(""));
            return m.length() > 200 ? m.substring(0, 200) + "…" : m;
        } catch (Exception e) {
            return "";
        }
    }
}
