package com.igspharma.documents;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Présentation d'un type de document réglée par le titulaire (Administration › Format des documents) : modèle d'en-tête,
 * couleurs, textes et éléments affichés. Même contenu que frontend/src/utils/docDesign.js. Les valeurs viennent d'un
 * JSON libre : couleurs et modèle sont vérifiés ici avant d'entrer dans une feuille de style.
 */
record DocumentDesign(String model, String c1, String c2, String title, String tagline, List<String> lines, String terms,
                      String footer, boolean logo, boolean stamp, boolean qr) {

    /** Factures, proformas, ou tout autre document (rapports, relevés, bons de commande). */
    enum Kind { INVOICE, QUOTE, REPORT }

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final List<String> MODELS = List.of("igs", "classique", "moderne", "epure");

    /** Null si la pharmacie n'a pas réglé ce type de document : présentation d'origine. */
    static DocumentDesign of(JsonNode data, Kind kind) {
        JsonNode d = data == null ? null : data.get(kind.name().toLowerCase(java.util.Locale.ROOT));
        if (d == null || !d.isObject()) {
            return null;
        }
        boolean report = kind == Kind.REPORT;
        String model = text(d, "model");
        List<String> lines = text(d, "lines") == null ? List.of()
                : text(d, "lines").lines().map(String::trim).filter(l -> !l.isEmpty()).limit(4).toList();
        JsonNode show = d.path("show");
        return new DocumentDesign(MODELS.contains(model) ? model : report ? "epure" : "igs",
                color(d, "c1", report ? "#1B475D" : "#14B8A6"), color(d, "c2", report ? "#1B475D" : "#1B3A5C"),
                text(d, "title"), text(d, "tagline"), lines, text(d, "terms"), text(d, "footer"),
                show.path("logo").asBoolean(true), show.path("stamp").asBoolean(true), show.path("qr").asBoolean(true));
    }

    /** Règles ajoutées à la feuille de style du modèle PDF. */
    String css() {
        String ink = ink(c1);
        String base = ".doc-title { color: " + c2 + "; } table.items th { color: " + ink + "; } ";
        return base + switch (model) {
            case "igs" -> ".header { border-top: 4mm solid " + c1 + "; border-bottom: 1.2mm solid " + c2 + "; padding-top: 8px; padding-bottom: 8px; }";
            case "moderne" -> ".header { background: " + c1 + "; border-bottom: 1.4mm solid " + c2 + "; padding: 10px; }"
                    + " .header .name, .header .muted, .header .doc-title, .header td, .header div { color: " + ink + "; }"
                    + " .header img { background: #ffffff; padding: 4px; }";
            case "epure" -> ".header { border-bottom: 1px solid #d5dce1; padding-bottom: 8px; }"
                    + " table.items th { background: transparent; color: " + c1 + "; border-bottom: 2px solid " + c1 + "; }";
            default -> ".header { border-bottom: 3px solid " + c1 + "; padding-bottom: 8px; }";
        };
    }

    /** Texte posé sur la couleur : blanc, ou foncé si le fond est clair (luminance relative). */
    static String ink(String hex) {
        double[] k = {0.2126, 0.7152, 0.0722};
        double l = 0;
        for (int i = 0; i < 3; i++) {
            double c = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            l += k[i] * (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        return l > 0.5 ? "#1d2733" : "#ffffff";
    }

    private static String color(JsonNode d, String key, String fallback) {
        String v = text(d, key);
        return v != null && HEX.matcher(v).matches() ? v : fallback;
    }

    private static String text(JsonNode d, String key) {
        String v = d.path(key).asText("").trim();
        return v.isEmpty() ? null : v.length() > 500 ? v.substring(0, 500) : v;
    }
}
