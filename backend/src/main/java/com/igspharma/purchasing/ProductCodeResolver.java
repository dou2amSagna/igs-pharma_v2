package com.igspharma.purchasing;

import com.igspharma.catalog.ProductSupplierCodeService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcode;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.purchasing.domain.PurchasingEnums.MatchMethod;
import com.igspharma.reference.domain.GlobalProductCode;
import com.igspharma.reference.domain.GlobalProductCodeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Correspondance des codes articles avec les fournisseurs : code à exporter dans un BC (CIP, EAN, code
 * fournisseur ou code interne) et rapprochement d'une ligne de BL avec le catalogue (code, puis désignation).
 */
@Component
@RequiredArgsConstructor
public class ProductCodeResolver {

    /** Seuil de similarité (pg_trgm) pour proposer un article à partir de sa désignation. */
    static final double LABEL_SIMILARITY = 0.45;

    public record Match(Product product, MatchMethod method) {
    }

    private final ProductRepository products;
    private final ProductBarcodeRepository barcodes;
    private final GlobalProductCodeRepository globalCodes;
    private final JdbcTemplate jdbc;
    private final ProductSupplierCodeService supplierCodes;

    /**
     * Code de chaque article pour un fournisseur ; absent de la map si aucun code n'est connu. Code fournisseur : celui
     * saisi par la pharmacie dans la fiche produit, sinon celui du référentiel.
     */
    public Map<UUID, String> codesFor(Collection<Product> list, CodeType type, UUID supplierId, UUID globalSupplierId) {
        Map<UUID, String> out = new HashMap<>();
        if (list.isEmpty()) {
            return out;
        }
        if (type == CodeType.SUPPLIER) {
            out.putAll(supplierCodes.codesFor(list.stream().map(Product::getId).toList(), supplierId));
        }
        if (type == CodeType.INTERNAL) {
            list.stream().filter(p -> p.getInternalCode() != null).forEach(p -> out.put(p.getId(), p.getInternalCode()));
            return out;
        }
        if (type != CodeType.SUPPLIER) {
            for (ProductBarcode b : barcodes.findByProductIdIn(list.stream().map(Product::getId).toList())) {
                if (b.getCodeType() == type) {
                    out.putIfAbsent(b.getProductId(), b.getCode());
                }
            }
        }
        for (Product p : list) {
            if (out.containsKey(p.getId()) || p.getGlobalProductId() == null) {
                continue;
            }
            globalCode(p.getGlobalProductId(), type, globalSupplierId).ifPresent(c -> out.put(p.getId(), c));
        }
        return out;
    }

    private Optional<String> globalCode(UUID globalProductId, CodeType type, UUID globalSupplierId) {
        List<String> codes = jdbc.queryForList("""
                select code from global_product_codes
                where global_product_id = ? and code_type = ? and (cast(? as uuid) is null or supplier_id = ?)
                order by code limit 1
                """, String.class, globalProductId, type.name(), globalSupplierId, globalSupplierId);
        return codes.stream().findFirst();
    }

    /**
     * Rapprochement d'une ligne de BL, dans cet ordre :
     * <ol>
     *     <li>code de l'article chez ce fournisseur (« CIP fournisseur ») : celui de la pharmacie, puis celui du référentiel
     *     pour ce grossiste ;</li>
     *     <li>code-barres universel (EAN / CIP de la boîte) : ceux de la pharmacie, puis ceux du référentiel ;</li>
     *     <li>code interne de la pharmacie ;</li>
     *     <li>désignation, en dernier recours.</li>
     * </ol>
     */
    public Optional<Match> match(String rawCode, String rawLabel, UUID supplierId, UUID globalSupplierId) {
        return match(rawCode, null, rawLabel, supplierId, globalSupplierId);
    }

    /**
     * Premier des codes d'une ligne de BL qui reconnaît un produit (code lu, code-barres, autres codes du fichier,
     * équivalents CIP 7 / CIP 13), puis la désignation.
     */
    public Optional<Match> matchAny(List<String> codes, String rawLabel, UUID supplierId, UUID globalSupplierId) {
        for (String c : codes) {
            Optional<Match> m = match(c, null, null, supplierId, globalSupplierId);
            if (m.isPresent()) {
                return m;
            }
        }
        return match(null, null, rawLabel, supplierId, globalSupplierId);
    }

    /** Même rapprochement avec un code-barres lu dans une colonne à part du BL (EAN, GTIN, gencod). */
    public Optional<Match> match(String rawCode, String rawBarcode, String rawLabel, UUID supplierId, UUID globalSupplierId) {
        String code = rawCode == null ? null : rawCode.trim();
        String ean = rawBarcode == null ? null : rawBarcode.replaceAll("\\s+", "");
        if (code != null && !code.isEmpty()) {
            Optional<Product> bySupplier = supplierCodes.productFor(supplierId, code).flatMap(products::findById);
            if (bySupplier.isPresent()) {
                return Optional.of(new Match(bySupplier.get(), MatchMethod.SUPPLIER));
            }
            if (globalSupplierId != null) {
                for (GlobalProductCode g : globalCodes.findByCode(code)) {
                    if (g.getCodeType() == CodeType.SUPPLIER && Objects.equals(g.getSupplierId(), globalSupplierId)) {
                        Optional<Product> p = products.findByGlobalProductId(g.getGlobalProduct().getId());
                        if (p.isPresent()) {
                            return Optional.of(new Match(p.get(), MatchMethod.SUPPLIER));
                        }
                    }
                }
            }
        }
        for (String c : new String[]{ean, code}) {
            if (c == null || c.isEmpty()) {
                continue;
            }
            Optional<Match> byBarcode = barcode(c);
            if (byBarcode.isPresent()) {
                return byBarcode;
            }
        }
        if (code != null && !code.isEmpty()) {
            Optional<Product> internal = products.findByInternalCodeIgnoreCase(code);
            if (internal.isPresent()) {
                return Optional.of(new Match(internal.get(), MatchMethod.INTERNAL));
            }
        }
        if (rawLabel != null && rawLabel.trim().length() >= 4) {
            List<UUID> ids = jdbc.queryForList("""
                    select id from products
                    where status = 'ACTIVE' and similarity(name, ?) >= ?
                    order by similarity(name, ?) desc limit 1
                    """, UUID.class, rawLabel.trim(), LABEL_SIMILARITY, rawLabel.trim());
            if (!ids.isEmpty()) {
                return products.findById(ids.getFirst()).map(p -> new Match(p, MatchMethod.LABEL));
            }
        }
        return Optional.empty();
    }

    /** Code-barres universel (EAN, CIP) : fiches de la pharmacie, puis codes du référentiel liés à une de ses fiches. */
    private Optional<Match> barcode(String code) {
        Optional<ProductBarcode> own = barcodes.findByCode(code);
        if (own.isPresent()) {
            Optional<Product> p = products.findById(own.get().getProductId());
            if (p.isPresent()) {
                return Optional.of(new Match(p.get(), own.get().getCodeType() == CodeType.CIP ? MatchMethod.CIP : MatchMethod.EAN));
            }
        }
        for (GlobalProductCode g : globalCodes.findByCode(code)) {
            if (g.getCodeType() == CodeType.SUPPLIER) {
                continue; // code d'un grossiste : traité plus haut, pour le seul fournisseur du BL
            }
            Optional<Product> p = products.findByGlobalProductId(g.getGlobalProduct().getId());
            if (p.isPresent()) {
                return Optional.of(new Match(p.get(), MatchMethod.valueOf(g.getCodeType().name())));
            }
        }
        return Optional.empty();
    }
}
