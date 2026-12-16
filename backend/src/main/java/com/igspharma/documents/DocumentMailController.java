package com.igspharma.documents;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Transmission de documents par e-mail (PDF joint) : document du poste (facture d'une vente, proforma...) et
 * documents d'un tiers payant (bordereau, récapitulatif mensuel ou annuel, factures des patients).
 */
@Tag(name = "Documents par e-mail", description = "Facture, bordereau et récapitulatif IPM envoyés en PDF joint, au nom de la pharmacie")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DocumentMailController {

    private final DocumentMailService mail;
    private final PayerDocumentService payers;

    @Operation(summary = "Envoyer par e-mail un PDF produit sur le poste (facture, reçu, proforma...)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read','PERM_credit:manage','PERM_purchase:manage')")
    @PostMapping("/documents/email")
    public DocumentMailService.MailResult email(@Valid @RequestBody DocumentMailService.DocumentMailRequest req) {
        return mail.sendDocument(req);
    }

    @Operation(summary = "Historique des envois par e-mail d'un document")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/documents/email-history")
    public List<Map<String, Object>> history(@RequestParam String refType, @RequestParam String refId) {
        return mail.history(refType, refId);
    }

    @Operation(summary = "Transmettre à un tiers payant son bordereau ou son récapitulatif mensuel / annuel (PDF joints)")
    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/third-party-payers/{id}/email")
    public DocumentMailService.MailResult payerEmail(@PathVariable UUID id, @Valid @RequestBody DocumentMailService.PayerMailRequest req) {
        return mail.sendPayer(id, req);
    }

    @Operation(summary = "Récapitulatif d'un tiers payant (PDF) : période AAAA-MM ou AAAA")
    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/third-party-payers/{id}/statement.pdf")
    public ResponseEntity<byte[]> statement(@PathVariable UUID id, @RequestParam String period) {
        return pdf(payers.statement(id, period), "Recapitulatif_" + PayerDocumentService.safe(payers.payer(id).name()) + "_" + period + ".pdf");
    }

    @Operation(summary = "Factures des patients d'un bordereau ou d'une période, réunies en un PDF")
    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/third-party-payers/{id}/bills.pdf")
    public ResponseEntity<byte[]> bills(@PathVariable UUID id, @RequestParam(required = false) UUID claimId,
                                        @RequestParam(required = false) String period) {
        return pdf(payers.bills(payers.billIds(id, claimId, period)), "Factures_patients.pdf");
    }

    private static ResponseEntity<byte[]> pdf(byte[] bytes, String name) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name).build().toString())
                .body(bytes);
    }
}
