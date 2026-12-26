package com.igspharma.commercial;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Mise en forme des documents commerciaux : montants, dates en toutes lettres, nombres en lettres, XHTML. */
final class CommercialFormat {

    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH);
    static final String NBSP = "\u00a0";

    private CommercialFormat() {
    }

    /** 1 195 000 (espace insécable ordinaire : la police des PDF n'a pas l'espace fine). */
    static String money(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) {
                b.append(NBSP);
            }
            b.append(s.charAt(i));
        }
        return (n < 0 ? "-" : "") + b;
    }

    static String date(LocalDate d) {
        return d == null ? "" : LONG.format(d);
    }

    static String month(YearMonth m) {
        return m == null ? "" : MONTH.format(m);
    }

    static String rate(BigDecimal r) {
        return r == null ? "0" : r.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    /** Échappement XHTML (les PDF sont produits à partir de XHTML bien formé). */
    static String esc(Object o) {
        if (o == null) {
            return "";
        }
        String s = o.toString();
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\u202f' -> b.append(NBSP);
                case '\u2013', '\u2014' -> b.append(',');
                default -> {
                    if (c >= 0x20 || c == '\n' || c == '\t') {
                        b.append(c);
                    }
                }
            }
        }
        return b.toString();
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Nombre en lettres, écriture traditionnelle (comme l'outil de devis) : « trois cent soixante-dix mille ». */
    static String words(long x) {
        long v = Math.abs(x);
        if (v == 0) {
            return "zéro";
        }
        List<String> p = new ArrayList<>();
        long md = v / 1_000_000_000L;
        v %= 1_000_000_000L;
        long mi = v / 1_000_000L;
        v %= 1_000_000L;
        long th = v / 1000;
        v %= 1000;
        if (md > 0) {
            p.add(lt1000((int) md) + (md > 1 ? " milliards" : " milliard"));
        }
        if (mi > 0) {
            p.add(lt1000((int) mi) + (mi > 1 ? " millions" : " million"));
        }
        if (th > 0) {
            p.add(th == 1 ? "mille" : lt1000((int) th).replaceAll("(cent|vingt)s$", "$1") + " mille");
        }
        if (v > 0) {
            p.add(lt1000((int) v));
        }
        return String.join(" ", p);
    }

    private static final String[] U = {"zéro", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix",
            "onze", "douze", "treize", "quatorze", "quinze", "seize"};
    private static final String[] T = {"", "dix", "vingt", "trente", "quarante", "cinquante", "soixante"};

    private static String lt100(int k) {
        if (k <= 16) {
            return U[k];
        }
        if (k < 20) {
            return "dix-" + U[k - 10];
        }
        if (k < 70) {
            int a = k / 10;
            int u = k % 10;
            return T[a] + (u == 1 ? " et un" : u > 0 ? "-" + U[u] : "");
        }
        if (k < 80) {
            return "soixante" + (k == 71 ? " et onze" : "-" + lt100(k - 60));
        }
        if (k == 80) {
            return "quatre-vingts";
        }
        return "quatre-vingt-" + lt100(k - 80);
    }

    private static String lt1000(int k) {
        int c = k / 100;
        int r = k % 100;
        String h = c == 0 ? "" : c == 1 ? "cent" : U[c] + (r == 0 ? " cents" : " cent");
        String rest = r > 0 ? lt100(r) : "";
        return (h + (h.isEmpty() || rest.isEmpty() ? "" : " ") + rest).trim();
    }
}
