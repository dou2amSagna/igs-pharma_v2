package com.igspharma.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * Échanges avec un fournisseur d'IA, indépendants de son API (Anthropic Messages ou OpenAI Chat Completions) :
 * messages faits de blocs (texte, image, PDF, appel d'outil, résultat d'outil), outils décrits en JSON Schema.
 */
public final class AiTypes {

    private AiTypes() {
    }

    /** Bloc d'un message. */
    public sealed interface Part permits Text, Image, Pdf, ToolCall, ToolResult {
    }

    public record Text(String text) implements Part {
    }

    /** Photo (jpeg, png, webp, gif) en base64, sans préfixe data:. */
    public record Image(String mediaType, String base64) implements Part {
    }

    /** PDF en base64 ; text = son texte extrait, envoyé à la place aux API qui ne lisent pas les PDF. */
    public record Pdf(String base64, String text) implements Part {
    }

    public record ToolCall(String id, String name, ObjectNode input) implements Part {
    }

    public record ToolResult(String callId, String content, boolean error) implements Part {
    }

    /**
     * Message de la conversation. raw : contenu tel que renvoyé par l'API (blocs de réflexion signés…), renvoyé tel quel
     * au tour suivant d'une boucle d'outils.
     */
    public record Message(String role, List<Part> parts, JsonNode raw) {
        public static Message user(Part... parts) {
            return new Message("user", List.of(parts), null);
        }

        public static Message user(List<Part> parts) {
            return new Message("user", parts, null);
        }

        public static Message assistant(String text) {
            return new Message("assistant", List.of(new Text(text)), null);
        }
    }

    /** Outil proposé au modèle : nom, description, paramètres (JSON Schema objet). */
    public record Tool(String name, String description, ObjectNode schema) {
    }

    /**
     * Requête : consigne fixe (commune à toutes les pharmacies, mise en cache chez le fournisseur), consigne propre à la
     * pharmacie et à la question, messages, outils, plafond de sortie. jsonSchema : réponse imposée en un objet JSON
     * conforme à ce schéma (champs tous requis, objets fermés), ou null pour du texte libre. noToolCall : outils décrits
     * (la conversation en contient déjà les appels) mais interdits pour ce tour : réponse en texte.
     */
    public record Request(String model, String system, String context, List<Message> messages, List<Tool> tools,
                          int maxTokens, ObjectNode jsonSchema, boolean noToolCall) {
        public Request(String model, String system, String context, List<Message> messages, List<Tool> tools,
                       int maxTokens, ObjectNode jsonSchema) {
            this(model, system, context, messages, tools, maxTokens, jsonSchema, false);
        }
    }

    public record Usage(int input, int output, int cached) {
        public static final Usage NONE = new Usage(0, 0, 0);

        public Usage plus(Usage o) {
            return new Usage(input + o.input, output + o.output, cached + o.cached);
        }
    }

    /** Réponse : texte, appels d'outils demandés, contenu brut (pour le tour suivant), consommation. */
    public record Response(String text, List<ToolCall> toolCalls, JsonNode raw, Usage usage, String stopReason) {
    }
}
