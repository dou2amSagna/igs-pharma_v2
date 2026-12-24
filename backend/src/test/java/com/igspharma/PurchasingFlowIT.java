package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.documents.PdfService;
import com.igspharma.documents.PurchasingDocumentService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.finance.PayablesService;
import com.igspharma.purchasing.DeliveryImportService;
import com.igspharma.purchasing.DeliveryService;
import com.igspharma.purchasing.PurchaseEntryService;
import com.igspharma.purchasing.PurchaseOrderService;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SupplierReturnService;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.purchasing.domain.ExchangeConfig;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus;
import com.igspharma.purchasing.domain.PurchasingEnums.MatchMethod;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderStatus;
import com.igspharma.purchasing.domain.PurchasingEnums.ReturnStatus;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Approvisionnement de bout en bout : suggestion, BC, export CSV fournisseur, BL CSV et PDF, retour fournisseur. */
class PurchasingFlowIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SupplierService suppliers;
    @Autowired PurchaseOrderService orders;
    @Autowired DeliveryService deliveries;
    @Autowired SupplierReturnService returns;
    @Autowired PurchasingDocumentService documents;
    @Autowired PdfService pdf;
    @Autowired PurchaseEntryService purchases;
    @Autowired PayablesService payables;
    @Autowired DeliveryImportService deliveryImport;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired com.igspharma.purchasing.PurchaseDraftService drafts;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;

    private Tenant demo;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
    }

    private <T> T asDemo(Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                TenantContext.ActorType.SYSTEM, null, "test"), action);
    }

    private UUID product(String name, String cip, int min, int max) {
        List<CatalogDtos.BarcodeDto> codes = cip == null ? List.of() : List.of(new CatalogDtos.BarcodeDto(CodeType.CIP, cip));
        return asDemo(() -> catalog.create(new CatalogDtos.ProductRequest(name, null, null, null, null, null, null, null,
                null, null, null, null, false, null, 1000L, 1500L, false, 10, null, null, min, max, true, null, codes,
                null)).id());
    }

    private PurchasingDtos.SupplierResponse laborex() {
        return asDemo(() -> suppliers.list()).stream().filter(s -> s.code().equals("LABOREX")).findFirst().orElseThrow();
    }

    @Test
    void orderDeliveryAndReturnCycle() {
        var sup = laborex();
        assertThat(sup.exchangeProfileVersion()).isEqualTo(1);
        UUID withCip = product("ACHAT Paracetamol 500", "3400999000011", 3, 10);
        UUID withoutCip = product("ACHAT Sans code", null, 2, 6);

        // Suggestions : stock nul sous le seuil -> quantité = seuil maximum
        var sugg = asDemo(() -> orders.suggestions(15, 30, null));
        assertThat(sugg).filteredOn(s -> s.productId().equals(withCip)).singleElement()
                .satisfies(s -> assertThat(s.suggestedBoxes()).isEqualTo(10));

        var order = asDemo(() -> orders.fromSuggestions(new PurchasingDtos.FromSuggestionsRequest(sup.id(),
                List.of(withCip, withoutCip), 15, 30, false)));
        assertThat(order.number()).startsWith("BC-");
        assertThat(order.lines()).hasSize(2);
        assertThat(order.totalHt()).isEqualTo(16 * 1000);
        // Déjà en commande : n'est plus proposé
        assertThat(asDemo(() -> orders.suggestions(15, 30, null))).noneMatch(s -> s.productId().equals(withCip));

        // Export CSV : l'article sans CIP bloque, sauf export partiel
        var check = asDemo(() -> orders.exportCheck(order.id()));
        assertThat(check.mapped()).isEqualTo(1);
        assertThat(check.unmapped()).extracting(PurchasingDtos.OrderLineResponse::productId).containsExactly(withoutCip);
        assertThatThrownBy(() -> asDemo(() -> orders.exportCsv(order.id(), false)))
                .extracting("code").isEqualTo(ErrorCode.UNMAPPED_CODES);
        var file = asDemo(() -> orders.exportCsv(order.id(), true));
        String csv = new String(file.content(), Charset.forName("WINDOWS-1252"));
        assertThat(csv).startsWith("CODE;DESIGNATION;QUANTITE\r\n").contains("3400999000011;ACHAT Paracetamol 500;10");
        assertThat(asDemo(() -> orders.get(order.id())).status()).isEqualTo(OrderStatus.SENT);
        assertThat(new String(asDemo(() -> documents.purchaseOrder(order.id())), 0, 5, StandardCharsets.US_ASCII))
                .isEqualTo("%PDF-");

        // BL CSV : 8 boîtes + 1 gratuite (au lieu de 10), prix modifié, une ligne inconnue
        String exp = LocalDate.now().plusYears(2).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        String bl = "CODE;DESIGNATION;QUANTITE;UG;LOT;PEREMPTION;PU;TVA\n"
                + "3400999000011;PARACETAMOL 500 CP;8;1;LP1;" + exp + ";1 100;0\n"
                + "9999999999999;PRODUIT INCONNU XYZ;2;0;X1;" + exp + ";700;0\n";
        var draft = asDemo(() -> deliveries.importFile(sup.id(), order.id(),
                new MockMultipartFile("file", "bl-laborex.csv", "text/csv", bl.getBytes(StandardCharsets.UTF_8))));
        assertThat(draft.source().name()).isEqualTo("CSV");
        assertThat(draft.unmatchedLines()).isEqualTo(1);
        var l1 = draft.lines().getFirst();
        assertThat(l1.productId()).isEqualTo(withCip);
        assertThat(l1.matchMethod()).isEqualTo(MatchMethod.CIP);
        assertThat(l1.orderedQty()).isEqualTo(10);
        assertThat(l1.warnings()).anyMatch(w -> w.contains("commande")).anyMatch(w -> w.contains("Prix d'achat"));
        assertThat(draft.notDelivered()).extracting(PurchasingDtos.OrderLineResponse::productId).containsExactly(withoutCip);
        assertThatThrownBy(() -> asDemo(() -> deliveries.validate(draft.id(), null)))
                .extracting("code").isEqualTo(ErrorCode.DELIVERY_UNMATCHED);

        // Article créé depuis la ligne, puis validation
        var fixed = asDemo(() -> deliveries.createProduct(draft.id(), draft.lines().get(1).id()));
        assertThat(fixed.lines().get(1).matchMethod()).isEqualTo(MatchMethod.CREATED);
        var validated = asDemo(() -> deliveries.validate(draft.id(), null));
        assertThat(validated.status()).isEqualTo(DeliveryStatus.VALIDATED);
        var stockAfter = asDemo(() -> stock.productStock(withCip));
        assertThat(stockAfter.boxes()).isEqualTo(9);
        assertThat(stockAfter.batches().getFirst().purchasePriceBox()).isEqualTo(Math.round(1100.0 * 8 / 9));
        assertThat(asDemo(() -> catalog.get(withCip)).purchasePriceBox()).isEqualTo(1100);
        var orderAfter = asDemo(() -> orders.get(order.id()));
        assertThat(orderAfter.status()).isEqualTo(OrderStatus.PARTIAL);
        assertThat(orderAfter.lines().stream().filter(l -> l.productId().equals(withCip)).findFirst().orElseThrow()
                .receivedQty()).isEqualTo(8);
        assertThat(asDemo(() -> suppliers.prices(withCip))).singleElement()
                .satisfies(p -> assertThat(p.minPrice()).isEqualTo(1100));

        // BL PDF texte (généré ici), référence lue dans le document ; second import refusé (doublon)
        byte[] blPdf = pdf.renderHtml("""
                <html><body style="font-family: Courier; font-size: 9pt;">
                <div>LABOREX SENEGAL</div>
                <div>BL N° BL-7788</div>
                <div>3400999000011 PARACETAMOL 500 CP LP2 %s 4 0 1 100</div>
                </body></html>""".formatted(exp), "bl-test");
        var fromPdf = asDemo(() -> deliveries.importFile(sup.id(), null,
                new MockMultipartFile("file", "BL-7788.pdf", "application/pdf", blPdf)));
        assertThat(fromPdf.supplierReference()).isEqualTo("BL-7788");
        assertThat(fromPdf.lines()).singleElement().satisfies(l -> {
            assertThat(l.productId()).isEqualTo(withCip);
            assertThat(l.quantity()).isEqualTo(4);
            assertThat(l.lotNumber()).isEqualTo("LP2");
        });
        assertThatThrownBy(() -> asDemo(() -> deliveries.importFile(sup.id(), null,
                new MockMultipartFile("file", "BL-7788.pdf", "application/pdf", blPdf))))
                .extracting("code").isEqualTo(ErrorCode.DELIVERY_DUPLICATE);
        asDemo(() -> deliveries.cancel(fromPdf.id()));

        // Retour fournisseur d'un lot périmé : expédition (sortie de stock) puis avoir
        UUID expiredProduct = product("ACHAT Périmé", null, 0, 0);
        asDemo(() -> stock.receive(new StockDtos.ReceiptRequest(expiredProduct, "OLD1", LocalDate.now().minusDays(5), 3, 0,
                800L, "Laborex", MovementType.RECEIPT, null, null)));
        var candidate = asDemo(() -> returns.candidates(0)).stream().filter(c -> c.productId().equals(expiredProduct))
                .findFirst().orElseThrow();
        var ret = asDemo(() -> returns.create(new PurchasingDtos.ReturnRequest(sup.id(), null, "EXPIRED", null,
                List.of(new PurchasingDtos.ReturnLineRequest(candidate.batchId(), 3, 0)))));
        assertThat(ret.number()).startsWith("RF-");
        assertThat(ret.total()).isEqualTo(2400);
        asDemo(() -> returns.ship(ret.id()));
        assertThat(asDemo(() -> stock.productStock(expiredProduct)).boxes()).isZero();
        var credited = asDemo(() -> returns.credit(ret.id(), new PurchasingDtos.CreditRequest("AV-LAB-55", 2400)));
        assertThat(credited.status()).isEqualTo(ReturnStatus.CREDITED);
    }

    private <T> T withAuthority(String authority, Supplier<T> action) {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new TestingAuthenticationToken("test", null, authority));
        SecurityContextHolder.setContext(ctx);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** BL saisi deux fois : suppression avec récapitulatif, stock retiré (négatif si déjà vendu), facture annulée. */
    @Test
    void duplicatePurchaseIsDeletedWithStockWithdrawnAndInvoiceCancelled() {
        var sup = laborex();
        UUID pid = product("ACHAT Doublon", null, 0, 0);
        LocalDate exp = LocalDate.now().plusYears(2);
        var first = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-DBL-1", null,
                List.of(entryLine(pid, exp)), null)));
        var dup = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-DBL-2", null,
                List.of(entryLine(pid, exp)), null)));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(8);

        // Récapitulatif : 4 boîtes retirées, stock 8 -> 4, facture du BL annulée
        var preview = asDemo(() -> purchases.deletionPreview(dup.id()));
        assertThat(preview.blockers()).isEmpty();
        assertThat(preview.invoiceNumber()).isEqualTo("FAC-DBL-2");
        assertThat(preview.lines()).singleElement().satisfies(l -> {
            assertThat(l.boxes()).isEqualTo(4);
            assertThat(l.stockBoxes()).isEqualTo(8);
            assertThat(l.stockBoxesAfter()).isEqualTo(4);
        });

        // Sans le droit « Supprimer un achat » : validation (PIN) d'un utilisateur qui l'a
        assertThatThrownBy(() -> asDemo(() -> purchases.delete(dup.id(), "Saisi deux fois", null)))
                .extracting("code").isEqualTo(ErrorCode.APPROVAL_REQUIRED);
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(8);

        withAuthority("PERM_purchase:delete", () -> asDemo(() -> purchases.delete(dup.id(), "Saisi deux fois", null)));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(4);
        assertThat(asDemo(() -> deliveries.get(dup.id())).status()).isEqualTo(DeliveryStatus.CANCELLED);
        assertThat(asDemo(() -> payables.invoiceOfDelivery(dup.id()))).isEmpty();
        assertThatThrownBy(() -> withAuthority("PERM_purchase:delete",
                () -> asDemo(() -> purchases.delete(dup.id(), "Encore", null))))
                .extracting("code").isEqualTo(ErrorCode.CONFLICT);

        // Produits déjà vendus : supprimer le 1er achat met le stock en négatif, le BL suivant régularise
        asDemo(() -> stock.adjust(new StockDtos.AdjustmentRequest(pid, null, -3, 0, "DAMAGED", null)));
        assertThat(asDemo(() -> purchases.deletionPreview(first.id())).lines().getFirst().stockBoxesAfter()).isEqualTo(-3);
        withAuthority("PERM_purchase:delete", () -> asDemo(() -> purchases.delete(first.id(), "Test", null)));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(-3);
        asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-DBL-3", null,
                List.of(entryLine(pid, exp)), null)));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(1);
    }

    /** BL enregistré corrigé : quantité (stock suit), mauvais article (boîtes transférées), code ; titulaire prévenu. */
    @Test
    void recordedDeliveryLineIsCorrectedWithStockMovedAndOwnerAlerted() {
        var sup = laborex();
        UUID pid = product("ACHAT Correction BL", null, 0, 0);
        UUID right = product("ACHAT Bon article", null, 0, 0);
        LocalDate exp = LocalDate.now().plusYears(2);
        var d = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-CORR-1", null,
                List.of(entryLine(pid, exp)), null)));
        UUID lineId = d.lines().getFirst().id();
        long alertsBefore = asDemo(() -> jdbc.queryForObject(
                "select count(*) from notifications where message_type = 'DELIVERY_CORRECTED'", Long.class));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(4);

        // Quantité : 4 -> 6, le stock suit
        var q = asDemo(() -> deliveries.correctLine(d.id(), lineId,
                new PurchasingDtos.CorrectLineRequest(6, null, null, null, null, "Quantité mal saisie")));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(6);
        assertThat(q.totalHt()).isEqualTo(6 * 1000);

        // Mauvais article : les 6 boîtes passent sur le bon, le code fournisseur est corrigé
        var p = asDemo(() -> deliveries.correctLine(d.id(), lineId,
                new PurchasingDtos.CorrectLineRequest(null, null, right, "LBX-CORR-77", null, "Mauvais article choisi")));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isZero();
        assertThat(asDemo(() -> stock.productStock(right)).boxes()).isEqualTo(6);
        assertThat(p.lines().getFirst().productId()).isEqualTo(right);
        assertThat(p.lines().getFirst().rawCode()).isEqualTo("LBX-CORR-77");

        // Rien à changer : refusé
        assertThatThrownBy(() -> asDemo(() -> deliveries.correctLine(d.id(), lineId,
                new PurchasingDtos.CorrectLineRequest(6, null, right, "LBX-CORR-77", null, "Rien"))))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThat(asDemo(() -> jdbc.queryForObject("select count(*) from audit_log where action = 'DELIVERY_LINE_CORRECTED' and entity_id = ?",
                Long.class, d.id().toString()))).isEqualTo(2);
        assertThat(asDemo(() -> jdbc.queryForObject("select count(*) from notifications where message_type = 'DELIVERY_CORRECTED'",
                Long.class))).isGreaterThan(alertsBefore);
    }

    /** Correction étendue : prix de cession, prix public, lot, péremption ; le lot en stock et la facture suivent. */
    @Test
    void recordedDeliveryCorrectionMovesLotAndExpiryAndResyncsInvoice() {
        var sup = laborex();
        UUID pid = product("ACHAT Correction prix lot", null, 0, 0);
        LocalDate exp = LocalDate.now().plusYears(2);
        LocalDate exp2 = LocalDate.now().plusYears(3).withDayOfMonth(1);
        var d = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-CORR-PX", null,
                List.of(entryLine(pid, exp)), null)));
        UUID lineId = d.lines().getFirst().id();
        assertThat(asDemo(() -> payables.invoiceOfDelivery(d.id())).orElseThrow().getTotalTtc()).isEqualTo(d.totalTtc());

        var c = asDemo(() -> purchases.correctLine(d.id(), lineId, new PurchasingDtos.CorrectLineRequest(5, null, null, null,
                null, "Facture relue", 1200L, null, 1800L, "LOT-CORR-9", exp2)));
        var line = c.delivery().lines().getFirst();
        assertThat(line.quantity()).isEqualTo(5);
        assertThat(line.unitPrice()).isEqualTo(1200);
        assertThat(line.lotNumber()).isEqualTo("LOT-CORR-9");
        assertThat(line.expiryDate()).isEqualTo(exp2);
        assertThat(c.delivery().totalHt()).isEqualTo(5 * 1200);

        // Stock : 5 boîtes, toutes sur le lot corrigé (date et prix de cession corrigés)
        var st = asDemo(() -> stock.productStock(pid));
        assertThat(st.boxes()).isEqualTo(5);
        assertThat(st.batches()).filteredOn(b -> b.sealedBoxes() > 0).singleElement().satisfies(b -> {
            assertThat(b.lotNumber()).isEqualTo("LOT-CORR-9");
            assertThat(b.expiryDate()).isEqualTo(exp2);
            assertThat(b.purchasePriceBox()).isEqualTo(1200);
        });
        // Prix public de la fiche et facture fournisseur alignés
        assertThat(asDemo(() -> catalog.get(pid)).salePriceBox()).isEqualTo(1800);
        assertThat(asDemo(() -> payables.invoiceOfDelivery(d.id())).orElseThrow().getTotalTtc()).isEqualTo(c.delivery().totalTtc());
        assertThat(c.invoiceNote()).isNotBlank();

        // Péremption passée : refusée
        assertThatThrownBy(() -> asDemo(() -> purchases.correctLine(d.id(), lineId, new PurchasingDtos.CorrectLineRequest(null,
                null, null, null, null, "Date", null, null, null, null, LocalDate.now().minusDays(3)))))
                .isInstanceOf(ApiException.class);
    }

    /**
     * Produits oubliés ajoutés à un BL enregistré : la ligne datée entre en stock, celle sans péremption attend sa
     * complétion, la non livrée compte dans la facture sans entrer en stock ; facture alignée, titulaire prévenu.
     */
    @Test
    void forgottenProductsAreAddedToRecordedDeliveryWithStockAndInvoice() {
        var sup = laborex();
        UUID first = product("ACHAT Oubli ligne 1", null, 0, 0);
        UUID forgot = product("ACHAT Oubli produit", null, 0, 0);
        UUID noDate = product("ACHAT Oubli sans date", null, 0, 0);
        UUID billed = product("ACHAT Oubli non livré", null, 0, 0);
        LocalDate exp = LocalDate.now().plusYears(2);
        var d = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-OUBLI-1", null,
                List.of(entryLine(first, exp)), null)));
        assertThat(asDemo(() -> payables.invoiceOfDelivery(d.id())).orElseThrow().getTotalTtc()).isEqualTo(4000);
        long alertsBefore = asDemo(() -> jdbc.queryForObject(
                "select count(*) from notifications where message_type = 'DELIVERY_CORRECTED'", Long.class));

        var notDelivered = new PurchasingDtos.DeliveryLineRequest(billed, "LBX-OUBLI-3", null, 1, 0, null, exp, 500L, null, null,
                null, null, null, true, null, null);
        var r = asDemo(() -> purchases.addLines(d.id(), new PurchasingDtos.AddLinesRequest(List.of(
                new PurchasingDtos.DeliveryLineRequest(forgot, "LBX-OUBLI-1", null, 3, 1, "LOT-OUBLI", exp, 2000L, null, null, null, null),
                new PurchasingDtos.DeliveryLineRequest(noDate, null, null, 2, 0, null, null, 1000L, null, null, null, null),
                notDelivered), null, null)));

        // produit daté : 3 + 1 UG en stock ; sans date : en attente ; non livré : hors stock
        assertThat(asDemo(() -> stock.productStock(forgot)).boxes()).isEqualTo(4);
        assertThat(asDemo(() -> stock.productStock(noDate)).boxes()).isZero();
        assertThat(asDemo(() -> stock.productStock(billed)).boxes()).isZero();
        assertThat(asDemo(() -> stock.productStock(first)).boxes()).isEqualTo(4);
        assertThat(r.delivery().lines()).hasSize(4);
        assertThat(r.delivery().pendingLines()).isEqualTo(1);
        assertThat(r.delivery().lines().get(1).rawLabel()).isEqualTo("ACHAT Oubli produit");
        // totaux : 4×1000 + 3×2000 + 2×1000 + 1×500 (les UG ne sont pas facturées), facture alignée
        assertThat(r.delivery().totalHt()).isEqualTo(12_500);
        assertThat(asDemo(() -> payables.invoiceOfDelivery(d.id())).orElseThrow().getTotalTtc()).isEqualTo(r.delivery().totalTtc());
        assertThat(r.invoiceNote()).isNotBlank();
        // code du fournisseur retenu pour les prochains BL, titulaire prévenu, ajout tracé
        assertThat(asDemo(() -> jdbc.queryForObject("select count(*) from product_supplier_codes where product_id = ? and code = ?",
                Long.class, forgot, "LBX-OUBLI-1"))).isEqualTo(1);
        assertThat(asDemo(() -> jdbc.queryForObject("select count(*) from notifications where message_type = 'DELIVERY_CORRECTED'",
                Long.class))).isGreaterThan(alertsBefore);
        assertThat(asDemo(() -> jdbc.queryForObject("select count(*) from audit_log where action = 'DELIVERY_LINES_ADDED' and entity_id = ?",
                Long.class, d.id().toString()))).isEqualTo(1);

        // la ligne en attente se complète ensuite comme les autres
        UUID pendingLine = r.delivery().lines().stream().filter(PurchasingDtos.DeliveryLineResponse::awaitingCompletion)
                .findFirst().orElseThrow().id();
        asDemo(() -> deliveries.complete(d.id(), new PurchasingDtos.CompleteRequest(List.of(
                new PurchasingDtos.CompleteLineRequest(pendingLine, "L-OUBLI", exp)))));
        assertThat(asDemo(() -> stock.productStock(noDate)).boxes()).isEqualTo(2);

        // article manquant ou quantité nulle : refusé, rien n'est ajouté
        assertThatThrownBy(() -> asDemo(() -> purchases.addLines(d.id(), new PurchasingDtos.AddLinesRequest(List.of(
                new PurchasingDtos.DeliveryLineRequest(null, null, "Inconnu", 1, 0, null, exp, 100L, null, null, null, null)), null, null))))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> asDemo(() -> purchases.addLines(d.id(), new PurchasingDtos.AddLinesRequest(List.of(
                new PurchasingDtos.DeliveryLineRequest(forgot, null, null, 0, 0, null, exp, 100L, null, null, null, null)), null, null))))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(asDemo(() -> deliveries.get(d.id())).lines()).hasSize(4);

        // achat dans la corbeille : à restaurer d'abord
        withAuthority("PERM_purchase:delete", () -> asDemo(() -> purchases.delete(d.id(), "Test oubli", null)));
        assertThatThrownBy(() -> asDemo(() -> purchases.addLines(d.id(), new PurchasingDtos.AddLinesRequest(List.of(
                entryLine(forgot, exp)), null, null))))
                .extracting("code").isEqualTo(ErrorCode.PURCHASE_STATE);
    }

    /** Achat supprimé : dans la corbeille, puis restauré (stock remis, facture rouverte). */
    @Test
    void deletedDeliveryGoesToTrashAndIsRestored() {
        var sup = laborex();
        UUID pid = product("ACHAT Corbeille", null, 0, 0);
        LocalDate exp = LocalDate.now().plusYears(2);
        var d = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-TRASH-1", null,
                List.of(entryLine(pid, exp)), null)));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(4);
        withAuthority("PERM_purchase:delete", () -> asDemo(() -> purchases.delete(d.id(), "Mauvais fournisseur", null)));
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isZero();

        var trashed = asDemo(() -> purchases.trash());
        assertThat(trashed).filteredOn(t -> t.id().equals(d.id())).singleElement().satisfies(t -> {
            assertThat(t.recorded()).isTrue();
            assertThat(t.deleteReason()).isEqualTo("Mauvais fournisseur");
            assertThat(t.deletedAt()).isNotNull();
        });

        // Sans le droit ni validation : refusé
        assertThatThrownBy(() -> asDemo(() -> purchases.restore(d.id(), null))).isInstanceOf(ApiException.class);

        var r = withAuthority("PERM_purchase:delete", () -> asDemo(() -> purchases.restore(d.id(), null)));
        assertThat(r.status()).isEqualTo(DeliveryStatus.VALIDATED.name());
        assertThat(r.invoiceNumber()).isNotBlank();
        assertThat(asDemo(() -> stock.productStock(pid)).boxes()).isEqualTo(4);
        assertThat(asDemo(() -> purchases.trash())).noneMatch(t -> t.id().equals(d.id()));
        var inv = asDemo(() -> payables.invoiceOfDelivery(d.id())).orElseThrow();
        assertThat(inv.getTotalTtc()).isEqualTo(d.totalTtc());

        // Déjà restauré : refusé
        assertThatThrownBy(() -> withAuthority("PERM_purchase:delete", () -> asDemo(() -> purchases.restore(d.id(), null))))
                .isInstanceOf(ApiException.class);
    }

    /** Brouillon de BL : enregistré, repris, mis à jour (version), conflit d'un autre poste, supprimé. */
    @Test
    void purchaseDraftIsSavedResumedAndVersioned() {
        var sup = laborex();
        var payload = mapper.createObjectNode().put("SupplierID", sup.id().toString()).put("InvoiceNo", "BR-77");
        payload.putArray("items").addObject().put("ProductName", "Doliprane").put("Qty", 3);
        var s1 = asDemo(() -> drafts.save(null, new com.igspharma.purchasing.PurchaseDraftService.DraftRequest(sup.id(),
                sup.name(), "BR-77", 1, 4500L, payload, null)));
        assertThat(s1.version()).isZero();
        assertThat(asDemo(() -> drafts.list())).anyMatch(x -> x.id().equals(s1.id()));
        var got = asDemo(() -> drafts.get(s1.id()));
        assertThat(got.payload().get("items").get(0).get("Qty").asInt()).isEqualTo(3);

        var s2 = asDemo(() -> drafts.save(s1.id(), new com.igspharma.purchasing.PurchaseDraftService.DraftRequest(sup.id(),
                sup.name(), "BR-77", 2, 9000L, payload, 0)));
        assertThat(s2.version()).isEqualTo(1);
        assertThat(s2.linesCount()).isEqualTo(2);
        // Version périmée (autre poste) : conflit
        assertThatThrownBy(() -> asDemo(() -> drafts.save(s1.id(), new com.igspharma.purchasing.PurchaseDraftService.DraftRequest(
                sup.id(), sup.name(), "BR-77", 1, 0L, payload, 0)))).extracting("code").isEqualTo(ErrorCode.CONFLICT);
        // Sans version : la dernière écriture l'emporte
        assertThat(asDemo(() -> drafts.save(s1.id(), new com.igspharma.purchasing.PurchaseDraftService.DraftRequest(
                sup.id(), sup.name(), "BR-77", 1, 0L, payload, null))).version()).isEqualTo(2);
        asDemo(() -> { drafts.delete(s1.id()); return null; });
        assertThat(asDemo(() -> drafts.list())).noneMatch(x -> x.id().equals(s1.id()));
    }

    private static PurchasingDtos.DeliveryLineRequest entryLine(UUID pid, LocalDate expiry) {
        return new PurchasingDtos.DeliveryLineRequest(pid, null, null, 4, 0, null, expiry, 1000L, null, null, null, null);
    }

    @Test
    void purchaseEntryKeepsIncompleteLinesPendingAndInvoiceNumberIsEditable() {
        var sup = laborex();
        UUID complete = product("ACHAT Ligne complète", null, 0, 0);
        UUID missing = product("ACHAT Ligne sans péremption", null, 0, 0);
        LocalDate exp = LocalDate.now().plusYears(2);

        // Achat enregistré : la ligne complète entre en stock, l'autre attend sa péremption
        var d = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-900", null,
                List.of(entryLine(complete, exp), entryLine(missing, null)), null)));
        assertThat(d.status()).isEqualTo(DeliveryStatus.VALIDATED);
        assertThat(d.pendingLines()).isEqualTo(1);
        assertThat(asDemo(() -> stock.productStock(complete)).boxes()).isEqualTo(4);
        assertThat(asDemo(() -> stock.productStock(missing)).boxes()).isZero();
        assertThat(asDemo(() -> payables.invoiceOfDelivery(d.id()))).hasValueSatisfying(i ->
                assertThat(i.getSupplierInvoiceNumber()).isEqualTo("FAC-900"));

        // Même n° de facture : refusé, et rien n'est enregistré (ni stock, ni brouillon)
        assertThatThrownBy(() -> asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null,
                "fac-900", null, List.of(entryLine(complete, exp)), null))))
                .extracting("code").isEqualTo(ErrorCode.CONFLICT);
        assertThat(asDemo(() -> stock.productStock(complete)).boxes()).isEqualTo(4);

        // Complétion : péremption passée refusée, puis ligne complétée -> entrée en stock
        UUID pendingLine = d.lines().stream().filter(PurchasingDtos.DeliveryLineResponse::awaitingCompletion)
                .findFirst().orElseThrow().id();
        assertThatThrownBy(() -> asDemo(() -> deliveries.complete(d.id(), new PurchasingDtos.CompleteRequest(List.of(
                new PurchasingDtos.CompleteLineRequest(pendingLine, "L1", LocalDate.now().minusDays(1)))))))
                .extracting("code").isEqualTo(ErrorCode.BATCH_EXPIRED);
        var done = asDemo(() -> deliveries.complete(d.id(), new PurchasingDtos.CompleteRequest(List.of(
                new PurchasingDtos.CompleteLineRequest(pendingLine, "L1", exp)))));
        assertThat(done.pendingLines()).isZero();
        assertThat(asDemo(() -> stock.productStock(missing)).boxes()).isEqualTo(4);

        // Achat sans n° de facture, numéro renseigné ensuite ; un n° déjà pris est refusé
        var noRef = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, null, null,
                List.of(entryLine(complete, exp)), null)));
        assertThatThrownBy(() -> asDemo(() -> purchases.update(noRef.id(), new PurchasingDtos.PurchaseUpdateRequest("FAC-900", null))))
                .extracting("code").isEqualTo(ErrorCode.CONFLICT);
        assertThat(asDemo(() -> purchases.update(noRef.id(), new PurchasingDtos.PurchaseUpdateRequest("FAC-901", "corrigé")))
                .supplierReference()).isEqualTo("FAC-901");
        // la facture rattachée suit le nouveau numéro
        asDemo(() -> purchases.update(d.id(), new PurchasingDtos.PurchaseUpdateRequest("FAC-902", null)));
        assertThat(asDemo(() -> payables.invoiceOfDelivery(d.id()))).hasValueSatisfying(i ->
                assertThat(i.getSupplierInvoiceNumber()).isEqualTo("FAC-902"));
    }

    @Test
    void manualDeliveryRequiresExpiryAndConsoleCanPublishNewFormat() {
        var sup = laborex();
        UUID pid = product("ACHAT Manuel", "3400999000028", 0, 0);
        var order = asDemo(() -> orders.create(new PurchasingDtos.OrderRequest(sup.id(), null, null,
                List.of(new PurchasingDtos.OrderLineRequest(pid, 5, null)))));
        // BL saisi depuis la commande : prérempli avec les quantités attendues
        var d = asDemo(() -> deliveries.create(new PurchasingDtos.DeliveryRequest(sup.id(), order.id(), "BL-M1", null,
                null, null)));
        assertThat(d.lines()).singleElement().satisfies(l -> assertThat(l.quantity()).isEqualTo(5));
        assertThatThrownBy(() -> asDemo(() -> deliveries.validate(d.id(), null)))
                .extracting("code").isEqualTo(ErrorCode.EXPIRY_REQUIRED);
        var line = d.lines().getFirst();
        asDemo(() -> deliveries.updateLine(d.id(), line.id(), new PurchasingDtos.DeliveryLineRequest(pid, null, null, 5, 0,
                "M1", LocalDate.now().plusYears(1), 1000L, null, true, null, false)));
        var v = asDemo(() -> deliveries.validate(d.id(), null));
        assertThat(v.status()).isEqualTo(DeliveryStatus.VALIDATED);
        assertThat(asDemo(() -> orders.get(order.id())).status()).isEqualTo(OrderStatus.RECEIVED);
        // Destiné au détail : vente au détail activée avec le prix proposé (1500 / 10 -> 150)
        var p = asDemo(() -> catalog.get(pid));
        assertThat(p.retailEnabled()).isTrue();
        assertThat(p.retailPrice()).isEqualTo(150);

        // Console : nouvelle version du format (code fournisseur), utilisée immédiatement
        var config = new ExchangeConfig(new ExchangeConfig.OrderFormat(",", "UTF-8", false, "INTERNAL", false,
                List.of(new ExchangeConfig.Column("ref", "CODE"), new ExchangeConfig.Column("qte", "QUANTITY"))), null, null);
        var published = TenantContext.call(TenantContext.system(null, "console").withBypass(),
                () -> suppliers.publishProfile(sup.globalSupplierId(), config, "Nouveau format extranet"));
        assertThat(published.version()).isEqualTo(2);
        assertThat(laborex().exchangeProfileVersion()).isEqualTo(2);
        assertThatThrownBy(() -> TenantContext.call(TenantContext.system(null, "console").withBypass(),
                () -> suppliers.publishProfile(sup.globalSupplierId(), new ExchangeConfig(
                        new ExchangeConfig.OrderFormat(",", "UTF-8", false, "GTIN", false, List.of()), null, null), null)))
                .isInstanceOf(ApiException.class);
        // Retour à la version 1 pour ne pas influencer les autres tests
        TenantContext.call(TenantContext.system(null, "console").withBypass(),
                () -> suppliers.setProfileActive(published.id(), false));
        assertThat(laborex().exchangeProfileVersion()).isEqualTo(1);
        assertThat(Map.of()).isEmpty();
    }

    @Test
    void importedDeliveryKeepsKnownProductsAndCreatesUnknownOnesInOneClick() {
        var sup = laborex();
        String num = String.valueOf(System.nanoTime() % 1_000_000_000L);
        // marque en lettres (un nombre dans la désignation compterait comme un dosage)
        String tag = num.chars().mapToObj(ch -> String.valueOf((char) ('k' + ch - '0'))).collect(java.util.stream.Collectors.joining());
        String knownCode = "61" + String.format("%011d", Long.parseLong(num));
        String refEan = "62" + String.format("%011d", Long.parseLong(num));
        String supCode = "LBX-" + num;
        String supCode2 = "LBY-" + num;
        UUID known = product("ZQX Fictivol " + tag + " 1000 mg cp B/8", knownCode, 0, 0);
        UUID named = product("ZQX Nomina " + tag + " 250 mg cp B/20", null, 0, 0);
        String supCode3 = "LBZ-" + num;
        // fiche du catalogue de référence reconnue par son code-barres
        UUID global = UUID.randomUUID();
        TenantContext.call(TenantContext.system(null, null), () -> {
            jdbc.update("insert into global_products (id, designation, dosage, public_price_box) values (?, ?, '500 mg', 2500)",
                    global, "ZQX KOLIVAX " + tag);
            jdbc.update("insert into global_product_codes (id, global_product_id, code_type, code) values (?, ?, 'EAN', ?)",
                    UUID.randomUUID(), global, refEan);
            return null;
        });
        List<Map<String, String>> rows = List.of(
                Map.of("Code", knownCode, "Désignation", "FICTIVOL 1000MG CPR B/8", "Qté", "2", "PU", "900"),
                Map.of("Code", refEan, "Désignation", "ZQX KOLIVAX " + tag + " 500 GELULES", "Qté", "3", "PU", "1800"),
                Map.of("Code", supCode, "Désignation", "ZQX CREME NOUVELLE " + tag + " 50G", "Qté", "4", "PU", "1200"),
                // code inconnu, nom proche d'un produit connu mais autre dosage : non reconnu (et jamais « code reconnu »)
                Map.of("Code", supCode2, "Désignation", "ZQX FICTIVOL " + tag + " 500MG CP", "Qté", "1", "PU", "700"),
                // code pas encore connu, nom complet de la fiche : reconnu par le nom (pas « code reconnu »)
                Map.of("Code", supCode3, "Désignation", "ZQX NOMINA " + tag + " 250MG CPR B/20", "Qté", "2", "PU", "900"));
        var pv = asDemo(() -> deliveryImport.preview(new DeliveryImportService.PreviewRequest("csv", rows, Map.of(), null, sup.id())));
        assertThat(pv.lines().get(0).productId()).isEqualTo(known);
        assertThat(pv.lines().get(0).score()).isEqualTo(1);
        assertThat(pv.lines().get(4).productId()).isEqualTo(named);
        assertThat(pv.lines().get(4).score()).isLessThan(1);
        assertThat(pv.lines().subList(1, 4)).allSatisfy(l -> assertThat(l.productId()).isNull());
        var amoxi = pv.lines().get(1);
        assertThat(amoxi.refId()).isEqualTo(global);
        assertThat(amoxi.refName()).isEqualTo("ZQX KOLIVAX " + tag + " 500 mg");
        assertThat(amoxi.refPrice()).isEqualTo(2500);
        assertThat(pv.lines().get(2).refId()).isNull();

        // un clic : les fiches manquantes (la même ligne deux fois = une seule fiche)
        var created = asDemo(() -> deliveryImport.createProducts(new DeliveryImportService.CreateProductsRequest(sup.id(), List.of(
                new DeliveryImportService.NewProduct(refEan, amoxi.refName(), 1800L, null, amoxi.refId()),
                new DeliveryImportService.NewProduct(supCode, "ZQX CREME NOUVELLE " + tag + " 50G", 1200L, 1680L, null),
                new DeliveryImportService.NewProduct(supCode, "ZQX CREME NOUVELLE " + tag + " 50G", 1200L, 1680L, null),
                new DeliveryImportService.NewProduct(supCode2, "ZQX FICTIVOL " + tag + " 500MG CP", 700L, 980L, null)))));
        assertThat(created).hasSize(4).allSatisfy(c -> assertThat(c.created()).isTrue());
        assertThat(created.get(1).productId()).isEqualTo(created.get(2).productId());
        assertThat(created.get(3).productId()).isNotEqualTo(known);
        var a = asDemo(() -> catalog.get(created.get(0).productId()));
        assertThat(a.globalProductId()).isEqualTo(global);
        assertThat(a.salePriceBox()).isEqualTo(2500);
        assertThat(a.purchasePriceBox()).isEqualTo(1800);
        assertThat(a.dosage()).isEqualTo("500 mg");
        assertThat(a.barcodes()).anySatisfy(b -> assertThat(b.code()).isEqualTo(refEan));
        var c = asDemo(() -> catalog.get(created.get(1).productId()));
        assertThat(c.salePriceBox()).isEqualTo(1680);
        assertThat(c.globalProductId()).isNull();

        // BL validé : le code du grossiste lu sur la ligne reconnue par le nom est retenu
        var d = asDemo(() -> deliveries.create(new PurchasingDtos.DeliveryRequest(sup.id(), null, "BL-IMP-" + num, null, null,
                List.of(new PurchasingDtos.DeliveryLineRequest(named, supCode3, "ZQX NOMINA " + tag + " 250MG CPR B/20", 2, 0,
                        "N1", LocalDate.now().plusYears(1), 900L, null, false, null, false)))));
        asDemo(() -> deliveries.validate(d.id(), null));
        assertThat(asDemo(() -> jdbc.queryForList("select code from product_supplier_codes where product_id = ? and supplier_id = ?",
                String.class, named, sup.id()))).containsExactly(supCode3);

        // prochain BL du même fournisseur : tout est reconnu par le code (code-barres ou code du grossiste)
        var again = asDemo(() -> deliveryImport.preview(new DeliveryImportService.PreviewRequest("csv", rows, Map.of(), null, sup.id())));
        assertThat(again.lines()).extracting(DeliveryImportService.Line::productId)
                .containsExactly(known, created.get(0).productId(), created.get(1).productId(), created.get(3).productId(), named);
        assertThat(again.lines()).allSatisfy(l -> assertThat(l.score()).isEqualTo(1));
        assertThat(asDemo(() -> deliveryImport.match(List.of(new DeliveryImportService.MatchLine(supCode, "x", 1.0)), sup.id())))
                .singleElement().satisfies(l -> assertThat(l.productId()).isEqualTo(created.get(1).productId()));
        // deuxième clic : pas de doublon
        var twice = asDemo(() -> deliveryImport.createProducts(new DeliveryImportService.CreateProductsRequest(sup.id(), List.of(
                new DeliveryImportService.NewProduct(supCode, "autre nom", 1200L, 1680L, null)))));
        assertThat(twice).singleElement().satisfies(t -> {
            assertThat(t.created()).isFalse();
            assertThat(t.productId()).isEqualTo(created.get(1).productId());
        });
    }

    @Test
    void manualEntryUpdatesSalePriceAndKeepsUndeliveredLinesOutOfStock() {
        var sup = laborex();
        String tag = Long.toString(System.nanoTime() % 1_000_000);
        UUID a = product("ZQX PRIX PUBLIC " + tag, null, 0, 0);
        UUID b = product("ZQX NON LIVRE " + tag, null, 0, 0);
        LocalDate expiry = LocalDate.now().plusYears(2).withDayOfMonth(1);
        var d = asDemo(() -> deliveries.create(new PurchasingDtos.DeliveryRequest(sup.id(), null, "BL-MAN-" + tag, null, null, List.of(
                new PurchasingDtos.DeliveryLineRequest(a, null, null, 10, 2, "L" + tag, expiry, 1100L, new java.math.BigDecimal("18"),
                        false, null, false, 1700L, false),
                new PurchasingDtos.DeliveryLineRequest(b, null, null, 3, 0, null, null, 500L, null, false, null, false, null, true)))));
        assertThat(d.lines().get(1).notDelivered()).isTrue();
        assertThat(d.lines().get(1).warnings()).anySatisfy(w -> assertThat(w).contains("Non livrée"));
        var v = asDemo(() -> deliveries.validate(d.id(), null));
        // facture : les deux lignes (la non livrée est à réclamer en avoir) ; TVA 18 % sur la première
        assertThat(v.totalHt()).isEqualTo(10 * 1100L + 3 * 500L);
        assertThat(v.totalVat()).isEqualTo(Math.round(10 * 1100L * 0.18));
        assertThat(asDemo(() -> catalog.get(a)).salePriceBox()).isEqualTo(1700);
        assertThat(asDemo(() -> catalog.get(a)).purchasePriceBox()).isEqualTo(1100);
        assertThat(asDemo(() -> jdbc.queryForObject("select coalesce(sum(sealed_boxes), 0) from batches where product_id = ?",
                Integer.class, a))).isEqualTo(12);
        assertThat(asDemo(() -> jdbc.queryForObject("select count(*) from batches where product_id = ?", Integer.class, b))).isZero();

        // préremplissage de la ligne suivante : prix public, péremption et lot du dernier arrivage
        var last = asDemo(() -> deliveries.lastEntry(a, sup.id()));
        assertThat(last.salePrice()).isEqualTo(1700);
        assertThat(last.purchasePrice()).isEqualTo(1100);
        assertThat(last.lastExpiry()).isEqualTo(expiry);
        assertThat(last.lastLot()).isEqualTo("L" + tag);
        assertThat(last.lastUnitPrice()).isEqualTo(1100);
    }

    /** Détail (CH) réglé depuis la ligne d'un BL, tout de suite ou à la complétion, avec quantités et prix corrigés. */
    @Test
    void retailAndPricesAreSetFromDeliveryLines() {
        var sup = laborex();
        String tag = Long.toString(System.nanoTime() % 1_000_000);
        UUID now = product("ZQX CH IMMEDIAT " + tag, null, 0, 0);
        UUID later = product("ZQX CH ATTENTE " + tag, null, 0, 0);
        LocalDate exp = LocalDate.now().plusYears(2);
        var d = asDemo(() -> purchases.record(new PurchasingDtos.PurchaseEntryRequest(sup.id(), null, "FAC-CH-" + tag, null, List.of(
                new PurchasingDtos.DeliveryLineRequest(now, null, null, 5, 0, "C1", exp, 1000L, null, true, 450L, false, 1200L, false,
                        3, "plaquette"),
                entryLine(later, null)), null)));
        var p = asDemo(() -> catalog.get(now));
        assertThat(p.retailEnabled()).isTrue();
        assertThat(p.unitsPerBox()).isEqualTo(3);
        assertThat(p.retailUnitLabel()).isEqualTo("plaquette");
        assertThat(p.retailPrice()).isEqualTo(450);
        assertThat(asDemo(() -> catalog.get(later)).retailEnabled()).isFalse();
        var last = asDemo(() -> deliveries.lastEntry(now, sup.id()));
        assertThat(last.retailEnabled()).isTrue();
        assertThat(last.retailPrice()).isEqualTo(450);

        UUID line = d.lines().stream().filter(PurchasingDtos.DeliveryLineResponse::awaitingCompletion).findFirst().orElseThrow().id();
        // péremption refusée : rien n'est changé, ni la facture
        assertThatThrownBy(() -> asDemo(() -> purchases.complete(d.id(), new PurchasingDtos.CompleteRequest(List.of(
                new PurchasingDtos.CompleteLineRequest(line, "C2", LocalDate.now().minusDays(1), 6, 1, 1100L,
                        new java.math.BigDecimal("18"), 1500L, true, null, 2, "sachet"))))))
                .extracting("code").isEqualTo(ErrorCode.BATCH_EXPIRED);
        assertThat(asDemo(() -> deliveries.get(d.id())).totalTtc()).isEqualTo(d.totalTtc());
        var done = asDemo(() -> purchases.complete(d.id(), new PurchasingDtos.CompleteRequest(List.of(
                new PurchasingDtos.CompleteLineRequest(line, "C2", exp, 6, 1, 1100L, new java.math.BigDecimal("18"), 1500L,
                        true, null, 2, "sachet")))));
        assertThat(done.pendingLines()).isZero();
        assertThat(done.totalHt()).isEqualTo(5 * 1000L + 6 * 1100L);
        assertThat(asDemo(() -> payables.invoiceOfDelivery(d.id()))).hasValueSatisfying(i ->
                assertThat(i.getTotalTtc()).isEqualTo(done.totalTtc()));
        assertThat(asDemo(() -> stock.productStock(later)).boxes()).isEqualTo(7);
        var q = asDemo(() -> catalog.get(later));
        assertThat(q.salePriceBox()).isEqualTo(1500);
        assertThat(q.retailEnabled()).isTrue();
        assertThat(q.unitsPerBox()).isEqualTo(2);
        // prix du détail non saisi : proposé d'après le nouveau prix public
        assertThat(q.retailPrice()).isEqualTo(750);
    }

    /** Colonnes « Prix public », « UG » et « TVA » d'un tableur : lues à part, sans être prises pour le prix de cession. */
    @Test
    void importReadsPublicPriceFreeUnitsAndVat() {
        var row = new java.util.LinkedHashMap<String, String>();
        row.put("Désignation", "ZQX COLONNES 10ML");
        row.put("Unités gratuites", "2");
        row.put("Qté", "10");
        row.put("Prix public", "1 700");
        row.put("Prix de cession", "1 100");
        row.put("Taux TVA", "18 %");
        var r = asDemo(() -> deliveryImport.preview(new DeliveryImportService.PreviewRequest("csv", List.of(row), Map.of(), null, null)));
        assertThat(r.lines()).singleElement().satisfies(l -> {
            assertThat(l.qty()).isEqualTo(10);
            assertThat(l.free()).isEqualTo(2);
            assertThat(l.price()).isEqualTo(1100);
            assertThat(l.publicPrice()).isEqualTo(1700);
            assertThat(l.vat()).isEqualTo(18);
        });
    }

    private PurchasingDtos.SupplierResponse supplier(String code) {
        return asDemo(() -> suppliers.list()).stream().filter(s -> s.code().equals(code)).findFirst().orElseThrow();
    }

    private static byte[] sample(String name) {
        try (var in = PurchasingFlowIT.class.getResourceAsStream("/exchange-samples/" + name)) {
            return in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void wholesalerFormatsVersion2() {
        var sodipharm = supplier("SODIPHARM");
        var duopharm = supplier("DUOPHARM");
        assertThat(sodipharm.exchangeProfileVersion()).isEqualTo(2);
        assertThat(supplier("UBIPHARM").exchangeProfileVersion()).isEqualTo(2);
        assertThat(duopharm.exchangeProfileVersion()).isEqualTo(2);

        // produit connu par son seul CIP 13 ; Sodipharm parle en CIP 7
        String tag = String.valueOf(System.nanoTime() % 100000);
        String cip7 = "39" + String.format("%05d", Integer.parseInt(tag));
        String cip13 = com.igspharma.purchasing.ExchangeFormats.codeVariants(List.of(cip7)).get(1);
        UUID pid = product("GROSSISTE Produit " + tag, cip13, 3, 10);

        // BC : fichier « code;quantité; » sans en-tête, code de repli CIP faute de code Sodipharm
        var order = asDemo(() -> orders.fromSuggestions(new PurchasingDtos.FromSuggestionsRequest(sodipharm.id(),
                List.of(pid), 15, 30, false)));
        var file = asDemo(() -> orders.exportCsv(order.id(), false));
        assertThat(new String(file.content(), StandardCharsets.UTF_8)).isEqualTo(cip13 + ";10;\n");

        // facture CSV Sodipharm sans en-tête : CIP 7 reconnu par son CIP 13, référence de la facture reprise
        String csv = "1;GROSSISTE PRODUIT " + tag + ";" + cip7 + ";1000.0;1500.0;0.0;4;0;R99" + tag + ";\n"
                + "2;XQWZ KLOMBRA SIROP;98" + String.format("%05d", Integer.parseInt(tag)) + ";500.0;700.0;18.0;1;0;R99" + tag + ";\n";
        var d = asDemo(() -> deliveries.importFile(sodipharm.id(), null,
                new MockMultipartFile("file", "export_facture.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8))));
        assertThat(d.supplierReference()).isEqualTo("R99" + tag);
        assertThat(d.profileVersion()).isEqualTo(2);
        assertThat(d.lines()).hasSize(2);
        assertThat(d.lines().get(0).productId()).isEqualTo(pid);
        assertThat(d.lines().get(0).quantity()).isEqualTo(4);
        assertThat(d.lines().get(0).unitPrice()).isEqualTo(1000);
        assertThat(d.lines().get(1).productId()).isNull();
        assertThat(d.lines().get(1).vatRate()).isEqualByComparingTo("18");

        // écran d'import : BL CSV Duopharm déposé sans choisir le fournisseur, reconnu à sa forme
        byte[] duo = sample("duopharm-bl.csv");
        var pv = asDemo(() -> deliveryImport.preview(new DeliveryImportService.PreviewRequest("csv", List.of(Map.of("x", "y")),
                Map.of(), java.util.Base64.getEncoder().encodeToString(duo), null, "Export_BL.csv")));
        assertThat(pv.head().supplierId()).isEqualTo(duopharm.id());
        assertThat(pv.head().invoiceNo()).isEqualTo("733073");
        assertThat(pv.head().date()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(pv.lines()).hasSize(3);
        assertThat(pv.columns()).isEmpty();
        assertThat((String) pv.stats().get("format")).contains("BL CSV");

        // avoir Ubipharm (quantités négatives) : refusé en réception
        String avoir = "Etablissement;N° Facture;N° ligne;CIP/EAN13;Libellé du produit;Qté commandée;Qté UG;Qté livrée;"
                + "Prix de cession;Prix public;N° commande;Tva;CIP/EAN13\r\nBEL;914266;1;8003848;CETAMYL 500MG CPR B/20;-10;0;-10;"
                + "328.0;0.0;59417;0.0;8080518\r\n";
        byte[] avoirBytes = avoir.getBytes(Charset.forName("windows-1252"));
        assertThatThrownBy(() -> asDemo(() -> deliveryImport.preview(new DeliveryImportService.PreviewRequest("csv",
                List.of(Map.of("x", "y")), Map.of(), java.util.Base64.getEncoder().encodeToString(avoirBytes), null,
                "BLV_914266.csv")))).hasMessageContaining("avoir");
    }
}
