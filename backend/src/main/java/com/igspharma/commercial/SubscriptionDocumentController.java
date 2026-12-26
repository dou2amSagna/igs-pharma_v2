package com.igspharma.commercial;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Administration › Abonnement IGS Pharma : la pharmacie retrouve les factures que DIXIT Groupe lui a adressées (réglées
 * ou à régler), les relances de paiement et les lettres de mise en demeure (contrat, articles 6 et 12). Lecture seule,
 * limitée à la pharmacie connectée.
 */
@Tag(name = "Abonnement IGS Pharma", description = "Factures, relances et mises en demeure de DIXIT Groupe pour la pharmacie")
@RestController
@RequestMapping("/api/v1/subscription-documents")
@RequiredArgsConstructor
public class SubscriptionDocumentController {

    private final CommercialService service;

    @Operation(summary = "Factures, relances et mises en demeure de la pharmacie")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @GetMapping
    public List<CommercialModel.TenantDocument> list() {
        return service.tenantDocuments();
    }

    @Operation(summary = "PDF d'une facture, d'une relance ou d'une mise en demeure de la pharmacie")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        CommercialService.Pdf p = service.tenantPdf(id);
        return ConsoleCommercialController.pdf(p.bytes(), p.fileName());
    }
}
