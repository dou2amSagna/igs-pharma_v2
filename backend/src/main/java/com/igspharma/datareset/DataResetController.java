package com.igspharma.datareset;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Administration › Réinitialiser les données : le titulaire efface ses données d'essai (ventes, caisses, commandes,
 * BL, stock...) avant son inventaire de démarrage ; tout est archivé et restaurable, en tout ou en partie, pendant la
 * durée de conservation. Droit « Remise à zéro du stock » et profil titulaire exigés, mot de passe redemandé.
 */
@Tag(name = "Réinitialisation des données", description = "Remise à zéro des données d'essai, archivée et restaurable")
@RestController
@RequestMapping("/api/v1/data-reset")
@PreAuthorize("hasAuthority('PERM_stock:reset')")
@RequiredArgsConstructor
public class DataResetController {

    private final DataResetService service;

    @Operation(summary = "Ce que chaque groupe effacerait (chiffres clés), ce qui l'empêche, et les archives")
    @GetMapping
    public DataResetService.Overview overview() {
        return service.overview();
    }

    @Operation(summary = "Réinitialiser les groupes cochés : données archivées puis retirées (mot de passe du titulaire)")
    @PostMapping
    public DataResetService.ArchiveView reset(@Valid @RequestBody DataResetService.ResetRequest req) {
        return service.reset(req);
    }

    @Operation(summary = "Restaurer tout ou partie d'une archive de réinitialisation (mot de passe du titulaire)")
    @PostMapping("/{id}/restore")
    public DataResetService.ArchiveView restore(@PathVariable UUID id, @Valid @RequestBody DataResetService.RestoreRequest req) {
        return service.restore(id, req);
    }
}
