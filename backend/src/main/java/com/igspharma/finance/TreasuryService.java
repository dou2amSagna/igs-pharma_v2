package com.igspharma.finance;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.finance.FinanceDtos.BankAccountRequest;
import com.igspharma.finance.FinanceDtos.BankAccountResponse;
import com.igspharma.finance.FinanceDtos.BankOperationRequest;
import com.igspharma.finance.FinanceDtos.BankTransactionResponse;
import com.igspharma.finance.FinanceDtos.CategoryResponse;
import com.igspharma.finance.FinanceDtos.ChequeResponse;
import com.igspharma.finance.FinanceDtos.ExpenseRequest;
import com.igspharma.finance.FinanceDtos.ExpenseResponse;
import com.igspharma.finance.domain.BankAccount;
import com.igspharma.finance.domain.BankAccountRepository;
import com.igspharma.finance.domain.BankTransaction;
import com.igspharma.finance.domain.BankTransactionRepository;
import com.igspharma.finance.domain.Cheque;
import com.igspharma.finance.domain.ChequeBook;
import com.igspharma.finance.domain.ChequeBookRepository;
import com.igspharma.finance.domain.ChequeRepository;
import com.igspharma.finance.domain.Expense;
import com.igspharma.finance.domain.ExpenseCategory;
import com.igspharma.finance.domain.ExpenseCategoryRepository;
import com.igspharma.finance.domain.ExpenseRepository;
import com.igspharma.finance.domain.FinanceEnums.BankTxType;
import com.igspharma.finance.domain.FinanceEnums.CategoryKind;
import com.igspharma.finance.domain.FinanceEnums.ChequeStatus;
import com.igspharma.finance.domain.FinanceEnums.ExpenseMethod;
import com.igspharma.finance.domain.FinanceEnums.ExpenseStatus;
import com.igspharma.finance.domain.FinanceEnums.PaidFrom;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.PosEnums.CashMovementType;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Trésorerie : catégories et dépenses (petites dépenses prises dans la caisse, dépenses payées par la banque),
 * comptes bancaires et versements (recette, ristourne, remboursement de prêt…), chéquiers et chèques émis.
 */
@Service
@RequiredArgsConstructor
public class TreasuryService {

    record DefaultCategory(String code, String label, CategoryKind kind) {
    }

    static final List<DefaultCategory> DEFAULT_CATEGORIES = List.of(
            new DefaultCategory("LOYER", "Loyer", CategoryKind.OPERATING),
            new DefaultCategory("WOYOFAL", "Électricité (recharge Woyofal)", CategoryKind.ENERGY),
            new DefaultCategory("EAU", "Eau", CategoryKind.OPERATING),
            new DefaultCategory("TELEPHONE", "Téléphone / internet", CategoryKind.OPERATING),
            new DefaultCategory("TRANSPORT", "Transport / coursier", CategoryKind.PETTY),
            new DefaultCategory("FOURNITURES", "Fournitures de bureau", CategoryKind.OPERATING),
            new DefaultCategory("ENTRETIEN", "Entretien / nettoyage", CategoryKind.OPERATING),
            new DefaultCategory("PETITES_DEPENSES", "Petites dépenses", CategoryKind.PETTY),
            new DefaultCategory("SALAIRES", "Salaires et primes", CategoryKind.SALARY),
            new DefaultCategory("IMPOTS", "Impôts et taxes", CategoryKind.TAX),
            new DefaultCategory("FRAIS_BANCAIRES", "Frais bancaires", CategoryKind.BANK),
            new DefaultCategory("ASSURANCE", "Assurances", CategoryKind.OPERATING),
            new DefaultCategory("SECURITE_SOCIALE", "Sécurité sociale (CSS, IPRES)", CategoryKind.SALARY),
            new DefaultCategory("ORDRE", "Cotisation à l'Ordre des pharmaciens", CategoryKind.TAX),
            new DefaultCategory("PRESTATIONS", "Prestations de services", CategoryKind.OPERATING),
            new DefaultCategory("FRAIS_VERSEMENT", "Frais de versement bancaire", CategoryKind.BANK),
            new DefaultCategory("AUTRE", "Autre", CategoryKind.OTHER));

    /** Moyens de paiement qui débitent un compte bancaire. */
    static final Set<ExpenseMethod> BANK_METHODS = Set.of(ExpenseMethod.CARD, ExpenseMethod.CHEQUE, ExpenseMethod.TRANSFER);
    static final Set<ExpenseMethod> MOBILE_METHODS = Set.of(ExpenseMethod.WAVE, ExpenseMethod.ORANGE_MONEY, ExpenseMethod.FREE_MONEY);

    private final ExpenseCategoryRepository categories;
    private final ExpenseRepository expenses;
    private final BankAccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final ChequeBookRepository chequeBooks;
    private final ChequeRepository cheques;
    private final CashSessionRepository sessions;
    private final CashSessionService cashSessions;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    // ============================================================ catégories

    @Transactional
    public void ensureDefaults() {
        if (categories.count() > 0) {
            return;
        }
        int order = 1;
        for (DefaultCategory d : DEFAULT_CATEGORIES) {
            ExpenseCategory c = new ExpenseCategory();
            c.setCode(d.code());
            c.setLabel(d.label());
            c.setKind(d.kind());
            c.setSortOrder(d.code().equals("AUTRE") ? 99 : order++);
            categories.save(c);
        }
    }

    @Transactional(readOnly = true)
    public List<CategoryResponse> listCategories() {
        return categories.findAllByOrderBySortOrderAscLabelAsc().stream().map(TreasuryService::toCategory).toList();
    }

    @Transactional
    public CategoryResponse saveCategory(UUID id, FinanceDtos.CategoryRequest req) {
        ExpenseCategory c = id == null ? new ExpenseCategory()
                : categories.findById(id).orElseThrow(() -> ApiException.notFound("Catégorie"));
        categories.findByCodeIgnoreCase(req.code().trim()).filter(o -> !o.getId().equals(c.getId())).ifPresent(o -> {
            throw new ApiException(ErrorCode.CONFLICT, "Code de catégorie déjà utilisé");
        });
        c.setCode(req.code().trim().toUpperCase());
        c.setLabel(req.label().trim());
        c.setKind(req.kind());
        if (req.active() != null) {
            c.setActive(req.active());
        }
        if (req.sortOrder() != null) {
            c.setSortOrder(req.sortOrder());
        }
        categories.save(c);
        return toCategory(c);
    }

    // ============================================================== dépenses

    @Transactional
    public ExpenseResponse createExpense(ExpenseRequest req, SellerContext user) {
        ExpenseCategory cat = categories.findById(req.categoryId()).filter(ExpenseCategory::isActive)
                .orElseThrow(() -> ApiException.notFound("Catégorie de dépense"));
        if (req.paidFrom().drawer() && req.paymentMethod() != ExpenseMethod.CASH) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Une dépense prise dans la caisse se paie en espèces");
        }
        if (req.paidFrom() == PaidFrom.MOBILE_MONEY && !MOBILE_METHODS.contains(req.paymentMethod())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Dépense prise sur le compte mobile : Wave, Orange Money ou Free Money");
        }
        if (req.paidFrom() == PaidFrom.BANK && (req.bankAccountId() == null || !BANK_METHODS.contains(req.paymentMethod()))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Dépense bancaire : compte et moyen (carte, chèque, virement) requis");
        }
        Expense e = new Expense();
        e.setNumber(numbers.next(DocumentNumberService.DocType.DP));
        e.setExpenseDate(req.expenseDate() == null ? LocalDate.now() : req.expenseDate());
        e.setCategoryId(cat.getId());
        e.setLabel(req.label().trim());
        e.setBeneficiary(req.beneficiary());
        e.setAmount(req.amount());
        e.setVatAmount(req.vatAmount() == null ? 0 : req.vatAmount());
        e.setPaymentMethod(req.paymentMethod());
        e.setPaidFrom(req.paidFrom());
        e.setReference(req.reference());
        e.setEnergyKwh(req.energyKwh());
        e.setAttachmentMediaId(req.attachmentMediaId());
        expenses.save(e);
        switch (req.paidFrom()) {
            case CASH_REGISTER, CASH_FLOAT -> {
                // Petite dépense : sortie d'espèces de la session de caisse ouverte de l'utilisateur
                CashSession s = sessions.findByCashierIdAndStatus(user.userId(), SessionStatus.OPEN)
                        .orElseThrow(() -> new ApiException(ErrorCode.CASH_SESSION_REQUIRED));
                cashSessions.addMovement(s.getId(), new CashSessionService.MovementRequest(CashMovementType.CASH_OUT,
                        e.getAmount(), "Dépense " + e.getNumber() + (req.paidFrom() == PaidFrom.CASH_FLOAT ? " (fond de caisse)" : "")
                                + " : " + e.getLabel()), user);
                e.setSessionId(s.getId());
            }
            case BANK -> {
                BankAccount a = account(req.bankAccountId());
                e.setBankAccountId(a.getId());
                if (req.paymentMethod() == ExpenseMethod.CHEQUE) {
                    Cheque c = issue(a, null, e.getExpenseDate(), e.getBeneficiary() != null ? e.getBeneficiary() : e.getLabel(),
                            e.getAmount(), "Dépense " + e.getNumber(), "EXPENSE", e.getId());
                    e.setChequeId(c.getId());
                } else {
                    bankTx(a, e.getExpenseDate(), BankTxType.EXPENSE, -e.getAmount(), "Dépense " + e.getNumber() + " : "
                            + e.getLabel(), null, null, "EXPENSE", e.getId());
                }
            }
            case MOBILE_MONEY, WORKING_CAPITAL, DEPOSITS, OTHER -> {
                // payée hors tiroir et hors banque (compte Wave de la pharmacie, fond de roulement, versements) :
                // simple enregistrement, l'origine reste lisible dans la liste et dans le journal
            }
        }
        expenses.save(e);
        audit.record("EXPENSE_RECORDED", "Expense", e.getId(), Map.of("number", e.getNumber(), "amount", e.getAmount(),
                "category", cat.getCode(), "paidFrom", e.getPaidFrom().name()));
        return toExpense(e, cat, null);
    }

    /** Annulation : contre-passation en caisse (session encore ouverte) ou en banque. */
    @Transactional
    public ExpenseResponse cancelExpense(UUID id, String reason, SellerContext user) {
        Expense e = expenses.findById(id).orElseThrow(() -> ApiException.notFound("Dépense"));
        if (e.getStatus() == ExpenseStatus.CANCELLED) {
            throw new ApiException(ErrorCode.CONFLICT, "Dépense déjà annulée");
        }
        if (e.getPaidFrom().drawer()) {
            CashSession s = sessions.findById(e.getSessionId()).orElseThrow();
            if (s.getStatus() != SessionStatus.OPEN || !s.getCashierId().equals(user.userId())) {
                throw new ApiException(ErrorCode.CASH_SESSION_STATE, "La session de caisse de cette dépense est clôturée "
                        + "ou appartient à un autre caissier");
            }
            cashSessions.addMovement(s.getId(), new CashSessionService.MovementRequest(CashMovementType.CASH_IN,
                    e.getAmount(), "Annulation dépense " + e.getNumber()), user);
        } else if (e.getPaidFrom() == PaidFrom.BANK) {
            if (e.getChequeId() != null) {
                cancelCheque(e.getChequeId(), "Annulation dépense " + e.getNumber());
            } else {
                bankTx(account(e.getBankAccountId()), LocalDate.now(), BankTxType.EXPENSE, e.getAmount(),
                        "Annulation dépense " + e.getNumber(), null, null, "EXPENSE", e.getId());
            }
        }
        e.setStatus(ExpenseStatus.CANCELLED);
        e.setCancelReason(reason);
        expenses.save(e);
        audit.record("EXPENSE_CANCELLED", "Expense", e.getId(), Map.of("number", e.getNumber(), "reason", reason));
        return toExpense(e, categories.findById(e.getCategoryId()).orElse(null), null);
    }

    @Transactional(readOnly = true)
    public PageResponse<ExpenseResponse> searchExpenses(UUID categoryId, LocalDate from, LocalDate to, ExpenseStatus status,
                                                        Pageable pageable) {
        Map<UUID, ExpenseCategory> cats = categories.findAll().stream()
                .collect(Collectors.toMap(ExpenseCategory::getId, Function.identity()));
        Map<UUID, Integer> chequeNumbers = cheques.findAll().stream().collect(Collectors.toMap(Cheque::getId, Cheque::getNumber));
        return PageResponse.of(expenses.search(categoryId, from, to, status, pageable),
                e -> toExpense(e, cats.get(e.getCategoryId()), e.getChequeId() == null ? null : chequeNumbers.get(e.getChequeId())));
    }

    // ================================================================ banque

    @Transactional(readOnly = true)
    public List<BankAccountResponse> listAccounts() {
        return accounts.findAllByOrderByName().stream().map(this::toAccount).toList();
    }

    @Transactional
    public BankAccountResponse saveAccount(UUID id, BankAccountRequest req) {
        BankAccount a = id == null ? new BankAccount() : account(id);
        a.setName(req.name().trim());
        a.setBankName(req.bankName().trim());
        a.setAccountNumber(req.accountNumber());
        if (req.openingBalance() != null) {
            a.setOpeningBalance(req.openingBalance());
        }
        if (req.openingDate() != null) {
            a.setOpeningDate(req.openingDate());
        }
        if (req.active() != null) {
            a.setActive(req.active());
        }
        accounts.save(a);
        audit.record(id == null ? "BANK_ACCOUNT_CREATED" : "BANK_ACCOUNT_UPDATED", "BankAccount", a.getId(),
                Map.of("name", a.getName(), "bank", a.getBankName()));
        return toAccount(a);
    }

    /** Versement (recette, ristourne, remboursement de prêt, mise en place, groupe), retrait, frais ou virement. */
    @Transactional
    public BankTransactionResponse operation(UUID accountId, BankOperationRequest req) {
        BankAccount a = account(accountId);
        LocalDate date = req.operationDate() == null ? LocalDate.now() : req.operationDate();
        BankTransaction tx = switch (req.type()) {
            case DEPOSIT -> {
                if (req.depositKind() == null) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type de versement obligatoire");
                }
                BankTransaction t = bankTx(a, date, BankTxType.DEPOSIT, req.amount(), req.label(), req.receiptNumber(),
                        req.attachmentMediaId(), null, null);
                t.setDepositKind(req.depositKind());
                t.setBusinessDate(req.businessDate() != null ? req.businessDate() : date);
                yield transactions.save(t);
            }
            case WITHDRAWAL, FEE -> bankTx(a, date, req.type(), -req.amount(), req.label(), req.receiptNumber(),
                    req.attachmentMediaId(), null, null);
            case TRANSFER_OUT -> {
                if (req.targetAccountId() == null) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Compte destinataire obligatoire pour un virement");
                }
                BankAccount target = account(req.targetAccountId());
                if (target.getId().equals(a.getId())) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Virement vers le même compte");
                }
                BankTransaction out = bankTx(a, date, BankTxType.TRANSFER_OUT, -req.amount(), req.label(),
                        req.receiptNumber(), req.attachmentMediaId(), "BANK_ACCOUNT", target.getId());
                bankTx(target, date, BankTxType.TRANSFER_IN, req.amount(), req.label(), req.receiptNumber(),
                        req.attachmentMediaId(), "BANK_ACCOUNT", a.getId());
                yield out;
            }
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Opération réservée : " + req.type());
        };
        audit.record("BANK_OPERATION", "BankAccount", a.getId(), Map.of("type", req.type().name(), "amount", req.amount(),
                "kind", String.valueOf(req.depositKind())));
        return toTx(tx);
    }

    @Transactional(readOnly = true)
    public PageResponse<BankTransactionResponse> transactions(UUID accountId, Pageable pageable) {
        account(accountId);
        return PageResponse.of(transactions.findByBankAccountIdOrderByOperationDateDescCreatedAtDesc(accountId, pageable),
                TreasuryService::toTx);
    }

    // ============================================================== chèques

    @Transactional
    public FinanceDtos.ChequeBookResponse addChequeBook(UUID accountId, FinanceDtos.ChequeBookRequest req) {
        BankAccount a = account(accountId);
        if (req.lastNumber() < req.firstNumber()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Numérotation du chéquier invalide");
        }
        for (ChequeBook b : chequeBooks.findByBankAccountIdOrderByFirstNumber(a.getId())) {
            if (req.firstNumber() <= b.getLastNumber() && req.lastNumber() >= b.getFirstNumber()) {
                throw new ApiException(ErrorCode.CONFLICT, "Numéros déjà couverts par un autre chéquier");
            }
        }
        ChequeBook b = new ChequeBook();
        b.setBankAccountId(a.getId());
        b.setFirstNumber(req.firstNumber());
        b.setLastNumber(req.lastNumber());
        if (req.receivedOn() != null) {
            b.setReceivedOn(req.receivedOn());
        }
        chequeBooks.save(b);
        audit.record("CHEQUE_BOOK_ADDED", "BankAccount", a.getId(), Map.of("from", b.getFirstNumber(), "to", b.getLastNumber()));
        return toBook(b);
    }

    @Transactional(readOnly = true)
    public List<FinanceDtos.ChequeBookResponse> chequeBooks(UUID accountId) {
        return chequeBooks.findByBankAccountIdOrderByFirstNumber(accountId).stream().map(this::toBook).toList();
    }

    @Transactional(readOnly = true)
    public List<ChequeResponse> cheques(UUID accountId) {
        return cheques.findByBankAccountIdOrderByIssuedOnDescNumberDesc(accountId).stream().map(TreasuryService::toCheque).toList();
    }

    /** Chèque émis hors dépense / règlement (ex. remboursement) : débite le compte. */
    @Transactional
    public ChequeResponse issueCheque(UUID accountId, FinanceDtos.ChequeRequest req) {
        Cheque c = issue(account(accountId), req.number(), req.issuedOn() == null ? LocalDate.now() : req.issuedOn(),
                req.beneficiary(), req.amount(), req.reason(), null, null);
        return toCheque(c);
    }

    @Transactional
    public ChequeResponse cashCheque(UUID chequeId, LocalDate cashedOn) {
        Cheque c = cheques.findById(chequeId).orElseThrow(() -> ApiException.notFound("Chèque"));
        if (c.getStatus() != ChequeStatus.ISSUED) {
            throw new ApiException(ErrorCode.CONFLICT, "Chèque déjà encaissé ou annulé");
        }
        c.setStatus(ChequeStatus.CASHED);
        c.setCashedOn(cashedOn == null ? LocalDate.now() : cashedOn);
        cheques.save(c);
        return toCheque(c);
    }

    @Transactional
    public ChequeResponse cancelCheque(UUID chequeId, String reason) {
        Cheque c = cheques.findById(chequeId).orElseThrow(() -> ApiException.notFound("Chèque"));
        if (c.getStatus() != ChequeStatus.ISSUED) {
            throw new ApiException(ErrorCode.CONFLICT, "Seul un chèque émis non encaissé peut être annulé");
        }
        c.setStatus(ChequeStatus.CANCELLED);
        c.setReason(reason);
        cheques.save(c);
        BankTransaction t = bankTx(account(c.getBankAccountId()), LocalDate.now(), BankTxType.CHEQUE, c.getAmount(),
                "Annulation chèque n° " + c.getNumber(), null, null, c.getRefType(), c.getRefId());
        t.setChequeId(c.getId());
        transactions.save(t);
        audit.record("CHEQUE_CANCELLED", "Cheque", c.getId(), Map.of("number", c.getNumber(), "reason", reason));
        return toCheque(c);
    }

    /** Émission d'un chèque (numéro libre suivant si non précisé) et débit du compte. */
    Cheque issue(BankAccount a, Integer number, LocalDate date, String beneficiary, long amount, String reason,
                 String refType, UUID refId) {
        List<ChequeBook> books = chequeBooks.findByBankAccountIdOrderByFirstNumber(a.getId()).stream()
                .filter(ChequeBook::isActive).toList();
        if (books.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Aucun chéquier actif pour le compte " + a.getName());
        }
        int n;
        ChequeBook book;
        if (number != null) {
            n = number;
            book = books.stream().filter(b -> n >= b.getFirstNumber() && n <= b.getLastNumber()).findFirst()
                    .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "Chèque n° " + n + " hors des chéquiers"));
            if (cheques.existsByBankAccountIdAndNumber(a.getId(), n)) {
                throw new ApiException(ErrorCode.CONFLICT, "Chèque n° " + n + " déjà utilisé");
            }
        } else {
            ChequeBook found = null;
            Integer next = null;
            for (ChequeBook b : books) {
                next = nextFree(b);
                if (next != null) {
                    found = b;
                    break;
                }
            }
            if (found == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Chéquiers épuisés pour le compte " + a.getName());
            }
            n = next;
            book = found;
        }
        Cheque c = new Cheque();
        c.setChequeBookId(book.getId());
        c.setBankAccountId(a.getId());
        c.setNumber(n);
        c.setIssuedOn(date);
        c.setBeneficiary(beneficiary);
        c.setAmount(amount);
        c.setReason(reason);
        c.setRefType(refType);
        c.setRefId(refId);
        cheques.save(c);
        BankTransaction t = bankTx(a, date, BankTxType.CHEQUE, -amount, "Chèque n° " + n + " - " + beneficiary, null, null,
                refType, refId);
        t.setChequeId(c.getId());
        transactions.save(t);
        audit.record("CHEQUE_ISSUED", "Cheque", c.getId(), Map.of("number", n, "amount", amount, "beneficiary", beneficiary));
        return c;
    }

    private Integer nextFree(ChequeBook b) {
        Set<Integer> used = cheques.findByChequeBookIdOrderByNumber(b.getId()).stream().map(Cheque::getNumber)
                .collect(Collectors.toSet());
        for (int i = b.getFirstNumber(); i <= b.getLastNumber(); i++) {
            if (!used.contains(i)) {
                return i;
            }
        }
        return null;
    }

    /** Mouvement de la paie ou du personnel (avance, salaire, organisme…) : marqué RH, la comptabilité le passe par la paie. */
    @Transactional
    public void hrMovement(UUID accountId, LocalDate date, long signedAmount, String label) {
        BankAccount a = account(accountId);
        bankTx(a, date, signedAmount < 0 ? BankTxType.WITHDRAWAL : BankTxType.DEPOSIT, signedAmount, label, null, null, "HR", null);
        audit.record("BANK_OPERATION", "BankAccount", a.getId(), Map.of("type", "HR", "amount", signedAmount));
    }

    BankTransaction bankTx(BankAccount a, LocalDate date, BankTxType type, long signedAmount, String label,
                           String receipt, UUID media, String refType, UUID refId) {
        if (!a.isActive()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Compte bancaire inactif");
        }
        BankTransaction t = new BankTransaction();
        t.setId(UUID.randomUUID());
        t.setBankAccountId(a.getId());
        t.setOperationDate(date);
        t.setType(type);
        t.setAmount(signedAmount);
        t.setLabel(label);
        t.setReceiptNumber(receipt);
        t.setAttachmentMediaId(media);
        t.setRefType(refType);
        t.setRefId(refId);
        t.setCreatedBy(TenantContext.actorName());
        return transactions.save(t);
    }

    /**
     * Compte d'un règlement par chèque ou virement : celui choisi, sinon le compte principal (le seul compte actif,
     * ou le premier par ordre alphabétique).
     */
    public BankAccount accountOrDefault(UUID id) {
        if (id != null) {
            return account(id);
        }
        return accounts.findAllByOrderByName().stream().filter(BankAccount::isActive).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "Aucun compte bancaire actif : créez-le "
                        + "dans Finance → Comptes, ou choisissez un autre moyen de paiement"));
    }

    public BankAccount account(UUID id) {
        return accounts.findById(id).orElseThrow(() -> ApiException.notFound("Compte bancaire"));
    }

    /** Chèque émis (null s'il n'existe plus). */
    Cheque cheque(UUID id) {
        return cheques.findById(id).orElse(null);
    }

    long balance(BankAccount a) {
        return a.getOpeningBalance() + transactions.sumByAccount(a.getId());
    }

    // ============================================================ conversions

    private BankAccountResponse toAccount(BankAccount a) {
        return new BankAccountResponse(a.getId(), a.getName(), a.getBankName(), a.getAccountNumber(), a.getOpeningBalance(),
                a.getOpeningDate(), a.isActive(), balance(a));
    }

    private FinanceDtos.ChequeBookResponse toBook(ChequeBook b) {
        int used = cheques.findByChequeBookIdOrderByNumber(b.getId()).size();
        return new FinanceDtos.ChequeBookResponse(b.getId(), b.getBankAccountId(), b.getFirstNumber(), b.getLastNumber(),
                b.getReceivedOn(), b.isActive(), used, nextFree(b));
    }

    static CategoryResponse toCategory(ExpenseCategory c) {
        return new CategoryResponse(c.getId(), c.getCode(), c.getLabel(), c.getKind(), c.isActive(), c.getSortOrder());
    }

    static ChequeResponse toCheque(Cheque c) {
        return new ChequeResponse(c.getId(), c.getBankAccountId(), c.getNumber(), c.getIssuedOn(), c.getBeneficiary(),
                c.getAmount(), c.getStatus(), c.getCashedOn(), c.getReason(), c.getRefType(), c.getRefId());
    }

    static BankTransactionResponse toTx(BankTransaction t) {
        return new BankTransactionResponse(t.getId(), t.getBankAccountId(), t.getOperationDate(), t.getType(),
                t.getDepositKind(), t.getBusinessDate(), t.getAmount(), t.getLabel(), t.getReceiptNumber(),
                t.getAttachmentMediaId(), t.getChequeId(), t.getRefType(), t.getRefId(), t.getCreatedAt(), t.getCreatedBy());
    }

    private ExpenseResponse toExpense(Expense e, ExpenseCategory c, Integer chequeNumber) {
        Integer number = chequeNumber;
        if (number == null && e.getChequeId() != null) {
            number = cheques.findById(e.getChequeId()).map(Cheque::getNumber).orElse(null);
        }
        return new ExpenseResponse(e.getId(), e.getNumber(), e.getExpenseDate(), e.getCategoryId(),
                c == null ? null : c.getLabel(), e.getLabel(), e.getBeneficiary(), e.getAmount(), e.getVatAmount(),
                e.getPaymentMethod(), e.getPaidFrom(), e.getSessionId(), e.getBankAccountId(), e.getChequeId(), number,
                e.getReference(), e.getEnergyKwh(), e.getAttachmentMediaId(), e.getStatus(), e.getCancelReason(),
                e.getCreatedAt(), e.getCreatedBy());
    }
}
