package com.igspharma.purchasing.web;

import com.igspharma.common.api.PageResponse;
import com.igspharma.documents.PurchasingDocumentService;
import com.igspharma.purchasing.DeliveryService;
import com.igspharma.purchasing.PurchaseOrderService;
import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SupplierReturnService;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.purchasing.domain.PurchasingEnums.DeliveryStatus;
import com.igspharma.purchasing.domain.PurchasingEnums.OrderStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Tag(name = "Approvisionnement", description = "Fournisseurs, commandes (BC), bons de livraison (BL), retours fournisseurs")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/purchasing")
@PreAuthorize("hasAuthority('PERM_purchase:manage')")
@RequiredArgsConstructor
public class PurchasingController {

    private final SupplierService suppliers;
    private final PurchaseOrderService orders;
    private final DeliveryService deliveries;
    private final com.igspharma.purchasing.DeliveryImportService deliveryImport;
    private final com.igspharma.purchasing.PurchaseEntryService purchases;
    private final SupplierReturnService returns;
    private final PurchasingDocumentService documents;
    private final com.igspharma.purchasing.PurchaseDraftService drafts;
    private final com.igspharma.platform.ThresholdService thresholds;

    // ---------------------------------------------------------- fournisseurs

    @GetMapping("/suppliers")
    public List<PurchasingDtos.SupplierResponse> suppliers() {
        return suppliers.list();
    }

    @GetMapping("/suppliers/{id}")
    public PurchasingDtos.SupplierResponse supplier(@PathVariable UUID id) {
        return suppliers.get(id);
    }

    @PostMapping("/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.SupplierResponse createSupplier(@Valid @RequestBody PurchasingDtos.SupplierRequest req) {
        return suppliers.save(null, req);
    }

    @Operation(summary = "Modifier une fiche fournisseur (compte client, délais, conditions, minimum de commande)")
    @PutMapping("/suppliers/{id}")
    public PurchasingDtos.SupplierResponse updateSupplier(@PathVariable UUID id, @Valid @RequestBody PurchasingDtos.SupplierRequest req) {
        return suppliers.save(id, req);
    }

    @Operation(summary = "Comparer les prix d'achat d'un article chez les fournisseurs (BL validés)")
    @GetMapping("/products/{productId}/prices")
    public List<PurchasingDtos.SupplierPrice> prices(@PathVariable UUID productId) {
        return suppliers.prices(productId);
    }

    @Operation(summary = "Préremplissage d'une ligne de BL : prix cession, prix public, TVA, dernière péremption, lot, code fournisseur")
    @GetMapping("/products/{productId}/last-entry")
    public PurchasingDtos.LastEntry lastEntry(@PathVariable UUID productId, @RequestParam(required = false) UUID supplierId) {
        return deliveries.lastEntry(productId, supplierId);
    }

    @Operation(summary = "Dernière péremption enregistrée de plusieurs articles (proposée au chargement d'un BL, à vérifier)")
    @PostMapping("/products/last-expiries")
    public List<PurchasingDtos.LastExpiry> lastExpiries(@Valid @RequestBody PurchasingDtos.LastExpiriesRequest req) {
        return deliveries.lastExpiries(req.productIds());
    }

    // -------------------------------------------------------------- commandes

    @Operation(summary = "Articles à commander (seuils, ventes récentes, stock, quantités déjà en commande)")
    @GetMapping("/suggestions")
    public List<PurchasingDtos.Suggestion> suggestions(@RequestParam(required = false) Integer coverDays,
                                                       @RequestParam(required = false) Integer historyDays,
                                                       @RequestParam(required = false) UUID supplierId) {
        com.igspharma.platform.ThresholdService.Thresholds t = thresholds.get();
        return orders.suggestions(Math.max(1, coverDays != null ? coverDays : t.orderCoverDays()),
                Math.max(7, historyDays != null ? historyDays : t.orderHistoryDays()), supplierId);
    }

    @Operation(summary = "Créer un BC à partir des suggestions")
    @PostMapping("/orders/from-suggestions")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.OrderResponse fromSuggestions(@Valid @RequestBody PurchasingDtos.FromSuggestionsRequest req) {
        return orders.fromSuggestions(req);
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.OrderResponse createOrder(@Valid @RequestBody PurchasingDtos.OrderRequest req) {
        return orders.create(req);
    }

    @GetMapping("/orders")
    public PageResponse<PurchasingDtos.OrderResponse> orders(@RequestParam(required = false) OrderStatus status,
                                                             @RequestParam(required = false) UUID supplierId,
                                                             @RequestParam(defaultValue = "0") int page,
                                                             @RequestParam(defaultValue = "30") int size) {
        return orders.search(status, supplierId, PageRequest.of(page, Math.min(size, 100)));
    }

    @GetMapping("/orders/{id}")
    public PurchasingDtos.OrderResponse order(@PathVariable UUID id) {
        return orders.get(id);
    }

    @PutMapping("/orders/{id}")
    public PurchasingDtos.OrderResponse updateOrder(@PathVariable UUID id, @Valid @RequestBody PurchasingDtos.OrderRequest req) {
        return orders.update(id, req);
    }

    @PostMapping("/orders/{id}/send")
    public PurchasingDtos.OrderResponse send(@PathVariable UUID id) {
        return orders.send(id);
    }

    @PostMapping("/orders/{id}/cancel")
    public PurchasingDtos.OrderResponse cancelOrder(@PathVariable UUID id) {
        return orders.cancel(id);
    }

    @Operation(summary = "Contrôle avant export : articles sans code pour le fournisseur")
    @GetMapping("/orders/{id}/export/check")
    public PurchasingDtos.ExportCheck exportCheck(@PathVariable UUID id) {
        return orders.exportCheck(id);
    }

    @Operation(summary = "BC au format CSV de l'extranet du fournisseur (profil d'échange) ; le BC passe à « envoyé »")
    @GetMapping("/orders/{id}/export.csv")
    public ResponseEntity<byte[]> exportCsv(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean allowPartial) {
        PurchaseOrderService.ExportFile f = orders.exportCsv(id, allowPartial);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.filename()).build().toString())
                .body(f.content());
    }

    @Operation(summary = "BC PDF (archivage, envoi par email)")
    @GetMapping("/orders/{id}/pdf")
    public ResponseEntity<byte[]> orderPdf(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("bc-" + id + ".pdf").build().toString())
                .body(documents.purchaseOrder(id));
    }

    // -------------------------------------------------------------------- BL

    @Operation(summary = "Saisir un BL (sans lignes + commande : prérempli avec les quantités attendues)")
    @PostMapping("/deliveries")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.DeliveryResponse createDelivery(@Valid @RequestBody PurchasingDtos.DeliveryRequest req) {
        return deliveries.create(req);
    }

    @Operation(summary = "Importer le BL du fournisseur (CSV, Excel ou PDF texte) selon son profil d'échange")
    @PostMapping(value = "/deliveries/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.DeliveryResponse importDelivery(@RequestParam UUID supplierId,
                                                          @RequestParam(required = false) UUID orderId,
                                                          @RequestPart("file") MultipartFile file) {
        return deliveries.importFile(supplierId, orderId, file);
    }

    @Operation(summary = "Lire un BL ou une facture quelconque (tableur déjà lu ou PDF texte) et rapprocher les lignes du catalogue, sans rien enregistrer")
    @PostMapping("/deliveries/import/preview")
    public com.igspharma.purchasing.DeliveryImportService.Preview importPreview(@RequestBody com.igspharma.purchasing.DeliveryImportService.PreviewRequest req) {
        return deliveryImport.preview(req);
    }

    @Operation(summary = "Lire par l'assistant IA la photo ou le PDF (même scanné) d'un BL ou d'une facture, et rapprocher les lignes du catalogue, sans rien enregistrer")
    @PostMapping("/deliveries/import/ai")
    public com.igspharma.purchasing.DeliveryImportService.Preview importAi(@RequestBody com.igspharma.purchasing.DeliveryImportService.AiPreviewRequest req) {
        return deliveryImport.previewAi(req);
    }

    @Operation(summary = "Rapprocher des libellés ou des codes du catalogue (suggestions) ; fournisseur indiqué : ses codes article sont reconnus")
    @PostMapping("/deliveries/import/match")
    public List<com.igspharma.purchasing.DeliveryImportService.Line> importMatch(@RequestParam(required = false) UUID supplierId,
                                                                                 @RequestBody List<com.igspharma.purchasing.DeliveryImportService.MatchLine> lines) {
        return deliveryImport.match(lines, supplierId);
    }

    @Operation(summary = "Créer en une fois les fiches des produits d'un BL absents du catalogue (référentiel repris par le code, pas de doublon)")
    // création de fiches : même droit que dans le catalogue (« Créer et modifier les articles »), suffisant seul
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    @PostMapping("/deliveries/import/products")
    public List<com.igspharma.purchasing.DeliveryImportService.CreatedProduct> importProducts(
            @Valid @RequestBody com.igspharma.purchasing.DeliveryImportService.CreateProductsRequest req) {
        return deliveryImport.createProducts(req);
    }

    @GetMapping("/deliveries")
    public PageResponse<PurchasingDtos.DeliveryResponse> deliveries(
            @RequestParam(required = false) DeliveryStatus status, @RequestParam(required = false) UUID supplierId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "30") int size) {
        return deliveries.search(status, supplierId, from, to, PageRequest.of(page, Math.min(size, 100)));
    }

    @GetMapping("/deliveries/{id}")
    public PurchasingDtos.DeliveryResponse delivery(@PathVariable UUID id) {
        return deliveries.get(id);
    }

    @PostMapping("/deliveries/{id}/lines")
    public PurchasingDtos.DeliveryResponse addLine(@PathVariable UUID id, @Valid @RequestBody PurchasingDtos.DeliveryLineRequest req) {
        return deliveries.addLine(id, req);
    }

    @Operation(summary = "Corriger une ligne (article, quantités reçues, lot, péremption, prix, détail CH, ignorer)")
    @PutMapping("/deliveries/{id}/lines/{lineId}")
    public PurchasingDtos.DeliveryResponse updateLine(@PathVariable UUID id, @PathVariable UUID lineId,
                                                      @Valid @RequestBody PurchasingDtos.DeliveryLineRequest req) {
        return deliveries.updateLine(id, lineId, req);
    }

    @Operation(summary = "Corriger une ligne d'un BL déjà enregistré (article, code, quantités, prix cession, TVA, prix public, "
            + "lot, péremption) : stock ajusté, facture non réglée alignée, titulaire prévenu")
    @PostMapping("/deliveries/{id}/lines/{lineId}/correct")
    public PurchasingDtos.CorrectedLine correctLine(@PathVariable UUID id, @PathVariable UUID lineId,
                                                    @Valid @RequestBody PurchasingDtos.CorrectLineRequest req) {
        return purchases.correctLine(id, lineId, req);
    }

    @DeleteMapping("/deliveries/{id}/lines/{lineId}")
    public PurchasingDtos.DeliveryResponse deleteLine(@PathVariable UUID id, @PathVariable UUID lineId) {
        return deliveries.deleteLine(id, lineId);
    }

    @Operation(summary = "Créer l'article manquant (préremplissage depuis le catalogue de référence)")
    @PostMapping("/deliveries/{id}/lines/{lineId}/create-product")
    public PurchasingDtos.DeliveryResponse createProduct(@PathVariable UUID id, @PathVariable UUID lineId) {
        return deliveries.createProduct(id, lineId);
    }

    @Operation(summary = "Valider le BL : entrée en stock par lot, prix d'achat, détail CH, suivi de la commande")
    @PostMapping("/deliveries/{id}/validate")
    public PurchasingDtos.DeliveryResponse validate(@PathVariable UUID id,
                                                    @jakarta.validation.Valid @RequestBody(required = false) PurchasingDtos.ValidateRequest req) {
        return deliveries.validate(id, req);
    }

    @PostMapping("/deliveries/{id}/cancel")
    public PurchasingDtos.DeliveryResponse cancelDelivery(@PathVariable UUID id) {
        return deliveries.cancel(id);
    }

    @Operation(summary = "Compléter les lignes en attente d'un BL enregistré (lot, péremption, quantités, prix, détail) : elles entrent en stock")
    @PostMapping("/deliveries/{id}/complete")
    public PurchasingDtos.DeliveryResponse completeDelivery(@PathVariable UUID id,
                                                            @Valid @RequestBody PurchasingDtos.CompleteRequest req) {
        return purchases.complete(id, req);
    }

    // ------------------------------------------------------------- achats (écran Achats)

    @Operation(summary = "Enregistrer un achat en une fois : BL, entrée en stock des lignes complètes (les autres "
            + "restent en attente de complétion), facture et paiement éventuels ; tout ou rien")
    @PostMapping("/purchases")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.DeliveryResponse recordPurchase(@Valid @RequestBody PurchasingDtos.PurchaseEntryRequest req) {
        return purchases.record(req);
    }

    @Operation(summary = "Modifier un achat enregistré : n° de facture du fournisseur, notes")
    @PutMapping("/purchases/{id}")
    public PurchasingDtos.DeliveryResponse updatePurchase(@PathVariable UUID id,
                                                          @Valid @RequestBody PurchasingDtos.PurchaseUpdateRequest req) {
        return purchases.update(id, req);
    }

    @Operation(summary = "Ajouter à un achat enregistré les produits oubliés (ou absents du fichier chargé) : entrée en stock "
            + "(sans péremption valide : en attente de complétion), facture non réglée alignée, titulaire prévenu")
    @PostMapping("/purchases/{id}/lines")
    public PurchasingDtos.CorrectedLine addPurchaseLines(@PathVariable UUID id, @Valid @RequestBody PurchasingDtos.AddLinesRequest req) {
        return purchases.addLines(id, req);
    }

    @Operation(summary = "Récapitulatif d'un achat avant suppression : lignes, stock avant / après, facture, paiements, blocages")
    @PreAuthorize("hasAuthority('PERM_purchase:manage')")
    @GetMapping("/purchases/{id}/deletion-preview")
    public PurchasingDtos.PurchaseDeletionPreview deletionPreview(@PathVariable UUID id) {
        return purchases.deletionPreview(id);
    }

    @Operation(summary = "Supprimer un achat enregistré (droit purchase:delete, titulaire par défaut, ou validation par PIN d'un utilisateur qui l'a) : "
            + "stock retiré, facture annulée et paiements retirés ; motif obligatoire")
    @PreAuthorize("hasAuthority('PERM_purchase:manage')")
    @PostMapping("/purchases/{id}/delete")
    public PurchasingDtos.PurchaseDeletionPreview deletePurchase(@PathVariable UUID id,
                                                                 @Valid @RequestBody PurchasingDtos.PurchaseDeleteRequest req) {
        return purchases.delete(id, req.reason(), req.approvalToken());
    }

    @Operation(summary = "Brouillons de BL saisi à la main (saisie mise de côté, reprise plus tard)")
    @GetMapping("/purchase-drafts")
    public List<com.igspharma.purchasing.PurchaseDraftService.DraftSummary> drafts() {
        return drafts.list();
    }

    @GetMapping("/purchase-drafts/{id}")
    public com.igspharma.purchasing.PurchaseDraftService.Draft draft(@PathVariable UUID id) {
        return drafts.get(id);
    }

    @PostMapping("/purchase-drafts")
    @ResponseStatus(HttpStatus.CREATED)
    public com.igspharma.purchasing.PurchaseDraftService.DraftSummary createDraft(
            @Valid @RequestBody com.igspharma.purchasing.PurchaseDraftService.DraftRequest req) {
        return drafts.save(null, req);
    }

    @PutMapping("/purchase-drafts/{id}")
    public com.igspharma.purchasing.PurchaseDraftService.DraftSummary saveDraft(@PathVariable UUID id,
            @Valid @RequestBody com.igspharma.purchasing.PurchaseDraftService.DraftRequest req) {
        return drafts.save(id, req);
    }

    @DeleteMapping("/purchase-drafts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDraft(@PathVariable UUID id) {
        drafts.delete(id);
    }

    @Operation(summary = "Corbeille des achats : achats supprimés et brouillons de BL annulés")
    @GetMapping("/purchases/trash")
    public List<PurchasingDtos.TrashedDelivery> purchaseTrash() {
        return purchases.trash();
    }

    @Operation(summary = "Restaurer un achat de la corbeille (droit purchase:delete ou validation par PIN) : stock remis, "
            + "facture rouverte ; un brouillon annulé redevient brouillon")
    @PostMapping("/purchases/{id}/restore")
    public PurchasingDtos.RestoreResult restorePurchase(@PathVariable UUID id,
                                                        @RequestBody(required = false) PurchasingDtos.RestoreRequest req) {
        return purchases.restore(id, req == null ? null : req.approvalToken());
    }

    // ------------------------------------------------------ retours fournisseurs

    @Operation(summary = "Lots candidats au retour (périmés ou péremption dans N jours)")
    @GetMapping("/returns/candidates")
    public List<PurchasingDtos.ReturnCandidate> candidates(@RequestParam(defaultValue = "60") int withinDays) {
        return returns.candidates(Math.max(0, withinDays));
    }

    @PostMapping("/returns")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.ReturnResponse createReturn(@Valid @RequestBody PurchasingDtos.ReturnRequest req) {
        return returns.create(req);
    }

    @GetMapping("/returns")
    public PageResponse<PurchasingDtos.ReturnResponse> listReturns(@RequestParam(defaultValue = "0") int page,
                                                                   @RequestParam(defaultValue = "30") int size) {
        return returns.list(PageRequest.of(page, Math.min(size, 100)));
    }

    @GetMapping("/returns/{id}")
    public PurchasingDtos.ReturnResponse getReturn(@PathVariable UUID id) {
        return returns.get(id);
    }

    @Operation(summary = "Expédier le retour (sortie du stock des lots concernés)")
    @PostMapping("/returns/{id}/ship")
    public PurchasingDtos.ReturnResponse ship(@PathVariable UUID id) {
        return returns.ship(id);
    }

    @Operation(summary = "Enregistrer l'avoir du fournisseur")
    @PostMapping("/returns/{id}/credit")
    public PurchasingDtos.ReturnResponse credit(@PathVariable UUID id, @Valid @RequestBody PurchasingDtos.CreditRequest req) {
        return returns.credit(id, req);
    }

    @PostMapping("/returns/{id}/cancel")
    public PurchasingDtos.ReturnResponse cancelReturn(@PathVariable UUID id) {
        return returns.cancel(id);
    }
}
