package com.igspharma.finance.web;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.documents.PurchasingDocumentService;
import com.igspharma.finance.FinanceDtos;
import com.igspharma.finance.FinanceReportService;
import com.igspharma.finance.OpeningBalanceService;
import com.igspharma.finance.PayablesService;
import com.igspharma.finance.PayerBillingService;
import com.igspharma.finance.TreasuryService;
import com.igspharma.finance.domain.FinanceEnums.ExpenseStatus;
import com.igspharma.finance.domain.FinanceEnums.SupplierInvoiceStatus;
import com.igspharma.media.MediaService;
import com.igspharma.pos.SellerContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Finance", description = "Dépenses, banque, chèques, factures fournisseurs, bordereaux tiers payant, recette "
        + "corrigée, résumé financier, journaux comptables, soldes d'ouverture")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/finance")
@RequiredArgsConstructor
public class FinanceController {

    private static final String READ = "hasAnyAuthority('PERM_finance:read','PERM_finance:write')";
    private static final String WRITE = "hasAuthority('PERM_finance:write')";

    private final TreasuryService treasury;
    private final PayablesService payables;
    private final com.igspharma.finance.SupplierSettlementService settlements;
    private final PayerBillingService payerBilling;
    private final FinanceReportService reports;
    private final OpeningBalanceService openings;
    private final PurchasingDocumentService documents;
    private final MediaService media;
    private final com.igspharma.finance.FinancialStatementService statements;

    // ------------------------------------------------------------- dépenses

    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_finance:write','PERM_cash:session')")
    @GetMapping("/expense-categories")
    public List<FinanceDtos.CategoryResponse> categories() {
        return treasury.listCategories();
    }

    @PreAuthorize(WRITE)
    @PostMapping("/expense-categories")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.CategoryResponse createCategory(@Valid @RequestBody FinanceDtos.CategoryRequest req) {
        return treasury.saveCategory(null, req);
    }

    @PreAuthorize(WRITE)
    @PutMapping("/expense-categories/{id}")
    public FinanceDtos.CategoryResponse updateCategory(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.CategoryRequest req) {
        return treasury.saveCategory(id, req);
    }

    @Operation(summary = "Enregistrer une dépense (petite dépense en caisse : le caissier avec sa session ouverte)")
    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_cash:session')")
    @PostMapping("/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.ExpenseResponse createExpense(@Valid @RequestBody FinanceDtos.ExpenseRequest req) {
        SellerContext user = SellerContext.current(null);
        if (!user.has("finance:write") && !req.paidFrom().drawer()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Seules les petites dépenses en caisse sont autorisées à ce profil");
        }
        return treasury.createExpense(req, user);
    }

    @Operation(summary = "Joindre une pièce justificative (photo ou PDF) ; renvoie l'identifiant du média")
    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_cash:session')")
    @PostMapping(value = "/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public MediaService.MediaInfo attachment(@RequestPart("file") MultipartFile file) {
        if (!MediaService.DOCUMENT_TYPES.contains(file.getContentType())) {
            throw new ApiException(ErrorCode.BAD_FILE, "PDF ou image attendu");
        }
        return media.store(file, "FINANCE", null, false);
    }

    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_cash:session')")
    @PostMapping("/expenses/{id}/cancel")
    public FinanceDtos.ExpenseResponse cancelExpense(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.CancelRequest req) {
        return treasury.cancelExpense(id, req.reason(), SellerContext.current(null));
    }

    @PreAuthorize(READ)
    @GetMapping("/expenses")
    public PageResponse<FinanceDtos.ExpenseResponse> expenses(
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) ExpenseStatus status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return treasury.searchExpenses(categoryId, from, to, status, PageRequest.of(page, Math.min(size, 200)));
    }

    // ---------------------------------------------------------------- banque

    @PreAuthorize(READ)
    @GetMapping("/bank-accounts")
    public List<FinanceDtos.BankAccountResponse> bankAccounts() {
        return treasury.listAccounts();
    }

    @PreAuthorize(WRITE)
    @PostMapping("/bank-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.BankAccountResponse createAccount(@Valid @RequestBody FinanceDtos.BankAccountRequest req) {
        return treasury.saveAccount(null, req);
    }

    @PreAuthorize(WRITE)
    @PutMapping("/bank-accounts/{id}")
    public FinanceDtos.BankAccountResponse updateAccount(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.BankAccountRequest req) {
        return treasury.saveAccount(id, req);
    }

    @Operation(summary = "Versement (recette, ristourne, remboursement de prêt, mise en place, groupe), retrait, frais, virement")
    @PreAuthorize(WRITE)
    @PostMapping("/bank-accounts/{id}/operations")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.BankTransactionResponse operation(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.BankOperationRequest req) {
        return treasury.operation(id, req);
    }

    @PreAuthorize(READ)
    @GetMapping("/bank-accounts/{id}/transactions")
    public PageResponse<FinanceDtos.BankTransactionResponse> transactions(@PathVariable UUID id,
                                                                          @RequestParam(defaultValue = "0") int page,
                                                                          @RequestParam(defaultValue = "50") int size) {
        return treasury.transactions(id, PageRequest.of(page, Math.min(size, 200)));
    }

    @PreAuthorize(WRITE)
    @PostMapping("/bank-accounts/{id}/cheque-books")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.ChequeBookResponse addChequeBook(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.ChequeBookRequest req) {
        return treasury.addChequeBook(id, req);
    }

    @PreAuthorize(READ)
    @GetMapping("/bank-accounts/{id}/cheque-books")
    public List<FinanceDtos.ChequeBookResponse> chequeBooks(@PathVariable UUID id) {
        return treasury.chequeBooks(id);
    }

    @PreAuthorize(READ)
    @GetMapping("/bank-accounts/{id}/cheques")
    public List<FinanceDtos.ChequeResponse> cheques(@PathVariable UUID id) {
        return treasury.cheques(id);
    }

    @PreAuthorize(WRITE)
    @PostMapping("/bank-accounts/{id}/cheques")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.ChequeResponse issueCheque(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.ChequeRequest req) {
        return treasury.issueCheque(id, req);
    }

    @PreAuthorize(WRITE)
    @PostMapping("/cheques/{id}/cash")
    public FinanceDtos.ChequeResponse cashCheque(@PathVariable UUID id,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return treasury.cashCheque(id, date);
    }

    @PreAuthorize(WRITE)
    @PostMapping("/cheques/{id}/cancel")
    public FinanceDtos.ChequeResponse cancelCheque(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.CancelRequest req) {
        return treasury.cancelCheque(id, req.reason());
    }

    // ------------------------------------------------------ factures fournisseurs

    @Operation(summary = "Enregistrer une facture fournisseur et la rapprocher des BL de la période")
    @PreAuthorize(WRITE)
    @PostMapping("/supplier-invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.SupplierInvoiceResponse createInvoice(@Valid @RequestBody FinanceDtos.SupplierInvoiceRequest req) {
        return payables.create(req);
    }

    @PreAuthorize(READ)
    @GetMapping("/supplier-invoices")
    public PageResponse<FinanceDtos.SupplierInvoiceResponse> invoices(@RequestParam(required = false) UUID supplierId,
                                                                      @RequestParam(required = false) SupplierInvoiceStatus status,
                                                                      @RequestParam(defaultValue = "0") int page,
                                                                      @RequestParam(defaultValue = "30") int size) {
        return payables.search(supplierId, status, PageRequest.of(page, Math.min(size, 100)));
    }

    @PreAuthorize(READ)
    @GetMapping("/supplier-invoices/{id}")
    public FinanceDtos.SupplierInvoiceResponse invoice(@PathVariable UUID id) {
        return payables.get(id);
    }

    @Operation(summary = "Régler une facture (espèces, chèque émis, virement, mobile money)")
    @PreAuthorize(WRITE)
    @PostMapping("/supplier-invoices/{id}/payments")
    public FinanceDtos.SupplierInvoiceResponse payInvoice(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.SupplierPaymentRequest req) {
        return payables.pay(id, req);
    }

    @Operation(summary = "Corriger la TVA (le TTC ne change pas), le n° ou l'échéance d'une facture fournisseur")
    @PreAuthorize(WRITE)
    @PatchMapping("/supplier-invoices/{id}")
    public FinanceDtos.SupplierInvoiceEditResponse editInvoice(@PathVariable UUID id,
                                                               @Valid @RequestBody FinanceDtos.SupplierInvoiceEditRequest req) {
        return payables.edit(id, req);
    }

    @PreAuthorize(WRITE)
    @PostMapping("/supplier-invoices/{id}/cancel")
    public FinanceDtos.SupplierInvoiceResponse cancelInvoice(@PathVariable UUID id) {
        return payables.cancel(id);
    }

    // ------------------------------------------- règlements groupés (facture récapitulative)

    @Operation(summary = "Régler en une fois les BL et factures d'un fournisseur (facture récapitulative, tout ou partie)")
    @PreAuthorize(WRITE)
    @PostMapping("/supplier-settlements")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.SettlementResponse createSettlement(@Valid @RequestBody FinanceDtos.SettlementRequest req) {
        return settlements.create(req);
    }

    @PreAuthorize(READ)
    @GetMapping("/supplier-settlements")
    public PageResponse<FinanceDtos.SettlementResponse> settlements(@RequestParam(required = false) UUID supplierId,
                                                                   @RequestParam(defaultValue = "0") int page,
                                                                   @RequestParam(defaultValue = "30") int size) {
        return settlements.search(supplierId, PageRequest.of(page, Math.min(size, 100)));
    }

    @PreAuthorize(READ)
    @GetMapping("/supplier-settlements/{id}")
    public FinanceDtos.SettlementResponse settlement(@PathVariable UUID id) {
        return settlements.get(id);
    }

    @Operation(summary = "Joindre ou compléter la facture récapitulative du fournisseur")
    @PreAuthorize(WRITE)
    @PostMapping("/supplier-settlements/{id}/document")
    public FinanceDtos.SettlementResponse attachSettlement(@PathVariable UUID id,
                                                           @Valid @RequestBody FinanceDtos.SettlementAttachRequest req) {
        return settlements.attach(id, req);
    }

    @Operation(summary = "Annuler un règlement groupé (paiements retirés, chèque annulé ou virement contre-passé)")
    @PreAuthorize(WRITE)
    @PostMapping("/supplier-settlements/{id}/cancel")
    public FinanceDtos.SettlementResponse cancelSettlement(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.CancelRequest req) {
        return settlements.cancel(id, req.reason());
    }

    @Operation(summary = "Dettes fournisseurs (factures dues, échues, BL non facturés)")
    @PreAuthorize(READ)
    @GetMapping("/supplier-debts")
    public List<FinanceDtos.SupplierDebt> debts() {
        return payables.debts();
    }

    // ------------------------------------------------ bordereaux tiers payant

    @Operation(summary = "Créer le bordereau d'un tiers payant pour une période (ventes non encore facturées)")
    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/payer-invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.PayerInvoiceResponse createPayerInvoice(@Valid @RequestBody FinanceDtos.PayerInvoiceRequest req) {
        return payerBilling.create(req);
    }

    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/payer-invoices")
    public PageResponse<FinanceDtos.PayerInvoiceResponse> payerInvoices(@RequestParam(defaultValue = "0") int page,
                                                                       @RequestParam(defaultValue = "30") int size) {
        return payerBilling.list(PageRequest.of(page, Math.min(size, 100)));
    }

    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/payer-invoices/{id}")
    public FinanceDtos.PayerInvoiceResponse payerInvoice(@PathVariable UUID id) {
        return payerBilling.get(id);
    }

    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/payer-invoices/{id}/pdf")
    public ResponseEntity<byte[]> payerInvoicePdf(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("bordereau-" + id + ".pdf")
                        .build().toString()).body(documents.payerInvoice(id));
    }

    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/payer-invoices/{id}/send")
    public FinanceDtos.PayerInvoiceResponse sendPayerInvoice(@PathVariable UUID id) {
        return payerBilling.send(id);
    }

    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/payer-invoices/{id}/cancel")
    public ResponseEntity<Void> cancelPayerInvoice(@PathVariable UUID id) {
        payerBilling.cancel(id);
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/payer-invoices/{id}/payments")
    public FinanceDtos.PayerInvoiceResponse payPayerInvoice(@PathVariable UUID id, @Valid @RequestBody FinanceDtos.PayerPaymentRequest req) {
        return payerBilling.pay(id, req);
    }

    @Operation(summary = "Rejet d'une ligne par l'organisme (éventuellement reporté sur le client)")
    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/payer-invoices/{id}/lines/{lineId}/reject")
    public FinanceDtos.PayerInvoiceResponse reject(@PathVariable UUID id, @PathVariable UUID lineId,
                                                   @Valid @RequestBody FinanceDtos.RejectRequest req) {
        return payerBilling.reject(id, lineId, req);
    }

    @Operation(summary = "Règlement direct des ventes choisies d'un organisme (bordereau créé et réglé, écart abandonné ou dû)")
    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/payer-settlements")
    @ResponseStatus(HttpStatus.CREATED)
    public FinanceDtos.PayerInvoiceResponse settlePayer(@Valid @RequestBody FinanceDtos.SettleRequest req) {
        return payerBilling.settle(req);
    }

    @Operation(summary = "Annuler un règlement direct : versement contre-passé, ventes de nouveau à régler")
    @PreAuthorize("hasAnyAuthority('PERM_finance:write','PERM_credit:manage')")
    @PostMapping("/payer-settlements/{id}/revert")
    public ResponseEntity<Void> revertSettlement(@PathVariable UUID id, @RequestBody(required = false) Map<String, String> body) {
        payerBilling.revertSettlement(id, body == null ? null : body.get("reason"));
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Ventes en tiers payant d'une période : part de l'organisme, bordereau, réglé, reste")
    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/payer-receivables")
    public List<FinanceDtos.PayerReceivable> payerReceivables(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID payerId) {
        return payerBilling.receivables(from, to, payerId);
    }

    // ------------------------------------------------------------- rapports

    @Operation(summary = "Recette corrigée d'une journée (par caissier et par mode, versements, montants déclarés)")
    @PreAuthorize(READ)
    @GetMapping("/reconciliations/{date}")
    public FinanceDtos.DailyReconciliation reconciliation(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return reports.daily(date);
    }

    @Operation(summary = "Déclarer les montants des relevés (Wave, Orange Money, TPE, banque) pour le rapprochement")
    @PreAuthorize(WRITE)
    @PutMapping("/reconciliations/{date}")
    public FinanceDtos.DailyReconciliation declare(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                   @Valid @RequestBody FinanceDtos.DeclareRequest req) {
        return reports.declare(date, req);
    }

    @Operation(summary = "Résumé financier d'une période (CA, TVA, marge, dépenses, achats, créances, dettes, banque, 12 mois)")
    @PreAuthorize(READ)
    @GetMapping("/summary")
    public FinanceDtos.FinancialSummary summary(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.summary(from, to);
    }

    @Operation(summary = "Résumé financier du mois (month=2026-11) ou de l'année (year=2026) : CA, marges, modes de règlement, "
            + "différés, décaissements, réceptions, trésorerie et courbes")
    @PreAuthorize(READ)
    @GetMapping("/statement")
    public java.util.Map<String, Object> statement(@RequestParam(required = false) java.time.YearMonth month,
                                                   @RequestParam(required = false) Integer year) {
        return statements.statement(month, year == null ? null : java.time.Year.of(year));
    }

    @Operation(summary = "Journal comptable (ventes, achats, dépenses) en CSV ou Excel pour le cabinet comptable")
    @PreAuthorize(READ)
    @GetMapping("/journals/{journal}")
    public ResponseEntity<byte[]> journal(@PathVariable FinanceReportService.Journal journal,
                                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                          @RequestParam(defaultValue = "CSV") String format) {
        FinanceReportService.ExportFile f = reports.journal(journal, from, to, format);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.filename()).build().toString())
                .body(f.content());
    }

    @Operation(summary = "Importer les états financiers d'ouverture (type ; code ; nom ; montant ; date ; nombre)")
    @PreAuthorize(WRITE)
    @PostMapping(value = "/opening-balances/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public FinanceDtos.ImportReport importOpening(@RequestPart("file") MultipartFile file,
                                                  @RequestParam(defaultValue = "true") boolean dryRun) throws IOException {
        return openings.importFile(file.getBytes(), file.getOriginalFilename() == null ? "ouverture.csv"
                : file.getOriginalFilename(), dryRun);
    }
}
