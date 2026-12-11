package com.igspharma.supervision;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signal de présence du poste : tout utilisateur connecté, il ne décrit que son propre poste (RLS). La réponse porte
 * l'ordre éventuel de la supervision (message, fermeture de session, verrouillage).
 */
@RestController
@RequestMapping("/api/v1/workstation")
@RequiredArgsConstructor
@Tag(name = "Supervision", description = "État des postes, prise en main à distance, caméras de la pharmacie")
@SecurityRequirement(name = "bearer")
public class WorkstationController {

    private final SupervisionService service;

    @Operation(summary = "Signal du poste (toutes les 20 s) : état et ordre en attente")
    @PostMapping("/heartbeat")
    public SupervisionService.HeartbeatResponse heartbeat(@Valid @RequestBody SupervisionService.Heartbeat hb, HttpServletRequest request) {
        return service.heartbeat(hb, request.getRemoteAddr());
    }
}
