package com.igspharma.office;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Cartes de visite : chaque membre connecté gère la sienne et voit celles de l'équipe (pas de permission dédiée). */
@RestController
@RequestMapping("/api/v1/cards")
@RequiredArgsConstructor
@Tag(name = "Cartes de visite", description = "Ma carte de visite et celles de l'équipe")
@SecurityRequirement(name = "bearer")
public class BusinessCardController {

    private final OfficeService service;

    @GetMapping
    public List<OfficeService.CardView> team() {
        return service.cards(null);
    }

    @GetMapping("/me")
    public OfficeService.CardView mine() {
        return service.myCard();
    }

    @Operation(summary = "Carte d'un membre de l'équipe (titulaire, responsable RH, gestion des utilisateurs)")
    @PutMapping("/{userId}")
    @PreAuthorize("hasAnyAuthority('PERM_users:manage','PERM_hr:manage')")
    public OfficeService.CardView saveFor(@PathVariable UUID userId, @RequestBody Map<String, Object> data) {
        return service.saveCard(userId, data);
    }

    @Operation(summary = "Enregistre ma carte : thème, titre, coordonnées affichées, contenu du QR code")
    @PutMapping("/me")
    public OfficeService.CardView save(@RequestBody Map<String, Object> data) {
        return service.saveMyCard(data);
    }
}
