package com.igspharma.importexport;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.Category;
import com.igspharma.catalog.domain.CategoryRepository;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.catalog.domain.Shelf;
import com.igspharma.catalog.domain.ShelfRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.importexport.RowReader.RowException;
import com.igspharma.reference.ReferenceCatalogService;
import com.igspharma.reference.domain.GlobalCategory;
import com.igspharma.reference.domain.GlobalCategoryRepository;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductRepository;
import com.igspharma.reference.domain.GlobalSupplier;
import com.igspharma.reference.domain.GlobalSupplierRepository;
import com.igspharma.stock.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Traitement ligne par ligne des imports (appelé dans une transaction ; annulée en contrôle à
 * blanc). Une ligne en erreur est ignorée et signalée ; les autres sont traitées.
 */
@Component
@RequiredArgsConstructor
class ImportProcessor {

    record Stats(int inserted, int updated, int skipped, List<ImportJob.RowError> errors) {
    }

    private static final int MAX_ERRORS = 500;

    private final CategoryRepository categories;
    private final ShelfRepository shelves;
    private final ProductRepository products;
    private final ProductBarcodeRepository barcodes;
    private final CatalogService catalog;
    private final StockService stock;
    private final GlobalProductRepository globalProducts;
    private final GlobalCategoryRepository globalCategories;
    private final GlobalSupplierRepository globalSuppliers;
    private final ReferenceCatalogService referenceCatalog;
    private final com.igspharma.customfield.CustomFieldService customFields;

    @FunctionalInterface
    interface RowHandler {
        /** @return true si insertion, false si mise à jour */
        boolean handle(RowReader row);
    }

    Stats process(ImportJob.Type type, List<Map<String, String>> rows, String jobRef) {
        RowHandler handler = switch (type) {
            case CATEGORIES -> this::category;
            case PRODUCTS -> this::product;
            case OPENING_STOCK -> row -> openingStock(row, jobRef);
            case GLOBAL_PRODUCTS -> this::globalProduct;
        };
        int inserted = 0;
        int updated = 0;
        int skipped = 0;
        List<ImportJob.RowError> errors = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            int line = i + 2; // ligne 1 = en-têtes
            try {
                if (handler.handle(new RowReader(rows.get(i)))) {
                    inserted++;
                } else {
                    updated++;
                }
            } catch (RowException e) {
                skipped++;
                addError(errors, new ImportJob.RowError(line, e.column(), e.getMessage()));
            } catch (ApiException e) {
                skipped++;
                addError(errors, new ImportJob.RowError(line, null, e.getMessage()));
            }
        }
        return new Stats(inserted, updated, skipped, errors);
    }

    private static void addError(List<ImportJob.RowError> errors, ImportJob.RowError e) {
        if (errors.size() < MAX_ERRORS) {
            errors.add(e);
        }
    }

    // ----------------------------------------------------------- catégories

    private boolean category(RowReader r) {
        String name = r.required("nom", "nom", "name", "categorie", "libelle");
        Integer order = r.integer("ordre", "ordre", "sort_order", "position");
        Optional<Category> existing = categories.findByNameIgnoreCase(name);
        Category c = existing.orElseGet(Category::new);
        c.setName(name);
        if (order != null) {
            c.setSortOrder(order);
        }
        categories.save(c);
        return existing.isEmpty();
    }

    // -------------------------------------------------------------- articles

    private boolean product(RowReader r) {
        String name = r.required("nom", "nom", "designation", "libelle", "name");
        String code = r.text("code", "code_interne", "reference");
        List<String> codes = new ArrayList<>(r.list("codes_barres", "code_barre", "code_barres", "ean", "barcode"));
        codes.addAll(r.list("cip"));
        Product p = findProduct(code, codes, name).orElseGet(Product::new);
        boolean creation = p.getId() == null;
        Long purchase = r.amount("prix d'achat", "prix_achat", "pcu", "prix_cession", "prix_dachat");
        Long sale = r.amount("prix de vente", "prix_vente", "ppu", "prix_public");
        Boolean retail = r.bool("vente_detail", "detail", "ch");
        Integer upb = r.integer("unités par boîte", "unites_par_boite", "unites_boite", "nb_unites");
        String scheduleRaw = r.text("tableau", "liste");
        DrugSchedule schedule = parseSchedule(scheduleRaw);
        CatalogDtos.ProductRequest req = new CatalogDtos.ProductRequest(
                name, code, r.text("dci", "molecule"), r.text("dosage"), r.text("forme"),
                r.text("conditionnement", "packaging"), r.text("laboratoire", "labo"),
                categoryId(r.text("categorie", "category", "famille")), shelfId(r.text("rayon", "emplacement")),
                schedule, r.text("rubrique"), r.bool("liste_sociale", "ls"), r.bool("ordonnance", "rx"),
                vat(r), purchase == null ? (creation ? 0L : p.getPurchasePriceBox()) : purchase,
                sale == null ? (creation ? 0L : p.getSalePriceBox()) : sale,
                retail == null ? (!creation && p.isRetailEnabled()) : retail,
                upb == null ? (creation ? 1 : p.getUnitsPerBox()) : upb,
                r.text("unite_detail", "unite"), r.amount("prix de détail", "prix_detail", "prix_ch"),
                r.integer("stock min", "stock_min", "seuil_min"), r.integer("stock max", "stock_max", "seuil_max"),
                null, null, null, null, r.text("famille_produit"));
        catalog.apply(p, req, creation);
        // Champs personnalisés : colonnes cf_<code> (une cellule vide ne modifie pas la valeur)
        Map<String, String> custom = r.prefixed("cf_");
        if (!custom.isEmpty()) {
            Map<String, Object> submitted = new java.util.HashMap<>(p.getAttributes());
            submitted.putAll(custom);
            p.setAttributes(new java.util.HashMap<>(customFields.normalize(submitted, p.getAttributes(), false)));
        }
        products.save(p);
        for (String c : codes) {
            catalog.addBarcode(p, c.length() == 7 ? CodeType.CIP : CodeType.EAN, c);
        }
        if (p.getGlobalProductId() == null) {
            prefillFromReference(p, codes);
        }
        if (creation) {
            catalog.recordPrice(p);
        }
        catalog.updateCompleteness(p);
        return creation;
    }

    /** Complète les champs vides à partir d'une fiche de référence trouvée par code. */
    private void prefillFromReference(Product p, List<String> codes) {
        for (String c : codes) {
            List<GlobalProduct> matches = globalProducts.findByCode(c);
            if (matches.size() == 1 && !products.existsByGlobalProductId(matches.getFirst().getId())) {
                GlobalProduct g = matches.getFirst();
                if (p.getDci() == null) {
                    p.setDci(g.getDci());
                }
                if (p.getDosage() == null) {
                    p.setDosage(g.getDosage());
                }
                if (p.getForm() == null) {
                    p.setForm(g.getForm());
                }
                if (p.getPackaging() == null) {
                    p.setPackaging(g.getPackaging());
                }
                if (p.getLaboratory() == null) {
                    p.setLaboratory(g.getLaboratory());
                }
                if (p.getDrugSchedule() == DrugSchedule.NONE) {
                    p.setDrugSchedule(g.getDrugSchedule());
                }
                p.setGlobalProductId(g.getId());
                products.save(p);
                return;
            }
        }
    }

    // ---------------------------------------------------- stock d'ouverture

    private boolean openingStock(RowReader r, String jobRef) {
        String code = r.text("code", "code_interne", "reference");
        String barcode = r.text("code_barre", "codes_barres", "ean", "cip");
        String name = r.text("nom", "designation");
        if (code == null && barcode == null && name == null) {
            throw new RowException("code", "Article non identifié (code, code-barres ou nom requis)");
        }
        Product p = findProduct(code, barcode == null ? List.of() : List.of(barcode), name)
                .orElseThrow(() -> new RowException("code", "Article introuvable : "
                        + (code != null ? code : barcode != null ? barcode : name)));
        Integer boxes = r.integer("boîtes", "boites", "quantite", "qte", "stock");
        Integer units = r.integer("unités", "unites", "detail");
        int b = boxes == null ? 0 : boxes;
        int u = units == null ? 0 : units;
        if (b == 0 && u == 0) {
            throw new RowException("boites", "Quantité nulle");
        }
        if (u > 0 && !p.isRetailEnabled()) {
            throw new RowException("unites", "Vente au détail non activée pour « " + p.getName() + " »");
        }
        stock.receiveInternal(p, r.text("lot", "numero_lot"), r.date("date de péremption", "peremption",
                        "date_peremption", "dp", "expiration"), b, u, r.amount("prix d'achat", "prix_achat", "pcu"),
                r.text("fournisseur"), MovementType.OPENING, "Import stock d'ouverture", "IMPORT", jobRef);
        return true;
    }

    // ------------------------------------------------- référentiel global

    private boolean globalProduct(RowReader r) {
        String designation = r.required("désignation", "designation", "nom", "libelle");
        List<ReferenceCatalogService.CodeDto> codes = new ArrayList<>();
        r.list("ean", "code_barre", "codes_barres").forEach(c -> codes.add(new ReferenceCatalogService.CodeDto(CodeType.EAN, c, null)));
        r.list("cip").forEach(c -> codes.add(new ReferenceCatalogService.CodeDto(CodeType.CIP, c, null)));
        String supplierCode = r.text("fournisseur");
        String supplierProductCode = r.text("code_fournisseur");
        if (supplierProductCode != null) {
            GlobalSupplier s = supplierCode == null ? null : globalSuppliers.findByCodeIgnoreCase(supplierCode)
                    .orElseThrow(() -> new RowException("fournisseur", "Fournisseur inconnu : " + supplierCode));
            codes.add(new ReferenceCatalogService.CodeDto(CodeType.SUPPLIER, supplierProductCode, s == null ? null : s.getId()));
        }
        // Codes de plusieurs grossistes : colonnes code_fournisseur_<code du fournisseur> (ex. code_fournisseur_sodipharm)
        for (Map.Entry<String, String> e : r.prefixed("code_fournisseur_").entrySet()) {
            GlobalSupplier s = globalSuppliers.findByCodeIgnoreCase(e.getKey()).orElseThrow(() ->
                    new RowException("code_fournisseur_" + e.getKey(), "Fournisseur inconnu : " + e.getKey()));
            for (String c : e.getValue().split("[|]")) {
                if (!c.isBlank()) {
                    codes.add(new ReferenceCatalogService.CodeDto(CodeType.SUPPLIER, c.trim(), s.getId()));
                }
            }
        }
        // Rapprochement : par code-barres / CIP, sinon par désignation exacte (articles v1 souvent sans code)
        GlobalProduct g = codes.stream().filter(c -> c.codeType() != CodeType.SUPPLIER)
                .flatMap(c -> globalProducts.findByCode(c.code()).stream()).findFirst()
                .or(() -> globalProducts.findByDesignation(designation.trim()).stream().findFirst())
                .orElseGet(GlobalProduct::new);
        boolean creation = g.getId() == null;
        List<ReferenceCatalogService.CodeDto> merged = new ArrayList<>(g.getCodes().stream()
                .map(c -> new ReferenceCatalogService.CodeDto(c.getCodeType(), c.getCode(), c.getSupplierId())).toList());
        for (ReferenceCatalogService.CodeDto c : codes) {
            if (merged.stream().noneMatch(m -> m.codeType() == c.codeType() && m.code().equals(c.code())
                    && (c.codeType() != CodeType.SUPPLIER || java.util.Objects.equals(m.supplierId(), c.supplierId())))) {
                merged.add(c);
            }
        }
        String cat = r.text("categorie", "famille");
        UUID categoryId = null;
        if (cat != null) {
            categoryId = globalCategories.findByCodeIgnoreCase(cat).or(() -> globalCategories.findByNameIgnoreCase(cat))
                    .map(GlobalCategory::getId)
                    .orElseThrow(() -> new RowException("categorie", "Catégorie inconnue : " + cat));
        }
        referenceCatalog.apply(g, new ReferenceCatalogService.GlobalProductRequest(designation, r.text("dci"),
                r.text("dosage"), r.text("forme"), r.text("conditionnement"),
                r.integer("unités par boîte", "unites_par_boite"), r.text("unite_detail"), r.text("laboratoire"),
                parseSchedule(r.text("tableau")), r.text("rubrique"), r.text("classe_therapeutique", "classe"),
                categoryId, r.amount("prix public", "prix_public", "ppu"), r.amount("prix public détail", "prix_public_detail"),
                r.bool("tva"), r.bool("liste_sociale"), r.bool("ordonnance"), null, merged,
                r.amount("prix d'achat", "prix_achat", "pcu"), r.text("famille_produit")));
        globalProducts.save(g);
        return creation;
    }

    // ------------------------------------------------------------ utilitaires

    private Optional<Product> findProduct(String code, List<String> codes, String name) {
        if (code != null) {
            Optional<Product> p = products.findByInternalCodeIgnoreCase(code);
            if (p.isPresent()) {
                return p;
            }
        }
        for (String c : codes) {
            Optional<Product> p = products.findByBarcode(c);
            if (p.isPresent()) {
                return p;
            }
        }
        return name == null ? Optional.empty() : products.findFirstByNameIgnoreCase(name);
    }

    private UUID categoryId(String name) {
        if (name == null) {
            return null;
        }
        return categories.findByNameIgnoreCase(name).map(Category::getId).orElseGet(() -> {
            Category c = new Category();
            c.setName(name);
            categories.save(c);
            return c.getId();
        });
    }

    private UUID shelfId(String code) {
        if (code == null) {
            return null;
        }
        return shelves.findByCodeIgnoreCase(code).map(Shelf::getId).orElseGet(() -> {
            Shelf s = new Shelf();
            s.setCode(code.toUpperCase(Locale.ROOT));
            s.setName(code);
            shelves.save(s);
            return s.getId();
        });
    }

    private static BigDecimal vat(RowReader r) {
        String v = r.text("tva", "taux_tva");
        if (v == null) {
            return null;
        }
        String s = v.toLowerCase(Locale.ROOT);
        if (s.equals("oui") || s.equals("o") || s.equals("yes")) {
            return new BigDecimal("18");
        }
        if (s.equals("non") || s.equals("n") || s.equals("no")) {
            return BigDecimal.ZERO;
        }
        return r.decimal("tva", "tva", "taux_tva");
    }

    static DrugSchedule parseSchedule(String raw) {
        if (raw == null || raw.isBlank()) {
            return DrugSchedule.NONE;
        }
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.startsWith("ST")) {
            return DrugSchedule.ST;
        }
        if (s.startsWith("A") || s.contains("LISTE I") && !s.contains("LISTE II")) {
            return DrugSchedule.A;
        }
        if (s.startsWith("B")) {
            return DrugSchedule.B;
        }
        if (s.startsWith("C") || s.contains("LISTE II")) {
            return DrugSchedule.C;
        }
        if (s.equals("NON") || s.equals("NONE") || s.equals("-")) {
            return DrugSchedule.NONE;
        }
        throw new RowException("tableau", "Tableau inconnu : " + raw + " (A, B, C, ST ou vide)");
    }
}
