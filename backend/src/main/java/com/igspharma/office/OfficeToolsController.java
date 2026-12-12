package com.igspharma.office;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Outils de l'officine : documents enregistrés (position, papier à en-tête, lettres, signature, Pharma ML) et cartes
 * (recherche d'adresse, adresse d'un point, itinéraire par la route) pour l'écran « Position de la pharmacie ».
 * Lecture commune à toute l'équipe (sauf signature et Pharma ML, contrôlés par le service).
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Outils de l'officine", description = "Position, assistance administrative et Pharma ML")
@SecurityRequirement(name = "bearer")
public class OfficeToolsController {

    private final OfficeDocumentService documents;
    private final GeoService geo;

    @Operation(summary = "Document de l'officine (position, letterhead, letters, signature, pharmaml)")
    @GetMapping("/office/documents/{kind}")
    public OfficeDocumentService.DocumentView document(@PathVariable String kind) {
        return documents.get(kind);
    }

    @Operation(summary = "Enregistre un document (version lue obligatoire pour ne rien écraser)")
    @PreAuthorize("hasAuthority('PERM_settings:write') or hasAuthority('PERM_rx:validate') or hasAuthority('PERM_purchase:manage')")
    @PutMapping("/office/documents/{kind}")
    public OfficeDocumentService.DocumentView save(@PathVariable String kind, @Valid @RequestBody OfficeDocumentService.SaveRequest req) {
        return documents.save(kind, req);
    }

    @Operation(summary = "Itinéraire par la route (OSRM, données OpenStreetMap) : from et to au format lat,lng")
    @GetMapping("/geo/route")
    public GeoService.Route route(@RequestParam String from, @RequestParam String to, @RequestParam(defaultValue = "car") String mode) {
        return geo.route(from, to, mode);
    }

    @Operation(summary = "Recherche d'une adresse ou d'un lieu (Nominatim)")
    @GetMapping("/geo/search")
    public List<GeoService.Place> search(@RequestParam String q, @RequestParam(required = false) String near) {
        return geo.search(q, near);
    }

    @Operation(summary = "Adresse d'un point (Nominatim)")
    @GetMapping("/geo/reverse")
    public Map<String, Object> reverse(@RequestParam double lat, @RequestParam double lng) {
        GeoService.Place p = geo.reverse(lat, lng);
        return p == null ? Map.of() : Map.of("place", p);
    }
}
