package com.igspharma.purchasing;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.importexport.Tabular;
import com.igspharma.purchasing.domain.ExchangeConfig;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Lecture et écriture des fichiers d'échange fournisseurs selon leur profil (classe sans état, testée
 * unitairement) : BC au format de l'extranet, BL / facture en CSV ou Excel (avec ou sans en-tête), en texte ou en
 * PDF texte. Un profil peut décrire plusieurs fichiers, reconnus par leur signature.
 */
public final class ExchangeFormats {

    public static final Set<String> ORDER_FIELDS = Set.of("CODE", "LABEL", "QUANTITY", "UNIT_PRICE", "ACCOUNT",
            "ORDER_NUMBER", "DATE");
    /** Colonnes d'un format TABLE. */
    public static final Set<String> TABLE_KEYS = Set.of("code", "barcode", "altCodes", "label", "orderedQuantity",
            "quantity", "freeQuantity", "lot", "expiry", "unitPrice", "publicPrice", "vatRate", "reference", "date");
    private static final Set<String> KINDS = Set.of("TABLE", "TEXT", "PDF");
    /** Lignes examinées pour reconnaître un fichier CSV / Excel / texte. */
    private static final int SIGNATURE_LINES = 5;

    /** Ligne de commande à exporter. */
    public record OrderRow(String code, String label, int quantity, long unitPrice) {
    }

    /**
     * Ligne lue dans un BL.
     *
     * @param barcode         code-barres lu dans une colonne à part
     * @param altCodes        autres codes du produit donnés par le fichier (ancien CIP, EAN…)
     * @param orderedQuantity quantité commandée, si le fichier la donne (quantité livrée : {@code quantity})
     * @param publicPrice     prix public indicatif
     */
    public record ParsedLine(String code, String label, int quantity, int freeQuantity, String lot,
                             LocalDate expiry, Long unitPrice, BigDecimal vatRate, List<String> warnings,
                             String barcode, List<String> altCodes, Integer orderedQuantity, Long publicPrice) {
        public ParsedLine(String code, String label, int quantity, int freeQuantity, String lot, LocalDate expiry,
                          Long unitPrice, BigDecimal vatRate, List<String> warnings) {
            this(code, label, quantity, freeQuantity, lot, expiry, unitPrice, vatRate, warnings, null, List.of(), null,
                    null);
        }

        /** Codes à essayer pour reconnaître le produit, dans l'ordre (voir {@link #codeVariants(List)}). */
        public List<String> codes() {
            List<String> all = new ArrayList<>();
            all.add(code);
            all.add(barcode);
            all.addAll(altCodes == null ? List.of() : altCodes);
            return codeVariants(all);
        }
    }

    /**
     * BL lu.
     *
     * @param date   date du document, si le format la donne
     * @param format nom du format qui a lu le fichier
     */
    public record ParsedDelivery(String reference, List<ParsedLine> lines, int ignoredRows, LocalDate date,
                                 String format) {
        public ParsedDelivery(String reference, List<ParsedLine> lines, int ignoredRows) {
            this(reference, lines, ignoredRows, null, null);
        }
    }

    private ExchangeFormats() {
    }

    // ------------------------------------------------------------ validation

    public static void validate(ExchangeConfig c) {
        List<String> errors = new ArrayList<>();
        if (c.order() != null) {
            var o = c.order();
            if (o.columns() == null || o.columns().isEmpty()) {
                errors.add("order.columns : au moins une colonne");
            } else {
                o.columns().stream().filter(col -> !ORDER_FIELDS.contains(col.field()))
                        .forEach(col -> errors.add("order.columns : champ inconnu " + col.field()));
            }
            if (o.separator() == null || o.separator().length() != 1) {
                errors.add("order.separator : un seul caractère");
            }
            List<String> types = new ArrayList<>();
            types.add(o.codeType());
            types.addAll(o.codeFallback() == null ? List.of() : o.codeFallback());
            for (String t : types) {
                try {
                    CodeType.valueOf(t == null ? "" : t);
                } catch (IllegalArgumentException e) {
                    errors.add("order.codeType / codeFallback : CIP, EAN, SUPPLIER ou INTERNAL");
                    break;
                }
            }
            if (o.lineEnding() != null && !Set.of("CRLF", "LF").contains(o.lineEnding())) {
                errors.add("order.lineEnding : CRLF ou LF");
            }
            try {
                charset(o.encoding());
            } catch (IllegalArgumentException e) {
                errors.add("order.encoding : encodage inconnu");
            }
        }
        if (c.deliveryCsv() != null) {
            Map<String, String> cols = c.deliveryCsv().columns();
            if (cols == null || !cols.containsKey("quantity") || !(cols.containsKey("code") || cols.containsKey("label"))) {
                errors.add("deliveryCsv.columns : quantity et code (ou label) obligatoires");
            }
        }
        if (c.deliveryPdf() != null) {
            try {
                Pattern p = Pattern.compile(c.deliveryPdf().linePattern());
                String s = p.pattern();
                if (!s.contains("(?<quantity>") || !(s.contains("(?<code>") || s.contains("(?<label>"))) {
                    errors.add("deliveryPdf.linePattern : groupes quantity et code (ou label) obligatoires");
                }
                if (c.deliveryPdf().referencePattern() != null) {
                    Pattern.compile(c.deliveryPdf().referencePattern());
                }
            } catch (PatternSyntaxException | NullPointerException e) {
                errors.add("deliveryPdf : expression régulière invalide");
            }
        }
        if (c.formats() != null) {
            for (ExchangeConfig.DeliveryFormat f : c.formats()) {
                validateFormat(f, errors);
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, String.join(" ; ", errors));
        }
    }

    private static void validateFormat(ExchangeConfig.DeliveryFormat f, List<String> errors) {
        String name = "formats[" + (f.name() == null ? "?" : f.name()) + "]";
        if (f.name() == null || f.name().isBlank()) {
            errors.add(name + ".name : obligatoire");
        }
        if (f.kind() == null || !KINDS.contains(f.kind().toUpperCase())) {
            errors.add(name + ".kind : TABLE, TEXT ou PDF");
            return;
        }
        for (String regex : new String[]{f.signature(), f.referencePattern(), f.datePattern(), f.continuationPattern()}) {
            if (regex != null && !compiles(regex)) {
                errors.add(name + " : expression régulière invalide " + regex);
            }
        }
        if (f.referencePattern() != null && compiles(f.referencePattern()) && !f.referencePattern().contains("(?<ref>")) {
            errors.add(name + ".referencePattern : groupe ref obligatoire");
        }
        if (f.datePattern() != null && compiles(f.datePattern()) && !f.datePattern().contains("(?<date>")) {
            errors.add(name + ".datePattern : groupe date obligatoire");
        }
        if (f.table()) {
            Map<String, String> cols = f.columns();
            if (cols == null || !cols.containsKey("quantity")
                    || !(cols.containsKey("code") || cols.containsKey("label") || cols.containsKey("barcode"))) {
                errors.add(name + ".columns : quantity et code (ou label) obligatoires");
                return;
            }
            cols.forEach((k, v) -> {
                if (!TABLE_KEYS.contains(k)) {
                    errors.add(name + ".columns : clé inconnue " + k);
                }
                for (String spec : specs(v)) {
                    if (spec.startsWith("#") && !spec.matches("#[1-9]\\d{0,2}")) {
                        errors.add(name + ".columns." + k + " : numéro de colonne invalide " + spec);
                    }
                    if (!spec.startsWith("#") && Boolean.FALSE.equals(f.header())) {
                        errors.add(name + ".columns." + k + " : fichier sans en-tête, colonne par numéro (#1, #2…)");
                    }
                }
            });
        } else if (f.linePattern() == null || !compiles(f.linePattern())) {
            errors.add(name + ".linePattern : expression régulière invalide");
        } else if (!f.linePattern().contains("(?<quantity>")
                || !(f.linePattern().contains("(?<code>") || f.linePattern().contains("(?<label>"))) {
            errors.add(name + ".linePattern : groupes quantity et code (ou label) obligatoires");
        }
    }

    private static boolean compiles(String regex) {
        try {
            Pattern.compile(regex);
            return true;
        } catch (PatternSyntaxException e) {
            return false;
        }
    }

    // --------------------------------------------------------------- BC CSV

    public static byte[] orderCsv(ExchangeConfig.OrderFormat f, List<OrderRow> rows, String account, String orderNumber,
                                  LocalDate date) {
        char sep = f.separator().charAt(0);
        boolean comma = Boolean.TRUE.equals(f.decimalComma());
        String eol = "LF".equals(f.lineEnding()) ? "\n" : "\r\n";
        String end = Boolean.TRUE.equals(f.trailingSeparator()) ? sep + eol : eol;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Writer w = new OutputStreamWriter(bytes, charset(f.encoding()))) {
            if (!Boolean.FALSE.equals(f.header())) {
                w.write(join(f.columns().stream().map(ExchangeConfig.Column::header).toList(), sep));
                w.write(end);
            }
            for (OrderRow r : rows) {
                List<String> cells = new ArrayList<>();
                for (ExchangeConfig.Column col : f.columns()) {
                    cells.add(switch (col.field()) {
                        case "CODE" -> r.code();
                        case "LABEL" -> r.label();
                        case "QUANTITY" -> String.valueOf(r.quantity());
                        case "UNIT_PRICE" -> comma ? String.valueOf(r.unitPrice()).replace('.', ',') : String.valueOf(r.unitPrice());
                        case "ACCOUNT" -> account == null ? "" : account;
                        case "ORDER_NUMBER" -> orderNumber;
                        case "DATE" -> date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
                        default -> "";
                    });
                }
                w.write(join(cells, sep));
                w.write(end);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    /** Types de code essayés pour l'export du BC : le type principal puis ceux de repli, sans doublon. */
    public static List<CodeType> orderCodeTypes(ExchangeConfig.OrderFormat f) {
        Set<CodeType> types = new LinkedHashSet<>();
        types.add(CodeType.valueOf(f.codeType()));
        if (f.codeFallback() != null) {
            f.codeFallback().forEach(t -> types.add(CodeType.valueOf(t)));
        }
        return List.copyOf(types);
    }

    private static String join(List<String> cells, char sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            String v = cells.get(i) == null ? "" : cells.get(i);
            if (v.indexOf(sep) >= 0 || v.contains("\"") || v.contains("\n")) {
                v = "\"" + v.replace("\"", "\"\"") + "\"";
            }
            sb.append(v);
        }
        return sb.toString();
    }

    static Charset charset(String encoding) {
        return Charset.forName(encoding == null || encoding.isBlank() ? "UTF-8" : encoding);
    }

    // ------------------------------------------------------- BL : tous formats

    /** Fichier PDF : extension .pdf ou en-tête %PDF dans le premier kilo-octet (certains extranets le précèdent d'octets). */
    public static boolean isPdf(byte[] content, String filename) {
        if (filename != null && filename.toLowerCase().endsWith(".pdf")) {
            return true;
        }
        String head = new String(content, 0, Math.min(content.length, 1024), StandardCharsets.ISO_8859_1);
        return head.contains("%PDF-");
    }

    /** Texte d'un PDF, colonnes dans l'ordre de lecture ; PDF sans texte (scanné) refusé. */
    public static String pdfText(byte[] content) {
        try (PDDocument doc = Loader.loadPDF(content)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(doc);
            if (text.isBlank()) {
                throw new ApiException(ErrorCode.FILE_UNREADABLE, "PDF sans texte (document scanné) : saisir le BL ou "
                        + "importer le fichier CSV du fournisseur");
            }
            return text;
        } catch (IOException e) {
            throw new ApiException(ErrorCode.FILE_UNREADABLE, "PDF illisible");
        }
    }

    /** Contenu d'un fichier, lu une seule fois quel que soit le nombre de formats essayés. */
    public static final class Source {
        private final byte[] content;
        private final String filename;
        private final boolean pdf;
        private String text;
        private List<List<String>> rows;

        public Source(byte[] content, String filename) {
            this.content = content;
            this.filename = filename == null ? "" : filename;
            this.pdf = isPdf(content, filename);
        }

        /** Source déjà extraite d'un PDF. */
        public static Source ofPdfText(String text) {
            Source s = new Source(new byte[0], "document.pdf");
            s.text = text;
            return s;
        }

        public boolean pdf() {
            return pdf;
        }

        boolean excel() {
            String f = filename.toLowerCase();
            return f.endsWith(".xlsx") || f.endsWith(".xls");
        }

        public String text() {
            if (text == null) {
                text = pdf ? pdfText(content) : excel() ? "" : Tabular.decode(content);
            }
            return text;
        }

        public List<List<String>> rows() {
            if (rows == null) {
                rows = Tabular.readRaw(content, filename);
            }
            return rows;
        }

        boolean accepts(ExchangeConfig.DeliveryFormat f) {
            return f.pdf() ? pdf : !pdf && (f.table() || f.text() && !excel());
        }

        /** Signature du format : cherchée dans le texte du PDF, ou dans les premières lignes (cellules jointes par « ; »). */
        boolean signed(ExchangeConfig.DeliveryFormat f) {
            if (f.signature() == null || f.signature().isBlank()) {
                return true;
            }
            String where;
            if (f.pdf()) {
                where = text();
            } else if (f.text()) {
                where = String.join("\n", text().lines().filter(l -> !l.isBlank()).limit(SIGNATURE_LINES).toList());
            } else {
                where = String.join("\n", rows().stream().limit(SIGNATURE_LINES).map(r -> String.join(";", r)).toList());
            }
            return Pattern.compile(f.signature()).matcher(where).find();
        }
    }

    /** Le fichier porte la signature d'au moins un format du profil (formats sans signature exclus). */
    public static boolean recognizes(ExchangeConfig c, Source src) {
        return c.deliveryFormats().stream().anyMatch(f -> f.signature() != null && !f.signature().isBlank()
                && src.accepts(f) && safeSigned(src, f));
    }

    private static boolean safeSigned(Source src, ExchangeConfig.DeliveryFormat f) {
        try {
            return src.signed(f);
        } catch (ApiException e) {
            return false;
        }
    }

    /**
     * BL lu par le premier format du profil qui reconnaît le fichier et en tire au moins une ligne. Aucun format
     * applicable : vide ; un seul format essayé et en échec : son erreur.
     */
    public static Optional<ParsedDelivery> read(ExchangeConfig c, Source src) {
        ApiException last = null;
        int tried = 0;
        for (ExchangeConfig.DeliveryFormat f : c.deliveryFormats()) {
            if (!src.accepts(f) || !safeSigned(src, f)) {
                continue;
            }
            tried++;
            try {
                ParsedDelivery p = f.table() ? parseTable(src.rows(), f) : parseText(src.text(), f);
                if (!p.lines().isEmpty()) {
                    return Optional.of(p);
                }
            } catch (ApiException e) {
                last = e;
            }
        }
        if (tried == 1 && last != null) {
            throw last;
        }
        return Optional.empty();
    }

    // --------------------------------------------------------------- BL CSV

    /** Lignes d'un tableau (en-têtes normalisés par {@link Tabular}) selon le profil. */
    public static ParsedDelivery parseRows(List<Map<String, String>> rows, ExchangeConfig.DeliveryCsv f) {
        Map<String, String> cols = f.columns();
        List<ParsedLine> out = new ArrayList<>();
        int ignored = 0;
        for (Map<String, String> row : rows) {
            String code = cell(row, cols, "code");
            String label = cell(row, cols, "label");
            String qty = cell(row, cols, "quantity");
            if ((code == null && label == null) || qty == null) {
                ignored++; // ligne de total, ligne vide…
                continue;
            }
            out.add(line(code, label, qty, cell(row, cols, "freeQuantity"), cell(row, cols, "lot"),
                    cell(row, cols, "expiry"), cell(row, cols, "unitPrice"), cell(row, cols, "vatRate"), f.dateFormat()));
        }
        if (out.isEmpty()) {
            throw new ApiException(ErrorCode.FILE_UNREADABLE, "Aucune ligne reconnue : vérifier les colonnes du profil "
                    + cols.values());
        }
        return new ParsedDelivery(null, out, ignored);
    }

    private static String cell(Map<String, String> row, Map<String, String> cols, String key) {
        String header = cols.get(key);
        if (header == null) {
            return null;
        }
        String v = row.get(Tabular.normalize(header));
        return v == null || v.isBlank() ? null : v.trim();
    }

    /**
     * Lignes brutes d'un CSV / Excel selon un format TABLE : colonnes par nom d'en-tête (première ligne) ou par numéro
     * « #3 » ; fichier sans en-tête : {@code header = false}. Une ligne sans code ni désignation, ou sans quantité
     * lisible, est ignorée (total, ligne vide…).
     */
    public static ParsedDelivery parseTable(List<List<String>> rows, ExchangeConfig.DeliveryFormat f) {
        boolean header = !Boolean.FALSE.equals(f.header());
        Map<String, Integer> index = new HashMap<>();
        if (header && !rows.isEmpty()) {
            List<String> h = rows.get(0);
            for (int i = 0; i < h.size(); i++) {
                index.putIfAbsent(Tabular.normalize(h.get(i)), i);
            }
        }
        Map<String, List<Integer>> cols = new HashMap<>();
        List<String> missing = new ArrayList<>();
        f.columns().forEach((key, value) -> {
            List<Integer> idx = new ArrayList<>();
            for (String spec : specs(value)) {
                Integer i = spec.startsWith("#") ? Integer.valueOf(Integer.parseInt(spec.substring(1)) - 1)
                        : index.get(Tabular.normalize(spec));
                if (i == null) {
                    missing.add(spec);
                } else {
                    idx.add(i);
                }
            }
            cols.put(key, idx);
        });
        boolean noProduct = cols.getOrDefault("code", List.of()).isEmpty()
                && cols.getOrDefault("label", List.of()).isEmpty() && cols.getOrDefault("barcode", List.of()).isEmpty();
        if (cols.getOrDefault("quantity", List.of()).isEmpty() || noProduct) {
            throw new ApiException(ErrorCode.FILE_UNREADABLE, "Colonnes absentes du fichier : " + missing);
        }
        List<ParsedLine> out = new ArrayList<>();
        String reference = null;
        LocalDate date = null;
        int ignored = 0;
        for (List<String> row : rows.subList(header && !rows.isEmpty() ? 1 : 0, rows.size())) {
            String code = cell(row, cols, "code");
            String barcode = cell(row, cols, "barcode");
            String label = cell(row, cols, "label");
            String qty = cell(row, cols, "quantity");
            if ((code == null && label == null && barcode == null) || qty == null || !numeric(qty)) {
                ignored++;
                continue;
            }
            if (reference == null) {
                reference = cell(row, cols, "reference");
            }
            if (date == null && cell(row, cols, "date") != null) {
                date = date(cell(row, cols, "date"), f.dateFormat());
            }
            List<String> alt = new ArrayList<>();
            for (int i : cols.getOrDefault("altCodes", List.of())) {
                String v = i < row.size() ? row.get(i).trim() : "";
                if (!v.isEmpty()) {
                    alt.add(v);
                }
            }
            ParsedLine l = line(code == null ? barcode : code, label, qty, cell(row, cols, "freeQuantity"),
                    cell(row, cols, "lot"), cell(row, cols, "expiry"), cell(row, cols, "unitPrice"),
                    cell(row, cols, "vatRate"), f.dateFormat());
            out.add(withExtras(l, code == null ? null : barcode, alt, cell(row, cols, "orderedQuantity"),
                    cell(row, cols, "publicPrice")));
        }
        if (out.isEmpty()) {
            throw new ApiException(ErrorCode.FILE_UNREADABLE, "Aucune ligne reconnue : vérifier les colonnes du profil "
                    + f.columns().values());
        }
        return new ParsedDelivery(reference, out, ignored, date, f.name());
    }

    private static List<String> specs(String value) {
        return value == null ? List.of() : List.of(value.split("\\s*,\\s*")).stream().map(String::trim)
                .filter(s -> !s.isEmpty()).toList();
    }

    private static String cell(List<String> row, Map<String, List<Integer>> cols, String key) {
        List<Integer> idx = cols.get(key);
        if (idx == null || idx.isEmpty()) {
            return null;
        }
        int i = idx.get(0);
        String v = i < row.size() ? row.get(i) : null;
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static boolean numeric(String v) {
        try {
            amount(v);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // --------------------------------------------------------------- BL PDF

    /** Texte extrait d'un PDF : une ligne de BL par ligne de texte reconnue par l'expression du profil. */
    public static ParsedDelivery parseText(String text, ExchangeConfig.DeliveryPdf f) {
        return parseText(text, new ExchangeConfig.DeliveryFormat("PDF", "PDF", null, null, null, f.linePattern(),
                f.referencePattern(), null, f.dateFormat(), null));
    }

    /**
     * Texte (PDF ou fichier texte) selon un format : une ligne de BL par ligne reconnue ; une ligne qui suit une ligne
     * de produit et répond à {@code continuationPattern} complète sa désignation (désignation coupée à largeur fixe).
     */
    public static ParsedDelivery parseText(String text, ExchangeConfig.DeliveryFormat f) {
        Pattern linePattern = Pattern.compile(f.linePattern());
        Set<String> groups = groupNames(f.linePattern());
        Pattern continuation = f.continuationPattern() == null ? null : Pattern.compile(f.continuationPattern());
        String reference = find(text, f.referencePattern(), "ref");
        String rawDate = find(text, f.datePattern(), "date");
        LocalDate date = rawDate == null ? null : date(rawDate, f.dateFormat());
        List<ParsedLine> out = new ArrayList<>();
        int ignored = 0;
        boolean afterProduct = false;
        for (String raw : text.split("\\R")) {
            String spaced = raw.replace('\u00A0', ' ').stripTrailing();
            String l = spaced.strip();
            if (l.isEmpty()) {
                continue;
            }
            Matcher m = linePattern.matcher(l);
            if (m.matches()) {
                ParsedLine p = line(g(m, groups, "code"), g(m, groups, "label"), g(m, groups, "quantity"),
                        g(m, groups, "free"), g(m, groups, "lot"), g(m, groups, "expiry"), g(m, groups, "price"),
                        g(m, groups, "vat"), f.dateFormat());
                out.add(withExtras(p, g(m, groups, "barcode"), List.of(), g(m, groups, "ordered"),
                        g(m, groups, "public")));
                afterProduct = true;
                continue;
            }
            if (afterProduct && continuation != null && continuation.matcher(spaced).matches()) {
                // désignation coupée : la suite est recollée telle quelle (« F/60 » + « ML », « CPR » + « BT/30 »)
                ParsedLine prev = out.removeLast();
                String label = prev.label() == null ? l : (prev.label() + spaced).replaceAll("\\s+", " ").strip();
                out.add(new ParsedLine(prev.code(), label, prev.quantity(), prev.freeQuantity(), prev.lot(),
                        prev.expiry(), prev.unitPrice(), prev.vatRate(), prev.warnings(), prev.barcode(),
                        prev.altCodes(), prev.orderedQuantity(), prev.publicPrice()));
                afterProduct = false;
                continue;
            }
            afterProduct = false;
            ignored++;
        }
        if (out.isEmpty()) {
            throw new ApiException(ErrorCode.FILE_UNREADABLE, "Aucune ligne du PDF ne correspond au modèle du fournisseur "
                    + "(PDF scanné ou format modifié ?)");
        }
        return new ParsedDelivery(reference, out, ignored, date, f.name());
    }

    private static String find(String text, String regex, String group) {
        if (regex == null || regex.isBlank()) {
            return null;
        }
        Matcher m = Pattern.compile(regex).matcher(text);
        return m.find() && m.group(group) != null ? m.group(group).trim() : null;
    }

    private static Set<String> groupNames(String regex) {
        Set<String> names = new LinkedHashSet<>();
        Matcher m = Pattern.compile("\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>").matcher(regex);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    private static String g(Matcher m, Set<String> groups, String name) {
        if (!groups.contains(name)) {
            return null;
        }
        String v = m.group(name);
        return v == null || v.isBlank() ? null : v.trim();
    }

    // ----------------------------------------------------------- conversions

    private static ParsedLine line(String code, String label, String qty, String free, String lot, String expiry,
                                   String price, String vat, String dateFormat) {
        List<String> warnings = new ArrayList<>();
        int quantity = integer(qty, warnings, "quantité");
        int freeQty = free == null ? 0 : integer(free, warnings, "unités gratuites");
        LocalDate exp = null;
        if (expiry != null) {
            exp = date(expiry, dateFormat);
            if (exp == null) {
                warnings.add("Date de péremption illisible : " + expiry);
            }
        }
        Long unitPrice = null;
        if (price != null) {
            try {
                unitPrice = amount(price).setScale(0, RoundingMode.HALF_UP).longValueExact();
            } catch (NumberFormatException | ArithmeticException e) {
                warnings.add("Prix illisible : " + price);
            }
        }
        BigDecimal vatRate = null;
        if (vat != null) {
            try {
                vatRate = amount(vat.replace("%", ""));
            } catch (NumberFormatException e) {
                warnings.add("TVA illisible : " + vat);
            }
        }
        return new ParsedLine(code, label, quantity, freeQty, lot, exp, unitPrice, vatRate, warnings);
    }

    private static ParsedLine withExtras(ParsedLine l, String barcode, List<String> alt, String ordered, String pub) {
        Integer orderedQty = null;
        if (ordered != null) {
            try {
                orderedQty = amount(ordered).setScale(0, RoundingMode.DOWN).intValueExact();
            } catch (NumberFormatException | ArithmeticException e) {
                orderedQty = null;
            }
        }
        Long publicPrice = null;
        if (pub != null) {
            try {
                publicPrice = amount(pub).setScale(0, RoundingMode.HALF_UP).longValueExact();
            } catch (NumberFormatException | ArithmeticException e) {
                publicPrice = null;
            }
        }
        return new ParsedLine(l.code(), l.label(), l.quantity(), l.freeQuantity(), l.lot(), l.expiry(), l.unitPrice(),
                l.vatRate(), l.warnings(), barcode, List.copyOf(alt), orderedQty, publicPrice);
    }

    private static int integer(String v, List<String> warnings, String what) {
        try {
            return amount(v).setScale(0, RoundingMode.DOWN).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            warnings.add("Valeur illisible (" + what + ") : " + v);
            return 0;
        }
    }

    /**
     * Codes d'un produit à essayer, sans doublon : ceux donnés, puis leurs équivalents — CIP 7 d'un CIP 13
     * (34009 + CIP 7 + clé), CIP 13 d'un CIP 7, EAN-13 d'un code à 12 chiffres dont le zéro de tête a été perdu.
     */
    public static List<String> codeVariants(List<String> codes) {
        Set<String> out = new LinkedHashSet<>();
        for (String c : codes) {
            if (c != null && !c.isBlank()) {
                out.add(c.trim());
            }
        }
        for (String c : List.copyOf(out)) {
            if (c.matches("34009\\d{8}")) {
                out.add(c.substring(5, 12));
            } else if (c.matches("\\d{7}")) {
                out.add(ean13("34009" + c));
            } else if (c.matches("\\d{12}")) {
                out.add("0" + c);
            }
        }
        return List.copyOf(out);
    }

    /** Code EAN-13 : les 12 premiers chiffres et leur clé. */
    static String ean13(String first12) {
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            int d = first12.charAt(i) - '0';
            sum += i % 2 == 0 ? d : d * 3;
        }
        return first12 + (10 - sum % 10) % 10;
    }

    /** « 1 234,50 », « 1.234,50 », « 1234.5 », « 1 600 » → nombre décimal. */
    static BigDecimal amount(String raw) {
        String s = raw.replace('\u00A0', ' ').replace('\u202F', ' ').replace(" ", "").replace("F", "").replace("CFA", "").trim();
        if (s.contains(",") && s.contains(".")) {
            s = s.lastIndexOf(',') > s.lastIndexOf('.') ? s.replace(".", "").replace(',', '.') : s.replace(",", "");
        } else if (s.contains(",")) {
            s = s.replace(',', '.');
        }
        return new BigDecimal(s);
    }

    /** Date selon le format du profil, puis les formats courants (jj/mm/aaaa, aaaa-mm-jj, mm/aaaa = fin de mois). */
    static LocalDate date(String raw, String preferred) {
        String s = raw.trim();
        List<String> formats = new ArrayList<>();
        if (preferred != null) {
            formats.add(preferred);
        }
        formats.addAll(List.of("dd/MM/yyyy", "dd/MM/yy", "d/M/yyyy", "d/M/yy", "yyyy-MM-dd", "dd-MM-yyyy",
                "dd.MM.yyyy"));
        for (String f : formats) {
            try {
                return LocalDate.parse(s, DateTimeFormatter.ofPattern(f));
            } catch (DateTimeParseException | IllegalArgumentException ignored) {
                // format suivant
            }
        }
        for (String f : List.of("MM/yyyy", "MM/yy", "MM-yyyy")) {
            try {
                return YearMonth.parse(s, DateTimeFormatter.ofPattern(f)).atEndOfMonth();
            } catch (DateTimeParseException ignored) {
                // format suivant
            }
        }
        return null;
    }
}
