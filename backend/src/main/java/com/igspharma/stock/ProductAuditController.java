package com.igspharma.stock;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/stock/products")
@RequiredArgsConstructor
@Tag(name = "Stock")
@SecurityRequirement(name = "bearer")
public class ProductAuditController {

    private final ProductAuditService service;

    @Operation(summary = "Audit d'un produit : quantité initiale, entrées, sorties, annulations, quantité finale et mouvements (90 jours par défaut)")
    @GetMapping("/{id}/audit")
    @PreAuthorize("hasAuthority('PERM_stock:read')")
    public ProductAuditService.Report audit(@PathVariable UUID id,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.audit(id, from, to);
    }
}
