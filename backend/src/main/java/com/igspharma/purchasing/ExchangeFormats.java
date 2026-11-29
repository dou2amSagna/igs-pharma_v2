package com.igspharma.purchasing;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.importexport.Tabular;
import com.igspharma.purchasing.domain.ExchangeConfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Lecture et écriture des fichiers d'échange fournisseurs selon leur profil (classe sans état, testée
 * unitairement) : BC au format CSV de l'extranet, BL en CSV / Excel ou en PDF texte.
 */
public final class ExchangeFormats {

    public static final Set<String> ORDER_FIELDS = Set.of("CODE", "LABEL", "QUANTITY", "UNIT_PRICE", "ACCOUNT",
            "ORDER_NUMBER", "DATE");

    /** Ligne de commande à exporter. */
    public record OrderRow(String code, String label, int quantity, long unitPrice) {
    }

    /** Ligne lue dans un BL. */
    public record ParsedLine(String code, String label, int quantity, int freeQuantity, String lot,
                             LocalDate expiry, Long unitPrice, BigDecimal vatRate, List<String> warnings) {
    }

    public record ParsedDelivery(String reference, List<ParsedLine> lines, int ignoredRows) {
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
            try {
                CodeType.valueOf(o.codeType() == null ? "" : o.codeType());
            } catch (IllegalArgumentException e) {
                errors.add("order.codeType : CIP, EAN, SUPPLIER ou INTERNAL");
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
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, String.join(" ; ", errors));
        }
    }

    // --------------------------------------------------------------- BC CSV

    public static byte[] orderCsv(ExchangeConfig.OrderFormat f, List<OrderRow> rows, String account, String orderNumber,
                                  LocalDate date) {
        char sep = f.separator().charAt(0);
        boolean comma = Boolean.TRUE.equals(f.decimalComma());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Writer w = new OutputStreamWriter(bytes, charset(f.encoding()))) {
            if (!Boolean.FALSE.equals(f.header())) {
                w.write(join(f.columns().stream().map(ExchangeConfig.Column::header).toList(), sep));
                w.write("\r\n");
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
                w.write("\r\n");
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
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

    // --------------------------------------------------------------- BL PDF

    /** Texte extrait d'un PDF : une ligne de BL par ligne de texte reconnue par l'expression du profil. */
    public static ParsedDelivery parseText(String text, ExchangeConfig.DeliveryPdf f) {
        Pattern linePattern = Pattern.compile(f.linePattern());
        Set<String> groups = groupNames(f.linePattern());
        String reference = null;
        if (f.referencePattern() != null) {
            Matcher m = Pattern.compile(f.referencePattern()).matcher(text);
            if (m.find()) {
                reference = m.group("ref").trim();
            }
        }
        List<ParsedLine> out = new ArrayList<>();
        int ignored = 0;
        for (String raw : text.split("\\R")) {
            String l = raw.replace(' ', ' ').strip();
            if (l.isEmpty()) {
                continue;
            }
            Matcher m = linePattern.matcher(l);
            if (!m.matches()) {
                ignored++;
                continue;
            }
            out.add(line(g(m, groups, "code"), g(m, groups, "label"), g(m, groups, "quantity"), g(m, groups, "free"),
                    g(m, groups, "lot"), g(m, groups, "expiry"), g(m, groups, "price"), g(m, groups, "vat"),
                    f.dateFormat()));
        }
        if (out.isEmpty()) {
            throw new ApiException(ErrorCode.FILE_UNREADABLE, "Aucune ligne du PDF ne correspond au modèle du fournisseur "
                    + "(PDF scanné ou format modifié ?)");
        }
        return new ParsedDelivery(reference, out, ignored);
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

    private static int integer(String v, List<String> warnings, String what) {
        try {
            return amount(v).setScale(0, RoundingMode.DOWN).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            warnings.add("Valeur illisible (" + what + ") : " + v);
            return 0;
        }
    }

    /** « 1 234,50 », « 1.234,50 », « 1234.5 », « 1 600 » → nombre décimal. */
    static BigDecimal amount(String raw) {
        String s = raw.replace(' ', ' ').replace(' ', ' ').replace(" ", "").replace("F", "").replace("CFA", "").trim();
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
        formats.addAll(List.of("dd/MM/yyyy", "dd/MM/yy", "yyyy-MM-dd", "dd-MM-yyyy", "dd.MM.yyyy"));
        for (String f : formats) {
            try {
                return LocalDate.parse(s, DateTimeFormatter.ofPattern(f));
            } catch (DateTimeParseException ignored) {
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
