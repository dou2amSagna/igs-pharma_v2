package com.igspharma.pos.web;

import com.igspharma.common.api.PageResponse;
import com.igspharma.documents.PosDocumentService;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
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
import java.util.UUID;

@Tag(name = "Caisse - Sessions", description = "Ouverture / clôture avec comptage des billets et pièces, relevés, rapport de caisse")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/cash-sessions")
@RequiredArgsConstructor
public class CashSessionController {

    private final CashSessionService service;
    private final PosDocumentService documents;

    @Operation(summary = "Ouvrir la caisse de la pharmacie, une seule à la fois (fond de caisse compté par coupure)")
    @PreAuthorize("hasAuthority('PERM_cash:session')")
    @PostMapping("/open")
    @ResponseStatus(HttpStatus.CREATED)
    public CashSessionService.SessionResponse open(@Valid @RequestBody CashSessionService.OpenRequest req,
                                                   @RequestHeader(value = "X-Device-Id", required = false) UUID deviceId) {
        return service.open(req, SellerContext.current(deviceId));
    }

    @Operation(summary = "Caisse en cours de la pharmacie, où tout vendeur encaisse")
    @PreAuthorize("hasAnyAuthority('PERM_cash:session','PERM_pos:sell')")
    @GetMapping("/current")
    public CashSessionService.SessionResponse current() {
        return service.current(SellerContext.current(null));
    }

    @Operation(summary = "Entrée ou sortie d'espèces (monnaie, versement…)")
    @PreAuthorize("hasAuthority('PERM_cash:session')")
    @PostMapping("/{id}/movements")
    @ResponseStatus(HttpStatus.CREATED)
    public CashSessionService.MovementResponse movement(@PathVariable UUID id,
                                                        @Valid @RequestBody CashSessionService.MovementRequest req) {
        return service.addMovement(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Fermer une caisse restée ouverte (titulaire) : motif, espèces comptées facultatives, caissier prévenu")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @PostMapping("/{id}/force-close")
    public CashSessionService.SessionResponse forceClose(@PathVariable UUID id,
                                                         @Valid @RequestBody CashSessionService.ForceCloseRequest req) {
        return service.forceClose(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Clôturer : comptage, relevés obligatoires, justification de l'écart")
    @PreAuthorize("hasAnyAuthority('PERM_cash:session','PERM_cash:validate')")
    @PostMapping("/{id}/close")
    public CashSessionService.SessionResponse close(@PathVariable UUID id,
                                                    @Valid @RequestBody CashSessionService.CloseRequest req) {
        return service.close(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Valider une session clôturée (titulaire)")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @PostMapping("/{id}/validate")
    public CashSessionService.SessionResponse validate(@PathVariable UUID id) {
        return service.validate(id, SellerContext.current(null));
    }

    @Operation(summary = "Corriger le comptage de clôture (titulaire, motif obligatoire, comptage du caissier gardé)")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @PostMapping("/{id}/correct-count")
    public CashSessionService.SessionResponse correctCount(@PathVariable UUID id,
                                                           @Valid @RequestBody CashSessionService.CorrectionRequest req) {
        return service.correctCount(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Corriger le fond d'ouverture (titulaire, motif obligatoire) : l'attendu et l'écart suivent")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @PostMapping("/{id}/correct-opening")
    public CashSessionService.SessionResponse correctOpening(@PathVariable UUID id,
                                                             @Valid @RequestBody CashSessionService.CorrectionRequest req) {
        return service.correctOpening(id, req, SellerContext.current(null));
    }

    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @GetMapping
    public PageResponse<CashSessionService.SessionResponse> search(
            @RequestParam(required = false) SessionStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.search(status, from, to, PageRequest.of(page, Math.min(size, 100)));
    }

    @Operation(summary = "Rapport de caisse (données)")
    @PreAuthorize("hasAnyAuthority('PERM_cash:session','PERM_cash:validate')")
    @GetMapping("/{id}/report")
    public CashSessionService.ReportResponse report(@PathVariable UUID id) {
        return service.report(id, SellerContext.current(null));
    }

    @Operation(summary = "Rapport de caisse PDF (caissier de la session et titulaire)")
    @PreAuthorize("hasAnyAuthority('PERM_cash:session','PERM_cash:validate')")
    @GetMapping("/{id}/report.pdf")
    public ResponseEntity<byte[]> reportPdf(@PathVariable UUID id) {
        return PdfResponses.inline(documents.cashReport(id, SellerContext.current(null)), "rapport-caisse-" + id + ".pdf");
    }
}
