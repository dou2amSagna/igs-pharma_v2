package com.igspharma.migration;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lecture d'une extraction MySQL (phpMyAdmin, mysqldump) : instructions
 * {@code INSERT INTO `table` (colonnes) VALUES (...),(...);}. Les valeurs sont gardées en texte
 * ({@code NULL} → null). Les textes doublement encodés d'IGS v1 sont réparés ({@link #repair}).
 */
public final class MysqlDump {

    private static final Charset CP1252 = Charset.forName("windows-1252");

    private final Map<String, List<Map<String, String>>> tables;

    private MysqlDump(Map<String, List<Map<String, String>>> tables) {
        this.tables = tables;
    }

    /** Lignes d'une table (vide si absente du dump). */
    public List<Map<String, String>> rows(String table) {
        return tables.getOrDefault(table, List.of());
    }

    public Set<String> tableNames() {
        return tables.keySet();
    }

    /** @param wanted tables à charger (toutes si vide) */
    public static MysqlDump parse(byte[] content, Collection<String> wanted) {
        String sql = new String(content, StandardCharsets.UTF_8);
        Set<String> keep = new HashSet<>(wanted);
        Map<String, List<Map<String, String>>> out = new LinkedHashMap<>();
        String marker = "INSERT INTO `";
        int pos = 0;
        while ((pos = sql.indexOf(marker, pos)) >= 0) {
            int nameEnd = sql.indexOf('`', pos + marker.length());
            if (nameEnd < 0) {
                break;
            }
            String table = sql.substring(pos + marker.length(), nameEnd);
            int open = sql.indexOf('(', nameEnd);
            int close = sql.indexOf(')', open);
            int values = sql.indexOf("VALUES", close);
            if (open < 0 || close < 0 || values < 0) {
                break;
            }
            int end = endOfStatement(sql, values + 6);
            if (keep.isEmpty() || keep.contains(table)) {
                List<String> cols = new ArrayList<>();
                for (String c : sql.substring(open + 1, close).split(",")) {
                    cols.add(c.trim().replace("`", ""));
                }
                List<Map<String, String>> list = out.computeIfAbsent(table, k -> new ArrayList<>());
                for (List<String> r : parseValues(sql, values + 6, end)) {
                    Map<String, String> row = new HashMap<>();
                    for (int i = 0; i < cols.size() && i < r.size(); i++) {
                        row.put(cols.get(i), r.get(i));
                    }
                    list.add(row);
                }
            }
            pos = end;
        }
        return new MysqlDump(out);
    }

    /** Fin de l'instruction : « ; » hors chaîne. */
    private static int endOfStatement(String sql, int from) {
        boolean inStr = false;
        for (int i = from; i < sql.length(); i++) {
            char ch = sql.charAt(i);
            if (inStr) {
                if (ch == '\\') {
                    i++;
                } else if (ch == '\'') {
                    inStr = false;
                }
            } else if (ch == '\'') {
                inStr = true;
            } else if (ch == ';') {
                return i;
            }
        }
        return sql.length();
    }

    private static List<List<String>> parseValues(String sql, int from, int to) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = null;
        StringBuilder cur = new StringBuilder();
        boolean inStr = false;
        boolean quoted = false;
        int depth = 0;
        for (int i = from; i < to; i++) {
            char ch = sql.charAt(i);
            if (inStr) {
                if (ch == '\\' && i + 1 < to) {
                    char n = sql.charAt(++i);
                    cur.append(switch (n) {
                        case 'n' -> '\n';
                        case 'r' -> '\r';
                        case 't' -> '\t';
                        case '0' -> '\0';
                        default -> n;
                    });
                } else if (ch == '\'') {
                    if (i + 1 < to && sql.charAt(i + 1) == '\'') {
                        cur.append('\'');
                        i++;
                    } else {
                        inStr = false;
                    }
                } else {
                    cur.append(ch);
                }
                continue;
            }
            switch (ch) {
                case '\'' -> {
                    if (!quoted) {
                        cur.setLength(0); // espaces avant la chaîne
                    }
                    inStr = true;
                    quoted = true;
                }
                case '(' -> {
                    if (depth == 0) {
                        row = new ArrayList<>();
                        cur.setLength(0);
                        quoted = false;
                    }
                    depth++;
                }
                case ')' -> {
                    depth--;
                    if (depth == 0 && row != null) {
                        row.add(value(cur, quoted));
                        rows.add(row);
                        cur.setLength(0);
                        quoted = false;
                    }
                }
                case ',' -> {
                    if (depth == 1 && row != null) {
                        row.add(value(cur, quoted));
                        cur.setLength(0);
                        quoted = false;
                    }
                }
                default -> {
                    if (depth >= 1) {
                        cur.append(ch);
                    }
                }
            }
        }
        return rows;
    }

    private static String value(StringBuilder cur, boolean quoted) {
        String v = quoted ? cur.toString() : cur.toString().trim();
        return !quoted && v.equalsIgnoreCase("NULL") ? null : v;
    }

    /**
     * Répare le double (ou triple) encodage UTF-8 d'IGS v1 (« Ã© » → « é »), espaces normalisés.
     * Les dates nulles MySQL ({@code 0000-00-00}) deviennent null.
     */
    public static String repair(String s) {
        if (s == null) {
            return null;
        }
        String cur = s;
        for (int pass = 0; pass < 3 && (cur.indexOf('Ã') >= 0 || cur.indexOf('Â') >= 0); pass++) {
            String next = new String(cur.getBytes(CP1252), StandardCharsets.UTF_8);
            if (next.indexOf('�') >= 0) {
                break;
            }
            cur = next;
        }
        cur = cur.replaceAll("[\\u0080-\\u009f\\u00a0]", " ").replaceAll("\\s+", " ").trim();
        return cur.isEmpty() || cur.startsWith("0000-00-00") ? null : cur;
    }
}
