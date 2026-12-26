package com.igspharma.purchasing;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.ProductSupplierCodeService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.purchasing.domain.ExchangeConfig;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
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

    /**
     * Fichier déposé : PDF (base64) ou tableau (rows lues par l'écran, avec en option le fichier d'origine en base64
     * et son nom, pour les formats des fournisseurs : fichiers sans en-tête, texte, Excel).
     */
    public record PreviewRequest(String kind, List<Map<String, String>> rows, Map<String, String> mapping, String base64,
                                 UUID supplierId, String fileName) {
        public PreviewRequest(String kind, List<Map<String, String>> rows, Map<String, String> mapping, String base64,
                              UUID supplierId) {
            this(kind, rows, mapping, base64, supplierId, null);
        }
    }

    /** Fichier lu par le profil d'un fournisseur (choisi, ou reconnu à la signature du fichier). */
    private record ProfileRead(UUID supplierId, UUID globalSupplierId, String supplierName,
                               ExchangeFormats.ParsedDelivery parsed) {
    }

    public record Suggestion(UUID productId, String name, double score) {
    }

    /**
     * Ligne lue et rapprochée. Produit non reconnu : fiche du catalogue de référence portant le même code (refId,
     * désignation, prix public), reprise si sa fiche est créée depuis le BL.
     */
    public record Line(String code, String name, double qty, double price, String lot, LocalDate expiry, String raw,
                       UUID productId, String productName, double score, long lastCost, List<Suggestion> suggestions,
                       UUID refId, String refName, long refPrice,
                       @Schema(description = "Code-barres lu dans une colonne à part (EAN, GTIN, gencod)") String barcode,
                       @Schema(description = "Unités gratuites (UG) lues dans le fichier du fournisseur") double free,
                       @Schema(description = "Taux de TVA lu dans le fichier du fournisseur (absent : null)") Double vat,
                       @Schema(description = "Prix public lu dans le fichier (0 : absent)") double publicPrice) {
    }

    /** Produit du BL absent du catalogue : désignation (du BL ou du référentiel), code lu, prix d'achat et de vente. */
    public record NewProduct(@Size(max = 60) String code, @NotBlank @Size(max = 250) String name, Long purchasePrice,
                             Long salePrice, UUID globalProductId, @Size(max = 60) String barcode) {
        public NewProduct(String code, String name, Long purchasePrice, Long salePrice, UUID globalProductId) {
            this(code, name, purchasePrice, salePrice, globalProductId, null);
        }
    }

    public record CreateProductsRequest(UUID supplierId, @NotEmpty @Size(max = 500) List<@Valid NewProduct> lines) {
    }

    /** Fiche de chaque ligne demandée, dans le même ordre ; created = false si elle existait déjà (pas de doublon). */
    public record CreatedProduct(UUID productId, String name, long purchasePrice, long salePrice, boolean created,
                                 boolean fromReference) {
    }

    public record Head(String invoiceNo, LocalDate date, String supplierGuess, UUID supplierId) {
    }

    public record Preview(Head head, List<String> columns, Map<String, String> mapping, List<Line> lines, String text,
                          Map<String, Object> stats) {
    }

    public record MatchLine(String code, String name, Double qty) {
    }

    /** Ligne lue ; alt : autres codes du produit donnés par le fichier du fournisseur (ancien CIP, EAN, CIP 7 / 13). */
    record Parsed(String code, String name, double qty, double price, String lot, LocalDate expiry, String raw, String barcode,
                  List<String> alt, double free, Double vat, double publicPrice) {
        Parsed(String code, String name, double qty, double price, String lot, LocalDate expiry, String raw, String barcode) {
            this(code, name, qty, price, lot, expiry, raw, barcode, List.of(), 0, null, 0);
        }

        Parsed(String code, String name, double qty, double price, String lot, LocalDate expiry, String raw) {
            this(code, name, qty, price, lot, expiry, raw, "");
        }

        Parsed withRaw(String r) {
            return new Parsed(code, name, qty, price, lot, expiry, r, barcode, alt, free, vat, publicPrice);
        }
    }

    private record Cat(Product p, Set<String> tokens, String first) {
    }

    private static final Map<String, Pattern> HEADERS = new LinkedHashMap<>();

    static {
        // code-barres universel avant le code article : « Code barre », « EAN13 », « GTIN » ne sont pas le code du fournisseur
        HEADERS.put("barcode", Pattern.compile("^(ean|gtin|barcode|bar code|gencod|code ?barres?|code a barres?|cb|cip ?13|ean ?13)\\b"));
        HEADERS.put("code", Pattern.compile("^(code|cip|ref|reference|art|article code|code article|cod)\\b"));
        HEADERS.put("name", Pattern.compile("(designation|libelle|produit|article|description|nom|denomination|product)"));
        HEADERS.put("lot", Pattern.compile("^(lot|n ?lot|numero de lot|batch)"));
        HEADERS.put("expiry", Pattern.compile("(per|peremption|exp|expiration|dluo|ddp|date limite)"));
        // gratuites avant la quantité (« Unités gratuites »), prix public avant le prix de cession (« Prix public », « Prix de vente »)
        HEADERS.put("free", Pattern.compile("^(ug|gratuit\\w*|(qte|unites?|quantite) (ug|gratuit\\w*)|bonus)\\b"));
        HEADERS.put("sale", Pattern.compile("^((prix|p|px|pu) ?(de )?(public|vente)|ppub|ppv|ppc|pv|public)\\b"));
        HEADERS.put("qty", Pattern.compile("^(qte|qt|quantite|qty|quantity|nb|nombre|colis|unites?|livre|stock)"));
        HEADERS.put("price", Pattern.compile("(p ?u|prix|pu ht|prix unitaire|unit|tarif|pght|cession|cost|cout)"));
        HEADERS.put("amount", Pattern.compile("(montant|total|valeur|amount)"));
        HEADERS.put("vat", Pattern.compile("^(taux )?(de )?(tva|vat|taxe)"));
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
    private final CatalogService catalogService;
    private final ProductSupplierCodeService supplierCodes;
    private final ProductBarcodeRepository barcodes;
    private final GlobalProductRepository globalProducts;
    private final AuditService audit;
    private final com.igspharma.ai.AiDocumentReader aiReader;

    // ------------------------------------------------------------------ aperçu

    @Transactional(readOnly = true)
    public Preview preview(PreviewRequest r) {
        List<Parsed> parsed;
        Head head;
        List<String> columns = List.of();
        Map<String, String> mapping = Map.of();
        String text = "";
        boolean pdf = "pdf".equalsIgnoreCase(r.kind());
        String b64 = r.base64() == null ? "" : r.base64().replaceFirst("^data:[^,]*,", "");
        if (pdf && b64.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Fichier PDF manquant");
        }
        byte[] bytes = b64.isBlank() ? null : Base64.getDecoder().decode(b64);
        if (bytes != null && bytes.length > 15 * 1024 * 1024) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Fichier trop lourd (15 Mo au plus)");
        }
        ExchangeFormats.Source src = bytes == null ? null : pdf
                ? ExchangeFormats.Source.ofPdfText(DeliveryService.pdfText(bytes))
                : new ExchangeFormats.Source(bytes, r.fileName() == null ? "fichier.csv" : r.fileName());
        // format d'un fournisseur (choisi, ou reconnu à la signature du fichier) : il passe avant la lecture automatique,
        // sauf si l'utilisateur a choisi lui-même les colonnes
        boolean manual = r.mapping() != null && r.mapping().values().stream().anyMatch(v -> v != null && !v.isBlank());
        ProfileRead byProfile = src == null || manual && !pdf ? null : fromProfile(r.supplierId(), src).orElse(null);
        if (byProfile != null) {
            ExchangeFormats.ParsedDelivery d = byProfile.parsed();
            text = pdf ? src.text() : "";
            Head read = pdf ? headOf(text) : new Head("", null, "", null);
            head = new Head(d.reference() != null ? d.reference() : read.invoiceNo(),
                    d.date() != null ? d.date() : read.date(), byProfile.supplierName(), byProfile.supplierId());
            parsed = d.lines().stream().filter(l -> l.quantity() > 0 || l.freeQuantity() > 0)
                    .map(l -> new Parsed(nz(l.code()), nz(l.label()), l.quantity(),
                            l.unitPrice() == null ? 0 : l.unitPrice(), nz(l.lot()), l.expiry(), d.format(),
                            nz(l.barcode()), l.codes().stream().filter(c -> !c.equals(l.code()) && !c.equals(l.barcode()))
                            .toList(), l.freeQuantity(),
                            l.vatRate() == null ? null : l.vatRate().doubleValue(),
                            l.publicPrice() == null ? 0 : l.publicPrice())).toList();
            if (parsed.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, d.lines().stream().anyMatch(l -> l.quantity() < 0)
                        ? "Document d'avoir (quantités négatives) : il se saisit en retour fournisseur, pas en réception"
                        : "Aucun produit livré dans ce document (lignes en manquant seulement)");
            }
            List<Line> lines = matchAll(parsed, byProfile.supplierId(), byProfile.globalSupplierId());
            Map<String, Object> stats = stats(lines);
            stats.put("format", byProfile.supplierName() + " · " + d.format());
            stats.put("missing", d.lines().stream().filter(l -> l.quantity() == 0 && l.freeQuantity() <= 0).count());
            stats.put("credit", d.lines().stream().filter(l -> l.quantity() < 0).count());
            return new Preview(head, List.of(), Map.of(), lines, text.length() > 20000 ? text.substring(0, 20000) : text,
                    stats);
        }
        if (pdf) {
            text = src.text();
            parsed = parseText(text);
            head = headOf(text);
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
            if (!map.containsKey("code") && map.containsKey("barcode")) {
                map.put("code", map.get("barcode"));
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
                    parsed.add(x.withRaw(String.join(" · ", cells)));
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
        // fournisseur connu (choisi ou lu dans le PDF) : ses codes article reconnaissent les lignes
        UUID sup = r.supplierId() != null ? r.supplierId() : guessSupplier(head.supplierGuess());
        List<Line> lines = matchAll(parsed, sup, globalSupplierOf(sup));
        return new Preview(new Head(head.invoiceNo(), head.date(), head.supplierGuess(), sup), columns, mapping, lines,
                text.length() > 20000 ? text.substring(0, 20000) : text, stats(lines));
    }

    /** Photo ou PDF (même scanné) d'un BL ou d'une facture, lu par l'assistant IA. */
    public record AiPreviewRequest(String base64, String fileName, UUID supplierId) {
    }

    /**
     * Lecture d'une photo ou d'un PDF par l'assistant IA (réglé dans la console) : mêmes rapprochements du catalogue et
     * même écran de contrôle que la lecture automatique ; rien n'entre en stock avant validation.
     */
    public Preview previewAi(AiPreviewRequest r) {
        String b64 = r.base64() == null ? "" : r.base64().replaceFirst("^data:[^,]*,", "").replaceAll("\\s", "");
        if (b64.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Photo ou PDF manquant");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier illisible");
        }
        String type = mediaType(bytes);
        if (type == null) {
            throw new ApiException(ErrorCode.BAD_FILE, "Envoyez une photo (JPEG, PNG, WebP) ou un PDF");
        }
        boolean pdf = type.equals("application/pdf");
        if (bytes.length > (pdf ? 15 : 5) * 1024 * 1024) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, pdf ? "PDF trop lourd (15 Mo au plus)"
                    : "Photo trop lourde (5 Mo au plus) : réduisez sa taille");
        }
        String text = pdf ? DeliveryService.pdfText(bytes) : "";
        if (pdf) {
            try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.Loader.loadPDF(bytes)) {
                if (d.getNumberOfPages() > 20) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "PDF de " + d.getNumberOfPages()
                            + " pages : 20 pages au plus par lecture");
                }
            } catch (java.io.IOException e) {
                throw new ApiException(ErrorCode.BAD_FILE, "PDF illisible");
            }
        }
        com.igspharma.ai.AiDocumentReader.Doc doc = aiReader.read(b64, type, text);
        List<Parsed> parsed = doc.lines().stream().map(l -> new Parsed(l.code(), l.name(), l.qty(), l.price(), l.lot(),
                l.expiry(), "Lecture IA", l.barcode(), List.of(), l.free(), l.vat(), l.publicPrice())).toList();
        UUID sup = r.supplierId() != null ? r.supplierId() : guessSupplier(doc.supplier());
        List<Line> lines = matchAll(parsed, sup, globalSupplierOf(sup));
        Map<String, Object> stats = stats(lines);
        stats.put("format", "Lecture IA" + (pdf ? " (PDF)" : " (photo)"));
        stats.put("source", "ai");
        stats.put("model", doc.model());
        if (doc.totalHt() > 0) {
            stats.put("printedHt", doc.totalHt());
        }
        if (doc.totalTtc() > 0) {
            stats.put("printedTtc", doc.totalTtc());
        }
        return new Preview(new Head(doc.number(), doc.date(), doc.supplier(), sup), List.of(), Map.of(), lines,
                text.length() > 20000 ? text.substring(0, 20000) : text, stats);
    }

    /** Type du fichier d'après ses premiers octets. */
    static String mediaType(byte[] b) {
        if (b.length > 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') {
            return "application/pdf";
        }
        if (b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) {
            return "image/jpeg";
        }
        if (b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E'
                && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private List<Line> matchAll(List<Parsed> parsed, UUID supplierId, UUID globalSupplierId) {
        List<Cat> cat = catalog();
        return parsed.stream().map(p -> match(p, cat, supplierId, globalSupplierId)).toList();
    }

    private static Map<String, Object> stats(List<Line> lines) {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", lines.size());
        stats.put("matched", lines.stream().filter(l -> l.productId() != null).count());
        stats.put("amount", Math.round(lines.stream().mapToDouble(l -> l.qty() * l.price()).sum()));
        return stats;
    }

    @Transactional(readOnly = true)
    public List<Line> match(List<MatchLine> lines) {
        return match(lines, null);
    }

    /** Rapprochement de libellés ou de codes ; fournisseur indiqué : ses codes article sont reconnus. */
    @Transactional(readOnly = true)
    public List<Line> match(List<MatchLine> lines, UUID supplierId) {
        List<Cat> cat = catalog();
        UUID globalSup = globalSupplierOf(supplierId);
        return lines.stream().map(l -> match(new Parsed(nz(l.code()), nz(l.name()), l.qty() == null ? 1 : l.qty(), 0, "", null, ""),
                cat, supplierId, globalSup)).toList();
    }

    /**
     * Fiches des produits d'un BL absents du catalogue, créées en une fois. Pas de doublon : un code déjà connu
     * (code-barres, CIP, code du fournisseur, référentiel) ou une désignation identique rattache la fiche existante.
     * Code reconnu par le catalogue de référence : la fiche en reprend les informations (DCI, forme, liste, prix
     * public, codes-barres) et lui est liée. Code du BL retenu pour les prochains BL : code-barres (EAN-8 / EAN-13)
     * ou code article chez le fournisseur. Le stock entre ensuite avec le BL.
     */
    @Transactional
    public List<CreatedProduct> createProducts(CreateProductsRequest req) {
        UUID sup = req.supplierId();
        UUID globalSup = sup == null ? null : suppliers.load(sup).getGlobalSupplierId();
        Map<String, CreatedProduct> done = new HashMap<>();
        List<CreatedProduct> out = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (NewProduct n : req.lines()) {
            String code = n.code() == null ? "" : n.code().replaceAll("\\s+", "");
            String bar = n.barcode() == null ? "" : n.barcode().replaceAll("\\s+", "");
            String name = n.name().trim().replaceAll("\\s+", " ");
            // même produit deux fois dans le BL : une seule fiche
            String key = !code.isEmpty() ? "c:" + code : !bar.isEmpty() ? "b:" + bar : "n:" + norm(name);
            CreatedProduct c = done.get(key);
            if (c == null) {
                c = createOne(code, bar, name, n, sup, globalSup);
                done.put(key, c);
                if (c.created()) {
                    names.add(c.name());
                }
            }
            out.add(c);
        }
        if (!names.isEmpty()) {
            audit.record("DELIVERY_IMPORT_PRODUCTS_CREATED", "Supplier", sup,
                    Map.of("count", names.size(), "products", String.join(" · ", names.subList(0, Math.min(30, names.size())))));
        }
        return out;
    }

    private CreatedProduct createOne(String code, String bar, String name, NewProduct n, UUID sup, UUID globalSup) {
        Optional<Product> existing = code.isEmpty() && bar.isEmpty() ? Optional.empty()
                : resolver.match(code, bar, null, sup, globalSup).map(ProductCodeResolver.Match::product);
        if (existing.isEmpty()) {
            existing = products.findFirstByNameIgnoreCase(name).filter(p -> p.getStatus() == ProductStatus.ACTIVE);
        }
        GlobalProduct ref = null;
        if (existing.isEmpty()) {
            ref = n.globalProductId() != null
                    ? globalProducts.findById(n.globalProductId()).filter(g -> g.getStatus() == GlobalProduct.Status.ACTIVE).orElse(null)
                    : reference(code, globalSup).or(() -> reference(bar, globalSup)).orElse(null);
            if (ref != null) {
                existing = products.findByGlobalProductId(ref.getId());
            }
        }
        if (existing.isPresent()) {
            Product p = existing.get();
            return new CreatedProduct(p.getId(), p.getName(), p.getPurchasePriceBox(), p.getSalePriceBox(), false,
                    p.getGlobalProductId() != null);
        }
        long purchase = n.purchasePrice() == null ? 0 : Math.max(0, n.purchasePrice());
        long sale = n.salePrice() != null && n.salePrice() > 0 ? n.salePrice()
                : ref != null && ref.getPublicPriceBox() != null ? ref.getPublicPriceBox() : 0;
        List<CatalogDtos.BarcodeDto> codes = new ArrayList<>();
        if (ref != null) {
            ref.getCodes().stream().filter(c -> c.getCodeType() == CodeType.EAN || c.getCodeType() == CodeType.CIP)
                    .filter(c -> barcodes.findByCode(c.getCode()).isEmpty())
                    .forEach(c -> codes.add(new CatalogDtos.BarcodeDto(c.getCodeType(), c.getCode())));
        }
        // EAN-8 / EAN-13 : code-barres de la boîte (scanné en caisse) ; autre code : code article du fournisseur
        boolean ean = code.matches("\\d{8}|\\d{13}");
        for (String b : new String[]{bar, ean ? code : ""}) {
            if (b.matches("\\d{8}|\\d{12,14}") && codes.stream().noneMatch(x -> x.code().equals(b)) && barcodes.findByCode(b).isEmpty()) {
                codes.add(new CatalogDtos.BarcodeDto(CodeType.EAN, b));
            }
        }
        int upb = ref == null ? 1 : Math.max(1, ref.getUnitsPerBox());
        Long retail = ref == null ? null : ref.getPublicPriceRetail();
        boolean retailOn = upb > 1 && retail != null && retail > 0;
        var created = catalogService.create(new CatalogDtos.ProductRequest(name, null,
                ref == null ? null : ref.getDci(), ref == null ? null : ref.getDosage(), ref == null ? null : ref.getForm(),
                ref == null ? null : ref.getPackaging(), ref == null ? null : ref.getLaboratory(), null, null,
                ref == null ? DrugSchedule.NONE : ref.getDrugSchedule(), ref == null ? null : ref.getRubric(),
                ref != null && ref.isSocialList(), ref == null ? null : ref.isRxRequired(), null, purchase, sale, retailOn,
                upb, retailOn ? ref.getRetailUnitLabel() : null, retailOn ? retail : null, 0, 0, true, null, codes,
                ref == null ? null : ref.getId()));
        if (sup != null && !code.isEmpty() && !ean && supplierCodes.productFor(sup, code).isEmpty()) {
            supplierCodes.save(created.id(), List.of(new ProductSupplierCodeService.SupplierCodeInput(sup, code)));
        }
        return new CreatedProduct(created.id(), created.name(), purchase, sale, true, ref != null);
    }

    /** Fiche active du catalogue de référence portant ce code (code d'un autre grossiste exclu). */
    private Optional<GlobalProduct> reference(String code, UUID globalSup) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        String c = code.trim();
        return globalProducts.findByCode(c).stream()
                .filter(g -> g.getStatus() == GlobalProduct.Status.ACTIVE)
                .filter(g -> g.getCodes().stream().anyMatch(x -> x.getCode().equals(c)
                        && (x.getCodeType() != CodeType.SUPPLIER || Objects.equals(x.getSupplierId(), globalSup))))
                .findFirst();
    }

    static String refName(GlobalProduct g) {
        String d = nz(g.getDesignation()).trim();
        String dose = nz(g.getDosage()).trim();
        return dose.isEmpty() || norm(d).contains(norm(dose)) ? d : d + " " + dose;
    }

    private UUID globalSupplierOf(UUID supplierId) {
        if (supplierId == null) {
            return null;
        }
        try {
            return suppliers.load(supplierId).getGlobalSupplierId();
        } catch (ApiException e) {
            return null;
        }
    }

    /**
     * Lecture par le profil d'un fournisseur : celui choisi, puis ceux dont un format reconnaît la signature du fichier
     * (BL Sodipharm, BL valorisé Ubipharm…) ; le fournisseur reconnu est proposé s'il figure chez la pharmacie.
     */
    private Optional<ProfileRead> fromProfile(UUID supplierId, ExchangeFormats.Source src) {
        UUID chosenGlobal = null;
        if (supplierId != null) {
            try {
                Supplier s = suppliers.load(supplierId);
                chosenGlobal = s.getGlobalSupplierId();
                Optional<ExchangeFormats.ParsedDelivery> d = suppliers.activeProfile(s)
                        .flatMap(p -> ExchangeFormats.read(p.getConfig(), src));
                if (d.isPresent()) {
                    return Optional.of(new ProfileRead(s.getId(), chosenGlobal, s.getName(), d.get()));
                }
            } catch (ApiException e) {
                // format du fournisseur choisi inapplicable : reconnaissance par la signature, puis lecture automatique
            }
        }
        for (var p : suppliers.activeProfiles()) {
            if (p.getSupplierId().equals(chosenGlobal) || p.getConfig() == null) {
                continue;
            }
            // seuls les formats signés : un format générique ne désigne pas un fournisseur
            List<ExchangeConfig.DeliveryFormat> signed = p.getConfig().deliveryFormats().stream()
                    .filter(f -> f.signature() != null && !f.signature().isBlank()).toList();
            if (signed.isEmpty()) {
                continue;
            }
            try {
                Optional<ExchangeFormats.ParsedDelivery> d = ExchangeFormats.read(
                        new ExchangeConfig(null, null, null, signed), src);
                if (d.isPresent()) {
                    var own = suppliers.list().stream().filter(x -> p.getSupplierId().equals(x.globalSupplierId()))
                            .sorted((a, b) -> Boolean.compare(b.active(), a.active())).findFirst();
                    return Optional.of(new ProfileRead(own.map(PurchasingDtos.SupplierResponse::id).orElse(null),
                            p.getSupplierId(), own.map(PurchasingDtos.SupplierResponse::name)
                            .orElseGet(() -> suppliers.globalSupplierName(p.getSupplierId())), d.get()));
                }
            } catch (ApiException e) {
                // signature reconnue mais lignes illisibles : profil suivant
            }
        }
        return Optional.empty();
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
                out.add(x.withRaw(l.length() > 200 ? l.substring(0, 200) : l));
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
        String barcode = nz(get.apply("barcode")).replaceAll("\\s", "");
        if (barcode.equals(code)) {
            barcode = "";
        }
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
                lot.length() > 40 ? lot.substring(0, 40) : lot, expiry, "", barcode.matches("\\d{8,14}") ? barcode : "", List.of(),
                positive(parseNum(get.apply("free"))), rate(parseNum(get.apply("vat"))), positive(parseNum(get.apply("sale"))));
    }

    private static double positive(double v) {
        return v > 0 ? v : 0;
    }

    /** Taux de TVA en % (« 18 », « 18 % », « 0,18 ») ; un montant de TVA dans la colonne n'est pas un taux. */
    private static Double rate(double v) {
        return Double.isNaN(v) || v < 0 || v > 30 ? null : v > 0 && v < 1 ? (Double) (Math.round(v * 10000) / 100.0) : (Double) v;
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

    private Line match(Parsed l, List<Cat> cat, UUID supplierId, UUID globalSupplierId) {
        Product best = null;
        double score = 0;
        if (!l.code().isBlank() || !l.barcode().isBlank()) {
            // code du fournisseur, puis code-barres universel ; une désignation seulement proche ne vaut pas « code reconnu »
            best = resolver.match(l.code(), l.barcode(), null, supplierId, globalSupplierId).map(ProductCodeResolver.Match::product).orElse(null);
            // autres codes donnés par le fichier du fournisseur (ancien CIP, EAN, CIP 7 / CIP 13)
            for (int i = 0; best == null && i < l.alt().size(); i++) {
                best = resolver.match(l.alt().get(i), null, null, supplierId, globalSupplierId)
                        .map(ProductCodeResolver.Match::product).orElse(null);
            }
            score = best == null ? 0 : 1;
        }
        Set<String> ta = tokens(l.name());
        List<Map.Entry<Cat, Double>> ranked = cat.stream().map(c -> Map.entry(c, similarity(ta, c.tokens(), c.first())))
                .filter(e -> e.getValue() > 0.2).sorted(Map.Entry.<Cat, Double>comparingByValue().reversed()).limit(4).toList();
        // par le nom : seulement si chaque mot et chaque dosage de la fiche figurent sur le BL (« Sirop toux enfant » ne prend
        // pas « SIROP TOUX ADULTE ») ; sinon la fiche reste une suggestion à confirmer
        if (best == null && !ranked.isEmpty() && ranked.get(0).getValue() >= 0.55 && covers(ta, ranked.get(0).getKey().tokens())) {
            best = ranked.get(0).getKey().p();
            // 1 = reconnu par le code ; par le nom, au plus 0,99
            score = Math.min(0.99, Math.round(ranked.get(0).getValue() * 100) / 100.0);
        }
        List<Suggestion> sugg = ranked.stream().map(e -> new Suggestion(e.getKey().p().getId(), e.getKey().p().getName(),
                Math.round(e.getValue() * 100) / 100.0)).toList();
        GlobalProduct ref = null;
        if (best == null) {
            for (String c : ExchangeFormats.codeVariants(concat(Arrays.asList(l.code(), l.barcode()), l.alt()))) {
                ref = reference(c, globalSupplierId).orElse(null);
                if (ref != null) {
                    break;
                }
            }
        }
        return new Line(l.code(), l.name(), l.qty(), l.price(), l.lot(), l.expiry(), l.raw(), best == null ? null : best.getId(),
                best == null ? "" : best.getName(), score, best == null ? 0 : best.getPurchasePriceBox(), sugg,
                ref == null ? null : ref.getId(), ref == null ? "" : refName(ref),
                ref == null || ref.getPublicPriceBox() == null ? 0 : ref.getPublicPriceBox(), l.barcode(), l.free(), l.vat(), l.publicPrice());
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b == null ? List.of() : b);
        return out;
    }

    /**
     * Les mots significatifs de la fiche (3 lettres et plus, nombres de 2 chiffres et plus) se retrouvent tous sur la
     * ligne du BL, tels quels ou par leurs 4 premières lettres (AMOXI / amoxicilline).
     */
    static boolean covers(Set<String> line, Set<String> product) {
        for (String t : product) {
            boolean significant = t.matches("\\d{2,}") || t.length() >= 3 && !t.matches("\\d+");
            if (!significant || line.contains(t)) {
                continue;
            }
            boolean prefix = t.length() > 3 && !t.matches("\\d+") && line.stream().anyMatch(w -> w.length() > 3
                    && (w.startsWith(t.substring(0, 4)) || t.startsWith(w.substring(0, 4))));
            if (!prefix) {
                return false;
            }
        }
        return true;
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
