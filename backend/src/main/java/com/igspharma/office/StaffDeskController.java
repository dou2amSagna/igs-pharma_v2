package com.igspharma.office;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Direction / RH : demandes du personnel et notes de service. */
@RestController
@RequestMapping("/api/v1/staff-desk")
@RequiredArgsConstructor
@Tag(name = "Demandes du personnel", description = "Demandes adressées à la direction depuis Mon espace, notes de service")
@SecurityRequirement(name = "bearer")
public class StaffDeskController {

    private final StaffDeskService service;

    @GetMapping("/requests")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<StaffDeskService.StaffRequestRow> requests(@RequestParam(required = false) String status) {
        return service.requests(status);
    }

    @Operation(summary = "Répondre à une demande et changer son état (le salarié est prévenu)")
    @PutMapping("/requests/{id}")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public StaffDeskService.StaffRequestRow reply(@PathVariable UUID id, @Valid @RequestBody StaffDeskService.StaffRequestReply req) {
        return service.reply(id, req);
    }

    @GetMapping("/notes")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<StaffDeskService.NoteRow> notes() {
        return service.notes();
    }

    @Operation(summary = "Publier une note de service (tout le personnel est prévenu dans l'application)")
    @PostMapping("/notes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public StaffDeskService.NoteRow create(@Valid @RequestBody StaffDeskService.NoteRequest req) {
        return service.createNote(req);
    }

    @PutMapping("/notes/{id}")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public StaffDeskService.NoteRow update(@PathVariable UUID id, @Valid @RequestBody StaffDeskService.NoteRequest req) {
        return service.updateNote(id, req);
    }

    @DeleteMapping("/notes/{id}")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public Map<String, Object> delete(@PathVariable UUID id) {
        service.deleteNote(id);
        return Map.of("ok", true);
    }
}
