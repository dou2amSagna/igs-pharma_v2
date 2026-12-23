package com.igspharma.dico;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * IGS Dico dans l'application : accès de l'utilisateur connecté (formule, suspension, niveau des contenus), lu à
 * l'ouverture du menu « IGS Dico ». Tout utilisateur connecté lit son propre accès (réglé par la console IGS).
 */
@Tag(name = "IGS Dico", description = "Accès de l'utilisateur connecté à IGS Dico")
@RestController
@RequestMapping("/api/v1/dico")
@RequiredArgsConstructor
public class DicoController {

    private final DicoAccessService access;

    @Operation(summary = "Accès à IGS Dico de l'utilisateur connecté : ouvert ou suspendu, formule, niveau des contenus")
    @GetMapping("/access")
    public DicoAccessService.Access access() {
        return access.forCurrentUser();
    }
}
