package com.igspharma.duty.web;

import com.igspharma.duty.DutyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/duties")
@RequiredArgsConstructor
@Tag(name = "Gardes", description = "Planning des gardes de la pharmacie, rappel et affiche partagée")
@SecurityRequirement(name = "bearer")
public class DutyController {

    public record ShareRequest(String channel) {
    }

    private final DutyService service;

    @Operation(summary = "Gardes de la période (par défaut : 60 jours passés et 400 jours à venir) — tout le personnel")
    @GetMapping
    public List<DutyService.DutyResponse> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.list(from, to);
    }

    @Operation(summary = "Garde en cours et gardes qui commencent dans les prochains jours (rappel)")
    @GetMapping("/upcoming")
    public DutyService.Upcoming upcoming() {
        return service.upcoming();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage')")
    public DutyService.DutyResponse create(@Valid @RequestBody DutyService.DutyRequest req) {
        return service.save(null, req);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage')")
    public DutyService.DutyResponse update(@PathVariable UUID id, @Valid @RequestBody DutyService.DutyRequest req) {
        return service.save(id, req);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage')")
    public void delete(@PathVariable UUID id) {
        service.delete(id);
    }

    @Operation(summary = "Affiche de garde partagée (WhatsApp, téléchargement) : trace de la publication")
    @PostMapping("/{id}/shared")
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage','PERM_pos:sell')")
    public DutyService.DutyResponse shared(@PathVariable UUID id, @RequestBody(required = false) ShareRequest req) {
        return service.markShared(id, req == null ? null : req.channel());
    }

    @Operation(summary = "Nombre de jours de rappel avant une garde")
    @PutMapping("/alert-days")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public Map<String, Integer> alertDays(@Valid @RequestBody DutyService.AlertRequest req) {
        return Map.of("alertDays", service.setAlertDays(req.alertDays()));
    }
}
