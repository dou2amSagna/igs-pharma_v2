package com.igspharma.catalog;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/promotions")
@RequiredArgsConstructor
@Tag(name = "Promotions", description = "Remises sur une période, appliquées à la caisse et à la boutique en ligne")
@SecurityRequirement(name = "bearer")
public class PromotionController {

    private final PromotionService service;

    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_catalog:read','PERM_pos:sell')")
    public List<PromotionService.PromotionResponse> list() {
        return service.list();
    }

    @Operation(summary = "Meilleure promotion en cours par produit (affichage de la caisse)")
    @GetMapping("/active")
    @PreAuthorize("hasAnyAuthority('PERM_catalog:read','PERM_pos:sell')")
    public Map<UUID, PromotionService.PromoPrice> active() {
        return service.activeAll();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_catalog:read','PERM_pos:sell')")
    public PromotionService.PromotionResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    public PromotionService.PromotionResponse create(@Valid @RequestBody PromotionService.PromotionRequest req) {
        return service.save(null, req);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    public PromotionService.PromotionResponse update(@PathVariable UUID id, @Valid @RequestBody PromotionService.PromotionRequest req) {
        return service.save(id, req);
    }

    @Operation(summary = "Suspendre ou reprendre une promotion")
    @PostMapping("/{id}/active")
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    public PromotionService.PromotionResponse setActive(@PathVariable UUID id, @RequestBody PromotionService.ActiveRequest req) {
        return service.setActive(id, req.active());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_catalog:write')")
    public void delete(@PathVariable UUID id) {
        service.delete(id);
    }
}
