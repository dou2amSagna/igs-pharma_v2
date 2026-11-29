package com.igspharma.console;

import com.igspharma.purchasing.PurchasingDtos;
import com.igspharma.purchasing.SupplierService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@Tag(name = "Console - Profils d'échange fournisseurs",
        description = "Format CSV des BC et lecture des BL (CSV / PDF) par fournisseur, versionnés")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/console/v1/reference/suppliers")
@RequiredArgsConstructor
public class ConsoleExchangeProfileController {

    private final SupplierService suppliers;

    @GetMapping("/{supplierId}/exchange-profiles")
    public List<PurchasingDtos.ProfileResponse> profiles(@PathVariable UUID supplierId) {
        return suppliers.profiles(supplierId);
    }

    @Operation(summary = "Publier une nouvelle version du format d'un fournisseur")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/{supplierId}/exchange-profiles")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasingDtos.ProfileResponse publish(@PathVariable UUID supplierId,
                                                  @Valid @RequestBody PurchasingDtos.ProfileRequest req) {
        return suppliers.publishProfile(supplierId, req.config(), req.notes());
    }

    @Operation(summary = "Activer une version (la plus récente active est utilisée)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/exchange-profiles/{profileId}/activate")
    public PurchasingDtos.ProfileResponse activate(@PathVariable UUID profileId) {
        return suppliers.setProfileActive(profileId, true);
    }

    @Operation(summary = "Désactiver une version (retour à la version active précédente)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/exchange-profiles/{profileId}/deactivate")
    public PurchasingDtos.ProfileResponse deactivate(@PathVariable UUID profileId) {
        return suppliers.setProfileActive(profileId, false);
    }
}
