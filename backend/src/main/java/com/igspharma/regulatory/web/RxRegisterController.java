package com.igspharma.regulatory.web;

import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.regulatory.RxRegisterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Ordonnancier", description = "Registre des médicaments sur liste délivrés, annuaire des prescripteurs")
@SecurityRequirement(name = "bearer")
public class RxRegisterController {

    private final RxRegisterService service;

    @Operation(summary = "Ordonnancier : inscriptions par période (tableau A, B ou C, recherche patient, prescripteur, produit)")
    @GetMapping("/rx-register")
    @PreAuthorize("hasAnyAuthority('PERM_rx:validate','PERM_report:regulatory')")
    public PageResponse<RxRegisterService.EntryResponse> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String schedule, @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "100") int size) {
        return service.search(from, to, schedule, q, page, size);
    }

    @Operation(summary = "Prescripteurs de l'annuaire (choisis à la caisse)")
    @GetMapping("/prescribers")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_rx:validate','PERM_report:regulatory')")
    public List<RxRegisterService.PrescriberResponse> prescribers() {
        return service.listPrescribers();
    }

    @PostMapping("/prescribers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('PERM_rx:validate','PERM_settings:write')")
    public RxRegisterService.PrescriberResponse create(@Valid @RequestBody RxRegisterService.PrescriberRequest req) {
        return service.savePrescriber(null, req, TenantContext.actorName());
    }

    @PutMapping("/prescribers/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_rx:validate','PERM_settings:write')")
    public RxRegisterService.PrescriberResponse update(@PathVariable UUID id, @Valid @RequestBody RxRegisterService.PrescriberRequest req) {
        return service.savePrescriber(id, req, TenantContext.actorName());
    }
}
