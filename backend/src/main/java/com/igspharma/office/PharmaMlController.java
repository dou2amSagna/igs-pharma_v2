package com.igspharma.office;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Pharma ML : accès chiffrés des répartiteurs et transmission réelle (le mode Simulation reste dans le navigateur). */
@RestController
@RequestMapping("/api/v1/pharmaml")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('PERM_purchase:manage')")
@Tag(name = "Pharma ML", description = "Commandes électroniques aux répartiteurs")
@SecurityRequirement(name = "bearer")
public class PharmaMlController {

    private final PharmaMlService service;

    @Operation(summary = "Mot de passe et clé enregistrés pour chaque répartiteur (jamais leur valeur)")
    @GetMapping("/config")
    public Map<String, Map<String, Boolean>> config() {
        return service.config();
    }

    @Operation(summary = "Enregistre le mot de passe et la clé de cryptage d'un répartiteur (chiffrés)")
    @PutMapping("/config/{supplierId}")
    public Map<String, Map<String, Boolean>> saveSecrets(@PathVariable java.util.UUID supplierId, @Valid @RequestBody PharmaMlService.SecretInput in) {
        return service.saveSecrets(supplierId, in);
    }

    @Operation(summary = "Codes des articles chez un répartiteur (product_id -> code)")
    @GetMapping("/codes")
    public Map<String, String> codes(@org.springframework.web.bind.annotation.RequestParam java.util.UUID supplierId) {
        return service.codes(supplierId);
    }

    @Operation(summary = "Disponibilité, commande ou test de connexion, envoyés au serveur du répartiteur")
    @PostMapping("/send")
    public PharmaMlService.SendResponse send(@Valid @RequestBody PharmaMlService.SendRequest req) {
        return service.send(req);
    }
}
