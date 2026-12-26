package com.igspharma.ai;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Assistant IA d'une pharmacie : questions en français (données de la pharmacie en lecture seule selon les droits,
 * aide du logiciel, IGS Dico) et relecture d'une proposition de commande. La lecture des BL par l'IA se trouve dans
 * les achats ({@code /purchasing/deliveries/import/ai}).
 * <p>
 * Libre-service : tout utilisateur connecté de la pharmacie pose ses questions ; chaque outil de données vérifie le
 * droit qu'il exige (un caissier n'a pas le chiffre d'affaires), la relecture de commande exige purchase:manage.
 */
@Tag(name = "Assistant IA", description = "Questions à l'assistant IA (API commune réglée par IGS dans la console)")
@RestController
@RequestMapping("/api/v1/assistant")
@RequiredArgsConstructor
public class AssistantController {

    private final AssistantService assistant;

    @Operation(summary = "Assistant IA disponible pour cette pharmacie, usages ouverts, consommation du mois, questions proposées")
    @GetMapping("/info")
    public AssistantService.Info info() {
        return assistant.info();
    }

    @Operation(summary = "Pose une question (conversation : derniers messages) ; sans IA, réponse tirée de l'aide intégrée")
    @PostMapping("/ask")
    public AssistantService.Answer ask(@Valid @RequestBody AssistantService.AskRequest req) {
        return assistant.ask(req);
    }

    @Operation(summary = "Relecture par l'IA d'une proposition de commande calculée par IGS : avis et ajustements à appliquer ou non")
    @PreAuthorize("hasAuthority('PERM_purchase:manage')")
    @PostMapping("/order-review")
    public AssistantService.Review review(@Valid @RequestBody AssistantService.ReviewRequest req) {
        return assistant.reviewOrder(req);
    }
}
