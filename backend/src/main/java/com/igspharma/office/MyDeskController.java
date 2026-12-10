package com.igspharma.office;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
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

/** Mon espace (tout utilisateur connecté, sur lui-même) : fiche, coordonnées, demandes à la direction, notes de service. */
@RestController
@RequestMapping("/api/v1/me/desk")
@RequiredArgsConstructor
@Tag(name = "Mon espace", description = "Fiche professionnelle, coordonnées, demandes à la direction et notes de service")
@SecurityRequirement(name = "bearer")
public class MyDeskController {

    private final StaffDeskService service;

    @Operation(summary = "Ma fiche professionnelle (lecture seule) et mes coordonnées")
    @GetMapping("/profile")
    public Map<String, Object> profile() {
        return service.profile();
    }

    @Operation(summary = "Mettre à jour mes coordonnées (téléphone, e-mail, adresse, personne à prévenir, paiement du salaire)")
    @PutMapping("/contact")
    public Map<String, Object> contact(@Valid @RequestBody StaffDeskService.ContactRequest req) {
        return service.updateContact(req);
    }

    @GetMapping("/requests")
    public List<StaffDeskService.StaffRequestRow> requests() {
        return service.myRequests();
    }

    @Operation(summary = "Écrire à la direction (attestation, réclamation, question...) : les responsables RH sont prévenus")
    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public StaffDeskService.StaffRequestRow ask(@Valid @RequestBody StaffDeskService.StaffRequestCreate req) {
        return service.createRequest(req);
    }

    @PutMapping("/requests/{id}/seen")
    public Map<String, Object> seen(@PathVariable UUID id) {
        service.markSeen(id);
        return Map.of("ok", true);
    }

    @Operation(summary = "Notes de service en cours d'affichage")
    @GetMapping("/notes")
    public List<StaffDeskService.NoteRow> notes() {
        return service.activeNotes();
    }
}
