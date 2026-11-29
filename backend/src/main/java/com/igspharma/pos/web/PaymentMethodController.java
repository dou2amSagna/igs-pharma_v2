package com.igspharma.pos.web;

import com.igspharma.pos.PaymentMethodService;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/settings/payment-methods")
@RequiredArgsConstructor
@Tag(name = "Moyens de paiement", description = "Moyens actifs et frais de transfert (Wave, Orange Money…)")
@SecurityRequirement(name = "bearer")
public class PaymentMethodController {

    private final PaymentMethodService service;

    @Operation(summary = "Moyens de paiement de la pharmacie (actifs, frais en %)")
    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_settings:write','PERM_finance:read')")
    public List<PaymentMethodService.MethodSetting> list() {
        return service.list();
    }

    @Operation(summary = "Activer / désactiver un moyen de paiement, régler ses frais (% retenu par l'opérateur)")
    @PutMapping("/{method}")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public PaymentMethodService.MethodSetting update(@PathVariable PaymentMethod method,
                                                     @Valid @RequestBody PaymentMethodService.UpdateRequest req) {
        return service.update(method, req);
    }
}
