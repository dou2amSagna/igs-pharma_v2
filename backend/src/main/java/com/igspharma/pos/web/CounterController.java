package com.igspharma.pos.web;

import com.igspharma.pos.CounterService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Comptoirs et dispensation", description = "Paniers préparés au comptoir, tickets de préparation")
@SecurityRequirement(name = "bearer")
public class CounterController {

    private final CounterService service;

    @Operation(summary = "Tableau des comptoirs et de leurs paniers en attente")
    @GetMapping("/counters")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public List<CounterService.CounterResponse> board() {
        return service.board();
    }

    @Operation(summary = "Nouveau comptoir : tout vendeur en ajoute un pour servir plusieurs clients en parallèle")
    @PostMapping("/counters")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_pos:sell')")
    public CounterService.CounterResponse create(@Valid @RequestBody CounterService.CounterRequest req) {
        return service.save(null, req);
    }

    @PutMapping("/counters/{id}")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public CounterService.CounterResponse update(@PathVariable UUID id, @Valid @RequestBody CounterService.CounterRequest req) {
        return service.save(id, req);
    }

    @PostMapping("/counters/{id}/status")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CounterService.CounterResponse status(@PathVariable UUID id, @Valid @RequestBody CounterService.StatusRequest req) {
        return service.setStatus(id, req.status());
    }

    @Operation(summary = "Placer (ou transférer) un panier en attente sur ce comptoir ; saleId vide : libérer")
    @PostMapping("/counters/{id}/assign")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CounterService.CounterResponse assign(@PathVariable UUID id, @RequestBody CounterService.AssignRequest req) {
        return service.assign(id, req.saleId());
    }

    @Operation(summary = "File de dispensation (active=true : en attente, en préparation, prêts)")
    @GetMapping("/dispensing-tickets")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public List<CounterService.TicketResponse> tickets(@RequestParam(defaultValue = "true") boolean active) {
        return service.tickets(active);
    }

    @Operation(summary = "Nouveau ticket de préparation (lignes fournies ou reprises de la vente)")
    @PostMapping("/dispensing-tickets")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CounterService.TicketResponse createTicket(@Valid @RequestBody CounterService.TicketRequest req) {
        return service.createTicket(req);
    }

    @PostMapping("/dispensing-tickets/{id}/status")
    @PreAuthorize("hasAuthority('PERM_pos:sell')")
    public CounterService.TicketResponse ticketStatus(@PathVariable UUID id, @Valid @RequestBody CounterService.TicketStatusRequest req) {
        return service.setTicketStatus(id, req.status());
    }
}
