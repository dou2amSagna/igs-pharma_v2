package com.igspharma.pos.web;

import com.igspharma.common.api.PageResponse;
import com.igspharma.documents.PosDocumentService;
import com.igspharma.pos.SaleCorrectionService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Tag(name = "Caisse - Ventes", description = "Vente (boîte / détail CH, FEFO), hors visa, attente, proforma, annulation, avoir, tickets")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/sales")
@RequiredArgsConstructor
public class SaleController {

    private final SaleService service;
    private final PosDocumentService documents;
    private final SaleCorrectionService corrections;

    @Operation(summary = "Calculer une vente sans l'enregistrer (prix, remises, part tiers payant)")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @PostMapping("/preview")
    public SaleDtos.SaleResponse preview(@Valid @RequestBody SaleDtos.SaleRequest req) {
        return service.preview(req);
    }

    @Operation(summary = "Encaisser une vente (idempotent par clientUuid)")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SaleDtos.SaleResponse complete(@Valid @RequestBody SaleDtos.SaleRequest req,
                                          @RequestHeader(value = "X-Device-Id", required = false) UUID deviceId) {
        return service.complete(req, SellerContext.current(deviceId));
    }

    @Operation(summary = "Mettre une vente en attente")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @PostMapping("/hold")
    @ResponseStatus(HttpStatus.CREATED)
    public SaleDtos.SaleResponse hold(@Valid @RequestBody SaleDtos.SaleRequest req) {
        return service.hold(req, SellerContext.current(null));
    }

    @Operation(summary = "Ventes en attente")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @GetMapping("/held")
    public List<SaleDtos.SaleResponse> held() {
        return service.held();
    }

    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @DeleteMapping("/held/{id}")
    public ResponseEntity<Void> cancelHeld(@PathVariable UUID id) {
        service.cancelHeld(id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Créer une facture proforma")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @PostMapping("/quotes")
    @ResponseStatus(HttpStatus.CREATED)
    public SaleDtos.SaleResponse quote(@Valid @RequestBody SaleDtos.SaleRequest req,
                                       @RequestParam(defaultValue = "15") int validityDays) {
        return service.createQuote(req, SellerContext.current(null), Math.max(1, Math.min(validityDays, 90)));
    }

    @Operation(summary = "Rechercher des ventes (numéro, client, période, session, statut, type)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read')")
    @GetMapping
    public PageResponse<SaleDtos.SaleResponse> search(
            @RequestParam(required = false) SaleStatus status, @RequestParam(required = false) SaleKind kind,
            @RequestParam(required = false) UUID sessionId, @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "30") int size,
            @io.swagger.v3.oas.annotations.Parameter(description = "Ventes à la charge d'un tiers payant seulement (toutes périodes)") @RequestParam(defaultValue = "false") boolean thirdParty,
            @RequestParam(required = false) UUID payerId) {
        if (thirdParty || payerId != null) {
            return service.searchThirdParty(status, payerId, PageRequest.of(page, Math.min(size, 100)));
        }
        return service.search(status, kind, sessionId, customerId, q, from, to, PageRequest.of(page, Math.min(size, 100)));
    }

    @Operation(summary = "File de dispensation : ventes et avoirs des caisses en cours (toutes pour un responsable, "
            + "sinon celle où il vend)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_cash:validate','PERM_finance:read')")
    @GetMapping("/open-sessions")
    public SaleService.OpenSessionsBoard openSessions() {
        SellerContext seller = SellerContext.current(null);
        return service.openSessionsBoard(seller, seller.has("cash:validate") || seller.has("finance:read"));
    }

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read')")
    @GetMapping("/{id}")
    public SaleDtos.SaleResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @Operation(summary = "Client inscrit sur la facture d'une vente sans client enregistré (nom, téléphone)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read')")
    @org.springframework.web.bind.annotation.PutMapping("/{id}/invoice-contact")
    public SaleDtos.SaleResponse invoiceContact(@PathVariable UUID id, @Valid @RequestBody SaleDtos.InvoiceContactRequest req) {
        return service.setInvoiceContact(id, req);
    }

    @Operation(summary = "Annuler une vente de la session en cours (droit pos:void ou validation d'un responsable)")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @PostMapping("/{id}/void")
    public SaleDtos.SaleResponse voidSale(@PathVariable UUID id, @Valid @RequestBody SaleDtos.VoidRequest req) {
        return service.voidSale(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Corriger une vente encaissée : le caissier, les ventes de sa caisse tant qu'elle est ouverte ; le "
            + "titulaire (droit cash:validate), toute vente, y compris après la clôture de sa caisse. Ligne ajoutée, retirée "
            + "ou quantité changée ; stock, paiement et écart de la caisse recalculés, historique gardé")
    @PreAuthorize("hasAnyAuthority('PERM_cash:validate','PERM_pos:sell')")
    @PostMapping("/{id}/corrections")
    public SaleCorrectionService.CorrectionResponse correct(@PathVariable UUID id,
                                                           @Valid @RequestBody SaleCorrectionService.CorrectionRequest req) {
        return corrections.correct(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Avoir : retour d'articles avec remboursement ou crédit client")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @PostMapping("/{id}/returns")
    @ResponseStatus(HttpStatus.CREATED)
    public SaleDtos.CreditNoteResponse createReturn(@PathVariable UUID id, @Valid @RequestBody SaleDtos.ReturnRequest req) {
        return service.createReturn(id, req, SellerContext.current(null));
    }

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read')")
    @GetMapping("/{id}/credit-notes")
    public List<SaleDtos.CreditNoteResponse> creditNotes(@PathVariable UUID id) {
        return service.creditNotes(id);
    }

    @Operation(summary = "Ticket de caisse 80 mm (PDF, avec QR de vérification)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read')")
    @GetMapping("/{id}/receipt.pdf")
    public ResponseEntity<byte[]> receipt(@PathVariable UUID id) {
        return PdfResponses.inline(documents.receipt(id), "ticket-" + id + ".pdf");
    }

    @Operation(summary = "Facture ou proforma A4 (PDF)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read')")
    @GetMapping("/{id}/invoice.pdf")
    public ResponseEntity<byte[]> invoice(@PathVariable UUID id) {
        return PdfResponses.inline(documents.invoice(id), "facture-" + id + ".pdf");
    }

    @Operation(summary = "Compte rendu journalier par équipe (CRJ : ventes, modes de paiement, remises, tiers payant, hors visa)")
    @PreAuthorize("hasAnyAuthority('PERM_cash:validate','PERM_finance:read')")
    @GetMapping("/summary/daily")
    public SaleDtos.DailySummary daily(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.daily(date == null ? LocalDate.now() : date);
    }
}
