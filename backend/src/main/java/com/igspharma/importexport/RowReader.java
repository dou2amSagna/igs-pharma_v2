package com.igspharma.importexport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lecture typée d'une ligne importée, avec alias de colonnes et messages d'erreur clairs.
 * Lève {@link RowException} pour signaler une erreur sur la ligne courante.
 */
public final class RowReader {

    public static class RowException extends RuntimeException {
        private final String column;

        public RowException(String column, String message) {
            super(message);
            this.column = column;
        }

        public String column() {
            return column;
        }
    }

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ofPattern("dd/MM/yyyy"), DateTimeFormatter.ofPattern("d/M/yyyy"),
            DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("MM/yyyy"), DateTimeFormatter.ofPattern("dd/MM/yy"));

    private final Map<String, String> row;

    public RowReader(Map<String, String> row) {
        this.row = row;
    }

    /** Valeurs non vides des colonnes commençant par le préfixe (clé sans le préfixe). */
    public Map<String, String> prefixed(String prefix) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        row.forEach((k, v) -> {
            if (k.startsWith(prefix) && k.length() > prefix.length() && v != null && !v.isBlank()) {
                out.put(k.substring(prefix.length()), v.trim());
            }
        });
        return out;
    }

    /** Première valeur non vide parmi les alias. */
    public String text(String... aliases) {
        for (String a : aliases) {
            String v = row.get(a);
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    public String required(String label, String... aliases) {
        String v = text(aliases);
        if (v == null) {
            throw new RowException(aliases[0], "Colonne obligatoire vide : " + label);
        }
        return v;
    }

    public Long amount(String label, String... aliases) {
        String v = text(aliases);
        if (v == null) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(v.replace(" ", "").replace(" ", "").replace(",", "."));
            if (d.signum() < 0) {
                throw new RowException(aliases[0], label + " négatif");
            }
            return d.setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new RowException(aliases[0], label + " invalide : " + v);
        }
    }

    public Integer integer(String label, String... aliases) {
        Long v = amount(label, aliases);
        return v == null ? null : Math.toIntExact(v);
    }

    public BigDecimal decimal(String label, String... aliases) {
        String v = text(aliases);
        if (v == null) {
            return null;
        }
        try {
            return new BigDecimal(v.replace("%", "").replace(" ", "").replace(",", "."));
        } catch (NumberFormatException e) {
            throw new RowException(aliases[0], label + " invalide : " + v);
        }
    }

    public Boolean bool(String... aliases) {
        String v = text(aliases);
        if (v == null) {
            return null;
        }
        String s = v.toLowerCase(Locale.ROOT);
        return switch (s) {
            case "oui", "o", "yes", "y", "true", "vrai", "1", "x", "ls" -> true;
            case "non", "n", "no", "false", "faux", "0", "non ls" -> false;
            default -> throw new RowException(aliases[0], "Valeur oui/non attendue : " + v);
        };
    }

    public LocalDate date(String label, String... aliases) {
        String v = text(aliases);
        if (v == null) {
            return null;
        }
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                if (f.toString().contains("DayOfMonth") || v.length() > 7) {
                    return LocalDate.parse(v, f);
                }
                // MM/yyyy : dernier jour du mois (usage courant des dates de péremption)
                java.time.YearMonth ym = java.time.YearMonth.parse(v, f);
                return ym.atEndOfMonth();
            } catch (DateTimeParseException e) {
                // format suivant
            }
        }
        throw new RowException(aliases[0], label + " invalide (jj/mm/aaaa attendu) : " + v);
    }

    /** Valeurs multiples séparées par « | », « ; » ou « , ». */
    public List<String> list(String... aliases) {
        String v = text(aliases);
        if (v == null) {
            return List.of();
        }
        return Arrays.stream(v.split("[|;,]")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
