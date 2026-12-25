package com.igspharma.commercial;

import com.igspharma.commercial.CommercialModel.ContractAnswers;
import com.igspharma.commercial.CommercialModel.Document;
import com.igspharma.commercial.CommercialModel.DocumentRequest;
import com.igspharma.commercial.CommercialModel.Kind;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.console.ConsoleRoles;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Console › Commercial : devis proforma et documents de présentation pour toute l'équipe IGS ; factures, paiements,
 * mensualités, relances et mises en demeure pour les rôles qui gèrent les abonnements ; réglages (coordonnées de DIXIT
 * Groupe, tarifs, numérotation) pour le super-administrateur.
 */
@Tag(name = "Console - Commercial", description = "Devis, factures, mensualités, relances, contrats et envois de DIXIT Groupe")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/commercial")
@RequiredArgsConstructor
public class ConsoleCommercialController {

    private final CommercialService service;

    // ------------------------------------------------------------------------------------------ réglages

    @Operation(summary = "Coordonnées de DIXIT Groupe, tarifs et prochains numéros")
    @GetMapping("/settings")
    public CommercialModel.SettingsView settings() {
        return TenantContext.asPlatform(service::settings);
    }

    @Operation(summary = "Enregistre les coordonnées, les tarifs et les prochains numéros")
    @PreAuthorize(ConsoleRoles.SUPER_ADMIN)
    @PutMapping("/settings")
    public CommercialModel.SettingsView saveSettings(@Valid @RequestBody CommercialModel.SettingsRequest req) {
        return TenantContext.asPlatform(() -> service.saveSettings(req));
    }

    @Operation(summary = "Pharmacies connectées (destinataires), avec leur fiche et leur abonnement")
    @GetMapping("/clients")
    public List<Map<String, Object>> clients() {
        return TenantContext.asPlatform(service::clients);
    }

    // ------------------------------------------------------------------------------------------ documents

    @Operation(summary = "Documents : type (QUOTE, INVOICE, …, plusieurs séparés par des virgules), statut (UNPAID = factures à régler), pharmacie, recherche")
    @GetMapping("/documents")
    public List<CommercialModel.Row> list(@RequestParam(required = false) String kind, @RequestParam(required = false) String status,
                                          @RequestParam(required = false) UUID tenantId, @RequestParam(required = false) String q) {
        return TenantContext.asPlatform(() -> service.list(kind, status, tenantId, q));
    }

    @Operation(summary = "Document complet, avec ses paiements et ses envois")
    @GetMapping("/documents/{id}")
    public Document get(@PathVariable UUID id) {
        return TenantContext.asPlatform(() -> service.get(id));
    }

    @Operation(summary = "Établit un devis proforma (toute l'équipe) ou une facture (abonnements)")
    @PostMapping("/documents")
    public Document create(@Valid @RequestBody DocumentRequest req) {
        requireInvoiceRight(req.kind());
        return TenantContext.asPlatform(() -> service.create(req));
    }

    @Operation(summary = "Modifie un devis ou une facture tant qu'aucun paiement n'est enregistré")
    @PutMapping("/documents/{id}")
    public Document update(@PathVariable UUID id, @Valid @RequestBody DocumentRequest req) {
        requireInvoiceRight(TenantContext.asPlatform(() -> service.get(id)).kind());
        return TenantContext.asPlatform(() -> service.update(id, req));
    }

    @Operation(summary = "Annule un document (motif gardé) ; une facture avec un paiement ne s'annule pas")
    @PostMapping("/documents/{id}/cancel")
    public Document cancel(@PathVariable UUID id, @Valid @RequestBody CommercialModel.CancelRequest req) {
        requireInvoiceRight(TenantContext.asPlatform(() -> service.get(id)).kind());
        return TenantContext.asPlatform(() -> service.cancel(id, req.reason()));
    }

    @Operation(summary = "Transforme un devis accepté en facture")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PostMapping("/documents/{id}/invoice")
    public Document invoice(@PathVariable UUID id) {
        return TenantContext.asPlatform(() -> service.invoiceFromQuote(id));
    }

    @Operation(summary = "Enregistre un paiement ; facture réglée d'une pharmacie connectée = abonnement prolongé")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PostMapping("/documents/{id}/payments")
    public Document pay(@PathVariable UUID id, @Valid @RequestBody CommercialModel.PaymentRequest req) {
        return TenantContext.asPlatform(() -> service.addPayment(id, req));
    }

    @Operation(summary = "PDF du document")
    @GetMapping("/documents/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        CommercialService.Pdf p = TenantContext.asPlatform(() -> service.pdf(id));
        return pdf(p.bytes(), p.fileName());
    }

    @Operation(summary = "Aperçu PDF d'un devis ou d'une facture avant enregistrement")
    @PostMapping("/preview")
    public ResponseEntity<byte[]> preview(@Valid @RequestBody DocumentRequest req) {
        return pdf(TenantContext.asPlatform(() -> service.preview(req)), "Apercu.pdf");
    }

    // ------------------------------------------------------------------------------------------ abonnements

    @Operation(summary = "Paiement d'abonnement encaissé (Pharmacies › Abonnement) : facture réglée, échéance prolongée")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PostMapping("/subscription-payments")
    public Map<String, Object> subscriptionPayment(@Valid @RequestBody CommercialModel.SubscriptionPaymentRequest req) {
        return TenantContext.asPlatform(() -> service.subscriptionPayment(req));
    }

    @Operation(summary = "Pharmacies à facturer pour un mois (AAAA-MM) : formule, mensualité, payé jusqu'au, facture déjà faite")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @GetMapping("/monthly")
    public List<CommercialModel.MonthlyCandidate> monthly(@RequestParam String period) {
        return TenantContext.asPlatform(() -> service.monthlyCandidates(CommercialService.period(period)));
    }

    @Operation(summary = "Établit les factures de mensualité des pharmacies choisies (une seule par pharmacie et par mois)")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PostMapping("/monthly")
    public List<CommercialModel.Row> generateMonthly(@Valid @RequestBody CommercialModel.MonthlyRequest req) {
        return TenantContext.asPlatform(() -> service.generateMonthly(req));
    }

    @Operation(summary = "Factures à relancer, mises en demeure à envoyer (contrat, articles 6 et 12), courriers déjà faits")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @GetMapping("/dunning")
    public CommercialModel.Dunning dunning() {
        return TenantContext.asPlatform(service::dunning);
    }

    @Operation(summary = "Établit une relance de paiement ou une mise en demeure pour des factures impayées")
    @PreAuthorize(ConsoleRoles.SUBSCRIPTION)
    @PostMapping("/letters")
    public Document letter(@Valid @RequestBody CommercialModel.LetterRequest req) {
        return TenantContext.asPlatform(() -> service.letter(req));
    }

    // ------------------------------------------------------------------------------------------ contrats

    @Operation(summary = "Réponses proposées pour le questionnaire du contrat (devis et/ou fiche de la pharmacie)")
    @GetMapping("/contracts/prefill")
    public ContractAnswers prefill(@RequestParam(required = false) UUID quoteId, @RequestParam(required = false) UUID tenantId) {
        return TenantContext.asPlatform(() -> service.prefill(quoteId, tenantId));
    }

    @Operation(summary = "Enregistre un contrat rempli par questionnaire (CT-…)")
    @PostMapping("/contracts")
    public Document contract(@Valid @RequestBody CommercialModel.ContractRequest req) {
        return TenantContext.asPlatform(() -> service.createContract(req));
    }

    @Operation(summary = "Aperçu PDF du contrat rempli, avant enregistrement")
    @PostMapping("/contracts/preview")
    public ResponseEntity<byte[]> previewContract(@Valid @RequestBody CommercialModel.ContractRequest req) {
        return pdf(TenantContext.asPlatform(() -> service.previewContract(req.tenantId(), req.answers())), "Contrat_apercu.pdf");
    }

    // ------------------------------------------------------------------------------------------ bibliothèque et envois

    @Operation(summary = "Documents à télécharger : contrat à remplir à la main, CGU-CGV, offre, devis et facture vierges")
    @GetMapping("/library")
    public List<CommercialModel.LibraryItem> library() {
        return CommercialService.LIBRARY;
    }

    @Operation(summary = "Télécharge un document de la bibliothèque")
    @GetMapping("/library/{key}")
    public ResponseEntity<byte[]> libraryFile(@PathVariable String key) {
        CommercialModel.LibraryItem item = service.libraryItem(key);
        return pdf(TenantContext.asPlatform(() -> service.library(key)), item.file());
    }

    @Operation(summary = "E-mail proposé (destinataire, objet, texte, pièces jointes) pour des documents ou la bibliothèque")
    @GetMapping("/mail/draft")
    public CommercialModel.MailDraft draft(@RequestParam(required = false) List<UUID> documentIds,
                                           @RequestParam(required = false) List<String> library) {
        return TenantContext.asPlatform(() -> service.draft(documentIds, library));
    }

    @Operation(summary = "Envoie par e-mail les documents choisis (PDF joints), au modèle DIXIT Groupe")
    @PostMapping("/mail")
    public Map<String, Object> send(@Valid @RequestBody CommercialModel.MailRequest req) {
        if (req.documentIds() != null && !req.documentIds().isEmpty()) {
            for (UUID id : req.documentIds()) {
                requireInvoiceRight(TenantContext.asPlatform(() -> service.get(id)).kind());
            }
        }
        return TenantContext.asPlatform(() -> service.send(req));
    }

    // ------------------------------------------------------------------------------------------ outils

    /** Les devis et les contrats sont ouverts à toute l'équipe ; factures et courriers de paiement aux rôles abonnements. */
    private static void requireInvoiceRight(Kind kind) {
        if (kind == Kind.QUOTE || kind == Kind.CONTRACT) {
            return;
        }
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean ok = auth != null && auth.getAuthorities().stream().map(a -> a.getAuthority())
                .anyMatch(a -> a.equals("PLATFORM_SUPER_ADMIN") || a.equals("PLATFORM_CONFIGURATOR") || a.equals("PLATFORM_SALES"));
        if (!ok) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Factures et courriers de paiement : réservé aux rôles qui gèrent les abonnements");
        }
    }

    static ResponseEntity<byte[]> pdf(byte[] bytes, String name) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name, java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .body(bytes);
    }
}
