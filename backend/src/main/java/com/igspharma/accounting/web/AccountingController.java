package com.igspharma.accounting.web;

import com.igspharma.accounting.AccountingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/accounting")
@RequiredArgsConstructor
@Tag(name = "Comptabilité", description = "SYSCOHADA : journaux automatiques, écritures diverses, grand livre, balance, états, TVA")
@SecurityRequirement(name = "bearer")
public class AccountingController {

    private static final String READ = "hasAnyAuthority('PERM_finance:read','PERM_finance:write')";
    private static final String WRITE = "hasAuthority('PERM_finance:write')";

    public record AccountRequest(String code, String label, Boolean active) {
    }

    public record LockRequest(LocalDate date) {
    }

    public record ReasonRequest(String reason) {
    }

    private final AccountingService service;

    @GetMapping("/chart")
    @PreAuthorize(READ)
    public AccountingService.Chart chart() {
        return service.chart();
    }

    @PostMapping("/chart")
    @PreAuthorize(WRITE)
    public void saveAccount(@RequestBody AccountRequest r) {
        service.saveAccount(r.code(), r.label(), !Boolean.FALSE.equals(r.active()));
    }

    @Operation(summary = "Comptes des écritures automatiques (plan SYSCOHADA modifiable)")
    @GetMapping("/plan")
    @PreAuthorize(READ)
    public Map<String, String> plan() {
        return service.plan();
    }

    @PutMapping("/plan")
    @PreAuthorize(WRITE)
    public Map<String, String> savePlan(@RequestBody Map<String, String> plan) {
        return service.savePlan(plan);
    }

    @Operation(summary = "Journal : écritures automatiques, paie et écritures manuelles de la période")
    @GetMapping("/journal")
    @PreAuthorize(READ)
    public AccountingService.Journal journal(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String journal, @RequestParam(required = false) String account,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean perSale) {
        return service.journal(from, to, journal, account, q, perSale);
    }

    @GetMapping("/ledger")
    @PreAuthorize(READ)
    public AccountingService.Ledger ledger(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam String account) {
        return service.ledger(from, to, account);
    }

    @GetMapping("/balance")
    @PreAuthorize(READ)
    public AccountingService.Balance balance(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.balance(from, to);
    }

    @Operation(summary = "Compte de résultat et bilan simplifiés")
    @GetMapping("/statements")
    @PreAuthorize(READ)
    public AccountingService.Statements statements(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.statements(from, to);
    }

    @Operation(summary = "Écriture diverse (équilibrée, hors période verrouillée)")
    @PostMapping("/entries")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(WRITE)
    public Map<String, UUID> saveEntry(@Valid @RequestBody AccountingService.EntryRequest r) {
        return Map.of("id", service.saveEntry(r));
    }

    @PostMapping("/entries/{id}/cancel")
    @PreAuthorize(WRITE)
    public void cancelEntry(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r) {
        service.cancelEntry(id, r == null ? null : r.reason());
    }

    @Operation(summary = "Verrouiller la période (aucune écriture manuelle jusqu'à cette date ; vide = déverrouiller)")
    @PutMapping("/lock")
    @PreAuthorize(WRITE)
    public Map<String, Object> lock(@RequestBody LockRequest r) {
        LocalDate d = service.lock(r.date());
        return d == null ? Map.of() : Map.of("lockDate", d);
    }

    @Operation(summary = "Déclaration mensuelle de TVA")
    @GetMapping("/vat-declaration")
    @PreAuthorize(READ)
    public AccountingService.VatDeclaration vat(@RequestParam(required = false) String month,
                                                @RequestParam(required = false) Long previousCredit) {
        return service.vat(month, previousCredit);
    }

    @GetMapping("/documents")
    @PreAuthorize(READ)
    public List<AccountingService.DocView> docs() {
        return service.docs();
    }

    @PostMapping("/documents")
    @PreAuthorize(WRITE)
    public Map<String, UUID> saveDoc(@Valid @RequestBody AccountingService.DocRequest r) {
        return Map.of("id", service.saveDoc(r));
    }

    @DeleteMapping("/documents/{id}")
    @PreAuthorize(WRITE)
    public void deleteDoc(@PathVariable UUID id) {
        service.deleteDoc(id);
    }
}
