package com.igspharma.supervision;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Supervision des postes et des caméras : réservée au droit {@code supervision:access} (titulaire par défaut). */
@RestController
@RequestMapping("/api/v1/supervision")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('PERM_supervision:access')")
@Tag(name = "Supervision", description = "État des postes, prise en main à distance, caméras de la pharmacie")
@SecurityRequirement(name = "bearer")
public class SupervisionController {

    private final SupervisionService service;

    @Operation(summary = "Postes de la pharmacie (en ligne si signal de moins de 130 s)")
    @GetMapping("/stations")
    public List<SupervisionService.Station> stations() {
        return service.stations();
    }

    @Operation(summary = "Nommer un poste et régler son lien Chrome Remote Desktop")
    @PutMapping("/stations/{id}")
    public SupervisionService.Station update(@PathVariable UUID id, @Valid @RequestBody SupervisionService.StationUpdate req) {
        return service.update(id, req);
    }

    @Operation(summary = "Retirer un poste qui n'existe plus")
    @DeleteMapping("/stations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID id) {
        service.remove(id);
    }

    @Operation(summary = "Message, fermeture de session ou verrouillage d'un poste (remis à son prochain signal)")
    @PostMapping("/stations/{id}/command")
    public SupervisionService.Station command(@PathVariable UUID id, @Valid @RequestBody SupervisionService.CommandRequest req) {
        return service.command(id, req);
    }

    @Operation(summary = "Noter dans le journal l'ouverture de la supervision ou la prise en main d'un poste")
    @PostMapping("/log")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void log(@RequestParam(defaultValue = "postes") String view, @RequestParam(required = false) UUID stationId) {
        service.log(view, stationId);
    }

    @Operation(summary = "Caméras")
    @GetMapping("/cameras")
    public List<SupervisionService.Camera> cameras() {
        return service.cameras();
    }

    @Operation(summary = "Ajouter une caméra")
    @PostMapping("/cameras")
    @ResponseStatus(HttpStatus.CREATED)
    public SupervisionService.Camera addCamera(@Valid @RequestBody SupervisionService.CameraRequest req) {
        return service.saveCamera(null, req);
    }

    @Operation(summary = "Modifier une caméra")
    @PutMapping("/cameras/{id}")
    public SupervisionService.Camera updateCamera(@PathVariable UUID id, @Valid @RequestBody SupervisionService.CameraRequest req) {
        return service.saveCamera(id, req);
    }

    @Operation(summary = "Retirer une caméra")
    @DeleteMapping("/cameras/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeCamera(@PathVariable UUID id) {
        service.removeCamera(id);
    }

    @Operation(summary = "Installer le kit de 8 caméras (simulées ou 8 voies d'un enregistreur) : remplace la liste")
    @PostMapping("/cameras/kit")
    public List<SupervisionService.Camera> kit(@Valid @RequestBody SupervisionService.KitRequest req) {
        return service.kit(req);
    }
}
