package com.igspharma.pos.web;

import com.igspharma.common.api.PageResponse;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.CustomerCreditCorrectionService;
import com.igspharma.pos.CustomerCreditService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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

@Tag(name = "Caisse - Clients et tiers payant", description = "Clients, bons / moratoires, IPM / assurances / mutuelles, adhérents, règlements")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService service;
    private final CustomerCreditService credits;
    private final CustomerCreditCorrectionService creditCorrections;

    // -------------------------------------------------------------- clients

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @GetMapping("/customers")
    public PageResponse<AccountService.CustomerResponse> customers(@RequestParam(required = false) String q,
                                                                   @RequestParam(required = false) Boolean active,
                                                                   @RequestParam(defaultValue = "0") int page,
                                                                   @RequestParam(defaultValue = "30") int size) {
        return service.searchCustomers(q, active, PageRequest.of(page, Math.min(size, 100), Sort.by("name")));
    }

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @GetMapping("/customers/{id}")
    public AccountService.CustomerResponse customer(@PathVariable UUID id) {
        return service.getCustomer(id);
    }

    @Operation(summary = "Créer un client (le plafond de crédit exige credit:manage)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @PostMapping("/customers")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountService.CustomerResponse createCustomer(@Valid @RequestBody AccountService.CustomerRequest req) {
        return service.saveCustomer(null, req, CurrentUser.has("credit:manage"));
    }

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @PutMapping("/customers/{id}")
    public AccountService.CustomerResponse updateCustomer(@PathVariable UUID id, @Valid @RequestBody AccountService.CustomerRequest req) {
        return service.saveCustomer(id, req, CurrentUser.has("credit:manage"));
    }

    @Operation(summary = "Relevé de compte client (bons, règlements, avoirs)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @GetMapping("/customers/{id}/statement")
    public AccountService.Statement customerStatement(@PathVariable UUID id) {
        return service.statement(AccountType.CUSTOMER, id);
    }

    @Operation(summary = "Remboursement d'un crédit client / règlement d'un bon (en espèces : entre dans la session de caisse ; "
            + "Wave, Orange Money... : rattaché à la session ouverte)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @PostMapping("/customers/{id}/payments")
    public AccountService.Statement payCustomer(@PathVariable UUID id, @Valid @RequestBody AccountService.PaymentRequest req) {
        return service.pay(AccountType.CUSTOMER, id, req, SellerContext.current(null));
    }

    @Operation(summary = "Ajuster le solde d'un client (oubli, erreur, geste commercial) : montant signé, motif obligatoire, "
            + "titulaire prévenu")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @PostMapping("/customers/{id}/adjustments")
    public AccountService.Statement adjustCustomer(@PathVariable UUID id,
                                                   @Valid @RequestBody CustomerCreditCorrectionService.AdjustRequest req) {
        return creditCorrections.adjust(id, req);
    }

    @Operation(summary = "Modifier un versement du client (montant, mode, référence) ; sa caisse clôturée est recalculée")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @PutMapping("/customers/{id}/payments/{movementId}")
    public AccountService.Statement updateCustomerPayment(@PathVariable UUID id, @PathVariable UUID movementId,
                                                          @Valid @RequestBody CustomerCreditCorrectionService.PaymentUpdate req) {
        return creditCorrections.updatePayment(id, movementId, req);
    }

    @Operation(summary = "Supprimer un versement du client (saisi par erreur) ; sa caisse clôturée est recalculée")
    @PreAuthorize("hasAuthority('PERM_cash:validate')")
    @PostMapping("/customers/{id}/payments/{movementId}/delete")
    public AccountService.Statement deleteCustomerPayment(@PathVariable UUID id, @PathVariable UUID movementId,
                                                          @Valid @RequestBody CustomerCreditCorrectionService.DeleteRequest req) {
        return creditCorrections.deletePayment(id, movementId, req);
    }

    @Operation(summary = "Crédits clients : clients à crédit (plafond accordé) ou avec un solde, dettes, ancienneté, "
            + "remboursements du mois")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @GetMapping("/customer-credits")
    public CustomerCreditService.CreditOverview customerCredits() {
        return credits.overview();
    }

    @Operation(summary = "Crédit d'un client : ventes à crédit restant à payer (les plus anciennes remboursées d'abord) et relevé")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @GetMapping("/customers/{id}/credit")
    public CustomerCreditService.CreditDetail customerCredit(@PathVariable UUID id) {
        return credits.detail(id);
    }

    // -------------------------------------------------------- tiers payants

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @GetMapping("/third-party-payers")
    public List<AccountService.PayerResponse> payers() {
        return service.listPayers();
    }

    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    @PostMapping("/third-party-payers")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountService.PayerResponse createPayer(@Valid @RequestBody AccountService.PayerRequest req) {
        return service.savePayer(null, req);
    }

    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    @PutMapping("/third-party-payers/{id}")
    public AccountService.PayerResponse updatePayer(@PathVariable UUID id, @Valid @RequestBody AccountService.PayerRequest req) {
        return service.savePayer(id, req);
    }

    @Operation(summary = "Adhérents d'un tiers payant (recherche par nom ou matricule)")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @GetMapping("/third-party-payers/{payerId}/members")
    public PageResponse<AccountService.MemberResponse> members(@PathVariable UUID payerId, @RequestParam(required = false) String q,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "30") int size) {
        return service.searchMembers(payerId, q, PageRequest.of(page, Math.min(size, 100)));
    }

    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_credit:manage')")
    @PostMapping("/third-party-payers/{payerId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountService.MemberResponse createMember(@PathVariable UUID payerId, @Valid @RequestBody AccountService.MemberRequest req) {
        return service.saveMember(payerId, null, req);
    }

    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    @PutMapping("/third-party-payers/{payerId}/members/{id}")
    public AccountService.MemberResponse updateMember(@PathVariable UUID payerId, @PathVariable UUID id,
                                                      @Valid @RequestBody AccountService.MemberRequest req) {
        return service.saveMember(payerId, id, req);
    }

    @Operation(summary = "Relevé du tiers payant (parts dues, versements reçus)")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    @GetMapping("/third-party-payers/{id}/statement")
    public AccountService.Statement payerStatement(@PathVariable UUID id) {
        return service.statement(AccountType.PAYER, id);
    }

    @Operation(summary = "Versement reçu d'un tiers payant")
    @PreAuthorize("hasAuthority('PERM_credit:manage')")
    @PostMapping("/third-party-payers/{id}/payments")
    public AccountService.Statement payPayer(@PathVariable UUID id, @Valid @RequestBody AccountService.PaymentRequest req) {
        return service.pay(AccountType.PAYER, id, req, SellerContext.current(null));
    }
}
