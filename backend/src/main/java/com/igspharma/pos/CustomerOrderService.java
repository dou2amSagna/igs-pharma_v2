package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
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
import com.igspharma.stock.StockService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Commandes clients : produits à faire venir pour un patient. L'acompte est un règlement sur le compte du client
 * (avoir) ; au retrait, la vente se paie par l'avoir (paiement CREDIT dans la limite de l'avoir) et la commande est
 * close. Une commande annulée laisse l'acompte en avoir, ou le rend en espèces (sortie de caisse).
 */
@Service
@RequiredArgsConstructor
public class CustomerOrderService {

    public record LineRequest(@NotNull UUID productId, @Positive int quantity) {
    }

    public record OrderRequest(@NotNull UUID customerId, @NotEmpty List<@Valid LineRequest> lines,
                               @Size(max = 500) String notes, @Min(0) Long deposit, PaymentMethod depositMethod) {
    }

    public record DepositRequest(@Positive long amount, @NotNull PaymentMethod method, @Size(max = 100) String reference) {
    }

    public record CancelRequest(@Size(max = 300) String reason, boolean refund) {
    }

    public record RefundRequest(@Positive long amount, @Size(max = 300) String comment) {
    }

    public record CollectRequest(@NotNull UUID saleId) {
    }

    public record LineStatus(UUID productId, String name, int quantity, long unitPrice, int stockBoxes, boolean available) {
    }

    public record OrderResponse(UUID id, String number, UUID customerId, String customerName, String phone,
                                List<LineStatus> lines, long total, long deposit, CustomerOrder.Status status, UUID saleId,
                                Instant notifiedAt, String notes, String cancelReason, Instant createdAt, String createdBy,
                                long customerAvoir) {
    }

    private static final EnumSet<CustomerOrder.Status> OPEN =
            EnumSet.of(CustomerOrder.Status.PENDING, CustomerOrder.Status.AVAILABLE, CustomerOrder.Status.NOTIFIED);

    private final CustomerOrderRepository orders;
    private final ProductRepository products;
    private final StockService stock;
    private final AccountService accounts;
    private final CashSessionService cashSessions;
    private final CashSessionRepository sessions;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final com.igspharma.whatsapp.WhatsAppService whatsapp;
    private final com.igspharma.notification.OwnerAlertService ownerAlerts;

    /** Liste ; la disponibilité est relue : quand tout est en stock, la commande passe « disponible ». */
    @Transactional
    public List<OrderResponse> list(boolean openOnly) {
        List<CustomerOrder> list = openOnly ? orders.findTop500ByStatusInOrderByCreatedAtDesc(OPEN)
                : orders.findTop500ByOrderByCreatedAtDesc();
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

    /** Acompte : règlement sur le compte du client (avoir) ; en espèces, il entre dans la caisse du vendeur. */
    @Transactional
    public OrderResponse deposit(UUID id, DepositRequest req, SellerContext seller) {
        CustomerOrder o = load(id);
        requireOpen(o);
        accounts.pay(AccountType.CUSTOMER, o.getCustomerId(),
                new AccountService.PaymentRequest(req.amount(), req.method(), req.reference(), "Acompte " + o.getNumber()), seller);
        o.setDeposit(o.getDeposit() + req.amount());
        o.setUpdatedAt(Instant.now());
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

    /** Retrait : la vente (payée en partie ou en totalité par l'avoir) clôt la commande. */
    @Transactional
    public OrderResponse collect(UUID id, UUID saleId) {
        CustomerOrder o = load(id);
        requireOpen(o);
        o.setStatus(CustomerOrder.Status.COLLECTED);
        o.setSaleId(saleId);
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        audit.record("CUSTOMER_ORDER_COLLECTED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(),
                "saleId", saleId.toString()));
        return refreshAndMap(o);
    }

    /** Annulation : l'acompte reste en avoir, ou il est rendu en espèces (dans la limite de l'avoir du client). */
    @Transactional
    public OrderResponse cancel(UUID id, CancelRequest req, SellerContext seller) {
        CustomerOrder o = load(id);
        requireOpen(o);
        if (req.refund() && o.getDeposit() > 0) {
            long avoir = Math.max(0, -accounts.balance(AccountType.CUSTOMER, o.getCustomerId()));
            long amount = Math.min(o.getDeposit(), avoir);
            if (amount > 0) {
                refund(o.getCustomerId(), new RefundRequest(amount, "Annulation " + o.getNumber()), seller);
            }
        }
        o.setStatus(CustomerOrder.Status.CANCELLED);
        o.setCancelReason(blank(req.reason()));
        o.setUpdatedAt(Instant.now());
        orders.save(o);
        audit.record("CUSTOMER_ORDER_CANCELLED", "CustomerOrder", o.getId(), Map.of("number", o.getNumber(),
                "refund", req.refund()));
        return refreshAndMap(o);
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

    private OrderResponse refreshAndMap(CustomerOrder o) {
        List<LineStatus> lines = o.getLines().stream().map(l -> {
            // ligne sans article (commande reprise d'un ancien logiciel, libellé seul) : jamais disponible d'office
            int boxes = l.productId() == null ? 0 : stock.productStock(l.productId()).boxes();
            return new LineStatus(l.productId(), l.name(), l.quantity(), l.unitPrice(), boxes,
                    l.productId() != null && boxes >= l.quantity());
        }).toList();
        if (o.getStatus() == CustomerOrder.Status.PENDING && !lines.isEmpty() && lines.stream().allMatch(LineStatus::available)) {
            o.setStatus(CustomerOrder.Status.AVAILABLE);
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
        return new OrderResponse(o.getId(), o.getNumber(), o.getCustomerId(), o.getCustomerName(), o.getPhone(), lines,
                o.getTotal(), o.getDeposit(), o.getStatus(), o.getSaleId(), o.getNotifiedAt(), o.getNotes(),
                o.getCancelReason(), o.getCreatedAt(), o.getCreatedBy(), avoir);
    }

    /** « Commande disponible » au client par WhatsApp ; false si rien n'est parti (pas de numéro, envoi coupé). */
    private boolean queueReady(CustomerOrder o) {
        String to = o.getPhone();
        try {
            if (o.getCustomerId() != null) {
                Customer c = accounts.loadCustomer(o.getCustomerId());
                if (c.getWhatsapp() != null && !c.getWhatsapp().isBlank()) {
                    to = c.getWhatsapp();
                } else if (to == null || to.isBlank()) {
                    to = c.getPhone();
                }
            }
            if (com.igspharma.whatsapp.WhatsAppService.normPhone(to) == null) {
                return false;
            }
            long rest = Math.max(0, o.getTotal() - o.getDeposit());
            String body = "📦 " + ownerAlerts.pharmacyName() + "\nBonjour " + o.getCustomerName() + ", votre commande " + o.getNumber()
                    + " est disponible à la pharmacie." + (rest > 0 ? "\nReste à payer au retrait : " + com.igspharma.notification.OwnerAlertService.money(rest) : "")
                    + "\nÀ bientôt !";
            return whatsapp.queue("ORDER_READY", to, o.getCustomerName(), body, "CustomerOrder", o.getId().toString());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private CustomerOrder load(UUID id) {
        return orders.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private static void requireOpen(CustomerOrder o) {
        if (!OPEN.contains(o.getStatus())) {
            throw new ApiException(ErrorCode.CONFLICT, "Commande client close.");
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

}
