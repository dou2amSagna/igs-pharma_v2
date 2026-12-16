package com.igspharma.importexport;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.DuplicateHeaderMode;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lecture et écriture de fichiers tabulaires : CSV (séparateur et encodage détectés) et Excel
 * (.xlsx). Les en-têtes sont normalisés (minuscules, sans accents ni espaces) pour tolérer les
 * variantes de saisie.
 */
public final class Tabular {

    public enum Format { CSV, XLSX }

    private static final int MAX_ROWS = 100_000;

    private Tabular() {
    }

    public static Format detect(String filename) {
        String f = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (f.endsWith(".xlsx") || f.endsWith(".xls")) {
            return Format.XLSX;
        }
        if (f.endsWith(".csv") || f.endsWith(".txt")) {
            return Format.CSV;
        }
        throw new ApiException(ErrorCode.BAD_FILE, "Format non supporté : CSV ou Excel (.xlsx) attendu");
    }

    /** Normalise un en-tête : « Prix d'achat (boîte) » → « prix_dachat_boite ». */
    public static String normalize(String header) {
        if (header == null) {
            return "";
        }
        String s = Normalizer.normalize(header.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('﻿', ' ')
                .replaceAll("[^a-z0-9]+", "_");
        return s.replaceAll("^_+|_+$", "");
    }

    public static List<Map<String, String>> read(byte[] content, String filename) {
        return detect(filename) == Format.XLSX ? readXlsx(content) : readCsv(content);
    }

    static List<Map<String, String>> readCsv(byte[] content) {
        Charset charset = charsetOf(content);
        String firstLine = new String(content, 0, Math.min(content.length, 4096), charset).split("\\R", 2)[0];
        char delimiter = detectDelimiter(firstLine);
        // en-têtes répétés (« CIP/EAN13 » cinq fois dans le BL valorisé Ubipharm) : la première colonne de ce nom compte
        CSVFormat format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).setHeader().setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true).setTrim(true).setAllowMissingColumnNames(true)
                .setDuplicateHeaderMode(DuplicateHeaderMode.ALLOW_ALL).build();
        try (Reader reader = new InputStreamReader(new ByteArrayInputStream(content), charset);
             CSVParser parser = format.parse(reader)) {
            List<String> headers = parser.getHeaderNames().stream().map(Tabular::normalize).toList();
            List<Map<String, String>> rows = new ArrayList<>();
            for (CSVRecord record : parser) {
                if (rows.size() >= MAX_ROWS) {
                    throw new ApiException(ErrorCode.BAD_FILE, "Fichier trop long (" + MAX_ROWS + " lignes maximum)");
                }
                Map<String, String> row = new LinkedHashMap<>();
                for (int i = 0; i < headers.size() && i < record.size(); i++) {
                    if (!headers.get(i).isEmpty()) {
                        row.putIfAbsent(headers.get(i), record.get(i));
                    }
                }
                rows.add(row);
            }
            return rows;
        } catch (IOException | IllegalArgumentException e) {
            throw new ApiException(ErrorCode.BAD_FILE, "CSV illisible : " + e.getMessage());
        }
    }

    /** Texte d'un fichier : UTF-8 s'il est valide (marque BOM retirée), sinon Windows-1252 (fichiers des extranets). */
    public static String decode(byte[] content) {
        String s = new String(content, charsetOf(content));
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    private static Charset charsetOf(byte[] content) {
        return isUtf8(content) ? StandardCharsets.UTF_8 : Charset.forName("windows-1252");
    }

    /**
     * Lignes brutes d'un fichier CSV / texte (séparateur détecté) ou Excel, sans en-tête : cellules dans l'ordre des
     * colonnes, espaces de bord retirés. Sert aux fichiers des extranets sans ligne d'en-tête.
     */
    public static List<List<String>> readRaw(byte[] content, String filename) {
        String f = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (f.endsWith(".xlsx") || f.endsWith(".xls")) {
            return readRawXlsx(content);
        }
        String text = decode(content);
        char delimiter = detectDelimiter(text.split("\\R", 2)[0]);
        CSVFormat format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).setIgnoreEmptyLines(true).setTrim(true)
                .build();
        try (CSVParser parser = format.parse(new java.io.StringReader(text))) {
            List<List<String>> rows = new ArrayList<>();
            for (CSVRecord record : parser) {
                if (rows.size() >= MAX_ROWS) {
                    throw new ApiException(ErrorCode.BAD_FILE, "Fichier trop long (" + MAX_ROWS + " lignes maximum)");
                }
                rows.add(record.toList());
            }
            return rows;
        } catch (IOException | IllegalArgumentException | java.io.UncheckedIOException e) {
            throw new ApiException(ErrorCode.BAD_FILE, "CSV illisible : " + e.getMessage());
        }
    }

    private static List<List<String>> readRawXlsx(byte[] content) {
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        try (InputStream in = new ByteArrayInputStream(content); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            List<List<String>> rows = new ArrayList<>();
            for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum() && r >= 0; r++) {
                Row row = sheet.getRow(r);
                if (row == null || row.getLastCellNum() <= 0) {
                    continue;
                }
                if (rows.size() >= MAX_ROWS) {
                    throw new ApiException(ErrorCode.BAD_FILE, "Fichier trop long (" + MAX_ROWS + " lignes maximum)");
                }
                List<String> cells = new ArrayList<>();
                for (int c = 0; c < row.getLastCellNum(); c++) {
                    Cell cell = row.getCell(c);
                    cells.add(cell == null ? "" : formatter.formatCellValue(cell).trim());
                }
                if (cells.stream().anyMatch(v -> !v.isEmpty())) {
                    rows.add(cells);
                }
            }
            return rows;
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException api) {
                throw api;
            }
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier Excel illisible");
        }
    }

    static List<Map<String, String>> readXlsx(byte[] content) {
        DataFormatter formatter = new DataFormatter(Locale.FRANCE);
        try (InputStream in = new ByteArrayInputStream(content); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Row headerRow = sheet.getRow(sheet.getFirstRowNum());
            if (headerRow == null) {
                return List.of();
            }
            List<String> headers = new ArrayList<>();
            for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                Cell cell = headerRow.getCell(c);
                headers.add(cell == null ? "" : normalize(formatter.formatCellValue(cell)));
            }
            List<Map<String, String>> rows = new ArrayList<>();
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                if (rows.size() >= MAX_ROWS) {
                    throw new ApiException(ErrorCode.BAD_FILE, "Fichier trop long (" + MAX_ROWS + " lignes maximum)");
                }
                Map<String, String> values = new LinkedHashMap<>();
                boolean any = false;
                for (int c = 0; c < headers.size(); c++) {
                    if (headers.get(c).isEmpty()) {
                        continue;
                    }
                    Cell cell = row.getCell(c);
                    String v = cell == null ? "" : formatter.formatCellValue(cell).trim();
                    any |= !v.isEmpty();
                    values.put(headers.get(c), v);
                }
                if (any) {
                    rows.add(values);
                }
            }
            return rows;
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException api) {
                throw api;
            }
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier Excel illisible");
        }
    }

    // --------------------------------------------------------------- écriture

    public static void writeCsv(OutputStream out, List<String> headers, List<List<Object>> rows) throws IOException {
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}); // BOM UTF-8 pour Excel
        Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        try (CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT.builder().setDelimiter(';').build())) {
            printer.printRecord(headers);
            for (List<Object> row : rows) {
                printer.printRecord(row);
            }
            printer.flush();
        }
    }

    public static void writeXlsx(OutputStream out, String sheetName, List<String> headers, List<List<Object>> rows)
            throws IOException {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200)) {
            Sheet sheet = wb.createSheet(sheetName);
            CellStyle headerStyle = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);
            Row h = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) {
                Cell c = h.createCell(i);
                c.setCellValue(headers.get(i));
                c.setCellStyle(headerStyle);
            }
            int r = 1;
            for (List<Object> row : rows) {
                Row xr = sheet.createRow(r++);
                for (int i = 0; i < row.size(); i++) {
                    Object v = row.get(i);
                    Cell c = xr.createCell(i);
                    if (v instanceof Number n) {
                        c.setCellValue(n.doubleValue());
                    } else if (v != null) {
                        c.setCellValue(v.toString());
                    }
                }
            }
            sheet.createFreezePane(0, 1);
            wb.write(out);
            wb.dispose();
        }
    }

    private static boolean isUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    private static char detectDelimiter(String line) {
        int semi = count(line, ';');
        int comma = count(line, ',');
        int tab = count(line, '\t');
        if (tab > semi && tab > comma) {
            return '\t';
        }
        return semi >= comma ? ';' : ',';
    }

    private static int count(String s, char c) {
        int n = 0;
        for (char x : s.toCharArray()) {
            if (x == c) {
                n++;
            }
        }
        return n;
    }
}
