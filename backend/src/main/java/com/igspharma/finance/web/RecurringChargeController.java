package com.igspharma.finance.web;

import com.igspharma.finance.RecurringChargeService;
import com.igspharma.pos.SellerContext;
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

@Tag(name = "Finance", description = "Charges récurrentes (loyer, salaires, abonnements) inscrites chaque mois")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/finance/recurring-charges")
@RequiredArgsConstructor
public class RecurringChargeController {

    private final RecurringChargeService service;

    @Operation(summary = "Charges récurrentes (les échéances échues sont inscrites en dépense à l'ouverture)")
    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_finance:write')")
    public List<RecurringChargeService.ChargeResponse> list() {
        return service.list(SellerContext.current(null));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_finance:write')")
    public RecurringChargeService.ChargeResponse create(@Valid @RequestBody RecurringChargeService.ChargeRequest req) {
        return service.save(null, req, SellerContext.current(null));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_finance:write')")
    public RecurringChargeService.ChargeResponse update(@PathVariable UUID id, @Valid @RequestBody RecurringChargeService.ChargeRequest req) {
        return service.save(id, req, SellerContext.current(null));
    }
}
