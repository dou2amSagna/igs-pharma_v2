package com.igspharma.sync;

import com.igspharma.common.api.PageResponse;
import com.igspharma.pos.SellerContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sync")
@RequiredArgsConstructor
@Tag(name = "Synchronisation hors ligne", description = "Envoi des opérations hors ligne, conflits, données du poste")
@SecurityRequirement(name = "bearer")
public class SyncController {

    private final SyncService sync;
    private final SyncDataService data;

    @Operation(summary = "Envoyer la file d'opérations hors ligne (100 max., dans l'ordre)",
            description = "Idempotent par clientUuid : un renvoi renvoie le résultat déjà enregistré (DUPLICATE).")
    @PostMapping("/push")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_purchase:manage')")
    public SyncService.PushResponse push(@Valid @RequestBody SyncService.PushRequest req,
                                         @RequestHeader(value = "X-Device-Id", required = false) UUID deviceId) {
        return sync.push(req, SellerContext.current(deviceId));
    }

    @Operation(summary = "Opérations synchronisées (les miennes, ou toutes pour un responsable)")
    @GetMapping("/operations")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_cash:validate','PERM_purchase:manage')")
    public PageResponse<SyncService.OperationResponse> operations(
            @RequestParam(required = false) SyncOperation.Status status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        boolean manager = SellerContext.current(null).has(SyncService.PERM_VALIDATE);
        return sync.list(status, manager, PageRequest.of(page, Math.min(size, 200)));
    }

    @Operation(summary = "Reprendre une opération en conflit (corrigée ou non)")
    @PostMapping("/operations/{id}/retry")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count','PERM_cash:validate','PERM_purchase:manage')")
    public SyncService.OperationResult retry(@PathVariable UUID id,
                                             @Valid @RequestBody(required = false) SyncService.RetryRequest req) {
        return sync.retry(id, req, SellerContext.current(null));
    }

    @Operation(summary = "Abandonner une opération en conflit (motif obligatoire)")
    @PostMapping("/operations/{id}/discard")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    public SyncService.OperationResponse discard(@PathVariable UUID id,
                                                 @Valid @RequestBody SyncService.DiscardRequest req) {
        return sync.discard(id, req);
    }

    @Operation(summary = "Catalogue du poste : articles, prix, lots et stock modifiés depuis « since »")
    @GetMapping("/catalog")
    @PreAuthorize("hasAuthority('PERM_catalog:read')")
    public SyncDataService.CatalogPage catalog(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "200") int size) {
        return data.catalog(since, page, size);
    }

    @Operation(summary = "Données de référence du poste (clients, tiers payants, coupures, plafonds, session)")
    @GetMapping("/reference")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count')")
    public SyncDataService.ReferenceData reference() {
        return data.reference(SellerContext.current(null));
    }
}
