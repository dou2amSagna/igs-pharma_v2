package com.igspharma.migration;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Archive d'export PillTrack (« Exporter toutes mes données ») : un fichier CSV par type de données,
 * séparateur « ; », UTF-8 avec BOM, en-têtes en français. Les lignes sont rendues avec leurs en-têtes
 * d'origine ; les valeurs vides deviennent null.
 */
public final class PilltrackArchive {

    static final long MAX_UNCOMPRESSED = 200L * 1024 * 1024;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter DAY_TIME_S = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    private final Map<String, List<Map<String, String>>> files;
    private final String readme;

    private PilltrackArchive(Map<String, List<Map<String, String>>> files, String readme) {
        this.files = files;
        this.readme = readme;
    }

    public static PilltrackArchive parse(byte[] zip) {
        Map<String, List<Map<String, String>>> files = new LinkedHashMap<>();
        String readme = null;
        long total = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                String name = e.getName().replace('\\', '/');
                name = name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
                byte[] content = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, MAX_UNCOMPRESSED - total + 1));
                total += content.length;
                if (total > MAX_UNCOMPRESSED) {
                    throw new ApiException(ErrorCode.BAD_FILE, "Archive trop volumineuse une fois décompressée");
                }
                String text = new String(content, StandardCharsets.UTF_8);
                if (!text.isEmpty() && text.charAt(0) == '﻿') {
                    text = text.substring(1);
                }
                if (name.endsWith(".csv")) {
                    files.put(name, csv(text));
                } else if (name.startsWith("lisez-moi")) {
                    readme = text;
                }
            }
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.BAD_FILE, "Archive ZIP illisible : " + ex.getMessage());
        }
        if (!files.containsKey("catalogue.csv")) {
            throw new ApiException(ErrorCode.BAD_FILE, "Ce n'est pas un export PillTrack : catalogue.csv absent de l'archive");
        }
        return new PilltrackArchive(files, readme);
    }

    static List<Map<String, String>> csv(String text) {
        List<Map<String, String>> rows = new ArrayList<>();
        try (Reader r = new StringReader(text);
             CSVParser p = CSVFormat.DEFAULT.builder().setDelimiter(';').setHeader().setSkipHeaderRecord(true)
                     .setIgnoreEmptyLines(true).setAllowMissingColumnNames(true).build().parse(r)) {
            List<String> headers = p.getHeaderNames();
            for (CSVRecord rec : p) {
                Map<String, String> row = new HashMap<>();
                for (int i = 0; i < headers.size() && i < rec.size(); i++) {
                    String v = rec.get(i);
                    row.put(headers.get(i), v == null || v.isBlank() ? null : v.trim());
                }
                rows.add(row);
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.BAD_FILE, "CSV PillTrack illisible : " + ex.getMessage());
        }
        return rows;
    }

    /** Lignes d'un fichier (liste vide s'il est absent). */
    public List<Map<String, String>> rows(String file) {
        return files.getOrDefault(file, List.of());
    }

    public Map<String, Integer> counts() {
        Map<String, Integer> out = new LinkedHashMap<>();
        files.forEach((k, v) -> out.put(k, v.size()));
        return out;
    }

    /** Date et heure de l'export, lues dans le LISEZ-MOI (« exportées par PillTrack le 05/12/2026 23:20:47 »). */
    public String exportedAt() {
        if (readme == null) {
            return null;
        }
        var m = java.util.regex.Pattern.compile("le (\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2}(?::\\d{2})?)").matcher(readme);
        return m.find() ? m.group(1) : null;
    }

    // ------------------------------------------------------------------ valeurs

    /** Montant en francs (espaces de milliers et virgule décimale tolérés), 0 si vide. */
    static long money(String v) {
        BigDecimal d = decimal(v);
        return d == null ? 0 : d.setScale(0, RoundingMode.HALF_UP).longValue();
    }

    static BigDecimal decimal(String v) {
        if (v == null) {
            return null;
        }
        String s = v.replaceAll("[\\s\\u00A0\\u202F]", "").replace(',', '.').replaceAll("[^0-9.+-]", "");
        if (s.isEmpty() || s.equals("-") || s.equals(".")) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static int integer(String v) {
        BigDecimal d = decimal(v);
        return d == null ? 0 : d.setScale(0, RoundingMode.HALF_UP).intValue();
    }

    static LocalDate date(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s, DAY);
        } catch (DateTimeParseException e) {
            try {
                return LocalDate.parse(s.substring(0, Math.min(10, s.length())));
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }

    static Instant instant(String v, ZoneId zone) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        for (DateTimeFormatter f : List.of(DAY_TIME_S, DAY_TIME)) {
            try {
                return LocalDateTime.parse(s, f).atZone(zone).toInstant();
            } catch (DateTimeParseException e) {
                // format suivant
            }
        }
        LocalDate d = date(s);
        return d == null ? null : d.atStartOfDay(zone).toInstant();
    }

    static boolean yes(String v) {
        return v != null && (v.equalsIgnoreCase("oui") || v.equalsIgnoreCase("yes") || v.equalsIgnoreCase("true") || v.equals("1"));
    }

    /** Clé de rapprochement : majuscules, sans accents ni ponctuation, espaces simples. */
    static String key(String s) {
        if (s == null) {
            return "";
        }
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9/]+", " ").trim();
    }
}
