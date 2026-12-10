package com.igspharma.purchasing;

import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.purchasing.domain.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Import d'un BL ou d'une facture fournisseur sans profil préalable : tableur (lignes déjà lues par le poste, colonnes
 * reconnues par leur nom ou choisies) ou PDF texte (lignes déduites de leur forme : code, désignation, quantité × prix =
 * montant). Le profil d'échange du fournisseur, s'il existe, est utilisé en priorité pour le PDF. Chaque ligne est
 * rapprochée du catalogue (code EAN/CIP, puis ressemblance du nom et du dosage) avec des suggestions à confirmer.
 */
@Service
@RequiredArgsConstructor
public class DeliveryImportService {

    public record PreviewRequest(String kind, List<Map<String, String>> rows, Map<String, String> mapping, String base64,
                                 UUID supplierId) {
    }

    public record Suggestion(UUID productId, String name, double score) {
    }

    public record Line(String code, String name, double qty, double price, String lot, LocalDate expiry, String raw,
                       UUID productId, String productName, double score, long lastCost, List<Suggestion> suggestions) {
    }

    public record Head(String invoiceNo, LocalDate date, String supplierGuess, UUID supplierId) {
    }

    public record Preview(Head head, List<String> columns, Map<String, String> mapping, List<Line> lines, String text,
                          Map<String, Object> stats) {
    }

    public record MatchLine(String code, String name, Double qty) {
    }

    record Parsed(String code, String name, double qty, double price, String lot, LocalDate expiry, String raw) {
    }

    private record Cat(Product p, Set<String> tokens, String first) {
    }

    private static final Map<String, Pattern> HEADERS = new LinkedHashMap<>();

    static {
        HEADERS.put("code", Pattern.compile("^(code|cip|ean|gtin|ref|reference|barcode|gencod)\\b"));
        HEADERS.put("name", Pattern.compile("(designation|libelle|produit|article|description|nom|denomination|product)"));
        HEADERS.put("lot", Pattern.compile("^(lot|n ?lot|numero de lot|batch)"));
        HEADERS.put("expiry", Pattern.compile("(per|peremption|exp|expiration|dluo|ddp|date limite)"));
        HEADERS.put("qty", Pattern.compile("^(qte|qt|quantite|qty|quantity|nb|nombre|colis|unites?|livre|stock)"));
        HEADERS.put("price", Pattern.compile("(p ?u|prix|pu ht|prix unitaire|unit|tarif|pght|cession|cost|cout)"));
        HEADERS.put("amount", Pattern.compile("(montant|total|valeur|amount)"));
        HEADERS.put("vat", Pattern.compile("^(tva|vat|taxe)"));
    }

    private static final Map<String, String> SYN = Map.ofEntries(Map.entry("cpr", "cp"), Map.entry("cps", "cp"),
            Map.entry("comp", "cp"), Map.entry("comprime", "cp"), Map.entry("comprimes", "cp"), Map.entry("gelule", "gel"),
            Map.entry("gelules", "gel"), Map.entry("gls", "gel"), Map.entry("sir", "sirop"), Map.entry("sol", "solution"),
            Map.entry("susp", "suspension"), Map.entry("inj", "injectable"), Map.entry("amp", "ampoule"),
            Map.entry("ampoules", "ampoule"), Map.entry("sach", "sachet"), Map.entry("sachets", "sachet"),
            Map.entry("fl", "flacon"), Map.entry("efferv", "effervescent"), Map.entry("eff", "effervescent"),
            Map.entry("pdre", "poudre"));
    private static final Set<String> STOP = Set.of("b", "bte", "boite", "de", "du", "la", "le", "x", "et", "pour", "en", "mg", "ml", "g");
    private static final Pattern NOT_PRODUCT = Pattern.compile("^(total|sous total|net a payer|tva|remise|montant)");

    private final ProductRepository products;
    private final ProductCodeResolver resolver;
    private final SupplierService suppliers;

    // ------------------------------------------------------------------ aperçu

    @Transactional(readOnly = true)
    public Preview preview(PreviewRequest r) {
        List<Parsed> parsed;
        Head head;
        List<String> columns = List.of();
        Map<String, String> mapping = Map.of();
        String text = "";
        if ("pdf".equalsIgnoreCase(r.kind())) {
            String b64 = r.base64() == null ? "" : r.base64().replaceFirst("^data:[^,]*,", "");
            if (b64.isBlank()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Fichier PDF manquant");
            }
            byte[] bytes = Base64.getDecoder().decode(b64);
            if (bytes.length > 15 * 1024 * 1024) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "PDF trop lourd (15 Mo au plus)");
            }
            text = DeliveryService.pdfText(bytes);
            parsed = fromProfile(r.supplierId(), text).orElse(null);
            head = headOf(text);
            if (parsed == null || parsed.isEmpty()) {
                parsed = parseText(text);
            }
        } else {
            if (r.rows() == null || r.rows().isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le fichier est vide");
            }
            columns = new ArrayList<>(r.rows().get(0).keySet());
            Map<String, Integer> map = new LinkedHashMap<>();
            Map<String, Integer> auto = mapHeader(columns);
            for (String k : HEADERS.keySet()) {
                String chosen = r.mapping() == null ? null : r.mapping().get(k);
                Integer col = chosen != null && !chosen.isBlank() ? (Integer) columns.indexOf(chosen) : auto.get(k);
                if (col != null && col >= 0) {
                    map.put(k, col);
                }
            }
            if (!map.containsKey("name") && !map.containsKey("code")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Colonne « Désignation » ou « Code » introuvable : choisissez les colonnes");
            }
            if (!map.containsKey("qty")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Colonne « Quantité » introuvable : choisissez les colonnes");
            }
            map.putIfAbsent("name", map.get("code"));
            parsed = new ArrayList<>();
            for (Map<String, String> row : r.rows().subList(0, Math.min(3000, r.rows().size()))) {
                List<String> cells = new ArrayList<>();
                for (String c : columns) {
                    cells.add(row.get(c) == null ? "" : row.get(c));
                }
                Parsed x = lineFrom(cells, map);
                if (x != null) {
                    parsed.add(new Parsed(x.code(), x.name(), x.qty(), x.price(), x.lot(), x.expiry(), String.join(" · ", cells)));
                }
            }
            Map<String, String> m = new LinkedHashMap<>();
            final List<String> cols = columns;
            map.forEach((k, i) -> m.put(k, cols.get(i)));
            mapping = m;
            head = new Head("", null, "", null);
        }
        if (parsed.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucune ligne de produit reconnue : vérifiez le fichier ou choisissez les colonnes");
        }
        List<Cat> cat = catalog();
        List<Line> lines = parsed.stream().map(p -> match(p, cat)).toList();
        UUID sup = r.supplierId() != null ? r.supplierId() : guessSupplier(head.supplierGuess());
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", lines.size());
        stats.put("matched", lines.stream().filter(l -> l.productId() != null).count());
        stats.put("amount", Math.round(lines.stream().mapToDouble(l -> l.qty() * l.price()).sum()));
        return new Preview(new Head(head.invoiceNo(), head.date(), head.supplierGuess(), sup), columns, mapping, lines,
                text.length() > 20000 ? text.substring(0, 20000) : text, stats);
    }

    @Transactional(readOnly = true)
    public List<Line> match(List<MatchLine> lines) {
        List<Cat> cat = catalog();
        return lines.stream().map(l -> match(new Parsed(nz(l.code()), nz(l.name()), l.qty() == null ? 1 : l.qty(), 0, "", null, ""), cat)).toList();
    }

    /** Le profil du fournisseur (format PDF connu) passe avant la lecture automatique. */
    private Optional<List<Parsed>> fromProfile(UUID supplierId, String text) {
        if (supplierId == null) {
            return Optional.empty();
        }
        try {
            Supplier s = suppliers.load(supplierId);
            return suppliers.activeProfile(s).map(p -> p.getConfig().deliveryPdf()).map(f -> ExchangeFormats.parseText(text, f).lines()
                    .stream().map(l -> new Parsed(nz(l.code()), nz(l.label()), l.quantity(),
                            l.unitPrice() == null ? 0 : l.unitPrice(), nz(l.lot()), l.expiry(), "profil")).toList());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private UUID guessSupplier(String guess) {
        if (guess == null || guess.isBlank()) {
            return null;
        }
        Set<String> g = tokens(guess);
        return suppliers.list().stream()
                .map(s -> Map.entry(s.id(), similarity(g, tokens(s.name()), null)))
                .filter(e -> e.getValue() >= 0.4).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    // ------------------------------------------------------------------ lecture

    static Head headOf(String text) {
        String[] lines = text.split("\\r?\\n");
        String first = lines.length > 0 ? lines[0].split("\\t| - ")[0].trim() : "";
        String invoice = "";
        Matcher inv = Pattern.compile("(?i)(?:facture|invoice|bon de livraison|\\bBL\\b)\\s*(?:n[°o]\\.?|num(?:[ée]ro)?)?\\s*:?\\s*([A-Z0-9][A-Z0-9/_-]{2,})")
                .matcher(text);
        if (inv.find()) {
            invoice = inv.group(1);
        }
        LocalDate date = null;
        Matcher d = Pattern.compile("(?i)date[^\\n\\d]{0,15}(\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4})").matcher(text);
        if (d.find()) {
            date = parseDate(d.group(1));
        }
        return new Head(invoice, date, first.length() > 80 ? first.substring(0, 80) : first, null);
    }

    static List<Parsed> parseText(String text) {
        Map<String, Integer> map = null;
        List<Parsed> out = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String l = raw.trim();
            if (l.isEmpty()) {
                continue;
            }
            List<String> cells = new ArrayList<>();
            for (String c : l.split("\\t|\\s{3,}| \\| ")) {
                if (!c.trim().isEmpty()) {
                    cells.add(c.trim());
                }
            }
            Map<String, Integer> h = mapHeader(cells);
            if (h.size() >= 3 && h.containsKey("name")) {
                map = h;
                continue;
            }
            // colonnes de l'en-tête si la ligne en a autant ; sinon (ligne sans code, colonnes décalées) : forme des cellules
            Parsed x = map != null && cells.size() >= map.size() ? lineFrom(cells, map) : null;
            if (x == null || !x.code().isEmpty() && !x.code().matches("\\d{6,14}")) {
                x = lineFrom(cells, Map.of());
            }
            if (x == null && cells.size() <= 2) {
                // colonnes séparées par un seul espace : découpage mot à mot
                x = lineFrom(List.of(l.split("\\s+")), Map.of());
            }
            if (x != null) {
                out.add(new Parsed(x.code(), x.name(), x.qty(), x.price(), x.lot(), x.expiry(), l.length() > 200 ? l.substring(0, 200) : l));
            }
        }
        return out;
    }

    static Map<String, Integer> mapHeader(List<String> cells) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            String n = norm(cells.get(i));
            if (n.isEmpty()) {
                continue;
            }
            for (Map.Entry<String, Pattern> e : HEADERS.entrySet()) {
                if (!map.containsKey(e.getKey()) && e.getValue().matcher(n).find()) {
                    map.put(e.getKey(), i);
                    break;
                }
            }
        }
        return map;
    }

    /** Une ligne de produit d'après ses cellules ; null si ce n'est pas une ligne de produit. */
    static Parsed lineFrom(List<String> cells, Map<String, Integer> map) {
        java.util.function.Function<String, String> get = k -> map.containsKey(k) && map.get(k) < cells.size() ? cells.get(map.get(k)) : null;
        String name = nz(get.apply("name")).trim();
        String code = nz(get.apply("code")).replaceAll("\\s", "");
        double qty = parseNum(get.apply("qty"));
        double price = parseNum(get.apply("price"));
        double amount = parseNum(get.apply("amount"));
        String lot = nz(get.apply("lot")).replaceFirst("(?i)^lot\\s*:?\\s*", "");
        LocalDate expiry = parseDate(get.apply("expiry"));
        if (!map.containsKey("name") || !map.containsKey("qty")) {
            List<double[]> nums = new ArrayList<>();
            for (int i = 0; i < cells.size(); i++) {
                String t = cells.get(i).trim();
                String compact = t.replaceAll("\\s", "");
                if (code.isEmpty() && compact.matches("\\d{7,14}")) {
                    code = compact;
                    continue;
                }
                if (t.matches("(?i)^lot\\b.*")) {
                    lot = t.replaceFirst("(?i)^lot\\s*:?\\s*", "");
                    continue;
                }
                if (expiry == null && t.matches("\\d{1,2}[/.-]\\d{2,4}([/.-]\\d{2,4})?")) {
                    expiry = parseDate(t);
                    continue;
                }
                double n = parseNum(t);
                if (t.matches("(?i)^[\\d\\s.,]+\\s*(f|fcfa|cfa)?$") && !Double.isNaN(n)) {
                    nums.add(new double[]{i, n});
                } else if (t.length() > name.length() && t.matches("(?is).*[a-z]{3}.*")) {
                    name = t;
                }
            }
            if (nums.size() >= 2) {
                boolean found = false;
                for (int a = 0; a < nums.size() && !found; a++) {
                    for (int b = 0; b < nums.size() && !found; b++) {
                        for (int c = 0; c < nums.size() && !found; c++) {
                            if (a == b || b == c || a == c) {
                                continue;
                            }
                            double qa = nums.get(a)[1];
                            if (qa == Math.rint(qa) && qa > 0 && qa < 100000
                                    && Math.abs(qa * nums.get(b)[1] - nums.get(c)[1]) <= Math.max(1, nums.get(c)[1] * 0.01)) {
                                qty = qa;
                                price = nums.get(b)[1];
                                amount = nums.get(c)[1];
                                found = true;
                            }
                        }
                    }
                }
                if (!found) {
                    double[] q = nums.stream().filter(x -> x[1] == Math.rint(x[1]) && x[1] > 0 && x[1] < 10000).findFirst().orElse(null);
                    if (q != null) {
                        qty = q[1];
                        List<double[]> rest = nums.stream().filter(x -> x != q).toList();
                        price = rest.isEmpty() ? Double.NaN : rest.get(0)[1];
                        amount = rest.size() > 1 ? rest.get(rest.size() - 1)[1] : Double.NaN;
                    }
                }
            } else if (nums.size() == 1 && nums.get(0)[1] == Math.rint(nums.get(0)[1])) {
                qty = nums.get(0)[1];
            }
        }
        if (Double.isNaN(price) && !Double.isNaN(amount) && qty > 0) {
            price = Math.round(amount / qty * 100) / 100.0;
        }
        if (name.length() < 3 || !(qty > 0) || NOT_PRODUCT.matcher(norm(name)).find()) {
            return null;
        }
        name = name.replaceAll("\\s+", " ");
        return new Parsed(code, name.length() > 160 ? name.substring(0, 160) : name, qty, Double.isNaN(price) ? 0 : price,
                lot.length() > 40 ? lot.substring(0, 40) : lot, expiry, "");
    }

    /** « 1 450 », « 1.450,50 », « 1450.5 », « 12 600 F » → nombre */
    static double parseNum(String v) {
        if (v == null) {
            return Double.NaN;
        }
        String s = v.replaceAll("[^\\d,.\\- ]", "").trim();
        if (!s.matches(".*\\d.*")) {
            return Double.NaN;
        }
        s = s.replaceAll("(\\d)\\s+(?=\\d{3}\\b)", "$1").replaceAll("\\s", "");
        if (s.matches(".*,\\d{1,2}$")) {
            s = s.replace(".", "").replace(',', '.');
        } else if (s.matches(".*\\.\\d{3}(\\D.*|$)") && !s.matches(".*\\.\\d{1,2}$")) {
            s = s.replace(".", "").replace(",", "");
        } else {
            s = s.replace(",", "");
        }
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** « 12/2027 », « 2027-12 », « 31/12/27 » → date (fin de mois si le jour manque) */
    static LocalDate parseDate(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        try {
            Matcher m = Pattern.compile("^(\\d{4})-(\\d{2})(?:-(\\d{2}))?").matcher(s);
            if (m.find()) {
                return m.group(3) != null ? LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)))
                        : YearMonth.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))).atEndOfMonth();
            }
            m = Pattern.compile("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2,4})").matcher(s);
            if (m.find()) {
                int y = m.group(3).length() == 2 ? 2000 + Integer.parseInt(m.group(3)) : Integer.parseInt(m.group(3));
                return LocalDate.of(y, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            }
            m = Pattern.compile("(\\d{1,2})[/.-](\\d{4}|\\d{2})\\b").matcher(s);
            if (m.find() && Integer.parseInt(m.group(1)) <= 12) {
                int y = m.group(2).length() == 2 ? 2000 + Integer.parseInt(m.group(2)) : Integer.parseInt(m.group(2));
                return YearMonth.of(y, Integer.parseInt(m.group(1))).atEndOfMonth();
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    // ------------------------------------------------------------------ rapprochement

    private List<Cat> catalog() {
        return products.findAll().stream().filter(p -> p.getStatus() == ProductStatus.ACTIVE).map(p -> {
            Set<String> t = tokens(p.getName());
            return new Cat(p, t, t.isEmpty() ? null : t.iterator().next());
        }).toList();
    }

    private Line match(Parsed l, List<Cat> cat) {
        Product best = null;
        double score = 0;
        if (!l.code().isBlank()) {
            best = resolver.match(l.code(), l.name(), null, null).map(ProductCodeResolver.Match::product).orElse(null);
            score = best == null ? 0 : 1;
        }
        Set<String> ta = tokens(l.name());
        List<Map.Entry<Cat, Double>> ranked = cat.stream().map(c -> Map.entry(c, similarity(ta, c.tokens(), c.first())))
                .filter(e -> e.getValue() > 0.2).sorted(Map.Entry.<Cat, Double>comparingByValue().reversed()).limit(4).toList();
        if (best == null && !ranked.isEmpty() && ranked.get(0).getValue() >= 0.55) {
            best = ranked.get(0).getKey().p();
            score = Math.round(ranked.get(0).getValue() * 100) / 100.0;
        }
        List<Suggestion> sugg = ranked.stream().map(e -> new Suggestion(e.getKey().p().getId(), e.getKey().p().getName(),
                Math.round(e.getValue() * 100) / 100.0)).toList();
        return new Line(l.code(), l.name(), l.qty(), l.price(), l.lot(), l.expiry(), l.raw(), best == null ? null : best.getId(),
                best == null ? "" : best.getName(), score, best == null ? 0 : best.getPurchasePriceBox(), sugg);
    }

    /** Ressemblance des noms ; les dosages doivent correspondre, le premier mot (marque ou DCI) compte davantage. */
    static double similarity(Set<String> ta, Set<String> tp, String first) {
        if (ta.isEmpty() || tp.isEmpty()) {
            return 0;
        }
        double hit = 0;
        for (String w : ta) {
            if (tp.contains(w)) {
                hit += 1;
            } else if (tp.stream().anyMatch(x -> x.length() > 3 && w.length() > 3 && (x.startsWith(w.substring(0, 4)) || w.startsWith(x.substring(0, 4))))) {
                hit += 0.6;
            }
        }
        List<String> doseA = ta.stream().filter(x -> x.matches("\\d{2,}")).toList();
        List<String> doseP = tp.stream().filter(x -> x.matches("\\d{2,}")).toList();
        boolean doseOk = doseA.isEmpty() || doseP.isEmpty() || doseA.stream().anyMatch(doseP::contains);
        double bonus = first != null && ta.contains(first) ? 0.15 : 0;
        return Math.min(1, (2 * hit) / (ta.size() + tp.size()) + bonus) * (doseOk ? 1 : 0.45);
    }

    static Set<String> tokens(String s) {
        String spaced = nz(s).replaceAll("(?i)(\\d)([a-z])", "$1 $2").replaceAll("(?i)([a-z])(\\d)", "$1 $2");
        Set<String> out = new LinkedHashSet<>();
        for (String w : norm(spaced).split(" ")) {
            String t = SYN.getOrDefault(w, w);
            if (!t.isEmpty() && !STOP.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    static String norm(String s) {
        return Normalizer.normalize(nz(s).toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

}
