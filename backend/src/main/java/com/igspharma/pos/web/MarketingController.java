package com.igspharma.pos.web;

import com.igspharma.pos.MarketingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/marketing")
@RequiredArgsConstructor
@Tag(name = "Relances et vœux", description = "Relances des clients débiteurs, vœux et annonces sur WhatsApp")
@SecurityRequirement(name = "bearer")
public class MarketingController {

    private final MarketingService service;

    @Operation(summary = "Envoi automatique possible (WhatsApp prêt, relances et vœux actifs) et coordonnées de la pharmacie")
    @GetMapping("/capabilities")
    @PreAuthorize("hasAnyAuthority('PERM_credit:manage','PERM_pos:sell')")
    public MarketingService.Capabilities capabilities() {
        return service.capabilities();
    }

    @Operation(summary = "Clients débiteurs à relancer : reste dû, bons ouverts, échéance, retard, dernières relances")
    @GetMapping("/debtors")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public MarketingService.DebtorList debtors() {
        return service.debtors();
    }

    @Operation(summary = "Relance notée (message WhatsApp ouvert, appel)")
    @PostMapping("/reminders")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public void remind(@Valid @RequestBody MarketingService.ReminderRequest req) {
        service.remind(req);
    }

    @Operation(summary = "Contacts des clients (et de la boutique en ligne) avec leur refus des messages (STOP)")
    @GetMapping("/contacts")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public List<MarketingService.Contact> contacts() {
        return service.contacts();
    }

    @PutMapping("/contacts/{id}")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public MarketingService.Contact updateContact(@PathVariable UUID id, @Valid @RequestBody MarketingService.ContactUpdate req) {
        return service.updateContact(id, req);
    }

    @Operation(summary = "Importer des contacts : une ligne « nom ; téléphone » par client")
    @PostMapping("/contacts/import")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public MarketingService.ImportResult importContacts(@Valid @RequestBody MarketingService.ImportRequest req) {
        return service.importContacts(req);
    }

    @Operation(summary = "Historique des campagnes (relances groupées, vœux, annonces)")
    @GetMapping("/campaigns")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public List<MarketingService.Campaign> campaigns() {
        return service.campaigns();
    }

    @Operation(summary = "Nouvelle campagne : envoi guidé (un par un) ou automatique (WhatsApp Business de la pharmacie)")
    @PostMapping("/campaigns")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public MarketingService.Campaign createCampaign(@Valid @RequestBody MarketingService.CampaignRequest req) {
        return service.createCampaign(req);
    }

    @Operation(summary = "Envoi guidé : un client de plus envoyé, passé ou en échec")
    @PostMapping("/campaigns/{id}/progress")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    public MarketingService.Campaign progress(@PathVariable UUID id, @Valid @RequestBody MarketingService.ProgressRequest req) {
        return service.progress(id, req);
    }
}
