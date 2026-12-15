package com.igspharma.shop;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Réglages de la boutique en ligne : valeurs par défaut et nettoyage de ce qu'envoie le navigateur (types, longueurs,
 * listes de choix). Le serveur ne garde que des valeurs contrôlées : la page publique les affiche telles quelles.
 */
final class ShopConfig {

    static final Set<String> THEMES = Set.of("moderne", "vitrine", "doux", "minimal", "sombre");
    static final Set<String> PATTERNS = Set.of("", "croix", "points", "vagues", "bulles", "feuilles");
    private static final Pattern COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern HTTPS = Pattern.compile("^https://[^\\s<>\"']{4,300}$");

    private ShopConfig() {
    }

    /** Adresse du lien : minuscules sans accents, chiffres et tirets (40 caractères au plus). */
    static String slug(String v) {
        String s = Normalizer.normalize(v == null ? "" : v, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (s.length() > 40) {
            s = s.substring(0, 40).replaceAll("-+$", "");
        }
        return s.isEmpty() ? "boutique" : s;
    }

    /** Réglages d'une boutique jamais configurée (comme IGS en ligne). */
    static Map<String, Object> defaults(String pharmacy, String phone) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("title", pharmacy == null ? "Pharmacie" : pharmacy);
        d.put("tagline", "Parapharmacie, soins et bien-être · commandez en ligne");
        d.put("color", "#1B475D");
        d.put("accent", "#E8453C");
        d.put("theme", "moderne");
        d.put("pattern", "croix");
        d.put("radius", "arrondi");
        d.put("layout", "grille");
        d.put("font", "moderne");
        d.put("coverY", 50);
        d.put("coverDim", 45);
        d.put("wa", phone == null ? "" : phone);
        d.put("hours", "Lun. – sam. 8 h – 22 h");
        d.put("pickup", true);
        d.put("delivery", true);
        d.put("fee", 1000L);
        d.put("freeFrom", 20000L);
        d.put("zones", "");
        d.put("zoneFees", List.of());
        d.put("cash", true);
        d.put("wave", true);
        d.put("waveNum", "");
        d.put("waveLink", "");
        d.put("om", true);
        d.put("omNum", "");
        d.put("omCode", "");
        d.put("omLink", "");
        d.put("payWhen", "confirm");
        d.put("minOrder", 0L);
        d.put("note", "");
        return d;
    }

    /** Réglages contrôlés : chaque valeur absente ou invalide reprend celle par défaut. */
    static Map<String, Object> clean(Map<String, Object> in, Map<String, Object> d) {
        Map<String, Object> c = in == null ? Map.of() : in;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("title", text(c.get("title"), 80, (String) d.get("title")));
        o.put("tagline", text(c.get("tagline"), 160, (String) d.get("tagline")));
        o.put("color", color(c.get("color"), (String) d.get("color")));
        o.put("accent", color(c.get("accent"), (String) d.get("accent")));
        o.put("theme", choice(c.get("theme"), THEMES, (String) d.get("theme")));
        o.put("pattern", choice(c.get("pattern"), PATTERNS, (String) d.get("pattern")));
        o.put("radius", choice(c.get("radius"), Set.of("arrondi", "carre"), (String) d.get("radius")));
        o.put("layout", choice(c.get("layout"), Set.of("grille", "liste"), (String) d.get("layout")));
        o.put("font", choice(c.get("font"), Set.of("moderne", "elegante", "arrondie"), (String) d.get("font")));
        o.put("coverY", (int) Math.max(0, Math.min(100, number(c.get("coverY"), 50))));
        o.put("coverDim", (int) Math.max(0, Math.min(80, number(c.get("coverDim"), 45))));
        o.put("wa", text(c.get("wa"), 30, (String) d.get("wa")));
        o.put("hours", text(c.get("hours"), 80, (String) d.get("hours")));
        o.put("pickup", bool(c.get("pickup"), (Boolean) d.get("pickup")));
        o.put("delivery", bool(c.get("delivery"), (Boolean) d.get("delivery")));
        o.put("fee", Math.max(0, number(c.get("fee"), (Long) d.get("fee"))));
        o.put("freeFrom", Math.max(0, number(c.get("freeFrom"), (Long) d.get("freeFrom"))));
        o.put("zones", text(c.get("zones"), 160, ""));
        List<Map<String, Object>> zones = new ArrayList<>();
        if (c.get("zoneFees") instanceof List<?> list) {
            for (Object z : list) {
                if (z instanceof Map<?, ?> m && zones.size() < 60) {
                    String n = text(m.get("n"), 40, "");
                    if (!n.isEmpty() && zones.stream().noneMatch(x -> x.get("n").equals(n))) {
                        Map<String, Object> zf = new LinkedHashMap<>();
                        zf.put("n", n);
                        zf.put("fee", Math.max(0, number(m.get("fee"), 0)));
                        zones.add(zf);
                    }
                }
            }
        }
        o.put("zoneFees", zones);
        o.put("cash", bool(c.get("cash"), (Boolean) d.get("cash")));
        o.put("wave", bool(c.get("wave"), (Boolean) d.get("wave")));
        o.put("waveNum", text(c.get("waveNum"), 30, ""));
        o.put("waveLink", https(c.get("waveLink")));
        o.put("om", bool(c.get("om"), (Boolean) d.get("om")));
        o.put("omNum", text(c.get("omNum"), 30, ""));
        o.put("omCode", text(c.get("omCode"), 20, ""));
        o.put("omLink", https(c.get("omLink")));
        o.put("payWhen", "now".equals(c.get("payWhen")) ? "now" : "confirm");
        o.put("minOrder", Math.max(0, number(c.get("minOrder"), 0)));
        o.put("note", text(c.get("note"), 200, ""));
        return o;
    }

    /** Frais de livraison : tarif unique ou par quartier, offerts au-delà d'un montant ; null = quartier à choisir. */
    @SuppressWarnings("unchecked")
    static Long fee(Map<String, Object> cfg, long subtotal, boolean delivery, String zone) {
        if (!delivery || !Boolean.TRUE.equals(cfg.get("delivery"))) {
            return 0L;
        }
        long f = ((Number) cfg.get("fee")).longValue();
        List<Map<String, Object>> zones = (List<Map<String, Object>>) cfg.get("zoneFees");
        if (!zones.isEmpty()) {
            Map<String, Object> z = zones.stream().filter(x -> x.get("n").equals(zone)).findFirst().orElse(null);
            if (z == null) {
                return null;
            }
            f = ((Number) z.get("fee")).longValue();
        }
        long free = ((Number) cfg.get("freeFrom")).longValue();
        return free > 0 && subtotal >= free ? 0L : Math.max(0, f);
    }

    static String text(Object v, int max, String def) {
        if (v == null) {
            return def;
        }
        String s = String.valueOf(v).replaceAll("[\\u0000-\\u001f]", " ").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String color(Object v, String def) {
        return v instanceof String s && COLOR.matcher(s).matches() ? s.toUpperCase() : def;
    }

    private static String choice(Object v, Set<String> allowed, String def) {
        return v instanceof String s && allowed.contains(s) ? s : def;
    }

    private static boolean bool(Object v, boolean def) {
        return v instanceof Boolean b ? b : def;
    }

    static long number(Object v, long def) {
        if (v instanceof Number n) {
            return Math.round(n.doubleValue());
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Math.round(Double.parseDouble(s.trim().replace(',', '.')));
            } catch (NumberFormatException e) {
                return def;
            }
        }
        return def;
    }

    static String https(Object v) {
        String s = v == null ? "" : String.valueOf(v).trim();
        return HTTPS.matcher(s).matches() ? s : "";
    }
}
