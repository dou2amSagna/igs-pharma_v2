package com.igspharma.pos.web;

import com.igspharma.common.api.PageResponse;
import com.igspharma.pos.DemandService;
import com.igspharma.pos.ReadingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Tag(name = "Conservation et demandes", description = "Relevés (températures, humidité, Woyofal) et articles demandés")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ConservationController {

    public record ReadingsRequest(@NotEmpty @Valid List<ReadingService.ReadingRequest> readings) {
    }

    private final ReadingService readings;
    private final DemandService demands;

    @GetMapping("/readings/types")
    @PreAuthorize("hasAnyAuthority('PERM_conservation:record','PERM_cash:session')")
    public List<ReadingService.TypeResponse> types() {
        return readings.listTypes();
    }

    @Operation(summary = "Paramétrer un type de relevé (plage autorisée, obligatoire à la clôture)")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    @PutMapping("/readings/types/{id}")
    public ReadingService.TypeResponse updateType(@PathVariable UUID id, @Valid @RequestBody ReadingService.TypeRequest req) {
        return readings.updateType(id, req);
    }

    @Operation(summary = "Saisir des relevés (alerte au titulaire si hors plage)")
    @PreAuthorize("hasAuthority('PERM_conservation:record')")
    @PostMapping("/readings")
    @ResponseStatus(HttpStatus.CREATED)
    public List<ReadingService.ReadingResponse> record(@Valid @RequestBody ReadingsRequest req) {
        return readings.record(req.readings(), null);
    }

    @Operation(summary = "Registre des relevés")
    @PreAuthorize("hasAnyAuthority('PERM_conservation:record','PERM_report:regulatory')")
    @GetMapping("/readings")
    public PageResponse<ReadingService.ReadingResponse> search(
            @RequestParam(required = false) String typeCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return readings.search(typeCode, from, to, PageRequest.of(page, Math.min(size, 200)));
    }

    @Operation(summary = "Enregistrer un article demandé indisponible")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    @PostMapping("/demands")
    @ResponseStatus(HttpStatus.CREATED)
    public DemandService.DemandResponse demand(@Valid @RequestBody DemandService.DemandRequest req) {
        return demands.create(req);
    }

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_purchase:manage')")
    @GetMapping("/demands")
    public PageResponse<DemandService.DemandResponse> listDemands(@RequestParam(defaultValue = "0") int page,
                                                                  @RequestParam(defaultValue = "30") int size) {
        return demands.list(PageRequest.of(page, Math.min(size, 100)));
    }

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_purchase:manage')")
    @PostMapping("/demands/{id}/fulfill")
    public DemandService.DemandResponse fulfill(@PathVariable UUID id) {
        return demands.fulfill(id);
    }
}
