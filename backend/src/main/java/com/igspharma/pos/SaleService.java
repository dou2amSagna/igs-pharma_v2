package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.persistence.IdempotencyLocks;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;
import com.igspharma.common.api.PageResponse;
import com.igspharma.iam.Role;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.SaleDtos.LineRequest;
import com.igspharma.pos.SaleDtos.SaleRequest;
import com.igspharma.pos.SaleDtos.SaleResponse;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.CreditNote;
import com.igspharma.pos.domain.CreditNoteRepository;
import com.igspharma.pos.domain.Customer;
import com.igspharma.pos.domain.PayerMember;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleLine;
import com.igspharma.pos.domain.SaleLineRepository;
import com.igspharma.pos.domain.SalePayment;
import com.igspharma.pos.domain.SalePaymentRepository;
import com.igspharma.pos.domain.SaleRepository;
import com.igspharma.pos.domain.ThirdPartyPayer;
import com.igspharma.regulatory.RxRegisterService;
import com.igspharma.stock.StockService;
import com.igspharma.stock.domain.Batch;
import com.igspharma.stock.domain.BatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Caisse : calcul des ventes (prix serveur, remises plafonnées), contrôles (ordonnance, hors visa,
 * crédit, tiers payant), encaissement multi-modes, sortie de stock FEFO (boîte / détail CH), ventes en
 * attente, proformas, annulations et avoirs.
 */
@Service
@RequiredArgsConstructor
public class SaleService {

    public static final String PERM_DISCOUNT = "pos:discount";
    /** Modifier un prix (catalogue, et prix d'une ligne à la caisse). */
    public static final String PERM_PRICE = "price:write";
    public static final String PERM_VOID = "pos:void";
    public static final String PERM_VISA = "sale:visa";
    public static final String PERM_RX = "rx:validate";
    public static final String PERM_CREDIT = "credit:manage";

    private final SaleRepository sales;
    private final SaleLineRepository lines;
    private final SalePaymentRepository payments;
    private final CreditNoteRepository creditNotes;
    private final CashSessionRepository sessions;
    private final ProductRepository products;
    private final BatchRepository batches;
    private final UserRepository users;
    private final TenantRepository tenants;
    private final StockService stock;
    private final AccountService accounts;
    private final ApprovalService approvals;
    private final DocumentNumberService numbers;
    private final ReceiptSigner signer;
    private final AuditService audit;
    private final IdempotencyLocks idempotency;
    private final PaymentMethodService paymentMethods;
    private final RxRegisterService rxRegister;
    private final com.igspharma.notification.NotificationService notifications;
    private final com.igspharma.notification.OwnerAlertService ownerAlerts;
    private final com.igspharma.whatsapp.WatchedProductService watchedProducts;
    private final com.igspharma.whatsapp.WhatsAppService whatsapp;
    private final com.igspharma.catalog.PromotionService promotions;

    // ================================================================ calcul

    /** Brouillon calculé (non enregistré). */
    record Draft(List<SaleLine> lines, Map<UUID, Product> products, long subtotal, long discountTotal, long total,
                 boolean rxRequired, ThirdPartyPayer payer, PayerMember member, BigDecimal coveragePct,
                 long payerAmount, long patientAmount, Customer customer) {
    }

    Draft compute(SaleRequest req, SaleKind kind) {
        List<SaleLine> out = new ArrayList<>();
        Map<UUID, Product> prods = new LinkedHashMap<>();
        long subtotal = 0;
        long lineDiscounts = 0;
        boolean rx = false;
        int no = 1;
        // promotions en cours (produits sans ordonnance) : le prix promo remplace le prix catalogue
        Map<UUID, com.igspharma.catalog.PromotionService.PromoPrice> promos = kind == SaleKind.VISA ? Map.of()
                : promotions.activeFor(req.lines().stream().map(LineRequest::productId).filter(java.util.Objects::nonNull).toList());
        for (LineRequest r : req.lines()) {
            SaleLine l = new SaleLine();
            l.setId(UUID.randomUUID());
            l.setLineNo(no++);
            l.setMode(r.mode().name());
            l.setQuantity(r.quantity());
            long unitPrice;
            if (r.productId() != null) {
                Product p = products.findById(r.productId())
                        .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
                if (p.getStatus() != ProductStatus.ACTIVE) {
                    throw new ApiException(ErrorCode.PRODUCT_INACTIVE, "Article inactif : " + p.getName());
                }
                if (p.isUnitSetupRequired()) {
                    // conditionnement douteux à la reprise : vendre fausserait le stock et la marge
                    throw new ApiException(ErrorCode.PRODUCT_UNIT_SETUP_REQUIRED, "« " + p.getName()
                            + " » : indiquez le nombre d'unités par boîte sur la fiche article (puis enregistrez) avant de le vendre");
                }
                prods.put(p.getId(), p);
                l.setProductId(p.getId());
                l.setLabel(r.mode() == SaleMode.UNIT && p.getRetailUnitLabel() != null
                        ? p.getName() + " (" + p.getRetailUnitLabel() + ")" : p.getName());
                l.setVatRate(p.getVatRate());
                l.setRxRequired(p.isRxRequired());
                rx |= p.isRxRequired();
                if (r.mode() == SaleMode.UNIT) {
                    if (!p.isRetailEnabled() || p.getRetailPrice() == null) {
                        throw new ApiException(ErrorCode.RETAIL_NOT_ENABLED, "Vente au détail non activée : " + p.getName());
                    }
                    unitPrice = p.getRetailPrice();
                } else {
                    unitPrice = p.getSalePriceBox();
                }
                if (kind == SaleKind.VISA && r.unitPrice() != null) {
                    unitPrice = r.unitPrice();
                } else if (r.unitPrice() != null && p.getAttributes() != null && Boolean.TRUE.equals(p.getAttributes().get("freePrice"))) {
                    // article de service à prix libre (frais de livraison de la boutique en ligne) : pas un prix modifié
                    if (r.unitPrice() < 0) {
                        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Prix invalide : " + p.getName());
                    }
                    unitPrice = r.unitPrice();
                } else if (promos.containsKey(p.getId()) && !p.isRxRequired()
                        && promoUnit(promos.get(p.getId()), unitPrice, r.mode()) < unitPrice) {
                    var pm = promos.get(p.getId());
                    long promo = promoUnit(pm, unitPrice, r.mode());
                    l.setPromotionId(pm.promotionId());
                    l.setPromoBasePrice(unitPrice);
                    if (r.unitPrice() != null && r.unitPrice() != promo && r.unitPrice() != unitPrice) {
                        // prix modifié à la caisse par rapport au prix promo
                        l.setListPrice(promo);
                        l.setPriceNote(r.priceNote() == null || r.priceNote().isBlank() ? null : r.priceNote().trim());
                        unitPrice = r.unitPrice();
                    } else {
                        unitPrice = promo;
                    }
                } else if (r.unitPrice() != null && r.unitPrice() != unitPrice) {
                    // prix modifié à la caisse : prix catalogue gardé sur la ligne, droit contrôlé à l'encaissement
                    l.setListPrice(unitPrice);
                    l.setPriceNote(r.priceNote() == null || r.priceNote().isBlank() ? null : r.priceNote().trim());
                    unitPrice = r.unitPrice();
                }
            } else {
                if (kind != SaleKind.VISA) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Article obligatoire (sauf vente hors visa)");
                }
                if (r.label() == null || r.label().isBlank() || r.unitPrice() == null) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Libellé et prix obligatoires pour une ligne libre");
                }
                l.setLabel(r.label().trim());
                unitPrice = r.unitPrice();
            }
            l.setUnitPrice(unitPrice);
            long gross = unitPrice * r.quantity();
            long disc = 0;
            if (r.discountAmount() != null) {
                disc = r.discountAmount();
            } else if (r.discountPct() != null) {
                disc = BigDecimal.valueOf(gross).multiply(r.discountPct()).divide(BigDecimal.valueOf(100), 0,
                        RoundingMode.HALF_UP).longValue();
            }
            if (disc > gross) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Remise supérieure au montant de la ligne");
            }
            l.setDiscountAmount(disc);
            l.setLineTotal(gross - disc);
            subtotal += gross;
            lineDiscounts += disc;
            out.add(l);
        }
        // Remise globale répartie sur les lignes (au prorata, reste sur la dernière)
        long afterLines = subtotal - lineDiscounts;
        long global = 0;
        if (req.discountAmount() != null) {
            global = req.discountAmount();
        } else if (req.discountPct() != null) {
            global = BigDecimal.valueOf(afterLines).multiply(req.discountPct()).divide(BigDecimal.valueOf(100), 0,
                    RoundingMode.HALF_UP).longValue();
        }
        if (global > afterLines) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Remise supérieure au total");
        }
        if (global > 0 && afterLines > 0) {
            long distributed = 0;
            for (int i = 0; i < out.size(); i++) {
                SaleLine l = out.get(i);
                long share = i == out.size() - 1 ? global - distributed
                        : Math.round((double) global * l.getLineTotal() / afterLines);
                share = Math.min(share, l.getLineTotal());
                l.setDiscountAmount(l.getDiscountAmount() + share);
                l.setLineTotal(l.getLineTotal() - share);
                distributed += share;
            }
        }
        long total = out.stream().mapToLong(SaleLine::getLineTotal).sum();
        long discountTotal = subtotal - total;

        Customer customer = req.customerId() == null ? null : accounts.loadCustomer(req.customerId());
        ThirdPartyPayer payer = null;
        PayerMember member = null;
        BigDecimal coverage = null;
        long payerAmount = 0;
        if (req.payerId() != null) {
            payer = accounts.loadPayer(req.payerId());
            if (!payer.isActive()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Tiers payant inactif");
            }
            if (req.memberId() != null) {
                member = accounts.loadMember(payer.getId(), req.memberId());
                if (!member.isActive() || (member.getValidUntil() != null && member.getValidUntil().isBefore(LocalDate.now()))) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Adhérent inactif ou droits expirés");
                }
            }
            // taux du bon de prise en charge saisi à la caisse, sinon celui de l'adhérent, sinon celui de l'organisme
            coverage = req.coveragePct() != null ? req.coveragePct()
                    : member != null && member.getCoveragePct() != null ? member.getCoveragePct()
                    : payer.getDefaultCoveragePct() == null ? BigDecimal.ZERO : payer.getDefaultCoveragePct();
            // part de l'organisme : sur les lignes prises en charge (après remises), comme la caisse l'affiche
            long covered = 0;
            for (SaleLine l : out) {
                if (payerCovered(l.getProductId() == null ? null : prods.get(l.getProductId()))) {
                    covered += l.getLineTotal();
                }
            }
            payerAmount = Math.min(total, BigDecimal.valueOf(covered).multiply(coverage).divide(BigDecimal.valueOf(100), 0,
                    RoundingMode.HALF_UP).longValue());
        }
        return new Draft(out, prods, subtotal, discountTotal, total, rx, payer, member, coverage, payerAmount,
                total - payerAmount, customer);
    }

    /**
     * Article pris en charge par le tiers payant : oui par défaut ; non pour un article exclu sur sa fiche (attribut
     * {@code payerExcluded} : parapharmacie, matériel…) et pour un service à prix libre (frais de livraison). Une ligne
     * libre d'une vente hors visa (sans article) est prise en charge. La « liste sociale » héritée d'IGS v1 n'entre pas
     * en compte.
     */
    static boolean payerCovered(Product p) {
        if (p == null) {
            return true;
        }
        Map<String, Object> a = p.getAttributes();
        return a == null || !(Boolean.TRUE.equals(a.get(com.igspharma.catalog.CatalogService.PAYER_EXCLUDED)) || Boolean.TRUE.equals(a.get("freePrice")));
    }

    /** Prix promo d'une boîte, ou de l'unité au détail (proportionnel au prix de la boîte). */
    static long promoUnit(com.igspharma.catalog.PromotionService.PromoPrice pm, long catalogUnit, SaleMode mode) {
        if (mode == SaleMode.BOX || pm.base() <= 0) {
            return Math.min(catalogUnit, pm.price());
        }
        return Math.min(catalogUnit, com.igspharma.catalog.PromotionService.promoRound((double) catalogUnit * pm.price() / pm.base()));
    }

    // ================================================================ vente

    /** Aperçu des montants (sans contrôle d'encaissement ni enregistrement). */
    @Transactional(readOnly = true)
    public SaleResponse preview(SaleRequest req) {
        SaleKind kind = req.kind() == null ? SaleKind.SALE : req.kind();
        Draft d = compute(req, kind);
        Sale s = header(req, kind, d, SaleStatus.HELD);
        return toResponse(s, d.lines(), List.of());
    }

    @Transactional
    public SaleResponse complete(SaleRequest req, SellerContext seller) {
        return complete(req, seller, null);
    }

    /**
     * @param at heure réelle d'une vente faite hors ligne (horloge du poste), null pour maintenant : la vente, ses
     *           paiements, sa sortie de stock et l'ordonnancier en sont datés, heure ramenée entre l'ouverture de la caisse
     *           et maintenant (horloge du poste en avance ou en retard)
     */
    @Transactional
    public SaleResponse complete(SaleRequest req, SellerContext seller, Instant at) {
        if (req.clientUuid() != null) {
            idempotency.lock("sale", req.clientUuid()); // renvois simultanés : le second attend le premier
            Optional<Sale> existing = sales.findByClientUuid(req.clientUuid());
            if (existing.isPresent()) {
                return get(existing.get().getId()); // renvoi idempotent (synchronisation hors ligne)
            }
        }
        SaleKind kind = req.kind() == null ? SaleKind.SALE : req.kind();
        if (kind == SaleKind.QUOTE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Utiliser l'endpoint des proformas");
        }
        if (kind == SaleKind.VISA && !seller.has(PERM_VISA)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Vente hors visa réservée au titulaire");
        }
        CashSession session = sessions.findCurrent(seller.userId()).flatMap(c -> sessions.holdOpen(c.getId()))
                .orElseThrow(() -> new ApiException(ErrorCode.CASH_SESSION_REQUIRED));
        Draft d = compute(req, kind);
        Map<String, String> tokens = req.approvals() == null ? Map.of() : req.approvals();

        // Remise : libre pour tout vendeur, sans plafond ni validation ; le titulaire est prévenu de chaque remise
        // (notification + WhatsApp selon ses réglages, après l'enregistrement de la vente)
        String discountApprover = null;
        // Prix modifié à la caisse : droit « Modifier les prix », sinon validation d'un responsable (PIN)
        List<SaleLine> repriced = d.lines().stream().filter(l -> l.getListPrice() != null).toList();
        // prix modifié à la caisse : réservé au droit « Modifier les prix » (pas de validation par PIN), le titulaire est prévenu
        if (!repriced.isEmpty() && !seller.has(PERM_PRICE)) {
            throw new ApiException(ErrorCode.FORBIDDEN,
                    "Modification du prix réservée aux utilisateurs ayant le droit « Modifier les prix »",
                    Map.of("permission", PERM_PRICE));
        }
        // Ordonnance
        String rxCheckedBy = null;
        boolean rxSelfChecked = false;
        if (d.rxRequired() && kind == SaleKind.SALE) {
            if (req.prescription() == null || !req.prescription().verified()) {
                throw new ApiException(ErrorCode.PRESCRIPTION_REQUIRED);
            }
            // le vendeur coche lui-même « ordonnance vérifiée », sans PIN d'un responsable ; s'il n'a pas le droit
            // « Valider une ordonnance », le titulaire est prévenu après la vente (un jeton éventuel reste accepté)
            String token = tokens.get(PERM_RX);
            String approver = seller.has(PERM_RX) || token == null || token.isBlank() ? null
                    : approvals.require(token, PERM_RX).approverId();
            rxCheckedBy = approver == null ? seller.name() : approverName(approver);
            rxSelfChecked = approver == null && !seller.has(PERM_RX);
        }
        if (kind == SaleKind.SALE) {
            rxRegister.check(d.lines(), d.products(), req.prescription(), req.customerName());
        }
        // Paiements
        List<SaleDtos.PaymentRequest> pays = req.payments() == null ? List.of() : req.payments();
        Map<PaymentMethod, PaymentMethodService.MethodSetting> methods = paymentMethods.current();
        long sum = 0;
        long cash = 0;
        long credit = 0;
        for (SaleDtos.PaymentRequest p : pays) {
            PaymentMethodService.MethodSetting setting = methods.get(p.method());
            if (setting != null && !setting.active()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Moyen de paiement désactivé : " + p.method());
            }
            if (p.method() == PaymentMethod.THIRD_PARTY) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "La part tiers payant est calculée automatiquement");
            }
            sum += p.amount();
            if (p.method() == PaymentMethod.CASH) {
                cash += p.amount();
            }
            if (p.method() == PaymentMethod.CREDIT) {
                credit += p.amount();
            }
        }
        if (sum != d.patientAmount()) {
            throw new ApiException(ErrorCode.PAYMENT_MISMATCH, ErrorCode.PAYMENT_MISMATCH.defaultMessage(),
                    GlobalExceptionHandler.details("due", d.patientAmount(), "paid", sum));
        }
        if (credit > 0) {
            if (d.customer() == null) {
                throw new ApiException(ErrorCode.CUSTOMER_REQUIRED);
            }
            long newBalance = accounts.balance(AccountType.CUSTOMER, d.customer().getId()) + credit;
            // paiement par l'avoir du client (acompte, avoir gardé) : sans validation tant qu'il ne crée pas de dette
            boolean onlyAvoir = newBalance <= 0;
            // client à qui un crédit est accordé (plafond > 0) : toute caisse lui vend à crédit dans la limite du plafond.
            // Client sans crédit accordé ou plafond dépassé : un responsable (droit « Crédit clients ») le fait lui-même,
            // dans la limite de son profil, sinon il le valide avec son PIN.
            long limit = d.customer().getCreditLimit();
            boolean withinLimit = limit > 0 && newBalance <= limit;
            if (!onlyAvoir && !withinLimit) {
                Long roleMax = seller.has(PERM_CREDIT) ? maxCredit(seller.userId()) : Long.valueOf(0);
                if (!seller.has(PERM_CREDIT) || (roleMax != null && credit > roleMax)) {
                    approvals.require(tokens.get(PERM_CREDIT), PERM_CREDIT);
                }
            }
        }
        long change = 0;
        if (req.cashTendered() != null && cash > 0) {
            if (req.cashTendered() < cash) {
                throw new ApiException(ErrorCode.PAYMENT_MISMATCH, "Espèces remises insuffisantes");
            }
            change = req.cashTendered() - cash;
        }

        Sale s = header(req, kind, d, SaleStatus.COMPLETED);
        s.setNumber(numbers.next(kind == SaleKind.VISA ? DocumentNumberService.DocType.HV : DocumentNumberService.DocType.V));
        s.setSessionId(session.getId());
        s.setTeam(session.getTeam());
        s.setCashierId(seller.userId());
        s.setCashierName(seller.name());
        s.setDeviceId(req.deviceId() != null ? req.deviceId() : seller.deviceId());
        s.setClientUuid(req.clientUuid());
        s.setPaidAmount(d.patientAmount());
        s.setCashTendered(req.cashTendered());
        s.setChangeAmount(change);
        s.setPrescriptionCheckedBy(rxCheckedBy);
        s.setDiscountApprovedBy(discountApprover == null ? null : approverName(discountApprover));
        Instant now = Instant.now();
        Instant when = at == null || at.isAfter(now) ? now
                : session.getOpenedAt() != null && at.isBefore(session.getOpenedAt()) ? session.getOpenedAt() : at;
        LocalDate saleDay = LocalDate.ofInstant(when, ZoneId.systemDefault());
        s.setCompletedAt(when);
        sales.save(s);

        // Sortie de stock FEFO (vente normale uniquement)
        long costTotal = 0;
        // articles vendus au-delà du stock du logiciel (« Vendre quand même ») : le titulaire est prévenu
        List<String> beyondLabels = new ArrayList<>();
        for (SaleLine l : d.lines()) {
            l.setSaleId(s.getId());
            Product p = l.getProductId() == null ? null : d.products().get(l.getProductId());
            if (kind == SaleKind.SALE && p != null && p.isTrackStock()) {
                List<Batch> locked = batches.lockByProductFefo(p.getId());
                l.stockSeen(locked.stream().mapToInt(b -> b.totalUnits(p.effectiveUnitsPerBox())).sum(), p.effectiveUnitsPerBox());
                boolean unit = SaleMode.valueOf(l.getMode()) == SaleMode.UNIT;
                // « Vendre quand même » à la caisse : au-delà du stock, le manque passe en stock négatif (à régulariser)
                boolean beyondStock = Boolean.TRUE.equals(req.lines().get(l.getLineNo() - 1).outOfStock());
                List<StockService.Taken> taken;
                try {
                    taken = stock.removeFefo(p, locked, unit ? 0 : l.getQuantity(), unit ? l.getQuantity() : 0,
                            MovementType.SALE, null, null, "SALE", s.getNumber(), saleDay, beyondStock);
                } catch (ApiException e) {
                    if (e.code() != ErrorCode.STOCK_INSUFFICIENT && e.code() != ErrorCode.BATCH_EXPIRED) {
                        throw e;
                    }
                    // la caisse propose alors « Vendre quand même » pour cet article
                    Map<String, Object> det = new LinkedHashMap<>(e.details());
                    det.put("productId", p.getId());
                    det.put("productName", p.getName());
                    throw new ApiException(e.code(), "« " + p.getName() + " » : " + e.getMessage().toLowerCase(java.util.Locale.ROOT)
                            + " (stock du logiciel dépassé)", det);
                }
                long cost = 0;
                List<SaleLine.Allocation> allocs = new ArrayList<>();
                for (StockService.Taken t : taken) {
                    allocs.add(new SaleLine.Allocation(t.batchId(), t.lotNumber(), t.expiryDate(), t.boxes(), t.units(),
                            t.boxesOpened(), t.outOfStock()));
                    cost += t.boxes() * t.boxCost() + Math.round((double) t.units() * t.boxCost() / p.effectiveUnitsPerBox());
                }
                if (taken.stream().anyMatch(StockService.Taken::outOfStock) && !beyondLabels.contains(l.getLabel())) {
                    beyondLabels.add(l.getLabel());
                }
                l.setAllocations(allocs);
                l.setUnitCost(Math.round((double) cost / l.getQuantity()));
                costTotal += cost;
            } else if (p != null) {
                long unitCost = SaleMode.valueOf(l.getMode()) == SaleMode.UNIT ? p.unitCost() : p.getPurchasePriceBox();
                l.setUnitCost(unitCost);
                costTotal += unitCost * l.getQuantity();
            }
            lines.save(l);
        }
        s.setCostTotal(costTotal);

        List<SalePayment> saved = new ArrayList<>();
        for (SaleDtos.PaymentRequest p : pays) {
            saved.add(savePayment(s, p.method(), p.amount(), p.reference(),
                    PaymentMethodService.fee(methods.get(p.method()), p.amount())));
        }
        if (d.payerAmount() > 0) {
            saved.add(savePayment(s, PaymentMethod.THIRD_PARTY, d.payerAmount(), d.member() == null ? null
                    : d.member().getMemberNumber(), 0));
            accounts.movement(AccountType.PAYER, d.payer().getId(), AccountMovementType.CHARGE, d.payerAmount(),
                    PaymentMethod.THIRD_PARTY.name(), d.member() == null ? null : d.member().getMemberNumber(),
                    s.getId(), session.getId(), "Vente " + s.getNumber());
        }
        if (credit > 0) {
            accounts.movement(AccountType.CUSTOMER, d.customer().getId(), AccountMovementType.CHARGE, credit,
                    PaymentMethod.CREDIT.name(), null, s.getId(), session.getId(), "Vente " + s.getNumber());
        }
        sales.save(s);
        closeSource(req);
        // Ordonnancier : médicaments sur liste (tableaux A, B, C) inscrits avec la délivrance
        String rxRegisterNumber = kind == SaleKind.SALE
                ? rxRegister.record(s, d.lines(), d.products(), req.prescription(), seller.name()) : null;
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("number", s.getNumber());
        details.put("total", s.getTotal());
        details.put("kind", kind.name());
        if (s.getDiscountTotal() > 0) {
            details.put("discount", s.getDiscountTotal());
            details.put("discountApprovedBy", String.valueOf(s.getDiscountApprovedBy()));
        }
        if (d.rxRequired()) {
            details.put("prescription", String.valueOf(s.getPrescriptionNumber()));
        }
        if (rxRegisterNumber != null) {
            details.put("rxRegister", rxRegisterNumber);
        }
        audit.record(kind == SaleKind.VISA ? "SALE_VISA_COMPLETED" : "SALE_COMPLETED", "Sale", s.getId(), details);
        if (!repriced.isEmpty()) {
            audit.record("SALE_PRICE_OVERRIDE", "Sale", s.getId(), Map.of("number", s.getNumber(), "by", seller.name(),
                    "lines", repriced.stream().map(l -> {
                        Map<String, Object> x = new LinkedHashMap<>();
                        x.put("product", String.valueOf(l.getProductId()));
                        x.put("label", l.getLabel());
                        x.put("catalogPrice", l.getListPrice());
                        x.put("price", l.getUnitPrice());
                        x.put("quantity", l.getQuantity());
                        x.put("note", l.getPriceNote() == null ? "" : l.getPriceNote());
                        return x;
                    }).toList()));
            notifyPriceOverride(s, repriced, seller);
        }
        if (rxRegisterNumber != null) {
            notifyNoPrescriber(s, d, req.prescription(), seller);
        }
        notifyWatched(s, d, seller);
        if (s.getDiscountTotal() > 0) {
            notifyDiscount(s, d, req, seller);
        }
        if (!beyondLabels.isEmpty()) {
            notifyOutOfStock(s, beyondLabels, seller);
        }
        if (rxSelfChecked) {
            notifyRxSelfChecked(s, d, seller);
        }
        notifyCustomerReceipt(s, d, saved);
        return toResponse(s, d.lines(), saved);
    }

    /** Vente au-delà du stock du logiciel (stock soldé à 0) : enregistrée, stock négatif à régulariser, titulaire prévenu. */
    private void notifyOutOfStock(Sale s, List<String> labels, SellerContext seller) {
        String detail = String.join(", ", labels);
        audit.record("SALE_OUT_OF_STOCK", "Sale", s.getId(), Map.of("number", s.getNumber(), "by", seller.name(), "products", detail));
        ownerAlerts.alert("OUT_OF_STOCK_SALE", "Vente hors stock (stock à 0) · " + s.getNumber(), seller.name() + " · " + detail,
                "/inventory?tab=oos", "📦 " + ownerAlerts.pharmacyName() + "\nVente au-delà du stock du logiciel (" + s.getNumber() + ") par "
                        + seller.name() + "\n" + detail + "\nLe stock passe en négatif : à régulariser (BL ou ajustement).",
                seller.userId(), "Sale", s.getId().toString());
    }

    /** Ordonnance cochée « vérifiée » par un vendeur sans le droit « Valider une ordonnance » : titulaire prévenu. */
    private void notifyRxSelfChecked(Sale s, Draft d, SellerContext seller) {
        String detail = d.lines().stream().filter(l -> l.getProductId() != null && d.products().get(l.getProductId()) != null
                        && d.products().get(l.getProductId()).isRxRequired())
                .map(SaleLine::getLabel).distinct().collect(java.util.stream.Collectors.joining(", "));
        ownerAlerts.alert("RX_SELF_CHECKED", "Ordonnance validée par le vendeur · " + s.getNumber(), seller.name() + " · " + detail,
                "/bills", "📝 " + ownerAlerts.pharmacyName() + "\nOrdonnance vérifiée par " + seller.name() + " (" + s.getNumber()
                        + "), sans validation d'un responsable\n" + detail, seller.userId(), "Sale", s.getId().toString());
    }

    /**
     * Reçu au client enregistré dont le WhatsApp (sinon le mobile) est connu, par le WhatsApp Business de la pharmacie ou
     * d'IGS : le ticket de caisse part en PDF joint, à son seul numéro ; le texte du message (n°, date, total) ne cite pas
     * les médicaments (secret médical, il s'affiche dans les notifications du téléphone).
     */
    private void notifyCustomerReceipt(Sale s, Draft d, List<SalePayment> paid) {
        Customer c = d.customer();
        if (c == null) {
            return;
        }
        String to = c.getWhatsapp() != null && !c.getWhatsapp().isBlank() ? c.getWhatsapp() : c.getPhone();
        if (com.igspharma.whatsapp.WhatsAppService.normPhone(to) == null) {
            return;
        }
        long credit = paid.stream().filter(p -> p.getMethod() == PaymentMethod.CREDIT).mapToLong(SalePayment::getAmount).sum();
        try {
            // reçu ou facture A4 selon Paramètres › WhatsApp ; le message ne cite aucun médicament
            boolean invoice = "INVOICE".equals(whatsapp.customerDocument());
            var msg = com.igspharma.whatsapp.WaTemplates.msg(com.igspharma.whatsapp.WaTemplates.SALE_DOCUMENT, c.getName(),
                    ownerAlerts.pharmacyName(), ownerAlerts.dateTime(s.getCompletedAt() == null ? Instant.now() : s.getCompletedAt()),
                    invoice ? "facture" : "reçu", s.getNumber(),
                    money(s.getTotal()) + (credit > 0 ? ", dont " + money(credit) + " à crédit sur votre compte" : ""));
            whatsapp.queue("SALE_RECEIPT", to, c.getName(), msg, "Sale", s.getId().toString(),
                    invoice ? com.igspharma.whatsapp.WhatsAppAttachments.INVOICE : com.igspharma.whatsapp.WhatsAppAttachments.RECEIPT,
                    s.getId().toString());
        } catch (RuntimeException e) {
            // le reçu WhatsApp est un plus : la vente reste enregistrée
        }
    }

    /**
     * Médicament sur liste I / II délivré sans prescripteur : la vente n'est pas bloquée (dépannage, renouvellement),
     * mais le titulaire est prévenu (notification + WhatsApp si configuré). Les stupéfiants restent bloqués par
     * {@link RxRegisterService#check}.
     */
    private void notifyNoPrescriber(Sale s, Draft d, SaleDtos.PrescriptionRequest rx, SellerContext seller) {
        boolean hasPrescriber = rx != null && (rx.prescriberId() != null || (rx.prescriber() != null && !rx.prescriber().isBlank()));
        if (hasPrescriber) {
            return;
        }
        List<String> labels = d.lines().stream().filter(l -> l.getProductId() != null && d.products().get(l.getProductId()) != null
                        && RxRegisterService.LISTED.contains(d.products().get(l.getProductId()).getDrugSchedule()))
                .map(SaleLine::getLabel).distinct().toList();
        if (labels.isEmpty()) {
            return;
        }
        String detail = String.join(", ", labels);
        audit.record("SALE_RX_NO_PRESCRIBER", "Sale", s.getId(), Map.of("number", s.getNumber(), "by", seller.name(), "products", detail));
        ownerAlerts.alert("RX_NO_PRESCRIBER", "Produit sur liste vendu sans prescripteur · " + s.getNumber(),
                seller.name() + " · " + detail, "/rx-register",
                "⚠️ " + ownerAlerts.pharmacyName() + "\nProduit sur liste délivré sans prescripteur (" + s.getNumber() + ") par "
                        + seller.name() + "\n" + detail, seller.userId(), "Sale", s.getId().toString());
    }

    /** Produits surveillés à la vente (Administration › WhatsApp) : le titulaire est prévenu, sauf s'il vend lui-même. */
    private void notifyWatched(Sale s, Draft d, SellerContext seller) {
        Map<UUID, Integer> qty = new java.util.LinkedHashMap<>();
        d.lines().stream().filter(l -> l.getProductId() != null).forEach(l -> qty.merge(l.getProductId(), l.getQuantity(), Integer::sum));
        List<String> hits = watchedProducts.matches(qty, d.products());
        if (hits.isEmpty()) {
            return;
        }
        String detail = String.join(", ", hits);
        // compté dans le rapport de fin de journée du titulaire
        audit.record("SALE_WATCHED_PRODUCT", "Sale", s.getId(), Map.of("number", s.getNumber(), "by", seller.name(), "products", detail));
        ownerAlerts.alert("WATCHED_SALE", "Vente d'un produit suivi · " + s.getNumber(), seller.name() + " · " + detail,
                "/bills", "👁️ " + ownerAlerts.pharmacyName() + "\nProduit suivi vendu (" + s.getNumber() + ") par " + seller.name()
                        + "\n" + detail + "\nMontant de la vente : " + money(s.getTotal()), seller.userId(), "Sale", s.getId().toString());
    }

    private static String money(Long v) {
        return v == null ? "-" : String.format(java.util.Locale.FRANCE, "%,d", v).replace('\u202f', ' ').replace('\u00a0', ' ') + " F";
    }

    /** Prix modifiés à la caisse : notification au(x) titulaire(s), sauf s'il a fait la vente lui-même. */
    private void notifyPriceOverride(Sale s, List<SaleLine> repriced, SellerContext seller) {
        String detail = repriced.stream().map(l -> l.getLabel() + " : " + money(l.getListPrice()) + " → " + money(l.getUnitPrice())
                        + (l.getQuantity() > 1 ? " ×" + l.getQuantity() : "")
                        + (l.getPriceNote() == null ? "" : " (" + l.getPriceNote() + ")"))
                .collect(java.util.stream.Collectors.joining(" ; "));
        String body = seller.name() + " · " + detail;
        // notification dans l'application + WhatsApp automatique (si WhatsApp Business est configuré)
        ownerAlerts.alert("PRICE_OVERRIDE", "Prix modifié en caisse · " + s.getNumber(), body, "/dashboard#prix-modifies",
                "✏️ " + ownerAlerts.pharmacyName() + "\nPrix modifié en caisse (" + s.getNumber() + ") par " + seller.name()
                        + "\n" + detail, seller.userId(), "Sale", s.getId().toString());
    }

    /** Remise accordée à la caisse : toujours signalée au titulaire (sauf s'il l'a faite lui-même). */
    private void notifyDiscount(Sale s, Draft d, SaleRequest req, SellerContext seller) {
        BigDecimal pct = d.subtotal() == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(d.discountTotal()).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(d.subtotal()), 1, RoundingMode.HALF_UP);
        String reason = discountReason(req.notes());
        String what = money(s.getDiscountTotal()) + " (" + pct.stripTrailingZeros().toPlainString() + " %) sur " + money(d.subtotal())
                + (s.getCustomerName() == null || s.getCustomerName().isBlank() ? "" : " · client " + s.getCustomerName())
                + (reason == null ? "" : " · motif : " + reason);
        ownerAlerts.alert("DISCOUNT_GRANTED", "Remise accordée · " + s.getNumber(), seller.name() + " · " + what, "/audit",
                "🏷️ " + ownerAlerts.pharmacyName() + "\nRemise accordée (" + s.getNumber() + ") par " + seller.name() + "\n" + what
                        + "\nTotal encaissé : " + money(s.getTotal()), seller.userId(), "Sale", s.getId().toString());
    }

    /** Motif de remise saisi à la caisse (ajouté aux notes de la vente : « Motif de remise : ... »). */
    public static String discountReason(String notes) {
        if (notes == null) {
            return null;
        }
        int i = notes.indexOf("Motif de remise : ");
        if (i < 0) {
            return null;
        }
        String r = notes.substring(i + "Motif de remise : ".length());
        int end = r.indexOf(" — ");
        r = (end < 0 ? r : r.substring(0, end)).trim();
        return r.isEmpty() ? null : r;
    }

    // ===================================================== attente / proforma

    @Transactional
    public SaleResponse hold(SaleRequest req, SellerContext seller) {
        SaleKind kind = req.kind() == null ? SaleKind.SALE : req.kind();
        Draft d = compute(req, kind);
        if (req.heldSaleId() != null) {
            deleteHeld(req.heldSaleId());
        }
        Sale s = header(req, kind, d, SaleStatus.HELD);
        s.setCashierId(seller.userId());
        s.setCashierName(seller.name());
        sessions.findCurrent(seller.userId()).ifPresent(cs -> {
            s.setSessionId(cs.getId());
            s.setTeam(cs.getTeam());
        });
        sales.save(s);
        for (SaleLine l : d.lines()) {
            l.setSaleId(s.getId());
            lines.save(l);
        }
        audit.record("SALE_HELD", "Sale", s.getId(), Map.of("total", s.getTotal()));
        return toResponse(s, d.lines(), List.of());
    }

    @Transactional(readOnly = true)
    public List<SaleResponse> held() {
        return sales.findByStatusOrderByCreatedAtDesc(SaleStatus.HELD).stream()
                .map(s -> toResponse(s, lines.findBySaleIdOrderByLineNo(s.getId()), List.of())).toList();
    }

    @Transactional
    public void cancelHeld(UUID id) {
        deleteHeld(id);
        audit.record("SALE_HELD_CANCELLED", "Sale", id, Map.of());
    }

    private void deleteHeld(UUID id) {
        Sale s = load(id);
        if (s.getStatus() != SaleStatus.HELD) {
            throw new ApiException(ErrorCode.SALE_STATE, "Seule une vente en attente peut être supprimée");
        }
        lines.deleteBySaleId(id);
        sales.delete(s);
        sales.flush();
    }

    @Transactional
    public SaleResponse createQuote(SaleRequest req, SellerContext seller, int validityDays) {
        Draft d = compute(req, SaleKind.SALE);
        Sale s = header(req, SaleKind.QUOTE, d, SaleStatus.QUOTE);
        s.setNumber(numbers.next(DocumentNumberService.DocType.PF));
        s.setCashierId(seller.userId());
        s.setCashierName(seller.name());
        s.setValidUntil(LocalDate.now().plusDays(validityDays));
        sales.save(s);
        for (SaleLine l : d.lines()) {
            l.setSaleId(s.getId());
            lines.save(l);
        }
        audit.record("QUOTE_CREATED", "Sale", s.getId(), Map.of("number", s.getNumber(), "total", s.getTotal()));
        return toResponse(s, d.lines(), List.of());
    }

    private void closeSource(SaleRequest req) {
        if (req.heldSaleId() != null) {
            // comptoirs servis en parallèle : deux vendeurs ont pu reprendre le même panier, un seul l'encaisse
            if (!sales.existsById(req.heldSaleId())) {
                throw new ApiException(ErrorCode.NOT_FOUND, "Ce panier en attente a déjà été encaissé, modifié ou annulé sur "
                        + "un autre poste : actualisez la caisse avant de continuer");
            }
            deleteHeld(req.heldSaleId());
        }
        if (req.quoteId() != null) {
            Sale q = load(req.quoteId());
            if (q.getStatus() == SaleStatus.QUOTE) {
                q.setStatus(SaleStatus.CONVERTED);
                sales.save(q);
            }
        }
    }

    // ==================================================== annulation / avoir

    /** Annulation d'une vente de la session en cours : remise en stock et contre-passation des comptes. */
    @Transactional
    public SaleResponse voidSale(UUID id, SaleDtos.VoidRequest req, SellerContext seller) {
        Sale s = load(id);
        if (s.getStatus() != SaleStatus.COMPLETED) {
            throw new ApiException(ErrorCode.SALE_STATE, "Seule une vente encaissée peut être annulée");
        }
        CashSession session = sessions.findById(s.getSessionId()).orElseThrow();
        if (session.getStatus() != SessionStatus.OPEN) {
            throw new ApiException(ErrorCode.SALE_STATE, "Session clôturée : faire un avoir");
        }
        String approver = approvals.check(seller, PERM_VOID, req.approvalToken());
        List<SaleLine> saleLines = lines.findBySaleIdOrderByLineNo(id);
        for (SaleLine l : saleLines) {
            if (l.getProductId() == null || l.getAllocations().isEmpty()) {
                continue;
            }
            Product p = products.findById(l.getProductId()).orElseThrow();
            batches.lockByProductFefo(p.getId());
            for (SaleLine.Allocation a : l.getAllocations()) {
                stock.restore(p, a.batchId(), a.lotNumber(), a.expiryDate(), a.boxes(), a.units(), MovementType.RETURN,
                        "VOID", "SALE_VOID", s.getNumber());
            }
        }
        for (SalePayment p : payments.findBySaleId(id)) {
            if (p.getMethod() == PaymentMethod.CREDIT && s.getCustomerId() != null) {
                accounts.movement(AccountType.CUSTOMER, s.getCustomerId(), AccountMovementType.CREDIT, p.getAmount(),
                        "VOID", null, s.getId(), session.getId(), "Annulation " + s.getNumber());
            }
            if (p.getMethod() == PaymentMethod.THIRD_PARTY && s.getPayerId() != null) {
                accounts.movement(AccountType.PAYER, s.getPayerId(), AccountMovementType.CREDIT, p.getAmount(),
                        "VOID", null, s.getId(), session.getId(), "Annulation " + s.getNumber());
            }
        }
        s.setStatus(SaleStatus.VOIDED);
        s.setVoidReason(req.reason());
        s.setVoidedBy(approver == null ? seller.name() : seller.name() + " (validé par " + approverName(approver) + ")");
        s.setVoidedAt(Instant.now());
        sales.save(s);
        rxRegister.markVoided(s.getId(), req.reason());
        audit.record("SALE_VOIDED", "Sale", s.getId(), Map.of("number", s.getNumber(), "total", s.getTotal(),
                "reason", req.reason(), "approvedBy", String.valueOf(approver)));
        ownerAlerts.alert("SALE_CANCELLED", "Vente annulée · " + s.getNumber(), "Annulée par " + s.getVoidedBy() + " · "
                        + money(s.getTotal()) + " · motif : " + req.reason(), "/bills", null,
                seller.userId(), "Sale", s.getId().toString());
        return get(id);
    }

    /** Mode de remboursement par défaut : comme le client a payé (réparti sur les modes encaissés). */
    public static final String REFUND_ORIGINAL = "ORIGINAL";
    public static final String CUSTOMER_CREDIT = "CUSTOMER_CREDIT";

    /** Mode accepté pour rembourser : un moyen d'encaissement (pas CREDIT ni THIRD_PARTY) ou CUSTOMER_CREDIT. */
    private static String refundMethod(String raw) {
        String m = raw == null ? "" : raw.trim().toUpperCase();
        if (CUSTOMER_CREDIT.equals(m)) {
            return m;
        }
        try {
            PaymentMethod pm = PaymentMethod.valueOf(m);
            if (pm != PaymentMethod.CREDIT && pm != PaymentMethod.THIRD_PARTY) {
                return pm.name();
            }
        } catch (IllegalArgumentException e) {
            // message ci-dessous
        }
        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Mode de remboursement invalide : " + raw);
    }

    /**
     * Remboursement « comme le client a payé » : le montant est réparti sur les modes encaissés (espèces, Wave, Orange
     * Money…, la part à crédit revient sur le compte du client) au prorata de ce qui reste à rembourser sur chacun,
     * après les avoirs déjà faits. Le reste d'arrondi va au mode le plus important.
     */
    List<CreditNote.Refund> originalSplit(Sale s, long total) {
        Map<String, Long> left = new LinkedHashMap<>();
        for (SalePayment p : payments.findBySaleId(s.getId())) {
            if (p.getMethod() == PaymentMethod.THIRD_PARTY || p.getAmount() <= 0) {
                continue;
            }
            left.merge(p.getMethod() == PaymentMethod.CREDIT ? CUSTOMER_CREDIT : p.getMethod().name(), p.getAmount(), Long::sum);
        }
        for (CreditNote c : creditNotes.findBySaleId(s.getId())) {
            for (CreditNote.Refund r : c.refunds()) {
                left.computeIfPresent(r.method(), (k, v) -> v - r.amount());
            }
        }
        left.replaceAll((k, v) -> Math.max(0, v));
        left.values().removeIf(v -> v == 0);
        if (left.isEmpty()) {
            // vente sans paiement exploitable (reprise, part entièrement prise en charge…) : remboursé en espèces
            return total == 0 ? List.of() : List.of(new CreditNote.Refund(PaymentMethod.CASH.name(), total));
        }
        long avail = left.values().stream().mapToLong(Long::longValue).sum();
        String biggest = left.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        Map<String, Long> parts = new LinkedHashMap<>();
        long given = 0;
        for (Map.Entry<String, Long> e : left.entrySet()) {
            long part = Math.min(e.getValue(), BigDecimal.valueOf(total).multiply(BigDecimal.valueOf(e.getValue()))
                    .divide(BigDecimal.valueOf(avail), 0, RoundingMode.FLOOR).longValue());
            parts.put(e.getKey(), part);
            given += part;
        }
        parts.merge(biggest, total - given, Long::sum);
        List<CreditNote.Refund> out = new ArrayList<>();
        parts.entrySet().stream().filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(e -> out.add(new CreditNote.Refund(e.getKey(), e.getValue())));
        return out;
    }

    /** Avoir : retour partiel ou total, remboursé comme le client a payé, par un mode choisi, ou en crédit client. */
    @Transactional
    public SaleDtos.CreditNoteResponse createReturn(UUID saleId, SaleDtos.ReturnRequest req, SellerContext seller) {
        Sale s = load(saleId);
        if (s.getStatus() != SaleStatus.COMPLETED || s.getKind() == SaleKind.QUOTE) {
            throw new ApiException(ErrorCode.SALE_STATE, "Retour impossible sur cette vente");
        }
        String approver = approvals.check(seller, PERM_VOID, req.approvalToken());
        String asked = req.refundMethod() == null || req.refundMethod().isBlank() ? REFUND_ORIGINAL
                : req.refundMethod().trim().toUpperCase();
        if (!REFUND_ORIGINAL.equals(asked)) {
            refundMethod(asked);
        }
        if (req.refunds() != null) {
            req.refunds().forEach(r -> refundMethod(r.method()));
        }
        Map<UUID, SaleLine> byId = lines.findBySaleIdOrderByLineNo(saleId).stream()
                .collect(Collectors.toMap(SaleLine::getId, l -> l));
        List<CreditNote.Line> noteLines = new ArrayList<>();
        long total = 0;
        String number = numbers.next(DocumentNumberService.DocType.AV);
        for (SaleDtos.ReturnLineRequest r : req.lines()) {
            SaleLine l = byId.get(r.saleLineId());
            if (l == null) {
                throw ApiException.notFound("Ligne de vente");
            }
            if (l.getReturnedQty() + r.quantity() > l.getQuantity()) {
                throw new ApiException(ErrorCode.RETURN_EXCEEDS_SALE);
            }
            long amount = Math.round((double) l.getLineTotal() * r.quantity() / l.getQuantity());
            // La part prise en charge par le tiers payant ne se rembourse pas au patient
            if (s.getTotal() > 0 && s.getPayerAmount() > 0) {
                amount = Math.round((double) amount * s.getPatientAmount() / s.getTotal());
            }
            total += amount;
            if (req.restock() && s.getKind() == SaleKind.SALE && l.getProductId() != null) {
                restockReturn(l, r.quantity(), number);
            }
            l.setReturnedQty(l.getReturnedQty() + r.quantity());
            lines.save(l);
            noteLines.add(new CreditNote.Line(l.getId(), l.getProductId(), l.getLabel(), l.getMode(), r.quantity(), amount));
        }
        // Répartition du remboursement par mode
        List<CreditNote.Refund> split;
        if (req.refunds() != null && !req.refunds().isEmpty()) {
            Map<String, Long> m = new LinkedHashMap<>();
            req.refunds().stream().filter(r -> r.amount() > 0).forEach(r -> m.merge(refundMethod(r.method()), r.amount(), Long::sum));
            long sum = m.values().stream().mapToLong(Long::longValue).sum();
            if (sum != total) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "La répartition du remboursement (" + sum
                        + ") ne correspond pas au montant de l'avoir (" + total + ")",
                        GlobalExceptionHandler.details("total", total, "split", sum));
            }
            split = m.entrySet().stream().map(e -> new CreditNote.Refund(e.getKey(), e.getValue())).toList();
        } else if (REFUND_ORIGINAL.equals(asked)) {
            split = originalSplit(s, total);
        } else {
            split = total == 0 ? List.of() : List.of(new CreditNote.Refund(asked, total));
        }
        long cashOut = split.stream().filter(r -> PaymentMethod.CASH.name().equals(r.method())).mapToLong(CreditNote.Refund::amount).sum();
        long toAccount = split.stream().filter(r -> CUSTOMER_CREDIT.equals(r.method())).mapToLong(CreditNote.Refund::amount).sum();
        if (toAccount > 0 && s.getCustomerId() == null) {
            // client de passage : retrouvé par son téléphone ou créé, puis rattaché à la vente (l'avoir reste à son nom)
            if (req.customerName() == null || req.customerName().isBlank()) {
                throw new ApiException(ErrorCode.CUSTOMER_REQUIRED,
                        "Avoir gardé : indiquez le nom et le téléphone du client (vente sans client)");
            }
            Customer c = accounts.walkInCustomer(req.customerName(), req.customerPhone(), null);
            s.setCustomerId(c.getId());
            s.setCustomerName(c.getName());
            sales.save(s);
        }
        // espèces rendues : sortie du tiroir de la session ouverte (obligatoire) ; autres modes rattachés si une session est ouverte
        Optional<CashSession> open = sessions.findCurrent(seller.userId());
        if (cashOut > 0 && open.isEmpty()) {
            throw new ApiException(ErrorCode.CASH_SESSION_REQUIRED);
        }
        CreditNote cn = new CreditNote();
        cn.setId(UUID.randomUUID());
        cn.setNumber(number);
        cn.setSaleId(saleId);
        cn.setSessionId(open.map(CashSession::getId).orElse(null));
        cn.setReason(req.reason());
        cn.setTotal(total);
        cn.setRefundSplit(new ArrayList<>(split));
        cn.setRefundMethod(split.size() == 1 ? split.get(0).method() : split.isEmpty() ? asked : CreditNote.MIXED);
        cn.setRestocked(req.restock());
        cn.setLines(noteLines);
        cn.setCreatedBy(approver == null ? seller.name() : seller.name() + " (validé par " + approverName(approver) + ")");
        creditNotes.save(cn);
        if (toAccount > 0) {
            accounts.movement(AccountType.CUSTOMER, s.getCustomerId(), AccountMovementType.CREDIT, toAccount,
                    CUSTOMER_CREDIT, number, saleId, null, "Avoir " + number);
        }
        audit.record("CREDIT_NOTE_CREATED", "CreditNote", cn.getId(), Map.of("number", number, "sale", s.getNumber(),
                "total", total, "refundMethod", cn.getRefundMethod(), "refunds", split.stream()
                        .map(r -> r.method() + " " + r.amount()).toList(), "restock", req.restock()));
        return toCreditNote(cn, s.getNumber());
    }

    private void restockReturn(SaleLine l, int quantity, String ref) {
        Product p = products.findById(l.getProductId()).orElseThrow();
        batches.lockByProductFefo(p.getId());
        boolean unit = SaleMode.valueOf(l.getMode()) == SaleMode.UNIT;
        int remaining = quantity;
        for (SaleLine.Allocation a : l.getAllocations()) {
            if (remaining == 0) {
                break;
            }
            int available = unit ? a.units() : a.boxes();
            int back = Math.min(available, remaining);
            if (back <= 0) {
                continue;
            }
            if (a.expiryDate() != null && a.expiryDate().isBefore(LocalDate.now())) {
                remaining -= back; // lot périmé : non remis en vente
                continue;
            }
            stock.restore(p, a.batchId(), a.lotNumber(), a.expiryDate(), unit ? 0 : back, unit ? back : 0,
                    MovementType.RETURN, "CUSTOMER_RETURN", "CREDIT_NOTE", ref);
            remaining -= back;
        }
    }

    /**
     * Client inscrit sur la facture d'une vente faite sans client du fichier (« Client fidèle » par défaut) : nom et
     * téléphone saisis au moment d'imprimer ou d'envoyer la facture, gardés pour les réimpressions. Le reçu n'en dépend
     * pas. Refusé pour une vente rattachée à un client enregistré (c'est sa fiche qui fait foi).
     */
    @Transactional
    public SaleResponse setInvoiceContact(UUID id, SaleDtos.InvoiceContactRequest req) {
        Sale s = load(id);
        if (s.getCustomerId() != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Vente d'un client enregistré : modifiez plutôt sa fiche client");
        }
        if (s.getStatus() != SaleStatus.COMPLETED && s.getStatus() != SaleStatus.VOIDED) {
            throw new ApiException(ErrorCode.SALE_STATE, "Seule une vente encaissée a une facture");
        }
        String name = req.name() == null || req.name().isBlank() ? null : req.name().trim().replaceAll("\\s+", " ");
        String phone = req.phone() == null || req.phone().isBlank() ? null : req.phone().trim();
        String before = s.getCustomerName();
        s.setCustomerName(name);
        s.setCustomerPhone(phone);
        sales.save(s);
        audit.record("SALE_INVOICE_CONTACT", "Sale", s.getId(), Map.of("number", String.valueOf(s.getNumber()),
                "before", String.valueOf(before), "after", String.valueOf(name)));
        return get(id);
    }

    // ================================================================ lecture

    @Transactional(readOnly = true)
    public SaleResponse get(UUID id) {
        Sale s = load(id);
        return toResponse(s, lines.findBySaleIdOrderByLineNo(id), payments.findBySaleId(id));
    }

    /** Ventes à la charge d'un tiers payant (écran Tiers payant › Créances), sans limite de période. */
    @Transactional(readOnly = true)
    public PageResponse<SaleResponse> searchThirdParty(SaleStatus status, UUID payerId, Pageable pageable) {
        return page(sales.searchThirdParty(status, payerId, pageable));
    }

    @Transactional(readOnly = true)
    public PageResponse<SaleResponse> search(SaleStatus status, SaleKind kind, UUID sessionId, UUID customerId,
                                             String q, Instant from, Instant to, Pageable pageable) {
        return page(sales.search(status, kind, sessionId, customerId, q == null || q.isBlank() ? null : q.trim(), from,
                to, pageable));
    }

    private PageResponse<SaleResponse> page(org.springframework.data.domain.Page<Sale> page) {
        List<UUID> ids = page.getContent().stream().map(Sale::getId).toList();
        Map<UUID, List<SaleLine>> ls = ids.isEmpty() ? Map.of()
                : lines.findBySaleIdIn(ids).stream().collect(Collectors.groupingBy(SaleLine::getSaleId));
        Map<UUID, List<SalePayment>> ps = ids.isEmpty() ? Map.of()
                : payments.findBySaleIdIn(ids).stream().collect(Collectors.groupingBy(SalePayment::getSaleId));
        return PageResponse.of(page, s -> toResponse(s, ls.getOrDefault(s.getId(), List.of()),
                ps.getOrDefault(s.getId(), List.of())));
    }

    /** Ventes complètes (lignes, paiements) dans l'ordre des identifiants donnés, en trois requêtes. */
    @Transactional(readOnly = true)
    public List<SaleResponse> responses(List<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<UUID, Sale> byId = sales.findAllById(ids).stream().collect(Collectors.toMap(Sale::getId, s -> s));
        Map<UUID, List<SaleLine>> ls = lines.findBySaleIdIn(ids).stream().collect(Collectors.groupingBy(SaleLine::getSaleId));
        Map<UUID, List<SalePayment>> ps = payments.findBySaleIdIn(ids).stream().collect(Collectors.groupingBy(SalePayment::getSaleId));
        return ids.stream().filter(byId::containsKey).map(id -> toResponse(byId.get(id), ls.getOrDefault(id, List.of()).stream()
                .sorted(java.util.Comparator.comparingInt(SaleLine::getLineNo)).toList(),
                ps.getOrDefault(id, List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public List<SaleDtos.CreditNoteResponse> creditNotes(UUID saleId) {
        Sale s = load(saleId);
        return creditNotes.findBySaleId(saleId).stream().map(c -> toCreditNote(c, s.getNumber())).toList();
    }

    /** Session de caisse en cours, pour la file de dispensation. */
    public record OpenSession(UUID id, String number, String team, UUID cashierId, String cashierName, Instant openedAt,
                              boolean mine) {
    }

    /** File de dispensation : ventes (avec leurs lignes) et avoirs des caisses en cours, sans les factures closes. */
    public record OpenSessionsBoard(List<OpenSession> sessions, List<SaleResponse> sales,
                                    List<SaleDtos.CreditNoteResponse> creditNotes, Instant at) {
    }

    /**
     * Ventes de la caisse en cours, commune à toute la pharmacie, avec le vendeur de chacune. Plusieurs caisses encore
     * ouvertes (ouvertes avant la règle « une caisse à la fois ») : toutes pour un responsable (contrôle des caisses ou
     * finances), sinon celle où l'utilisateur vend.
     */
    @Transactional(readOnly = true)
    public OpenSessionsBoard openSessionsBoard(SellerContext seller, boolean allSessions) {
        List<CashSession> open = allSessions ? sessions.findByStatusOrderByOpenedAt(SessionStatus.OPEN)
                : sessions.findCurrent(seller.userId()).map(List::of).orElse(List.of());
        List<OpenSession> out = open.stream().map(cs -> new OpenSession(cs.getId(), cs.getNumber(), cs.getTeam(), cs.getCashierId(),
                cs.getCashierName(), cs.getOpenedAt(), cs.getCashierId() != null && cs.getCashierId().equals(seller.userId()))).toList();
        if (open.isEmpty()) {
            return new OpenSessionsBoard(out, List.of(), List.of(), Instant.now());
        }
        List<Sale> list = sales.findBySessionIdIn(open.stream().map(CashSession::getId).toList()).stream()
                .filter(s -> s.getStatus() == SaleStatus.COMPLETED || s.getStatus() == SaleStatus.VOIDED)
                .sorted(java.util.Comparator.comparing((Sale s) -> s.getCompletedAt() == null ? s.getCreatedAt() : s.getCompletedAt()).reversed())
                .toList();
        List<UUID> ids = list.stream().map(Sale::getId).toList();
        Map<UUID, List<SaleLine>> ls = ids.isEmpty() ? Map.of()
                : lines.findBySaleIdIn(ids).stream().collect(Collectors.groupingBy(SaleLine::getSaleId));
        Map<UUID, List<SalePayment>> ps = ids.isEmpty() ? Map.of()
                : payments.findBySaleIdIn(ids).stream().collect(Collectors.groupingBy(SalePayment::getSaleId));
        Map<UUID, String> numbersById = list.stream().collect(Collectors.toMap(Sale::getId, Sale::getNumber));
        List<SaleDtos.CreditNoteResponse> notes = ids.isEmpty() ? List.of()
                : creditNotes.findBySaleIdIn(ids).stream().map(c -> toCreditNote(c, numbersById.get(c.getSaleId()))).toList();
        return new OpenSessionsBoard(out, list.stream().map(s -> toResponse(s, ls.getOrDefault(s.getId(), List.of()),
                ps.getOrDefault(s.getId(), List.of()))).toList(), notes, Instant.now());
    }

    /** Compte rendu de la journée par équipe (ventes encaissées, hors annulations). */
    @Transactional(readOnly = true)
    public SaleDtos.DailySummary daily(LocalDate date) {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElseThrow();
        ZoneId zone = ZoneId.of(t.getTimezone());
        Instant from = date.atStartOfDay(zone).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(zone).toInstant();
        List<Sale> list = sales.findCompletedBetween(from, to);
        Map<UUID, List<SalePayment>> ps = list.isEmpty() ? Map.of()
                : payments.findBySaleIdIn(list.stream().map(Sale::getId).toList()).stream()
                .collect(Collectors.groupingBy(SalePayment::getSaleId));
        Map<String, List<Sale>> byTeam = list.stream()
                .collect(Collectors.groupingBy(s -> s.getTeam() == null ? "SANS_EQUIPE" : s.getTeam(), LinkedHashMap::new,
                        Collectors.toList()));
        List<SaleDtos.TeamSummary> teams = byTeam.entrySet().stream()
                .map(e -> summarize(e.getKey(), e.getValue(), ps)).toList();
        return new SaleDtos.DailySummary(date, summarize("GLOBAL", list, ps), teams);
    }

    static SaleDtos.TeamSummary summarize(String team, List<Sale> list, Map<UUID, List<SalePayment>> ps) {
        long revenue = list.stream().mapToLong(Sale::getTotal).sum();
        Map<String, Long> byMethod = new LinkedHashMap<>();
        long credit = 0;
        for (Sale s : list) {
            for (SalePayment p : ps.getOrDefault(s.getId(), List.of())) {
                byMethod.merge(p.getMethod().name(), p.getAmount(), Long::sum);
                if (p.getMethod() == PaymentMethod.CREDIT) {
                    credit += p.getAmount();
                }
            }
        }
        List<Sale> visa = list.stream().filter(s -> s.getKind() == SaleKind.VISA).toList();
        return new SaleDtos.TeamSummary(team, list.size(), revenue, list.stream().mapToLong(Sale::getDiscountTotal).sum(),
                list.stream().mapToLong(Sale::getPayerAmount).sum(), credit, visa.size(),
                visa.stream().mapToLong(Sale::getTotal).sum(), list.isEmpty() ? 0 : revenue / list.size(), byMethod);
    }

    // ============================================================ utilitaires

    private Sale header(SaleRequest req, SaleKind kind, Draft d, SaleStatus status) {
        Sale s = new Sale();
        s.setKind(kind);
        s.setStatus(status);
        s.setOrderType(req.orderType() == null ? "DIRECT" : req.orderType());
        s.setSubtotal(d.subtotal());
        s.setDiscountTotal(d.discountTotal());
        s.setTotal(d.total());
        s.setPayerAmount(d.payerAmount());
        s.setPatientAmount(d.patientAmount());
        s.setRxRequired(d.rxRequired());
        if (d.customer() != null) {
            s.setCustomerId(d.customer().getId());
            s.setCustomerName(d.customer().getName());
            s.setCustomerPhone(d.customer().getPhone());
        } else {
            s.setCustomerName(req.customerName());
            s.setCustomerPhone(req.customerPhone());
        }
        if (d.payer() != null) {
            s.setPayerId(d.payer().getId());
            s.setMemberId(d.member() == null ? null : d.member().getId());
            s.setCoveragePct(d.coveragePct());
        }
        if (req.prescription() != null) {
            s.setPrescriptionNumber(req.prescription().number());
            s.setPrescriber(req.prescription().prescriber());
        }
        s.setNotes(req.notes());
        s.setQuoteId(req.quoteId());
        return s;
    }

    private SalePayment savePayment(Sale s, PaymentMethod method, long amount, String reference, long fee) {
        SalePayment p = new SalePayment();
        p.setFeeAmount(fee);
        p.setId(UUID.randomUUID());
        p.setSaleId(s.getId());
        p.setMethod(method);
        p.setAmount(amount);
        p.setReference(reference);
        return payments.save(p);
    }

    private Long maxCredit(UUID userId) {
        User u = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        long max = 0;
        for (Role r : u.getRoles()) {
            if (!r.getPermissions().contains(PERM_CREDIT)) {
                continue;
            }
            if (r.getMaxCreditAmount() == null) {
                return null;
            }
            max = Math.max(max, r.getMaxCreditAmount());
        }
        return max;
    }

    private String approverName(String approverId) {
        return users.findById(UUID.fromString(approverId)).map(User::fullName).orElse(approverId);
    }

    public Sale load(UUID id) {
        return sales.findById(id).orElseThrow(() -> ApiException.notFound("Vente"));
    }

    SaleResponse toResponse(Sale s, List<SaleLine> ls, List<SalePayment> ps) {
        return new SaleResponse(s.getId(), s.getNumber(), s.getKind(), s.getStatus(), s.getOrderType(), s.getSessionId(),
                s.getTeam(), s.getCashierId(), s.getCashierName(), s.getCustomerId(), s.getCustomerName(), s.getCustomerPhone(),
                s.getPayerId(), s.getMemberId(), s.getCoveragePct(), s.getSubtotal(), s.getDiscountTotal(), s.getTotal(),
                s.getPayerAmount(), s.getPatientAmount(), s.getPaidAmount(), s.getCashTendered(), s.getChangeAmount(),
                s.isRxRequired(), s.getPrescriptionNumber(), s.getPrescriber(), s.getPrescriptionCheckedBy(),
                s.getDiscountApprovedBy(), s.getNotes(), s.getVoidReason(), s.getVoidedBy(), s.getVoidedAt(),
                s.getValidUntil(), s.getCreatedAt(), s.getCompletedAt(),
                ls.stream().map(l -> new SaleDtos.LineResponse(l.getId(), l.getLineNo(), l.getProductId(), l.getLabel(),
                        SaleMode.valueOf(l.getMode()), l.getQuantity(), l.getUnitPrice(), l.getDiscountAmount(),
                        l.getLineTotal(), l.getVatRate(), l.isRxRequired(), l.getReturnedQty(), l.getAllocations(),
                        l.getListPrice(), l.getPriceNote(), l.getPromotionId(), l.getPromoBasePrice(),
                        l.getStockBefore(), l.getStockAfter(), l.getStockUpb())).toList(),
                ps.stream().map(p -> new SaleDtos.PaymentResponse(p.getMethod(), p.getAmount(), p.getReference(), p.getFeeAmount())).toList(),
                s.getId() != null && s.getStatus() == SaleStatus.COMPLETED ? signer.verificationUrl(s.getId()) : null,
                s.getCorrections() == null ? List.of() : s.getCorrections());
    }

    private static SaleDtos.CreditNoteResponse toCreditNote(CreditNote c, String saleNumber) {
        return new SaleDtos.CreditNoteResponse(c.getId(), c.getNumber(), c.getSaleId(), saleNumber, c.getReason(),
                c.getTotal(), c.getRefundMethod(), c.isRestocked(), c.getLines(), c.getCreatedBy(), c.getCreatedAt(),
                c.refunds());
    }
}
