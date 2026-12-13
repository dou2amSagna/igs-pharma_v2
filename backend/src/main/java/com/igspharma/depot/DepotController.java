package com.igspharma.depot;

import com.igspharma.depot.DepotService.AdjustRequest;
import com.igspharma.depot.DepotService.CloseRequest;
import com.igspharma.depot.DepotService.DepotRequest;
import com.igspharma.depot.DepotService.ExpenseRequest;
import com.igspharma.depot.DepotService.OpenRequest;
import com.igspharma.depot.DepotService.ReasonRequest;
import com.igspharma.depot.DepotService.ReceiveRequest;
import com.igspharma.depot.DepotService.RemittanceRequest;
import com.igspharma.depot.DepotService.SaleRequest;
import com.igspharma.depot.DepotService.TransferRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Dépôts. Le titulaire ({@code depot:manage}) voit et gère tous les dépôts ; le gérant ({@code depot:operate}) n'accède
 * qu'au sien : le contrôle fin (dépôt de l'utilisateur, actions réservées au titulaire) est fait par le service.
 */
@RestController
@RequestMapping("/api/v1/depots")
@PreAuthorize("hasAnyAuthority('PERM_depot:manage', 'PERM_depot:operate')")
@RequiredArgsConstructor
public class DepotController {

    private final DepotService depots;

    @GetMapping("/me")
    public DepotService.Me me() {
        return depots.me();
    }

    @GetMapping
    public List<DepotService.DepotCard> list() {
        return depots.list();
    }

    @GetMapping("/pending")
    public DepotService.Pending pending() {
        return depots.pending();
    }

    @GetMapping("/candidates")
    public List<DepotService.Candidate> candidates() {
        return depots.candidates();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DepotService.Depot create(@Valid @RequestBody DepotRequest req) {
        return depots.create(req);
    }

    @GetMapping("/{id}")
    public DepotService.Depot get(@PathVariable UUID id) {
        return depots.get(id);
    }

    @PutMapping("/{id}")
    public DepotService.Depot update(@PathVariable UUID id, @Valid @RequestBody DepotRequest req) {
        return depots.update(id, req);
    }

    @GetMapping("/{id}/overview")
    public DepotService.Stats overview(@PathVariable UUID id,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {
        return depots.overview(id, from);
    }

    @GetMapping("/{id}/stock")
    public List<DepotService.StockRow> stock(@PathVariable UUID id) {
        return depots.stock(id);
    }

    @PostMapping("/{id}/stock/adjust")
    public List<DepotService.StockRow> adjust(@PathVariable UUID id, @Valid @RequestBody AdjustRequest req) {
        return depots.adjust(id, req);
    }

    // ---------------------------------------------------------------- transferts

    @GetMapping("/transfers")
    public List<DepotService.Transfer> transfers(@RequestParam(required = false) UUID depotId,
                                                 @RequestParam(defaultValue = "200") int limit) {
        return depots.transfers(depotId, limit);
    }

    @GetMapping("/transfers/{transferId}")
    public DepotService.Transfer transfer(@PathVariable UUID transferId) {
        return depots.transfer(transferId);
    }

    @PostMapping("/{id}/transfers/send")
    @ResponseStatus(HttpStatus.CREATED)
    public DepotService.Transfer send(@PathVariable UUID id, @Valid @RequestBody TransferRequest req) {
        return depots.send(id, req);
    }

    @PostMapping("/{id}/transfers/request")
    @ResponseStatus(HttpStatus.CREATED)
    public DepotService.Transfer request(@PathVariable UUID id, @Valid @RequestBody TransferRequest req) {
        return depots.request(id, req);
    }

    @PostMapping("/{id}/transfers/return")
    @ResponseStatus(HttpStatus.CREATED)
    public DepotService.Transfer giveBack(@PathVariable UUID id, @Valid @RequestBody TransferRequest req) {
        return depots.giveBack(id, req);
    }

    @PostMapping("/transfers/{transferId}/receive")
    public DepotService.Transfer receive(@PathVariable UUID transferId, @Valid @RequestBody(required = false) ReceiveRequest req) {
        return depots.receive(transferId, req);
    }

    @PostMapping("/transfers/{transferId}/cancel")
    public DepotService.Transfer cancel(@PathVariable UUID transferId, @Valid @RequestBody(required = false) ReasonRequest req) {
        return depots.cancel(transferId, req);
    }

    // ---------------------------------------------------------------- caisse, ventes

    @GetMapping("/{id}/session")
    public DepotService.Session session(@PathVariable UUID id) {
        return depots.currentSession(id);
    }

    @GetMapping("/{id}/sessions")
    public List<DepotService.Session> sessions(@PathVariable UUID id) {
        return depots.sessions(id);
    }

    @PostMapping("/{id}/session/open")
    public DepotService.Session open(@PathVariable UUID id, @Valid @RequestBody OpenRequest req) {
        return depots.open(id, req);
    }

    @PostMapping("/{id}/session/close")
    public DepotService.Session close(@PathVariable UUID id, @Valid @RequestBody CloseRequest req) {
        return depots.close(id, req);
    }

    @GetMapping("/{id}/sales")
    public List<DepotService.Sale> sales(@PathVariable UUID id,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return depots.sales(id, from, to);
    }

    @PostMapping("/{id}/sales")
    @ResponseStatus(HttpStatus.CREATED)
    public DepotService.Sale sell(@PathVariable UUID id, @Valid @RequestBody SaleRequest req) {
        return depots.sell(id, req);
    }

    @PostMapping("/sales/{saleId}/void")
    public DepotService.Sale voidSale(@PathVariable UUID saleId, @Valid @RequestBody ReasonRequest req) {
        return depots.voidSale(saleId, req);
    }

    // ---------------------------------------------------------------- dépenses, versements, journal

    @GetMapping("/{id}/expenses")
    public List<DepotService.Expense> expenses(@PathVariable UUID id) {
        return depots.expenses(id);
    }

    @PostMapping("/{id}/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public DepotService.Expense expense(@PathVariable UUID id, @Valid @RequestBody ExpenseRequest req) {
        return depots.expense(id, req);
    }

    @GetMapping("/remittances")
    public List<DepotService.Remittance> remittances(@RequestParam(required = false) UUID depotId) {
        return depots.remittances(depotId);
    }

    @PostMapping("/{id}/remittances")
    @ResponseStatus(HttpStatus.CREATED)
    public DepotService.Remittance remit(@PathVariable UUID id, @Valid @RequestBody RemittanceRequest req) {
        return depots.remit(id, req);
    }

    @PostMapping("/remittances/{remittanceId}/confirm")
    public DepotService.Remittance confirm(@PathVariable UUID remittanceId) {
        return depots.confirm(remittanceId);
    }

    @GetMapping("/{id}/journal")
    public List<DepotService.JournalEntry> journal(@PathVariable UUID id) {
        return depots.journal(id);
    }
}
