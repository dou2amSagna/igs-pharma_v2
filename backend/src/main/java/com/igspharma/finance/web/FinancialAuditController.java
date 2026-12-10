package com.igspharma.finance.web;

import com.igspharma.finance.FinancialAuditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/financial-audit")
@RequiredArgsConstructor
@Tag(name = "Audit financier", description = "Contrôles automatiques du mois et vérifications du titulaire")
@SecurityRequirement(name = "bearer")
public class FinancialAuditController {

    private final FinancialAuditService service;

    @Operation(summary = "Contrôles du mois (YYYY-MM), note sur 100")
    @GetMapping
    @PreAuthorize("hasAuthority('PERM_finance:read')")
    public FinancialAuditService.Report report(@RequestParam(required = false) YearMonth month) {
        return service.report(month);
    }

    @Operation(summary = "Marquer un contrôle comme vérifié (ou annuler la vérification)")
    @PostMapping("/reviews")
    @PreAuthorize("hasAuthority('PERM_finance:write')")
    public Map<String, Object> review(@Valid @RequestBody FinancialAuditService.ReviewRequest req) {
        service.review(req);
        return Map.of("ok", true);
    }
}
