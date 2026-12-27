package com.igspharma.inventory;

import com.igspharma.common.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@Tag(name = "Inventaires", description = "Planification, comptages simultanés (mobile), clôture, résultats valorisés")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/inventories")
@RequiredArgsConstructor
public class InventoryController {

    private final InventoryService service;
    private final InventoryReportService reports;

    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    @GetMapping
    public PageResponse<InventoryService.CampaignResponse> list(@RequestParam(defaultValue = "0") int page,
                                                                @RequestParam(defaultValue = "20") int size) {
        return service.list(PageRequest.of(page, Math.min(size, 100)));
    }

    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    @GetMapping("/{id}")
    public InventoryService.CampaignResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @Operation(summary = "Planifier un inventaire (salle de vente, magasin ou tout ; périmètre total ou partiel)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryService.CampaignResponse create(@Valid @RequestBody InventoryService.CampaignRequest req) {
        return service.create(req);
    }

    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PostMapping("/{id}/start")
    public InventoryService.CampaignResponse start(@PathVariable UUID id) {
        return service.start(id);
    }

    @Operation(summary = "Envoyer des comptages (idempotent par clientUuid ; plusieurs appareils en parallèle)")
    @PreAuthorize("hasAuthority('PERM_inventory:count')")
    @PostMapping("/{id}/counts")
    public InventoryService.CountsResponse counts(@PathVariable UUID id,
                                                  @Valid @RequestBody InventoryService.CountsRequest req) {
        return service.addCounts(id, req.counts());
    }

    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    @GetMapping("/{id}/counts")
    public PageResponse<InventoryService.CountLine> listCounts(@PathVariable UUID id,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "50") int size) {
        return service.listCounts(id, PageRequest.of(page, Math.min(size, 200)));
    }

    @Operation(summary = "Clôturer : chaque article compté prend la quantité comptée (ses lots repartent de zéro, aucun lot créé "
            + "s'il en a un), écarts figés. Refusé tant que des comptages en double ne sont ni retirés ni confirmés (confirmDuplicates)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PostMapping("/{id}/close")
    public InventoryService.ResultsResponse close(@PathVariable UUID id,
                                                  @RequestBody(required = false) @Valid InventoryService.CloseRequest req) {
        return service.close(id, req);
    }

    @Operation(summary = "Comptages suspects : même lot, même date, même quantité saisis plusieurs fois (EXACT), ou même compteur "
            + "au même rayon avec des quantités différentes (SAME_PLACE). La clôture est refusée tant qu'ils ne sont ni retirés ni confirmés")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    @GetMapping("/{id}/duplicates")
    public java.util.List<InventoryService.DuplicateGroup> duplicates(@PathVariable UUID id) {
        return service.duplicates(id);
    }

    @Operation(summary = "Retirer une saisie (doublon) d'un inventaire en cours")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @org.springframework.web.bind.annotation.DeleteMapping("/{id}/counts/{countId}")
    public java.util.Map<String, Object> removeCount(@PathVariable UUID id, @PathVariable UUID countId) {
        service.removeCount(id, countId);
        return java.util.Map.of("ok", true);
    }

    @Operation(summary = "Comptages déjà reçus pour un article (alerte « déjà compté »)")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    @GetMapping("/{id}/products/{productId}/counts")
    public java.util.List<InventoryService.CountLine> productCounts(@PathVariable UUID id, @PathVariable UUID productId) {
        return service.countsOfProduct(id, productId);
    }

    @Operation(summary = "Annuler : stock inchangé, QR code désactivé et téléphones déconnectés. Pendant une reprise : "
            + "les comptages de la reprise sont retirés et l'inventaire redevient validé")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PostMapping("/{id}/cancel")
    public InventoryService.CampaignResponse cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }

    @Operation(summary = "Reprendre un inventaire validé pour y ajouter des comptages : seuls les comptages de la reprise "
            + "seront appliqués (article compté pour la première fois : quantité comptée ; article déjà validé : boîtes en plus)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PostMapping("/{id}/reopen")
    public InventoryService.CampaignResponse reopen(@PathVariable UUID id) {
        return service.reopen(id);
    }

    @Operation(summary = "Péremption proposée aux compteurs quand le lot n'a pas de date (ajustable à chaque comptage)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PutMapping("/{id}/default-expiry")
    public InventoryService.CampaignResponse defaultExpiry(@PathVariable UUID id,
                                                           @Valid @RequestBody InventoryService.DefaultExpiryRequest req) {
        return service.setDefaultExpiry(id, req.defaultExpiry());
    }

    @Operation(summary = "Périmètre de l'inventaire : articles concernés (rayons choisis, délivrés sur la période) ; all = tous")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    @GetMapping("/{id}/scope")
    public java.util.Map<String, Object> scope(@PathVariable UUID id) {
        java.util.Set<UUID> ids = service.scopeProductIds(id);
        return java.util.Map.of("all", ids == null, "productIds", ids == null ? java.util.List.of() : ids);
    }

    @Operation(summary = "Résultats valorisés (attendu, compté, écart, valeur)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @GetMapping("/{id}/results")
    public InventoryService.ResultsResponse results(@PathVariable UUID id) {
        return service.results(id);
    }

    @Operation(summary = "Rapport d'un inventaire validé : comptages, variétés, boîtes, prix public et de cession, péremptions, marge "
            + "estimée ; inventaire global comparé au précédent (ou aux chiffres de l'ancien logiciel)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @GetMapping("/{id}/report")
    public java.util.Map<String, Object> report(@PathVariable UUID id) {
        return reports.report(id);
    }

    @Operation(summary = "Rapport d'inventaire en PDF, au format des rapports (Administration › Format des documents)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @GetMapping("/{id}/report/pdf")
    public ResponseEntity<byte[]> reportPdf(@PathVariable UUID id) {
        InventoryReportService.Pdf pdf = reports.pdf(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(pdf.fileName()).build().toString())
                .body(pdf.content());
    }

    @Operation(summary = "Envoyer le rapport d'inventaire en PDF par e-mail (au comptable, par exemple)")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PostMapping("/{id}/report/email")
    public com.igspharma.documents.DocumentMailService.MailResult reportEmail(@PathVariable UUID id,
                                                                              @Valid @RequestBody InventoryReportService.EmailRequest req) {
        return reports.email(id, req);
    }

    @Operation(summary = "Avant la validation : inventaire global ou partiel, inventaire de comparaison, chiffres de l'ancien logiciel à noter")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @GetMapping("/{id}/report/base")
    public InventoryReportService.Base reportBase(@PathVariable UUID id) {
        return reports.base(id);
    }

    @Operation(summary = "Chiffres de l'ancien logiciel (inventaire global sans inventaire global avant lui) ; vide : retirés")
    @PreAuthorize("hasAuthority('PERM_inventory:validate')")
    @PutMapping("/{id}/legacy-figures")
    public InventoryReportService.Base legacyFigures(@PathVariable UUID id,
                                                     @Valid @RequestBody(required = false) InventoryReportService.LegacyFigures req) {
        return reports.saveLegacy(id, req);
    }
}
