package com.igspharma.importexport;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.Category;
import com.igspharma.catalog.domain.CategoryRepository;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcode;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.Shelf;
import com.igspharma.catalog.domain.ShelfRepository;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Exports CSV / Excel du catalogue et du stock. */
@Service
@RequiredArgsConstructor
public class ExportService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final CatalogService catalog;
    private final ProductBarcodeRepository barcodes;
    private final CategoryRepository categories;
    private final ShelfRepository shelves;
    private final BatchRepository batches;
    private final AuditService audit;
    private final com.igspharma.customfield.CustomFieldService customFields;

    @Transactional
    public void products(Tabular.Format format, OutputStream out) throws IOException {
        List<Product> list = catalog.allActive();
        Map<UUID, String> cats = categories.findAll().stream().collect(Collectors.toMap(Category::getId, Category::getName));
        Map<UUID, String> shelf = shelves.findAll().stream().collect(Collectors.toMap(Shelf::getId, Shelf::getCode));
        Map<UUID, List<ProductBarcode>> codes = barcodes.findByProductIdIn(list.stream().map(Product::getId).toList())
                .stream().collect(Collectors.groupingBy(ProductBarcode::getProductId));
        Map<UUID, List<Batch>> stock = batches.findByProductIdIn(list.stream().map(Product::getId).toList())
                .stream().collect(Collectors.groupingBy(Batch::getProductId));
        List<String> headers = new ArrayList<>(ImportTemplates.HEADERS.get(ImportJob.Type.PRODUCTS));
        headers.addAll(List.of("stock_boites", "stock_unites", "valeur_stock", "completude"));
        var custom = customFields.activeDefinitions();
        custom.forEach(d -> headers.add("cf_" + d.getCode()));
        List<List<Object>> rows = new ArrayList<>();
        for (Product p : list) {
            var s = CatalogService.summarize(p, stock.getOrDefault(p.getId(), List.of()));
            List<Object> row = new ArrayList<>(java.util.Arrays.asList(p.getInternalCode(), p.getName(), p.getDci(), p.getDosage(), p.getForm(),
                    p.getPackaging(), p.getLaboratory(), cats.get(p.getCategoryId()), shelf.get(p.getShelfId()),
                    p.getDrugSchedule().name().equals("NONE") ? "" : p.getDrugSchedule().name(), p.getRubric(),
                    p.isSocialList() ? "oui" : "non", p.isRxRequired() ? "oui" : "non", p.getVatRate(),
                    p.getPurchasePriceBox(), p.getSalePriceBox(), p.isRetailEnabled() ? "oui" : "non",
                    p.getUnitsPerBox(), p.getRetailUnitLabel(), p.getRetailPrice(), p.getReorderMin(), p.getReorderMax(),
                    codes.getOrDefault(p.getId(), List.of()).stream().map(ProductBarcode::getCode)
                            .collect(Collectors.joining("|")),
                    p.getProductFamily(), s.boxes(), s.units(), s.valueAtCost(), p.getCompleteness()));
            custom.forEach(d -> {
                Object v = p.getAttributes().get(d.getCode());
                row.add(v instanceof Boolean b ? (b ? "oui" : "non") : v);
            });
            rows.add(row);
        }
        write(format, out, "Articles", headers, rows);
        audit.record("EXPORT_PRODUCTS", "Product", null, Map.of("rows", rows.size(), "format", format.name()));
    }

    @Transactional
    public void stock(Tabular.Format format, OutputStream out) throws IOException {
        List<Batch> list = batches.findAllWithStock();
        Map<UUID, Product> prods = catalog.allActive().stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        List<String> headers = List.of("code", "nom", "lot", "peremption", "boites", "unites", "prix_achat",
                "valeur", "fournisseur");
        List<List<Object>> rows = new ArrayList<>();
        list.stream().filter(b -> prods.containsKey(b.getProductId()))
                .sorted(java.util.Comparator.comparing((Batch b) -> prods.get(b.getProductId()).getName(),
                        String.CASE_INSENSITIVE_ORDER))
                .forEach(b -> {
                    Product p = prods.get(b.getProductId());
                    long cost = b.getPurchasePriceBox() > 0 ? b.getPurchasePriceBox() : p.getPurchasePriceBox();
                    long value = b.getSealedBoxes() * cost + Math.round((double) b.getLooseUnits() * cost / p.effectiveUnitsPerBox());
                    rows.add(java.util.Arrays.asList(p.getInternalCode(), p.getName(), b.getLotNumber(),
                            b.getExpiryDate() == null ? "" : DATE.format(b.getExpiryDate()), b.getSealedBoxes(),
                            b.getLooseUnits(), cost, value, b.getSupplierName()));
                });
        write(format, out, "Stock", headers, rows);
        audit.record("EXPORT_STOCK", "Batch", null, Map.of("rows", rows.size(), "format", format.name()));
    }

    public void template(ImportJob.Type type, Tabular.Format format, OutputStream out) throws IOException {
        List<String> headers = ImportTemplates.HEADERS.get(type);
        List<Object> example = new ArrayList<>(ImportTemplates.EXAMPLES.get(type));
        write(format, out, "Modele", headers, List.of(example));
    }

    private static void write(Tabular.Format format, OutputStream out, String sheet, List<String> headers,
                              List<List<Object>> rows) throws IOException {
        if (format == Tabular.Format.XLSX) {
            Tabular.writeXlsx(out, sheet, headers, rows);
        } else {
            Tabular.writeCsv(out, headers, rows);
        }
    }
}
