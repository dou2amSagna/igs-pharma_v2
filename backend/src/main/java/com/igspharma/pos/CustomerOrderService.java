package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.PromotionService;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.OwnerAlertService;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.domain.CashSession;
import com.igspharma.pos.domain.CashSessionRepository;
import com.igspharma.pos.domain.Customer;
import com.igspharma.pos.domain.CustomerOrder;
import com.igspharma.pos.domain.CustomerOrderRepository;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.CashMovementType;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SessionStatus;
import com.igspharma.pos.domain.SaleLine;
import com.igspharma.pos.domain.SaleLineRepository;
import com.igspharma.pos.domain.SaleRepository;
import com.igspharma.stock.StockService;
import com.igspharma.whatsapp.WhatsAppService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Commandes clients : produits à faire venir pour un patient. L'acompte est un règlement sur le compte du client
 * (avoir) ; au retrait, la vente se paie par l'avoir (paiement CREDIT dans la limite de l'avoir) et la commande est
 * close. Une commande annulée laisse l'acompte en avoir, ou le rend en espèces (sortie de caisse).
 *
 * <p>Avoirs clients ({@link CustomerOrder.Kind#AVOIR}) : même moteur. Le client paie d'avance (tout ou partie) un
 * produit manquant ; dès que tout est en stock, l'avoir passe « à prévenir » et le client est prévenu sur WhatsApp
 * (automatiquement si l'envoi AVOIR_READY est actif, sinon par la pharmacie, journal des contacts à l'appui) pour
 * venir le récupérer ou se le faire livrer. La remise peut se faire en plusieurs fois : chaque vente rattachée
 * décompte ce qu'elle a remis, et l'avoir n'est clos que quand tout est remis.
 */
@Service
@RequiredArgsConstructor
public class CustomerOrderService {

    public record LineRequest(@NotNull UUID productId, @Positive int quantity) {
    }

    public record OrderRequest(@NotNull UUID customerId, @NotEmpty List<@Valid LineRequest> lines,
                               @Size(max = 500) String notes, @Min(0) Long deposit, PaymentMethod depositMethod) {
    }

    /**
     * Nouvel avoir client : client enregistré (customerId) ou nom et téléphone (client retrouvé par son numéro, sinon
     * créé) ; paid = montant payé tout de suite (caisse ouverte obligatoire).
     */
    public record AvoirRequest(UUID customerId, @Size(max = 160) String customerName, @Size(max = 40) String phone,
                               @NotEmpty List<@Valid LineRequest> lines, @Min(0) Long paid, PaymentMethod method,
                               @Size(max = 100) String reference, @Size(max = 500) String notes,
                               CustomerOrder.Delivery delivery, @Size(max = 300) String deliveryAddress) {
    }

    public record DepositRequest(@Positive long amount, @NotNull PaymentMethod method, @Size(max = 100) String reference) {
    }

    public record CancelRequest(@Size(max = 300) String reason, boolean refund) {
    }

    public record RefundRequest(@Positive long amount, @Size(max = 300) String comment) {
    }

    public record CollectRequest(@NotNull UUID saleId) {
    }

    /** Contact noté par la pharmacie : WHATSAPP (message ouvert), CALL (appel), OTHER. */
    public record ContactRequest(@NotBlank @Pattern(regexp = "WHATSAPP|CALL|OTHER") String how,
                                 @Size(max = 300) String text) {
    }

    public record DeliveryRequest(@NotNull CustomerOrder.Delivery delivery, @Size(max = 300) String address) {
    }

    public record LineStatus(UUID productId, String name, int quantity, long unitPrice, int stockBoxes, boolean available,
                             int served, int remaining) {
    }

    /**
     * state : WAIT (en attente du produit), PART (en partie disponible), READY (tout est là, client à prévenir),
     * TOLD (client prévenu), DONE (remis / retiré), CANCELLED.
     */
    public record OrderResponse(UUID id, String number, UUID customerId, String customerName, String phone,
                                List<LineStatus> lines, long total, long deposit, CustomerOrder.Status status, UUID saleId,
                                Instant notifiedAt, String notes, String cancelReason, Instant createdAt, String createdBy,
                                long customerAvoir, CustomerOrder.Kind kind, String state, CustomerOrder.Delivery delivery,
                                String deliveryAddress, Instant readyAt, List<CustomerOrder.Contact> contacts,
                                List<UUID> saleIds, String readyMessage, String waitMessage, long served) {
    }

    /** Réglages de la page Avoirs clients : envoi automatique (type WhatsApp AVOIR_READY) possible ou non. */
    public record AvoirSettings(boolean autoNotify, boolean whatsappReady) {
    }

    private static final EnumSet<CustomerOrder.Status> OPEN =
            EnumSet.of(CustomerOrder.Status.PENDING, CustomerOrder.Status.AVAILABLE, CustomerOrder.Status.NOTIFIED);
    /** Un nouvel essai d'envoi automatique au plus toutes les 6 heures (WhatsApp coupé, numéro refusé...). */
    static final Duration AUTO_RETRY = Duration.ofHours(6);
    static final String AVOIR_ALERT = "AVOIR_READY";

    private final CustomerOrderRepository orders;
    private final ProductRepository products;
    private final StockService stock;
    private final AccountService accounts;
    private final CashSessionService cashSessions;
    private final CashSessionRepository sessions;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final WhatsAppService whatsapp;
    private final OwnerAlertService ownerAlerts;
    private final SaleRepository sales;
    private final SaleLineRepository saleLines;
    private final TenantRepository tenants;
    private final PromotionService promotions;
    private final CustomerCreditCorrectionService creditCorrections;

    /** Liste ; la disponibilité est relue : quand tout est en stock, la commande passe « disponible ». */
    @Transactional
    public List<OrderResponse> list(boolean openOnly) {
        return list(CustomerOrder.Kind.ORDER, openOnly);
    }

    @Transactional
    public List<OrderResponse> list(CustomerOrder.Kind kind, boolean openOnly) {
        List<CustomerOrder> list = openOnly ? orders.findTop500ByKindAndStatusInOrderByCreatedAtDesc(kind, OPEN)
                : orders.findTop500ByKindOrderByCreatedAtDesc(kind);
        return list.stream().map(this::refreshAndMap).toList();
    }

    @Transactional
    public OrderResponse get(UUID id) {
        return refreshAndMap(load(id));
    }

    @Transactional
    public OrderResponse create(OrderRequest req, SellerContext seller) {
        Customer c = accounts.loadCustomer(req.customerId());
        CustomerOrder o = new CustomerOrder();
        o.setId(UUID.randomUUID());
        o.setNumber(numbers.next(DocumentNumberService.DocType.CC));
        o.setCustomerId(c.getId());
        o.setCustomerName(c.getName());
        o.setPhone(c.getPhone());
        long total = 0;
        for (LineRequest l : req.lines()) {
            Product p = products.findById(l.productId()).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
            o.getLines().add(new CustomerOrder.Line(p.getId(), p.getName(), l.quantity(), p.getSalePriceBox()));
            total += p.getSalePriceBox() * l.quantity();
        }
        o.setTotal(total);
        o.setNotes(blank(req.notes()));
        o.setCreatedBy(seller.name());
        orders.save(o);
        audit.record("CUSTOMER_ORDER_CREATED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(),
                "customer", c.getName(), "total", total));
        if (req.deposit() != null && req.deposit() > 0) {
            deposit(o.getId(), new DepositRequest(req.deposit(), req.depositMethod() == null ? PaymentMethod.CASH
                    : req.depositMethod(), null), seller);
        }
        return refreshAndMap(load(o.getId()));
    }

    /**
     * Avoir client : produits dus au prix du jour (promotion en cours comprise), paiement d'avance facultatif versé
     * sur le compte du client. Le téléphone WhatsApp est obligatoire : c'est par là que le client est prévenu.
     */
    @Transactional
    public OrderResponse createAvoir(AvoirRequest req, SellerContext seller) {
        Customer c = avoirCustomer(req);
        String phone = blank(req.phone()) != null ? req.phone().trim()
                : c.getWhatsapp() != null && !c.getWhatsapp().isBlank() ? c.getWhatsapp() : c.getPhone();
        if (digits(phone).length() < 9) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Indiquez le téléphone WhatsApp du client pour pouvoir le prévenir.");
        }
        CustomerOrder o = new CustomerOrder();
        o.setId(UUID.randomUUID());
        o.setKind(CustomerOrder.Kind.AVOIR);
        o.setNumber(numbers.next(DocumentNumberService.DocType.BAV));
        o.setCustomerId(c.getId());
        o.setCustomerName(c.getName());
        o.setPhone(phone);
        Map<UUID, PromotionService.PromoPrice> promo = promotions.activeFor(req.lines().stream().map(LineRequest::productId).toList());
        Map<UUID, Integer> qty = new LinkedHashMap<>();
        req.lines().forEach(l -> qty.merge(l.productId(), l.quantity(), Integer::sum));
        long total = 0;
        for (Map.Entry<UUID, Integer> e : qty.entrySet()) {
            Product p = products.findById(e.getKey()).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
            PromotionService.PromoPrice pp = promo.get(p.getId());
            long price = pp != null ? pp.price() : p.getSalePriceBox();
            o.getLines().add(new CustomerOrder.Line(p.getId(), p.getName(), e.getValue(), price, 0));
            total += price * e.getValue();
        }
        long paid = req.paid() == null ? 0 : Math.min(total, req.paid());
        if (paid > 0 && sessions.findByCashierIdAndStatus(seller.userId(), SessionStatus.OPEN).isEmpty()) {
            throw new ApiException(ErrorCode.CASH_SESSION_REQUIRED,
                    "Ouvrez votre caisse pour encaisser le paiement de l'avoir (ou mettez « Payé maintenant » à 0).");
        }
        o.setTotal(total);
        o.setNotes(blank(req.notes()));
        o.setDelivery(req.delivery() == null ? CustomerOrder.Delivery.PICKUP : req.delivery());
        o.setDeliveryAddress(o.getDelivery() == CustomerOrder.Delivery.DELIVERY
                ? firstNonBlank(req.deliveryAddress(), c.getAddress()) : null);
        o.setCreatedBy(seller.name());
        orders.save(o);
        audit.record("CUSTOMER_AVOIR_CREATED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(),
                "customer", c.getName(), "total", total, "paid", paid));
        if (paid > 0) {
            deposit(o.getId(), new DepositRequest(paid, req.method() == null ? PaymentMethod.CASH : req.method(),
                    req.reference()), seller);
        }
        return refreshAndMap(load(o.getId()));
    }

    /** Acompte : règlement sur le compte du client (avoir) ; en espèces, il entre dans la caisse du vendeur. */
    @Transactional
    public OrderResponse deposit(UUID id, DepositRequest req, SellerContext seller) {
        CustomerOrder o = load(id);
        requireOpen(o);
        long amount = req.amount();
        if (o.getKind() == CustomerOrder.Kind.AVOIR) {
            long rest = Math.max(0, o.getTotal() - o.getDeposit());
            if (rest <= 0) {
                throw new ApiException(ErrorCode.CONFLICT, "L'avoir " + o.getNumber() + " est déjà entièrement payé.");
            }
            amount = Math.min(amount, rest);
        }
        accounts.pay(AccountType.CUSTOMER, o.getCustomerId(),
                new AccountService.PaymentRequest(amount, req.method(), req.reference(),
                        (o.getKind() == CustomerOrder.Kind.AVOIR ? "Paiement avoir " : "Acompte ") + o.getNumber()), seller);
        o.setDeposit(o.getDeposit() + amount);
        o.setUpdatedAt(Instant.now());
        if (o.getKind() == CustomerOrder.Kind.AVOIR) {
            log(o, "PAY", "Encaissé " + OwnerAlertService.money(amount) + " (" + methodLabel(req.method()) + ")", false, seller.name());
        }
        orders.save(o);
        return refreshAndMap(o);
    }

    @Transactional
    public OrderResponse notified(UUID id) {
        CustomerOrder o = load(id);
        requireOpen(o);
        // message automatique au client (WhatsApp Business de la pharmacie ou d'IGS), sauf s'il est déjà prévenu
        if (o.getStatus() != CustomerOrder.Status.NOTIFIED) {
            queueReady(o);
        }
        o.setStatus(CustomerOrder.Status.NOTIFIED);
        o.setNotifiedAt(Instant.now());
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        audit.record("CUSTOMER_ORDER_NOTIFIED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber()));
        return refreshAndMap(o);
    }

    /**
     * Contact noté sur un avoir (message WhatsApp ouvert depuis la page, appel...). Quand tout est disponible, le client
     * est alors considéré comme prévenu.
     */
    @Transactional
    public OrderResponse contact(UUID id, ContactRequest req, SellerContext seller) {
        CustomerOrder o = load(id);
        requireOpen(o);
        List<LineStatus> lines = lineStatus(o);
        boolean allOk = allAvailable(lines);
        String text = blank(req.text()) != null ? req.text().trim() : switch (req.how()) {
            case "CALL" -> "Client appelé";
            case "WHATSAPP" -> allOk ? "Prévenu sur WhatsApp" : "Message WhatsApp envoyé";
            default -> "Contact noté";
        };
        log(o, req.how(), text, allOk, seller.name());
        if (allOk) {
            o.setStatus(CustomerOrder.Status.NOTIFIED);
            o.setNotifiedAt(Instant.now());
        }
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        return refreshAndMap(o);
    }

    @Transactional
    public OrderResponse delivery(UUID id, DeliveryRequest req) {
        CustomerOrder o = load(id);
        requireOpen(o);
        o.setDelivery(req.delivery());
        o.setDeliveryAddress(req.delivery() == CustomerOrder.Delivery.DELIVERY ? blank(req.address()) : null);
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        return refreshAndMap(o);
    }

    /**
     * Retrait : la vente (payée en partie ou en totalité par l'avoir) clôt la commande. Pour un avoir, la vente décompte
     * les boîtes remises ; l'avoir reste ouvert pour le reste (à prévenir de nouveau à l'arrivée du produit).
     */
    @Transactional
    public OrderResponse collect(UUID id, UUID saleId) {
        CustomerOrder o = load(id);
        requireOpen(o);
        if (o.getKind() == CustomerOrder.Kind.AVOIR) {
            return serve(o, saleId);
        }
        o.setStatus(CustomerOrder.Status.COLLECTED);
        o.setSaleId(saleId);
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        audit.record("CUSTOMER_ORDER_COLLECTED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(),
                "saleId", saleId.toString()));
        return refreshAndMap(o);
    }

    private OrderResponse serve(CustomerOrder o, UUID saleId) {
        if (o.getSaleIds().contains(saleId)) {
            return refreshAndMap(o);
        }
        String saleNumber = sales.findById(saleId).map(s -> s.getNumber()).orElseThrow(() -> ApiException.notFound("Vente"));
        // boîtes vendues par article (le détail vendu à l'unité compte en boîtes entières)
        Map<UUID, Integer> sold = new HashMap<>();
        for (SaleLine l : saleLines.findBySaleIdOrderByLineNo(saleId)) {
            if (l.getProductId() == null) {
                continue;
            }
            int boxes = "UNIT".equals(l.getMode())
                    ? products.findById(l.getProductId()).map(p -> l.getQuantity() / Math.max(1, p.getUnitsPerBox())).orElse(0)
                    : l.getQuantity();
            sold.merge(l.getProductId(), Math.max(0, boxes - l.getReturnedQty()), Integer::sum);
        }
        List<CustomerOrder.Line> next = new ArrayList<>();
        List<String> given = new ArrayList<>();
        for (CustomerOrder.Line l : o.getLines()) {
            int take = l.productId() == null ? 0 : Math.min(l.remaining(), sold.getOrDefault(l.productId(), 0));
            if (take > 0) {
                sold.merge(l.productId(), -take, Integer::sum);
                given.add(take + " × " + l.name());
            }
            next.add(new CustomerOrder.Line(l.productId(), l.name(), l.quantity(), l.unitPrice(), l.servedQty() + take));
        }
        if (given.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "La vente " + saleNumber + " ne contient aucun produit dû sur l'avoir " + o.getNumber() + ".");
        }
        o.setLines(next);
        o.getSaleIds().add(saleId);
        o.setSaleId(saleId);
        boolean all = next.stream().allMatch(l -> l.remaining() == 0);
        log(o, "SERVE", "Remis : " + String.join(", ", given) + " (vente " + saleNumber + ")" + (all ? "" : " ; le reste est encore dû"),
                false, TenantContext.actorName());
        if (all) {
            o.setStatus(CustomerOrder.Status.COLLECTED);
        } else {
            // le reste n'est pas forcément en stock : le client sera prévenu de nouveau à son arrivée
            o.setStatus(CustomerOrder.Status.PENDING);
            o.setReadyAt(null);
            o.setAutoTriedAt(null);
        }
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        audit.record(all ? "CUSTOMER_AVOIR_SERVED" : "CUSTOMER_AVOIR_PART_SERVED", "CustomerOrder", o.getId(),
                Map.of("number", o.getNumber(), "saleId", saleId.toString(), "served", String.join(", ", given)));
        return refreshAndMap(o);
    }

    /** Annulation : l'acompte reste en avoir, ou il est rendu en espèces (dans la limite de l'avoir du client). */
    @Transactional
    public OrderResponse cancel(UUID id, CancelRequest req, SellerContext seller) {
        CustomerOrder o = load(id);
        requireOpen(o);
        long refunded = 0;
        if (req.refund() && o.getDeposit() > 0) {
            long avoir = Math.max(0, -accounts.balance(AccountType.CUSTOMER, o.getCustomerId()));
            long amount = Math.min(o.getDeposit() - servedValue(o), avoir);
            if (amount > 0) {
                refund(o.getCustomerId(), new RefundRequest(amount, "Annulation " + o.getNumber()), seller);
                refunded = amount;
            }
        }
        o.setStatus(CustomerOrder.Status.CANCELLED);
        String reason = blank(req.reason());
        if (o.getKind() == CustomerOrder.Kind.AVOIR && o.getDeposit() > 0) {
            String money = refunded > 0 ? "remboursé " + OwnerAlertService.money(refunded)
                    : OwnerAlertService.money(Math.max(0, o.getDeposit() - servedValue(o))) + " gardés en avoir";
            reason = reason == null ? money : reason + " · " + money;
        }
        o.setCancelReason(reason == null ? null : reason.substring(0, Math.min(300, reason.length())));
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        audit.record("CUSTOMER_ORDER_CANCELLED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(),
                "refund", req.refund()));
        return refreshAndMap(o);
    }

    /**
     * Avoir en argent pour un client enregistré ou de passage (nom + téléphone : fiche retrouvée par le téléphone, sinon
     * créée). Argent reçu (acompte, argent laissé par le client) : il entre dans la caisse ouverte comme un versement.
     * Avoir accordé sans encaissement (geste, produit repris hors vente) : titulaire (cash:validate), titulaire prévenu.
     */
    public record MoneyAvoirRequest(UUID customerId, @Size(max = 200) String customerName, @Size(max = 40) String phone,
                                    @Positive long amount,
                                    @io.swagger.v3.oas.annotations.media.Schema(description = "true : argent reçu du client ; false : accordé sans encaissement")
                                    boolean received,
                                    PaymentMethod method, @Size(max = 100) String reference,
                                    @NotBlank @Size(max = 300) String reason) {
    }

    public record MoneyAvoirResponse(UUID customerId, String name, String phone, long avoir, long debtSettled) {
    }

    @Transactional
    public MoneyAvoirResponse addMoneyAvoir(MoneyAvoirRequest req, SellerContext seller) {
        Customer c = req.customerId() != null ? accounts.loadCustomer(req.customerId())
                : accounts.walkInCustomer(req.customerName(), req.phone(), null);
        String reason = req.reason().trim();
        long before = accounts.balance(AccountType.CUSTOMER, c.getId());
        if (req.received()) {
            PaymentMethod method = req.method() == null ? PaymentMethod.CASH : req.method();
            accounts.pay(AccountType.CUSTOMER, c.getId(), new AccountService.PaymentRequest(req.amount(), method,
                    req.reference(), cut("Avoir : " + reason, 300)), seller);
        } else {
            if (!seller.has("cash:validate")) {
                throw new ApiException(ErrorCode.FORBIDDEN, "Un avoir sans encaissement est accordé par le titulaire");
            }
            creditCorrections.adjust(c.getId(), new CustomerCreditCorrectionService.AdjustRequest(-req.amount(),
                    cut("Avoir accordé : " + reason, 300)));
        }
        audit.record("CUSTOMER_MONEY_AVOIR_ADDED", "Customer", c.getId(), Map.of("name", c.getName(), "amount", req.amount(),
                "received", req.received(), "reason", reason));
        long after = accounts.balance(AccountType.CUSTOMER, c.getId());
        String phone = c.getWhatsapp() != null && !c.getWhatsapp().isBlank() ? c.getWhatsapp() : c.getPhone();
        return new MoneyAvoirResponse(c.getId(), c.getName(), phone, Math.max(0, -after), Math.max(0, Math.min(before, req.amount())));
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** Rendre l'avoir d'un client en espèces : sortie de la caisse ouverte du vendeur, compte du client débité. */
    @Transactional
    public AccountService.Statement refund(UUID customerId, RefundRequest req, SellerContext seller) {
        Customer c = accounts.loadCustomer(customerId);
        long avoir = Math.max(0, -accounts.balance(AccountType.CUSTOMER, customerId));
        if (req.amount() > avoir) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Avoir disponible : " + avoir + " seulement.");
        }
        CashSession s = sessions.findByCashierIdAndStatus(seller.userId(), SessionStatus.OPEN)
                .orElseThrow(() -> new ApiException(ErrorCode.CASH_SESSION_REQUIRED));
        String reason = "Avoir rendu à " + c.getName() + (req.comment() == null ? "" : " — " + req.comment());
        cashSessions.addMovement(s.getId(), new CashSessionService.MovementRequest(CashMovementType.CASH_OUT, req.amount(),
                reason.length() > 300 ? reason.substring(0, 300) : reason), seller);
        accounts.movement(AccountType.CUSTOMER, customerId, AccountMovementType.ADJUSTMENT, req.amount(), "CASH", null,
                null, s.getId(), reason);
        audit.record("CUSTOMER_AVOIR_REFUNDED", "Customer", customerId, Map.of("amount", req.amount()));
        return accounts.statement(AccountType.CUSTOMER, customerId);
    }

    @Transactional(readOnly = true)
    public AvoirSettings avoirSettings() {
        return new AvoirSettings(whatsapp.active(AVOIR_ALERT), whatsapp.active(null));
    }

    /**
     * Passe en revue les commandes et avoirs ouverts de la pharmacie courante (arrivée du produit) : appelé par la
     * tâche périodique, pour que le client soit prévenu sans que personne n'ouvre la page.
     */
    @Transactional
    public int refreshOpen() {
        List<CustomerOrder> open = orders.findByStatusIn(EnumSet.of(CustomerOrder.Status.PENDING, CustomerOrder.Status.AVAILABLE));
        int ready = 0;
        for (CustomerOrder o : open) {
            CustomerOrder.Status before = o.getStatus();
            refreshAndMap(o);
            if (o.getStatus() != before) {
                ready++;
            }
        }
        return ready;
    }

    // ------------------------------------------------------------------------------------------------- interne

    private OrderResponse refreshAndMap(CustomerOrder o) {
        List<LineStatus> lines = lineStatus(o);
        boolean allOk = allAvailable(lines);
        if (o.getKind() == CustomerOrder.Kind.AVOIR) {
            refreshAvoir(o, allOk);
        } else if (o.getStatus() == CustomerOrder.Status.PENDING && allOk) {
            o.setStatus(CustomerOrder.Status.AVAILABLE);
            o.setReadyAt(Instant.now());
            o.setUpdatedAt(Instant.now());
            // tout est en stock : le client est prévenu automatiquement si WhatsApp est actif et son numéro connu
            if (queueReady(o)) {
                o.setStatus(CustomerOrder.Status.NOTIFIED);
                o.setNotifiedAt(Instant.now());
                audit.record("CUSTOMER_ORDER_NOTIFIED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(), "via", "whatsapp"));
            }
            orders.save(o);
        }
        long avoir = Math.max(0, -accounts.balance(AccountType.CUSTOMER, o.getCustomerId()));
        boolean some = lines.stream().anyMatch(l -> l.remaining() > 0 && l.available());
        String state = switch (o.getStatus()) {
            case COLLECTED -> "DONE";
            case CANCELLED -> "CANCELLED";
            default -> allOk ? (o.getStatus() == CustomerOrder.Status.NOTIFIED ? "TOLD" : "READY") : some ? "PART" : "WAIT";
        };
        boolean avoirKind = o.getKind() == CustomerOrder.Kind.AVOIR;
        return new OrderResponse(o.getId(), o.getNumber(), o.getCustomerId(), o.getCustomerName(), o.getPhone(), lines,
                o.getTotal(), o.getDeposit(), o.getStatus(), o.getSaleId(), o.getNotifiedAt(), o.getNotes(),
                o.getCancelReason(), o.getCreatedAt(), o.getCreatedBy(), avoir, o.getKind(), state, o.getDelivery(),
                o.getDeliveryAddress(), o.getReadyAt(), List.copyOf(o.getContactLog()), List.copyOf(o.getSaleIds()),
                avoirKind ? avoirMessage(o, true) : null, avoirKind ? avoirMessage(o, false) : null, servedValue(o));
    }

    /** Avoir : disponible → à prévenir (alerte à l'équipe), envoi automatique s'il est actif ; rupture → en attente. */
    private void refreshAvoir(CustomerOrder o, boolean allOk) {
        if (!OPEN.contains(o.getStatus())) {
            return;
        }
        boolean changed = false;
        if (allOk && o.getStatus() == CustomerOrder.Status.PENDING) {
            o.setStatus(CustomerOrder.Status.AVAILABLE);
            o.setReadyAt(Instant.now());
            changed = true;
            try {
                ownerAlerts.alert(AVOIR_ALERT, "Avoir client disponible : " + o.getNumber(),
                        o.getCustomerName() + " : les produits payés d'avance sont en stock. Prévenez le client.",
                        "/avoirs-clients", null, null, "CustomerOrder", o.getId().toString());
            } catch (RuntimeException ignored) {
                // l'alerte dans l'application est un plus : elle ne bloque jamais l'avoir
            }
        } else if (!allOk && o.getStatus() == CustomerOrder.Status.AVAILABLE) {
            // vendu entre-temps à un autre client : de nouveau en attente (pas encore prévenu)
            o.setStatus(CustomerOrder.Status.PENDING);
            o.setReadyAt(null);
            changed = true;
        }
        if (o.getStatus() == CustomerOrder.Status.AVAILABLE
                && (o.getAutoTriedAt() == null || o.getAutoTriedAt().isBefore(Instant.now().minus(AUTO_RETRY)))
                && whatsapp.active(AVOIR_ALERT)) {
            o.setAutoTriedAt(Instant.now());
            changed = true;
            if (queueReady(o)) {
                o.setStatus(CustomerOrder.Status.NOTIFIED);
                o.setNotifiedAt(Instant.now());
                log(o, "AUTO", "Prévenu automatiquement sur WhatsApp", true, "IGS");
                audit.record("CUSTOMER_ORDER_NOTIFIED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(), "via", "whatsapp"));
            } else if (o.getContactLog().stream().noneMatch(c -> "ERROR".equals(c.how()) && c.at() != null
                    && o.getReadyAt() != null && !c.at().isBefore(o.getReadyAt()))) {
                log(o, "ERROR", "Envoi automatique impossible (numéro WhatsApp refusé) : prévenez le client vous-même.", false, "IGS");
            }
        }
        if (changed) {
            o.setUpdatedAt(Instant.now());
            orders.save(o);
        }
    }

    private List<LineStatus> lineStatus(CustomerOrder o) {
        return o.getLines().stream().map(l -> {
            // ligne sans article (commande reprise d'un ancien logiciel, libellé seul) : jamais disponible d'office
            int boxes = l.productId() == null ? 0 : stock.productStock(l.productId()).boxes();
            int rest = l.remaining();
            return new LineStatus(l.productId(), l.name(), l.quantity(), l.unitPrice(), boxes,
                    l.productId() != null && boxes >= rest, l.servedQty(), rest);
        }).toList();
    }

    private static boolean allAvailable(List<LineStatus> lines) {
        return !lines.isEmpty() && lines.stream().anyMatch(l -> l.remaining() > 0)
                && lines.stream().filter(l -> l.remaining() > 0).allMatch(LineStatus::available);
    }

    /** « Commande disponible » au client par WhatsApp ; false si rien n'est parti (pas de numéro, envoi coupé). */
    private boolean queueReady(CustomerOrder o) {
        String to = o.getPhone();
        try {
            if (o.getCustomerId() != null) {
                Customer c = accounts.loadCustomer(o.getCustomerId());
                if (c.getWhatsapp() != null && !c.getWhatsapp().isBlank()) {
                    to = o.getKind() == CustomerOrder.Kind.AVOIR && digits(o.getPhone()).length() >= 9 ? o.getPhone() : c.getWhatsapp();
                } else if (to == null || to.isBlank()) {
                    to = c.getPhone();
                }
            }
            if (WhatsAppService.normPhone(to) == null) {
                return false;
            }
            if (o.getKind() == CustomerOrder.Kind.AVOIR) {
                return whatsapp.queue(AVOIR_ALERT, to, o.getCustomerName(), avoirMessage(o, true), "CustomerOrder", o.getId().toString());
            }
            long rest = Math.max(0, o.getTotal() - o.getDeposit());
            String body = "📦 " + ownerAlerts.pharmacyName() + "\nBonjour " + o.getCustomerName() + ", votre commande " + o.getNumber()
                    + " est disponible à la pharmacie." + (rest > 0 ? "\nReste à payer au retrait : " + OwnerAlertService.money(rest) : "")
                    + "\nÀ bientôt !";
            return whatsapp.queue("ORDER_READY", to, o.getCustomerName(), body, "CustomerOrder", o.getId().toString());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Message au client : ready = produits arrivés (retrait ou livraison, reste à payer) ; sinon bon d'avoir (payé,
     * reste, « nous vous prévenons dès que le produit arrive »).
     */
    String avoirMessage(CustomerOrder o, boolean ready) {
        var t = tenants.findById(TenantContext.requireTenantId()).orElse(null);
        String pharmacy = t == null ? "la pharmacie" : t.getName();
        String address = t == null || t.getAddress() == null ? "" : t.getAddress().split(" - ")[0].trim();
        List<CustomerOrder.Line> due = o.getLines().stream().filter(l -> l.remaining() > 0).toList();
        if (due.isEmpty()) {
            due = o.getLines();
        }
        String prods = due.stream().map(l -> l.remaining() > 0 ? l.remaining() + " × " + l.name() : l.quantity() + " × " + l.name())
                .collect(Collectors.joining(", "));
        long rest = Math.max(0, o.getTotal() - o.getDeposit());
        if (ready) {
            String where = address.isEmpty() ? "" : " (" + address + ")";
            String how;
            if (o.getDelivery() == CustomerOrder.Delivery.DELIVERY) {
                how = "Nous pouvons vous le livrer" + (o.getDeliveryAddress() != null ? " (" + o.getDeliveryAddress() + ")" : "")
                        + " : répondez à ce message pour convenir de l'heure. ";
            } else if (rest > 0) {
                how = "Passez le récupérer à la pharmacie" + where + ", ou répondez à ce message pour vous le faire livrer. ";
            } else {
                how = "Déjà réglé : il suffit de passer le récupérer" + where
                        + ", ou de répondre à ce message pour vous le faire livrer. ";
            }
            return "Bonjour " + o.getCustomerName() + ", ici " + pharmacy + ". Bonne nouvelle : " + prods
                    + (due.size() > 1 ? " sont disponibles" : " est disponible") + " (avoir " + o.getNumber() + "). "
                    + (rest > 0 ? "Reste à payer : " + OwnerAlertService.money(rest) + ". " : "") + how + "À bientôt !";
        }
        return "Bonjour " + o.getCustomerName() + ", ici " + pharmacy + ". Votre avoir " + o.getNumber() + " : " + prods
                + ". Payé : " + OwnerAlertService.money(o.getDeposit()) + (rest > 0 ? ", reste " + OwnerAlertService.money(rest) : "")
                + ". Nous vous prévenons sur WhatsApp dès que le produit arrive.";
    }

    /** Valeur de ce qui est déjà remis (prix de l'avoir). */
    private static long servedValue(CustomerOrder o) {
        return o.getLines().stream().mapToLong(l -> l.unitPrice() * l.servedQty()).sum();
    }

    private Customer avoirCustomer(AvoirRequest req) {
        if (req.customerId() != null) {
            return accounts.loadCustomer(req.customerId());
        }
        if (digits(req.phone()).length() < 9) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Indiquez le téléphone WhatsApp du client pour pouvoir le prévenir.");
        }
        return accounts.walkInCustomer(req.customerName(), req.phone(), req.deliveryAddress());
    }

    private static void log(CustomerOrder o, String how, String text, boolean ok, String by) {
        List<CustomerOrder.Contact> l = new ArrayList<>(o.getContactLog());
        l.add(new CustomerOrder.Contact(how, text == null ? null : text.substring(0, Math.min(300, text.length())),
                Instant.now(), by, ok));
        // au plus 100 contacts gardés par avoir
        o.setContactLog(l.size() > 100 ? new ArrayList<>(l.subList(l.size() - 100, l.size())) : l);
    }

    private static String methodLabel(PaymentMethod m) {
        return switch (m.name()) {
            case "CASH" -> "Espèces";
            case "WAVE" -> "Wave";
            case "ORANGE_MONEY" -> "Orange Money";
            case "CARD" -> "Carte bancaire";
            default -> m.name();
        };
    }

    private CustomerOrder load(UUID id) {
        return orders.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private static void requireOpen(CustomerOrder o) {
        if (!OPEN.contains(o.getStatus())) {
            throw new ApiException(ErrorCode.CONFLICT, o.getKind() == CustomerOrder.Kind.AVOIR ? "Avoir clos." : "Commande client close.");
        }
    }

    private static String digits(String s) {
        return s == null ? "" : s.replaceAll("\\D", "");
    }

    private static String firstNonBlank(String a, String b) {
        return blank(a) != null ? a.trim() : blank(b);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

}
