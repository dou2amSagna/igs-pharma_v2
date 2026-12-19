package com.igspharma.inventory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/inventories/{id}")
@RequiredArgsConstructor
@Tag(name = "Inventaire par téléphones", description = "QR code commun, compteurs, produits inconnus signalés")
@SecurityRequirement(name = "bearer")
public class InventoryPhoneController {

    private final InventoryPhoneService service;

    @Operation(summary = "Affiche le QR code commun (12 h) : chaque téléphone qui le scanne devient un compteur")
    @PostMapping("/phone-session")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    public InventoryPhoneService.SessionResponse open(@PathVariable UUID id) {
        return service.openSession(id);
    }

    @Operation(summary = "Désactive le QR code (les téléphones déjà reliés continuent)")
    @DeleteMapping("/phone-session")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    public Map<String, Object> close(@PathVariable UUID id) {
        service.closeSession(id, false);
        return Map.of("ok", true);
    }

    @Operation(summary = "Désactive le QR code et déconnecte tous les téléphones (comptages reçus conservés)")
    @PostMapping("/phones/disconnect")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    public Map<String, Object> disconnectAll(@PathVariable UUID id) {
        service.closeSession(id, true);
        return Map.of("ok", true);
    }

    @Operation(summary = "Compteurs (téléphones et postes), QR actif, produits inconnus signalés")
    @GetMapping("/phones")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    public Map<String, Object> phones(@PathVariable UUID id) {
        return service.phones(id);
    }

    @Operation(summary = "Ce membre connecté compte avec son appareil, sans QR code")
    @PostMapping("/counters/self")
    @PreAuthorize("hasAuthority('PERM_inventory:count')")
    public Map<String, Object> self(@PathVariable UUID id, @RequestBody(required = false) Map<String, String> body) {
        // jeton déjà gardé par ce poste : il est réutilisé (un autre poste du même compte n'est pas déconnecté)
        return service.joinSelf(id, body == null ? null : body.get("previousToken"));
    }

    @Operation(summary = "Part d'un compteur : rayons et lettres")
    @PostMapping("/counters/{counterId}/part")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    public Map<String, Object> part(@PathVariable UUID id, @PathVariable UUID counterId,
                                    @Valid @RequestBody InventoryPhoneService.PartRequest req) {
        service.setPart(id, counterId, req);
        return Map.of("ok", true);
    }

    @DeleteMapping("/counters/{counterId}")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    public Map<String, Object> disconnect(@PathVariable UUID id, @PathVariable UUID counterId) {
        service.disconnect(id, counterId);
        return Map.of("ok", true);
    }

    @Operation(summary = "Corrige (erreur de saisie) ou remplace (recomptage) un comptage")
    @PutMapping("/counts/{countId}")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:count','PERM_inventory:validate')")
    public Map<String, Object> correct(@PathVariable UUID id, @PathVariable UUID countId,
                                       @Valid @RequestBody InventoryPhoneService.CorrectRequest req) {
        service.correct(id, countId, req);
        return Map.of("ok", true);
    }

    @Operation(summary = "Signale un produit inconnu du logiciel trouvé pendant le comptage")
    @PostMapping("/unknowns")
    @PreAuthorize("hasAuthority('PERM_inventory:count')")
    public Map<String, Object> unknown(@PathVariable UUID id, @Valid @RequestBody InventoryPhoneService.UnknownRequest req) {
        service.addUnknown(id, req, com.igspharma.common.tenant.TenantContext.actorName());
        return Map.of("ok", true);
    }

    @Operation(summary = "Traite un produit signalé : associer à une fiche (son comptage rejoint l'inventaire) ou écarter")
    @PostMapping("/unknowns/{unknownId}")
    @PreAuthorize("hasAnyAuthority('PERM_inventory:validate','PERM_inventory:count')")
    public Map<String, Object> resolve(@PathVariable UUID id, @PathVariable UUID unknownId,
                                       @Valid @RequestBody InventoryPhoneService.ResolveRequest req) {
        service.resolveUnknown(id, unknownId, req);
        return Map.of("ok", true);
    }
}
