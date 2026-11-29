package com.igspharma.customfield;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/settings/custom-fields")
@RequiredArgsConstructor
@Tag(name = "Champs personnalisés", description = "Champs propres à la pharmacie sur les fiches articles")
@SecurityRequirement(name = "bearer")
public class CustomFieldController {

    private final CustomFieldService service;

    @Operation(summary = "Champs personnalisés des articles")
    @GetMapping
    @PreAuthorize("hasAnyAuthority('PERM_catalog:read','PERM_settings:write')")
    public List<CustomFieldService.FieldResponse> list() {
        return service.list();
    }

    @Operation(summary = "Créer un champ (TEXT, NUMBER, DATE, BOOLEAN, LIST)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public CustomFieldService.FieldResponse create(@Valid @RequestBody CustomFieldService.FieldRequest req) {
        return service.create(req);
    }

    @Operation(summary = "Modifier un champ (libellé, valeurs, obligatoire, recherche, activation)")
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public CustomFieldService.FieldResponse update(@PathVariable UUID id,
                                                   @Valid @RequestBody CustomFieldService.FieldRequest req) {
        return service.update(id, req);
    }
}
