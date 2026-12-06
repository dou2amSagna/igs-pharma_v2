package com.igspharma.scanner;

import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Caisse : appairage d'un ou plusieurs téléphones qui servent de lecteur de codes-barres. */
@Tag(name = "Scanner mobile", description = "Téléphone relié à la caisse par QR code : les boîtes scannées arrivent dans le panier")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/scanner/pairings")
@RequiredArgsConstructor
@PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_inventory:count')")
public class ScannerController {

    private final ScannerService scanner;

    @Operation(summary = "Créer un appairage : jeton du QR, code à 6 chiffres (10 min) et clé du flux temps réel")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ScannerService.PairResponse pair() {
        return scanner.pair(CurrentUser.id(), CurrentUser.name());
    }

    @Operation(summary = "Nouveau code à 6 chiffres (les téléphones déjà reliés restent connectés)")
    @PostMapping("/{token}/code")
    public ScannerService.CodeResponse code(@PathVariable String token) {
        return scanner.newCode(token);
    }

    @Operation(summary = "Déconnecter un téléphone")
    @DeleteMapping("/{token}/phones/{phoneId}")
    public ScannerService.PhonesResponse removePhone(@PathVariable String token, @PathVariable String phoneId) {
        return scanner.removePhone(token, phoneId);
    }

    @Operation(summary = "Fermer l'appairage (tous les téléphones sont déconnectés)")
    @DeleteMapping("/{token}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void close(@PathVariable String token) {
        scanner.close(token);
    }
}
